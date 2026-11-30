package dev.agentflow.agent.server.chat;

import dev.agentflow.agent.api.MessageAccepted;
import dev.agentflow.agent.api.MessagePage;
import dev.agentflow.agent.api.MessageView;
import dev.agentflow.agent.api.PostMessageRequest;
import dev.agentflow.agent.api.RetryResult;
import dev.agentflow.agent.server.actions.Actions;
import dev.agentflow.agent.server.api.AgentException;
import dev.agentflow.agent.server.app.Users;
import dev.agentflow.agent.server.config.AgentProperties;
import dev.agentflow.agent.server.core.Db;
import dev.agentflow.agent.server.core.Ids;
import dev.agentflow.agent.server.core.Names;
import dev.agentflow.agent.server.delivery.Outbound;
import dev.agentflow.agent.api.Update;
import dev.agentflow.agent.server.profile.AgentProfiles;
import dev.agentflow.agent.server.relay.InboxRelay;
import dev.agentflow.agent.server.time.AgentClock;
import dev.agentflow.inbox.api.EventSource;
import dev.agentflow.inbox.api.InboxJson;
import dev.agentflow.inbox.api.Lane;
import dev.agentflow.inbox.api.WriteEventRequest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.ObjectNode;

/**
 * What users and agents say to each other. A user's message is stored here and announced to the
 * Event Inbox in the same transaction; the Inbox turns it into a run, and the run's result comes
 * back here as the agent's reply.
 *
 * <p>A message that is to get a turn waits until a turn takes it. A turn takes everything that
 * waits in its conversation, whichever run announced it, so that the agent answers knowing all the
 * user has written; and a turn that is ended because the user wrote again gives its messages back,
 * for the next turn to answer with the new one.
 */
@Service
public class Messages {

    /** The type of the Inbox event that announces a user's message. Its payload names the message; the text stays here. */
    public static final String EVENT_TYPE = "agent.user_message.v1";

    /**
     * The type of the Inbox event that brings the user's request to undo something to the line that
     * did it. Its payload names the request; what it is about stays here.
     */
    public static final String UNDO_EVENT = "agent.undo_requested.v1";
    /** A notification offers to have what it reports undone. */
    public static final String UNDO_AVAILABLE = "available";
    /** The user asked to have it undone. */
    public static final String UNDO_REQUESTED = "requested";

    public static final String DEFAULT_CONVERSATION = "default";
    public static final String DEFAULT_AGENT = "default";
    public static final int MAX_TEXT = 32_000;
    /** How much of a notification the request to undo it quotes. */
    private static final int UNDO_QUOTE = 200;

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Users users;
    private final Threads threads;
    private final AgentProfiles profiles;
    private final InboxRelay relay;
    private final Actions actions;
    private final Outbound outbound;
    private final Conversations conversations;
    /** How many turns may fail on a message before it is given up. */
    private final int maxFailures;
    private final AgentClock clock;
    private final Ids ids;

    public Messages(JdbcClient jdbc, TransactionTemplate tx, Users users, Threads threads, AgentProfiles profiles,
            InboxRelay relay, Actions actions, Outbound outbound, Conversations conversations, AgentClock clock, Ids ids,
            AgentProperties properties) {
        this.jdbc = jdbc;
        this.conversations = conversations;
        this.maxFailures = properties.getTurn().getMaxFailures();
        this.tx = tx;
        this.users = users;
        this.threads = threads;
        this.profiles = profiles;
        this.relay = relay;
        this.actions = actions;
        this.outbound = outbound;
        this.clock = clock;
        this.ids = ids;
    }

