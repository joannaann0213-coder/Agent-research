package dev.agentflow.agent.server.delivery;

import dev.agentflow.agent.api.AgentJson;
import dev.agentflow.agent.api.Update;
import dev.agentflow.agent.server.core.Db;
import dev.agentflow.agent.server.core.Ids;
import dev.agentflow.agent.server.time.AgentClock;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;

/**
 * The log of what happened for each user, which the stream, the updates and the webhook deliver.
 * An update is recorded in the transaction that makes it happen, so the log has exactly what
 * happened: nothing that was rolled back, nothing that was committed without it.
 */
@Service
public class Outbound {

    private final JdbcClient jdbc;
    private final Webhooks webhooks;
    private final StreamHub hub;
    private final AgentClock clock;
    private final Ids ids;

    public Outbound(JdbcClient jdbc, Webhooks webhooks, StreamHub hub, AgentClock clock, Ids ids) {
        this.jdbc = jdbc;
        this.webhooks = webhooks;
        this.hub = hub;
        this.clock = clock;
        this.ids = ids;
    }

    /**
     * Records an update for the user. The caller's transaction must hold the lock of the user's row,
     * taken before any other lock: positions are handed out under it, in the order of the commits.
     */
    public void record(String appId, String userId, String type, Object data) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("an update is recorded in the transaction that makes it happen");
        }
        long seq = jdbc.sql("""
                UPDATE app_user SET next_event_seq = next_event_seq + 1 WHERE app_id = :appId AND user_id = :userId
                RETURNING next_event_seq - 1
                """)
                .param("appId", appId).param("userId", userId)
                .query(Long.class).single();
        String eventId = ids.next("upd");
        JsonNode json = AgentJson.mapper().valueToTree(data);
        jdbc.sql("""
                INSERT INTO outbound_event (app_id, user_id, seq, event_id, type, data, created_at)
                VALUES (:appId, :userId, :seq, :eventId, :type, CAST(:data AS jsonb), :now)
                """)
                .param("appId", appId).param("userId", userId).param("seq", seq).param("eventId", eventId)
                .param("type", type).param("data", json.toString()).param("now", Db.ts(clock.now()))
                .update();
        webhooks.enqueue(appId, userId, eventId, type);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                hub.wake(appId, userId);
            }
        });
    }

    /** What a {@code run.failed} update says: which run, on which line (a conversation's, a subject's or a delegated task's), and why. */
    public static java.util.Map<String, Object> failure(String runId, String mergeKey, String error) {
        java.util.Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("run_id", runId);
        if (mergeKey != null && mergeKey.startsWith("conv:")) {
            data.put("conversation_id", mergeKey.substring("conv:".length()));
        } else if (mergeKey != null && mergeKey.startsWith("task:")) {
            data.put("subject", mergeKey.substring("task:".length()));
        } else if (mergeKey != null && mergeKey.startsWith("work:")) {
            data.put("task_id", mergeKey.substring("work:".length()));
        }
        data.put("error", error);
        return data;
    }

    /** The user's updates after position {@code after}, oldest first. */
    public List<Update> after(String appId, String userId, long after, int limit) {
        return jdbc.sql("""
                SELECT event_id, seq, user_id, type, created_at, data::text AS data FROM outbound_event
                 WHERE app_id = :appId AND user_id = :userId AND seq > :after
                 ORDER BY seq
                 LIMIT :limit
                """)
                .param("appId", appId).param("userId", userId).param("after", after).param("limit", limit)
                .query(Outbound::row)
                .list();
    }

    /**
     * A page of the user's updates as a reader may see them, and the position it was read through:
     * what the reader may not see is passed over, so that it never holds the reader back.
     */
    public record Page(List<Update> updates, long through) {
    }

    /**
     * The user's updates after {@code after}, at most {@code limit} read, as a reader may see them.
     * The application sees all of them. The user's own client does not see what the application
     * decides, the approvals that wait for the application's back end and what became of them, nor
     * the failures of the work that the main agent does in the background, which the main agent is
     * told of: of failures it sees those of its conversations.
     */
    public Page after(String appId, String userId, long after, int limit, boolean forUser) {
        List<Update> read = after(appId, userId, after, limit);
        long through = read.isEmpty() ? after : read.getLast().seq();
        return new Page(forUser ? read.stream().filter(Outbound::forTheUser).toList() : read, through);
    }

    /** Whether the user's own client may see the update. */
    static boolean forTheUser(Update update) {
        if (Update.ACTION_CREATED.equals(update.type()) || Update.ACTION_RESOLVED.equals(update.type())) {
            return !"app".equals(update.data().path("approver").asString(""));
        }
        if (Update.SPENDING_LIMIT.equals(update.type()) || Update.ACTIVITY_LIMIT.equals(update.type())) {
            // What the users cost, and agents that had to be slowed down, are the application's business.
            return false;
        }
        if (Update.RUN_FAILED.equals(update.type())) {
            // A failure of a conversation's turn names the conversation; one of a task or a subject does not.
            return update.data().hasNonNull("conversation_id");
        }
        return true;
    }

    /** The position of the user's latest update; 0 when there is none. */
    public long last(String appId, String userId) {
        return jdbc.sql("SELECT next_event_seq - 1 FROM app_user WHERE app_id = :appId AND user_id = :userId")
                .param("appId", appId).param("userId", userId)
                .query(Long.class).optional().orElse(0L);
    }

    static Update row(ResultSet rs, int rowNumber) throws SQLException {
        Instant createdAt = Db.instant(rs, "created_at");
        return new Update(rs.getString("event_id"), rs.getLong("seq"), rs.getString("user_id"), rs.getString("type"), createdAt,
                AgentJson.mapper().readTree(rs.getString("data")));
    }
}
