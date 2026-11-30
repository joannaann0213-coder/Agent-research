package dev.agentflow.agent.server.chat;

import dev.agentflow.agent.api.ConversationView;
import dev.agentflow.agent.api.StopResult;
import dev.agentflow.agent.api.Update;
import dev.agentflow.agent.server.actions.Actions;
import dev.agentflow.agent.server.app.Users;
import dev.agentflow.agent.server.config.AgentProperties;
import dev.agentflow.agent.server.core.Db;
import dev.agentflow.agent.server.core.Names;
import dev.agentflow.agent.server.delivery.Outbound;
import dev.agentflow.agent.server.time.AgentClock;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A user's conversations as a whole: how each stands, and stopping a reply.
 *
 * <p>How a conversation stands is what a client shows next to it, as an instant messenger shows that
 * the other side is typing: the agent answers, waits for the user, has their messages still to take
 * up, or rests; and how far it has taken up what the user wrote. It changes where turns take up
 * messages, wait for people and end, and where the user writes or stops. Each of those places asks
 * {@link #changed} in its own transaction, which records a {@code conversation.updated} update when
 * something did change: once, and in its place among the user's updates.
 *
 * <p>Stopping a reply: the user's messages so far are not answered any more. A turn that works on
 * them stops its session, and one that has not started leaves them out. What the conversation waits
 * for people to decide is withdrawn. A message sent after the stop is answered as usual, and nothing
 * else of the user is touched: only this conversation's line stops.
 */
@Service
public class Conversations {

    private static final String VIEW = """
            SELECT conversation_id, agent_key, conversation_status, seen_through, coalesce(status_at, created_at) AS changed_at
              FROM thread
            """;

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Users users;
    private final Threads threads;
    private final Actions actions;
    private final Outbound outbound;
    private final AgentClock clock;
    /** How many turns may fail on a message before it is given up. */
    private final int maxFailures;

    public Conversations(JdbcClient jdbc, TransactionTemplate tx, Users users, Threads threads, Actions actions, Outbound outbound,
            AgentClock clock, AgentProperties properties) {
        this.jdbc = jdbc;
        this.maxFailures = properties.getTurn().getMaxFailures();
        this.tx = tx;
        this.users = users;
        this.threads = threads;
        this.actions = actions;
        this.outbound = outbound;
        this.clock = clock;
    }

    // ================================================================ how a conversation stands

    /** How the conversation stands, as its last update said; empty when the user has no such conversation. */
    public Optional<ConversationView> find(String appId, String userId, String conversationId) {
        Names.userId(userId);
        Names.localId(conversationId, "conversation_id");
        return jdbc.sql(VIEW + " WHERE app_id = :appId AND user_id = :userId AND merge_key = :line")
                .param("appId", appId).param("userId", userId).param("line", Threads.chatKey(conversationId))
                .query(Conversations::view)
                .optional();
    }

    /** The user's conversations, the one whose state changed last first. */
    public List<ConversationView> list(String appId, String userId, int limit) {
        Names.userId(userId);
        return jdbc.sql(VIEW + """
                 WHERE app_id = :appId AND user_id = :userId AND kind = 'chat'
                 ORDER BY coalesce(status_at, created_at) DESC, conversation_id
                 LIMIT :limit
                """)
                .param("appId", appId).param("userId", userId).param("limit", limit)
                .query(Conversations::view)
                .list();
    }

    /**
     * Records a {@code conversation.updated} update if the conversation stands otherwise than its last
     * update said. In the caller's transaction, which holds the user's lock and has made the change.
     */
    public void changed(String appId, String userId, String conversationId) {
        String line = Threads.chatKey(conversationId);
        Optional<Said> said = jdbc.sql("""
                SELECT conversation_status, seen_through, stopped_through FROM thread
                 WHERE app_id = :appId AND user_id = :userId AND merge_key = :line
                """)
                .param("appId", appId).param("userId", userId).param("line", line)
                .query((rs, row) -> new Said(rs.getString(1), rs.getLong(2), rs.getLong(3)))
                .optional();
        if (said.isEmpty()) {
            return;
        }
        Stands now = standing(appId, userId, conversationId, said.get());
        if (now.status().equals(said.get().status()) && now.seenThrough() == said.get().seenThrough()) {
            return;
        }
        jdbc.sql("""
                UPDATE thread SET conversation_status = :status, seen_through = :seen, status_at = :now
                 WHERE app_id = :appId AND user_id = :userId AND merge_key = :line
                """)
                .param("status", now.status()).param("seen", now.seenThrough()).param("now", Db.ts(clock.now()))
                .param("appId", appId).param("userId", userId).param("line", line)
                .update();
        outbound.record(appId, userId, Update.CONVERSATION_UPDATED, find(appId, userId, conversationId).orElseThrow());
    }

    /** The same for the line of a turn: only a conversation's line has a conversation to tell of. */
    public void changedOn(String appId, String userId, String mergeKey) {
        if (mergeKey != null && mergeKey.startsWith(Threads.CHAT_PREFIX)) {
            changed(appId, userId, mergeKey.substring(Threads.CHAT_PREFIX.length()));
        }
    }

    /** What the last update said. */
    private record Said(String status, long seenThrough, long stoppedThrough) {
    }

    private record Stands(String status, long seenThrough) {
    }

    /**
     * How the conversation stands now. A turn that has taken up the user's messages answers them, or
     * waits for the user while it has actions waiting; without one, messages that no turn has taken
     * up yet wait for one, unless the user stopped them; without those, messages that a turn failed on
     * have no answer, until they are given up.
     */
    private Stands standing(String appId, String userId, String conversationId, Said said) {
        String line = Threads.chatKey(conversationId);
        Optional<Boolean> parked = jdbc.sql("""
                SELECT t.parked FROM turn t
                 WHERE t.app_id = :appId AND t.user_id = :userId AND t.merge_key = :line AND t.state = 'open'
                   AND EXISTS (SELECT 1 FROM message m
                                WHERE m.app_id = t.app_id AND m.user_id = t.user_id AND m.conversation_id = :conversationId
                                  AND m.role = 'user' AND m.taken_by = t.run_id)
                 ORDER BY t.created_at DESC
                 LIMIT 1
                """)
                .param("appId", appId).param("userId", userId).param("line", line).param("conversationId", conversationId)
                .query(Boolean.class)
                .optional();
        // What the user had stopped before a turn took it up was not seen: the turn leaves it out.
        long taken = jdbc.sql("""
                SELECT coalesce(max(seq), 0) FROM message
                 WHERE app_id = :appId AND user_id = :userId AND conversation_id = :conversationId AND role = 'user'
                   AND taken_by IS NOT NULL AND seq > :stoppedThrough
                """)
                .param("appId", appId).param("userId", userId).param("conversationId", conversationId)
                .param("stoppedThrough", said.stoppedThrough())
                .query(Long.class).single();
        // A message that a turn took up and gave back, because the user wrote again, was seen all the same.
        long seen = Math.max(said.seenThrough(), taken);
        if (parked.isPresent()) {
            return new Stands(parked.get() ? ConversationView.ASKING : ConversationView.ANSWERING, seen);
        }
        boolean waiting = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM message
                                WHERE app_id = :appId AND user_id = :userId AND conversation_id = :conversationId
                                  AND role = 'user' AND announced AND taken_by IS NULL AND seq > :stoppedThrough)
                """)
                .param("appId", appId).param("userId", userId).param("conversationId", conversationId)
                .param("stoppedThrough", said.stoppedThrough())
                .query(Boolean.class).single();
        if (waiting) {
            return new Stands(ConversationView.WAITING, seen);
        }
        boolean unanswered = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM message
                                WHERE app_id = :appId AND user_id = :userId AND conversation_id = :conversationId
                                  AND role = 'user' AND taken_by IS NULL AND failures > 0 AND failures < :maxFailures
                                  AND seq > :stoppedThrough)
                """)
                .param("appId", appId).param("userId", userId).param("conversationId", conversationId)
                .param("maxFailures", maxFailures).param("stoppedThrough", said.stoppedThrough())
                .query(Boolean.class).single();
        return new Stands(unanswered ? ConversationView.FAILED : ConversationView.IDLE, seen);
    }

    private static ConversationView view(ResultSet rs, int row) throws SQLException {
        return new ConversationView(rs.getString("conversation_id"), rs.getString("agent_key"), rs.getString("conversation_status"),
                rs.getLong("seen_through"), Db.instant(rs, "changed_at"));
    }

    // ================================================================ stopping a reply

    public StopResult stop(String appId, String userId, String conversationId) {
        Names.userId(userId);
        Names.localId(conversationId, "conversation_id");
        String line = Threads.chatKey(conversationId);
        return tx.execute(status -> {
            if (users.find(appId, userId).isEmpty()) {
                return new StopResult(conversationId, 0, false);
            }
            users.lock(appId, userId);
            Optional<Threads.Thread> thread = threads.find(appId, userId, line);
            if (thread.isEmpty()) {
                return new StopResult(conversationId, 0, false);
            }
            long through = users.lastSeq(appId, userId);
            boolean inProgress = openTurns(appId, userId, line) > 0 || awaitsReply(appId, userId, conversationId, line,
                    thread.get().stoppedThrough());
            threads.stopThrough(thread.get(), through);
            actions.supersede(appId, userId, line, "the user stopped the reply");
            // A reply under way says so when its turn stops. Messages that no turn had taken up wait no more.
            changed(appId, userId, conversationId);
            return new StopResult(conversationId, Math.max(through, thread.get().stoppedThrough()), inProgress);
        });
    }

    private long openTurns(String appId, String userId, String line) {
        return jdbc.sql("SELECT count(*) FROM turn WHERE app_id = :appId AND user_id = :userId AND merge_key = :line AND state = 'open'")
                .param("appId", appId).param("userId", userId).param("line", line)
                .query(Long.class).single();
    }

    /**
     * Whether the conversation's last word on its line is the user's, not stopped yet: a reply to it
     * is to come. A request to undo something gets no reply, but work in the background.
     */
    private boolean awaitsReply(String appId, String userId, String conversationId, String line, long stoppedThrough) {
        return jdbc.sql("""
                SELECT role = 'user' AND seq > :stoppedThrough FROM message
                 WHERE app_id = :appId AND user_id = :userId AND conversation_id = :conversationId AND merge_key = :line
                   AND kind <> 'undo'
                 ORDER BY seq DESC LIMIT 1
                """)
                .param("stoppedThrough", stoppedThrough).param("appId", appId).param("userId", userId)
                .param("conversationId", conversationId).param("line", line)
                .query(Boolean.class).optional().orElse(false);
    }
}