    /**
     * Stores a user's message and queues the event that will get it answered.
     *
     * <p>When the agent waits for the user to answer a question in the conversation, the message is
     * that answer: the turn that asked goes on with it, and it does not start a turn of its own.
     * Otherwise it is new input for the conversation, and whatever the conversation waits for people
     * to decide is withdrawn: the waiting turn finishes, and the message comes in the next one. A
     * question that a main agent asked in passing is answered by the message too, but no turn waits
     * for it: the message is input like any other, and the agent reads its answer there.
     */
    public MessageAccepted post(String appId, String userId, PostMessageRequest request) {
        String conversationId = request.conversationId() == null ? DEFAULT_CONVERSATION
                : Names.localId(request.conversationId(), "conversation_id");
        String messageId = request.messageId() == null ? ids.next("msg") : Names.localId(request.messageId(), "message_id");
        String agentKey = request.agent() == null ? null : Names.agentKey(request.agent());
        String text = request.text();
        if (text == null || text.isBlank()) {
            throw AgentException.invalid("text is required");
        }
        if (text.length() > MAX_TEXT) {
            throw AgentException.tooLarge("text has at most " + MAX_TEXT + " characters");
        }
        return tx.execute(status -> {
            users.ensure(appId, userId);
            // From here on everything about this user happens one at a time: a retry of the same
            // message cannot slip in between the check and the insert.
            users.lock(appId, userId);

            Optional<MessageView> earlier = find(appId, userId, conversationId, messageId);
            if (earlier.isPresent()) {
                if (!earlier.get().role().equals("user") || !earlier.get().text().equals(text)) {
                    throw AgentException.conflict("message_id " + messageId + " was already used for another message of this conversation");
                }
                return new MessageAccepted(messageId, conversationId, earlier.get().seq(), earlier.get().createdAt(), true,
                        earlier.get().actionId());
            }

            Optional<Actions.Action> question = actions.latestPendingQuestion(appId, userId, conversationId);
            if (question.isPresent() && !question.get().inPassing()) {
                Instant now = clock.now();
                long seq = users.nextSeq(appId, userId);
                // The turn that asked goes on with it: it is not to get a turn of its own.
                insert(appId, userId, seq, conversationId, messageId, "user", "message", text, null, now,
                        question.get().mergeKey(), question.get().actionId(), null, false);
                actions.settle(question.get(), Actions.ANSWERED, text, null, Actions.BY_USER);
                actions.ring(appId, userId, question.get().mergeKey(), question.get().runId());
                conversations.changed(appId, userId, conversationId);
                return new MessageAccepted(messageId, conversationId, seq, now, false, question.get().actionId());
            }

            Optional<Threads.Thread> existing = threads.find(appId, userId, Threads.chatKey(conversationId));
            if (existing.isPresent() && agentKey != null && !existing.get().agentKey().equals(agentKey)) {
                throw AgentException.conflict("conversation " + conversationId + " is served by agent "
                        + existing.get().agentKey() + "; a conversation keeps the agent of its first message");
            }
            if (existing.isEmpty()) {
                String startWith = agentKey == null ? DEFAULT_AGENT : agentKey;
                if (!profiles.exists(appId, startWith)) {
                    throw AgentException.invalid("this application has no agent " + startWith
                            + "; create it with PUT /v1/agents/" + startWith);
                }
                threads.ensureChat(appId, userId, conversationId, startWith);
            }

            Instant now = clock.now();
            long seq = users.nextSeq(appId, userId);
            String line = Threads.chatKey(conversationId);
            // What a main agent asked in passing is answered by this message, which is a turn of its own all the same.
            String answered = question.map(Actions.Action::actionId).orElse(null);
            insert(appId, userId, seq, conversationId, messageId, "user", "message", text, null, now, line, answered, null, true);
            question.ifPresent(asked -> actions.settle(asked, Actions.ANSWERED, text, null, Actions.BY_USER));
            actions.supersede(appId, userId, line, Actions.supersededNote(line));
            announce(appId, userId, conversationId, messageId, now);
            conversations.changed(appId, userId, conversationId);
            return new MessageAccepted(messageId, conversationId, seq, now, false, answered);
        });
    }

    /**
     * Stores the user's answer to a question that a main agent asked in passing, given in the
     * application instead of by writing to the conversation, and has it answered like any message of
     * the user: no turn waited for it. In the caller's transaction, under the user's lock.
     */
    public void answerInPassing(String appId, String userId, String conversationId, String messageId, String text,
            String actionId) {
        if (find(appId, userId, conversationId, messageId).isPresent()) {
            return;
        }
        Instant now = clock.now();
        String line = Threads.chatKey(conversationId);
        long seq = users.nextSeq(appId, userId);
        insert(appId, userId, seq, conversationId, messageId, "user", "message", text, null, now, line, actionId, null, true);
        actions.supersede(appId, userId, line, Actions.supersededNote(line));
        announce(appId, userId, conversationId, messageId, now);
        conversations.changed(appId, userId, conversationId);
    }

    /**
     * Queues the Inbox event that gets a user's message answered. The message itself is stored as
     * waiting for a turn: a turn in the background that holds the conversation's line gives way to
     * it, and for a reply that is under way it is the user writing again.
     */
    private void announce(String appId, String userId, String conversationId, String messageId, Instant now) {
        announce(appId, userId, conversationId, messageId, now, "msg:" + conversationId + ":" + messageId);
    }

    private void announce(String appId, String userId, String conversationId, String messageId, Instant now, String sourceEventId) {
        ObjectNode payload = InboxJson.mapper().createObjectNode();
        payload.put("conversation_id", conversationId).put("message_id", messageId);
        relay.enqueue(appId, userId, WriteEventRequest.builder(EventSource.CONVERSATION, EVENT_TYPE)
                .sourceEventId(sourceEventId)
                .mergeKey(Threads.chatKey(conversationId))
                .lane(Lane.INTERACTIVE)
                // Stopping a turn is asked for explicitly; the Inbox's guess from the words is not wanted.
                .interrupt(false)
                .occurredAt(now)
                .payload(payload)
                .build());
    }

    /**
     * Stores something the agent said, inside the caller's transaction. The id is derived from the
     * run that produced it, so storing it a second time changes nothing.
     *
     * @param mergeKey the line that said it
     * @param actionId for a question: the action that waits for the answer
     * @return whether it was stored by this call
     */
    public boolean storeFromAgent(String appId, String userId, String conversationId, String mergeKey, String messageId,
            String kind, String text, String runId, String actionId) {
        return storeFromAgent(appId, userId, conversationId, mergeKey, messageId, kind, text, runId, actionId, null);
    }

    /** @param undo {@link #UNDO_AVAILABLE} for a notification that offers to have what it reports undone */
    public boolean storeFromAgent(String appId, String userId, String conversationId, String mergeKey, String messageId,
            String kind, String text, String runId, String actionId, String undo) {
        users.lock(appId, userId);
        if (find(appId, userId, conversationId, messageId).isPresent()) {
            return false;
        }
        insert(appId, userId, users.nextSeq(appId, userId), conversationId, messageId, "agent", kind, text, runId, clock.now(),
                mergeKey, actionId, null, undo, null, false);
        return true;
    }

    // ================================================================ undoing

    /**
     * Asks the agent to undo what a notification of it reported. The request shows in the
     * conversation as a message of the user's, of kind {@code undo}, and goes to the line that sent
     * the notification: the session that did the work undoes it, as work the user asked for, and
     * tells them how it went. Asking again changes nothing and gives the request made before.
     *
     * @return the request, as it shows in the conversation
     */
    public MessageView requestUndo(String appId, String userId, String conversationId, String messageId) {
        Names.userId(userId);
        Names.localId(conversationId, "conversation_id");
        return tx.execute(status -> {
            if (users.find(appId, userId).isEmpty()) {
                throw AgentException.notFound("no message " + messageId + " in conversation " + conversationId);
            }
            users.lock(appId, userId);
            MessageView notification = find(appId, userId, conversationId, messageId)
                    .orElseThrow(() -> AgentException.notFound("no message " + messageId + " in conversation " + conversationId));
            if (UNDO_REQUESTED.equals(notification.undo())) {
                return requestOf(appId, userId, conversationId, messageId).orElseThrow();
            }
            if (!UNDO_AVAILABLE.equals(notification.undo())) {
                throw AgentException.conflict("message " + messageId + " reports nothing that can be undone");
            }
            String line = jdbc.sql("SELECT merge_key FROM message WHERE app_id = :appId AND user_id = :userId AND seq = :seq")
                    .param("appId", appId).param("userId", userId).param("seq", notification.seq())
                    .query(String.class).single();
            jdbc.sql("UPDATE message SET undo = 'requested' WHERE app_id = :appId AND user_id = :userId AND seq = :seq")
                    .param("appId", appId).param("userId", userId).param("seq", notification.seq())
                    .update();
            Instant now = clock.now();
            String requestId = ids.next("undo");
            // What the user sees of their request in an application that shows nothing but the text.
            String text = "Undo: \"" + (notification.text().length() <= UNDO_QUOTE ? notification.text()
                    : notification.text().substring(0, UNDO_QUOTE) + "…") + "\"";
            // No turn of the conversation answers it: the line that did the work does, whichever it is.
            insert(appId, userId, users.nextSeq(appId, userId), conversationId, requestId, "user", "undo", text, null, now, line,
                    null, null, null, messageId, false);
            ObjectNode payload = InboxJson.mapper().createObjectNode();
            payload.put("conversation_id", conversationId).put("message_id", requestId);
            relay.enqueue(appId, userId, WriteEventRequest.builder(EventSource.CONVERSATION, UNDO_EVENT)
                    .sourceEventId("undo:" + conversationId + ":" + messageId)
                    .mergeKey(line)
                    // Work in the background, like the work it undoes: a reply in a conversation does not wait for it.
                    .lane(Lane.BACKGROUND)
                    .interrupt(false)
                    .occurredAt(now)
                    .payload(payload)
                    .build());
            return find(appId, userId, conversationId, requestId).orElseThrow();
        });
    }

    /** The user's request to undo what a notification reported, if they made it. */
    private Optional<MessageView> requestOf(String appId, String userId, String conversationId, String notificationId) {
        return jdbc.sql(SELECT + """
                 WHERE app_id = :appId AND user_id = :userId AND conversation_id = :conversationId AND kind = 'undo'
                   AND undoes = :notificationId
                """)
                .param("appId", appId).param("userId", userId).param("conversationId", conversationId)
                .param("notificationId", notificationId)
                .query(Messages::view)
                .optional();
    }

    /**
     * Puts work that a main agent offers to do before the user, in the conversation: what the agent
     * wrote about it for them, as a message that names the task. In the caller's transaction, under
     * the user's lock. Storing it a second time changes nothing.
     *
     * @param mergeKey the main agent's line
     */
    public void storeProposal(String appId, String userId, String conversationId, String mergeKey, String taskId, String text,
            String runId) {
        String messageId = "proposal:" + taskId;
        if (find(appId, userId, conversationId, messageId).isEmpty()) {
            insert(appId, userId, users.nextSeq(appId, userId), conversationId, messageId, "agent", "proposal", text, runId,
                    clock.now(), mergeKey, null, taskId, false);
        }
    }

    /**
     * Stores the user's answer to a question that was given another way than by writing to the
     * conversation, so that the conversation shows it. In the caller's transaction, under the user's lock.
     */
    public void storeAnswer(String appId, String userId, String conversationId, String messageId, String text,
            String mergeKey, String actionId) {
        if (find(appId, userId, conversationId, messageId).isEmpty()) {
            insert(appId, userId, users.nextSeq(appId, userId), conversationId, messageId, "user", "message", text, null,
                    clock.now(), mergeKey, actionId, null, false);
        }
    }

    // ================================================================ what waits for a turn

    /**
     * Gives the turn of a run what the user has written to a conversation and no turn has yet. The
     * messages that the run announces are its own unless another turn has them; whatever else waits
     * in the conversation is added, oldest first, while it fits. A turn that has messages keeps
     * them, so this can be asked again for what came since. In the caller's transaction, under the
     * user's lock.
     *
     * @param announced the positions of the messages that the run announces
     * @param stoppedThrough the user's messages up to this position are not answered any more: the
     *     turn takes its own of them, so that they wait for nobody, and is not given them
     * @param limit how many messages a turn has at most; its own are taken whatever their number
     * @param chars how much text a turn has at most; its own are taken whatever their length
     * @return what the turn has to answer, oldest first; empty when nothing is left for it
     */
    public List<MessageView> take(String appId, String userId, String conversationId, String runId, List<Long> announced,
            long stoppedThrough, int limit, int chars) {
        List<MessageView> own = jdbc.sql(SELECT + """
                 WHERE app_id = :appId AND user_id = :userId AND conversation_id = :conversationId AND role = 'user'
                   AND (taken_by = :runId OR (taken_by IS NULL AND seq IN (:announced)))
                 ORDER BY seq
                """)
                .param("appId", appId).param("userId", userId).param("conversationId", conversationId).param("runId", runId)
                .param("announced", announced.isEmpty() ? List.of(-1L) : announced)
                .query(Messages::view)
                .list();
        // What waits for a turn, and what has no answer because a turn failed on it: that is answered now as well.
        List<MessageView> waiting = jdbc.sql(SELECT + """
                 WHERE app_id = :appId AND user_id = :userId AND conversation_id = :conversationId AND seq > :stoppedThrough
                   AND ((announced AND taken_by IS NULL) OR (taken_by IS NULL AND failures > 0 AND failures < :maxFailures))
                 ORDER BY seq
                 LIMIT :limit
                """)
                .param("appId", appId).param("userId", userId).param("conversationId", conversationId)
                .param("stoppedThrough", stoppedThrough).param("limit", limit).param("maxFailures", maxFailures)
                .query(Messages::view)
                .list();
        TreeMap<Long, MessageView> taken = new TreeMap<>();
        int size = 0;
        for (MessageView message : own) {
            taken.put(message.seq(), message);
            size += message.seq() > stoppedThrough ? message.text().length() : 0;
        }
        for (MessageView message : waiting) {
            if (taken.containsKey(message.seq())) {
                continue;
            }
            if (taken.size() >= limit || (size > 0 && size + message.text().length() > chars)) {
                // The rest waits for the next turn, in order: nothing newer is taken past it.
                break;
            }
            taken.put(message.seq(), message);
            size += message.text().length();
        }
        if (!taken.isEmpty()) {
            jdbc.sql("""
                    UPDATE message SET taken_by = :runId, announced = true
                     WHERE app_id = :appId AND user_id = :userId AND seq IN (:seqs) AND (taken_by IS NULL OR taken_by = :runId)
                    """)
                    .param("runId", runId).param("appId", appId).param("userId", userId)
                    .param("seqs", new ArrayList<>(taken.keySet()))
                    .update();
        }
        return taken.values().stream().filter(message -> message.seq() > stoppedThrough).toList();
    }

    /**
     * Gives back the messages of a turn that was ended because the user wrote again: they wait for a
     * turn once more, and the next one answers them with what came since. In the caller's
     * transaction, under the user's lock.
     */
    public void release(String appId, String userId, List<MessageView> messages) {
        if (messages.isEmpty()) {
            return;
        }
        jdbc.sql("""
                UPDATE message SET taken_by = NULL, announced = true
                 WHERE app_id = :appId AND user_id = :userId AND seq IN (:seqs) AND role = 'user'
                """)
                .param("appId", appId).param("userId", userId)
                .param("seqs", messages.stream().map(MessageView::seq).toList())
                .update();
    }

    /**
     * Gives back the user's messages that the turn of a failed run had taken: they have no answer.
     * They wait for no run of their own, and are answered with the user's next message, or when
     * they are asked for again; a message that turns have failed on often enough is given up. In the
     * caller's transaction, under the user's lock.
     */
    public void failedWith(String appId, String userId, String runId) {
        jdbc.sql("""
                UPDATE message SET taken_by = NULL, announced = false, failures = failures + 1
                 WHERE app_id = :appId AND user_id = :userId AND taken_by = :runId AND role = 'user'
                """)
                .param("appId", appId).param("userId", userId).param("runId", runId)
                .update();
    }

    /** Whether a turn failed on any of these messages before: their turn is told that they have had no answer. */
    public boolean anyFailedBefore(String appId, String userId, List<Long> seqs) {
        return !seqs.isEmpty() && jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM message WHERE app_id = :appId AND user_id = :userId AND seq IN (:seqs) AND failures > 0)
                """)
                .param("appId", appId).param("userId", userId).param("seqs", seqs)
                .query(Boolean.class).single();
    }

    /**
     * Asks for an answer to what the user wrote to a conversation and has had none, because a turn
     * failed on it: it waits for a turn again, which is announced now. Messages that turns have failed
     * on often enough are not asked for again, and neither are those the user stopped.
     */
    public RetryResult retry(String appId, String userId, String conversationId) {
        Names.userId(userId);
        Names.localId(conversationId, "conversation_id");
        return tx.execute(status -> {
            if (users.find(appId, userId).isEmpty()) {
                return new RetryResult(conversationId, 0);
            }
            users.lock(appId, userId);
            Optional<Threads.Thread> line = threads.find(appId, userId, Threads.chatKey(conversationId));
            if (line.isEmpty()) {
                return new RetryResult(conversationId, 0);
            }
            List<MessageView> unanswered = jdbc.sql(SELECT + """
                     WHERE app_id = :appId AND user_id = :userId AND conversation_id = :conversationId AND role = 'user'
                       AND taken_by IS NULL AND NOT announced AND failures > 0 AND failures < :maxFailures
                       AND seq > :stoppedThrough
                     ORDER BY seq
                    """)
                    .param("appId", appId).param("userId", userId).param("conversationId", conversationId)
                    .param("maxFailures", maxFailures).param("stoppedThrough", line.get().stoppedThrough())
                    .query(Messages::view)
                    .list();
            if (unanswered.isEmpty()) {
                return new RetryResult(conversationId, 0);
            }
            jdbc.sql("UPDATE message SET announced = true WHERE app_id = :appId AND user_id = :userId AND seq IN (:seqs)")
                    .param("appId", appId).param("userId", userId).param("seqs", unanswered.stream().map(MessageView::seq).toList())
                    .update();
            MessageView last = unanswered.getLast();
            int failures = jdbc.sql("SELECT failures FROM message WHERE app_id = :appId AND user_id = :userId AND seq = :seq")
                    .param("appId", appId).param("userId", userId).param("seq", last.seq())
                    .query(Integer.class).single();
            // An event of its own: the one that announced the message first was the failed run's.
            announce(appId, userId, conversationId, last.messageId(), clock.now(),
                    "retry:" + conversationId + ":" + last.messageId() + ":" + failures);
            conversations.changed(appId, userId, conversationId);
            return new RetryResult(conversationId, unanswered.size());
        });
    }

    /**
     * Whether the user wrote to a conversation since {@code since} and no turn has taken the
     * message yet: somebody is waiting for an answer.
     */
    public boolean userWaits(String appId, String userId, String conversationId, Instant since) {
        return waits(appId, userId, conversationId, 0, since);
    }

    /**
     * Whether the user has written to a conversation after position {@code afterSeq} and no turn has
     * taken the message: for a turn that took its messages when that was the user's latest, they
     * have written again.
     */
    public boolean wroteAgain(String appId, String userId, String conversationId, long afterSeq) {
        return waits(appId, userId, conversationId, afterSeq, Instant.EPOCH);
    }

    /** Messages that the user stopped wait for nobody. */
    private boolean waits(String appId, String userId, String conversationId, long afterSeq, Instant since) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM message m
                     WHERE m.app_id = :appId AND m.user_id = :userId AND m.conversation_id = :conversationId
                       AND m.announced AND m.taken_by IS NULL AND m.seq > :afterSeq AND m.created_at > :since
                       AND m.seq > COALESCE((SELECT t.stopped_through FROM thread t
                                              WHERE t.app_id = m.app_id AND t.user_id = m.user_id AND t.merge_key = :mergeKey), 0))
                """)
                .param("appId", appId).param("userId", userId).param("conversationId", conversationId)
                .param("afterSeq", afterSeq).param("since", Db.ts(since)).param("mergeKey", Threads.chatKey(conversationId))
                .query(Boolean.class).single();
    }

    // ================================================================ reading

    /**
     * @param conversationId only this conversation; {@code null} for all of the user's
     * @param after only positions greater than this
     */
    public MessagePage list(String appId, String userId, String conversationId, long after, int limit) {
        Names.userId(userId);
        if (conversationId != null) {
            Names.localId(conversationId, "conversation_id");
        }
        List<MessageView> messages = jdbc.sql(SELECT + """
                 WHERE app_id = :appId AND user_id = :userId AND seq > :after
                   AND (CAST(:conversationId AS text) IS NULL OR conversation_id = :conversationId)
                 ORDER BY seq
                 LIMIT :limit
                """)
                .param("appId", appId).param("userId", userId).param("after", after)
                .param("conversationId", conversationId).param("limit", limit)
                .query(Messages::view)
                .list();
        return new MessagePage(messages, messages.isEmpty() ? after : messages.getLast().seq());
    }

    /**
     * The last {@code limit} things the user and the line {@code mergeKey} said to each other in a
     * conversation before position {@code beforeSeq}, oldest first.
     */
    public List<MessageView> dialogueBefore(String appId, String userId, String conversationId, String mergeKey,
            long beforeSeq, int limit) {
        List<MessageView> newestFirst = jdbc.sql(SELECT + """
                 WHERE app_id = :appId AND user_id = :userId AND conversation_id = :conversationId AND seq < :beforeSeq
                   AND merge_key = :mergeKey
                 ORDER BY seq DESC
                 LIMIT :limit
                """)
                .param("appId", appId).param("userId", userId).param("conversationId", conversationId)
                .param("beforeSeq", beforeSeq).param("mergeKey", mergeKey).param("limit", limit)
                .query(Messages::view)
                .list();
        return newestFirst.reversed();
    }

    /**
     * What other lines than {@code mergeKey} exchanged with the user in a conversation after position
     * {@code afterSeq}: notifications and questions of work in the background, and the user's answers
     * to them. Oldest first; when there are more than {@code limit}, the latest ones.
     */
    public List<MessageView> outsideAfter(String appId, String userId, String conversationId, String mergeKey, long afterSeq,
            int limit) {
        List<MessageView> newestFirst = jdbc.sql(SELECT + """
                 WHERE app_id = :appId AND user_id = :userId AND conversation_id = :conversationId AND seq > :afterSeq
                   AND merge_key <> :mergeKey
                 ORDER BY seq DESC
                 LIMIT :limit
                """)
                .param("appId", appId).param("userId", userId).param("conversationId", conversationId)
                .param("afterSeq", afterSeq).param("mergeKey", mergeKey).param("limit", limit)
                .query(Messages::view)
                .list();
        return newestFirst.reversed();
    }

    /**
     * What the user and the agent said in the agent's other conversations with the user, after
     * {@code afterSeq} and since {@code since}: the latest {@code limit} of it, oldest first.
     */
    public List<MessageView> inOtherConversations(String appId, String userId, String agentKey, String conversationId,
            long afterSeq, Instant since, int limit) {
        List<MessageView> newestFirst = jdbc.sql(SELECT + """
                 WHERE app_id = :appId AND user_id = :userId AND conversation_id <> :conversationId AND seq > :afterSeq
                   AND created_at >= :since
                   AND EXISTS (SELECT 1 FROM thread t WHERE t.app_id = message.app_id AND t.user_id = message.user_id
                                  AND t.merge_key = 'conv:' || message.conversation_id AND t.agent_key = :agentKey)
                 ORDER BY seq DESC
                 LIMIT :limit
                """)
                .param("appId", appId).param("userId", userId).param("conversationId", conversationId)
                .param("afterSeq", afterSeq).param("since", Db.ts(since)).param("agentKey", agentKey).param("limit", limit)
                .query(Messages::view)
                .list();
        return newestFirst.reversed();
    }

    /** What a run told the user: its reply, notifications, questions and proposals, in order. */
    public List<MessageView> saidBy(String appId, String userId, String runId) {
        return jdbc.sql(SELECT + """
                 WHERE app_id = :appId AND user_id = :userId AND run_id = :runId AND role = 'agent'
                 ORDER BY seq
                """)
                .param("appId", appId).param("userId", userId).param("runId", runId)
                .query(Messages::view)
                .list();
    }

    /**
     * How many notifications the user was sent unasked since {@code since}, in all conversations. What
     * came of work that they asked for is not among them.
     */
    public long notificationsSince(String appId, String userId, Instant since) {
        return jdbc.sql("""
                SELECT count(*) FROM message
                 WHERE app_id = :appId AND user_id = :userId AND kind = 'notification' AND NOT asked AND created_at > :since
                """)
                .param("appId", appId).param("userId", userId).param("since", Db.ts(since))
                .query(Long.class).single();
    }

    /** Notes that a notification brings what came of work that the user asked for. */
    public void asked(String appId, String userId, String conversationId, String messageId) {
        jdbc.sql("""
                UPDATE message SET asked = true
                 WHERE app_id = :appId AND user_id = :userId AND conversation_id = :conversationId AND message_id = :messageId
                """)
                .param("appId", appId).param("userId", userId).param("conversationId", conversationId).param("messageId", messageId)
                .update();
    }

    /** How many notifications a run has sent. */
    public long notificationsOf(String appId, String userId, String runId) {
        return jdbc.sql("""
                SELECT count(*) FROM message
                 WHERE app_id = :appId AND user_id = :userId AND kind = 'notification' AND run_id = :runId
                """)
                .param("appId", appId).param("userId", userId).param("runId", runId)
                .query(Long.class).single();
    }

    public Optional<MessageView> find(String appId, String userId, String conversationId, String messageId) {
        return jdbc.sql(SELECT + """
                 WHERE app_id = :appId AND user_id = :userId AND conversation_id = :conversationId AND message_id = :messageId
                """)
                .param("appId", appId).param("userId", userId).param("conversationId", conversationId)
                .param("messageId", messageId)
                .query(Messages::view)
                .optional();
    }

    /** @param announced whether the message is the user's and is to get a turn: it waits until a turn takes it */
    private void insert(String appId, String userId, long seq, String conversationId, String messageId, String role,
            String kind, String text, String runId, Instant now, String mergeKey, String actionId, String taskId,
            boolean announced) {
        insert(appId, userId, seq, conversationId, messageId, role, kind, text, runId, now, mergeKey, actionId, taskId, null,
                null, announced);
    }

    private void insert(String appId, String userId, long seq, String conversationId, String messageId, String role,
            String kind, String text, String runId, Instant now, String mergeKey, String actionId, String taskId, String undo,
            String undoes, boolean announced) {
        jdbc.sql("""
                INSERT INTO message (app_id, user_id, seq, conversation_id, message_id, role, kind, text, run_id, created_at,
                                     merge_key, action_id, task_id, undo, undoes, announced)
                VALUES (:appId, :userId, :seq, :conversationId, :messageId, :role, :kind, :text, :runId, :now, :mergeKey,
                        :actionId, :taskId, :undo, :undoes, :announced)
                """)
                .param("appId", appId).param("userId", userId).param("seq", seq).param("conversationId", conversationId)
                .param("messageId", messageId).param("role", role).param("kind", kind).param("text", text)
                .param("runId", runId).param("now", Db.ts(now)).param("mergeKey", mergeKey).param("actionId", actionId)
                .param("taskId", taskId).param("undo", undo).param("undoes", undoes).param("announced", announced)
                .update();
        outbound.record(appId, userId, Update.MESSAGE_CREATED,
                new MessageView(seq, messageId, conversationId, role, kind, text, now, actionId, taskId, undo, undoes));
    }

    private static final String SELECT = """
            SELECT seq, message_id, conversation_id, role, kind, text, created_at, action_id, task_id, undo, undoes FROM message
            """;

    private static MessageView view(ResultSet rs, int rowNumber) throws SQLException {
        return new MessageView(rs.getLong("seq"), rs.getString("message_id"), rs.getString("conversation_id"),
                rs.getString("role"), rs.getString("kind"), rs.getString("text"), Db.instant(rs, "created_at"),
                rs.getString("action_id"), rs.getString("task_id"), rs.getString("undo"), rs.getString("undoes"));
    }
}
