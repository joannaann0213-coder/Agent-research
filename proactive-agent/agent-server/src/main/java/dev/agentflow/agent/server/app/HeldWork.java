package dev.agentflow.agent.server.app;

import dev.agentflow.agent.server.config.AgentProperties;
import dev.agentflow.agent.server.core.Db;
import dev.agentflow.agent.server.core.Json;
import dev.agentflow.agent.server.events.AppEvents;
import dev.agentflow.agent.server.relay.InboxRelay;
import dev.agentflow.agent.server.schedules.Schedules;
import dev.agentflow.agent.server.tasks.Tasks;
import dev.agentflow.agent.server.time.AgentClock;
import dev.agentflow.inbox.api.ClaimedEvent;
import dev.agentflow.inbox.api.ClaimedRun;
import dev.agentflow.inbox.api.EventSource;
import dev.agentflow.inbox.api.InboxJson;
import dev.agentflow.inbox.api.Lane;
import dev.agentflow.inbox.api.WriteEventRequest;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * What an agent would do unasked, put aside while its work of its own for the user rests: see
 * {@link Pauses} for when that is.
 *
 * <p>The run that brought the work is acknowledged, and the work is kept here: a run that waited in
 * the Event Inbox would be handed back only so often before the Inbox gave it up, and would hold up
 * whatever else comes in on its line, the report of a task that the user asked for among it. Each
 * piece says when to look again. When that time has come and nothing holds the user's agents back
 * any more, what waits is announced to the Inbox anew, as events of the same line. They come to a
 * turn like any others, which is put aside again if something holds it back by then.
 */
@Service
public class HeldWork {

    private static final Logger log = LoggerFactory.getLogger(HeldWork.class);

    /** The source id of an event that announces work that waited: {@code held:<why>:<run>:<place in the run>}. */
    public static final String RELEASED_PREFIX = "held:";

    /** Why an event that announces work that waited had waited; {@code null} for any other event. */
    public static String reasonOf(String sourceEventId) {
        if (sourceEventId == null || !sourceEventId.startsWith(RELEASED_PREFIX)) {
            return null;
        }
        int end = sourceEventId.indexOf(':', RELEASED_PREFIX.length());
        return end < 0 ? null : sourceEventId.substring(RELEASED_PREFIX.length(), end);
    }

    /** The events that announce work. Anything else in a run, such as a ring for a turn that has ended, is not kept. */
    private static final Set<String> WORK = Set.of(AppEvents.EVENT_TYPE, Schedules.TIMER_EVENT, Schedules.FORWARDED_EVENT,
            Tasks.REPORT_EVENT, Tasks.MESSAGE_EVENT);

    /** For how long a released row is kept, so that a late delivery of its run finds it. */
    private static final Duration KEPT_RELEASED = Duration.ofDays(2);

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Users users;
    private final Pauses pauses;
    private final InboxRelay relay;
    private final AgentClock clock;
    private final Duration holdFor;
    private final MeterRegistry meters;

    public HeldWork(JdbcClient jdbc, TransactionTemplate tx, Users users, Pauses pauses, InboxRelay relay, AgentClock clock,
            MeterRegistry meters, AgentProperties properties) {
        this.meters = meters;
        this.jdbc = jdbc;
        this.tx = tx;
        this.users = users;
        this.pauses = pauses;
        this.relay = relay;
        this.clock = clock;
        this.holdFor = properties.getHeldWork().getHoldFor();
    }

    /** Whether the work of this run was put aside before: then the run has nothing left to do, whatever the day costs now. */
    public boolean holds(String runId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM held_work WHERE run_id = :runId)").param("runId", runId)
                .query(Boolean.class).single();
    }

    /**
     * Puts the work of a run aside. A schedule waits once, however often it fell due meanwhile. Work
     * that had been put aside before, and is put aside again on its way to a turn, has waited since
     * the first time, and what it waited through then stays with it. In the caller's transaction,
     * under the user's lock, and once for a run: see {@link #holds}.
     *
     * @param pause why the agents' own work for the user rests, and when to look again
     */
    public void hold(ClaimedRun run, Pauses.Pause pause) {
        Instant now = clock.now();
        for (ClaimedEvent event : run.events()) {
            if (!WORK.contains(event.type())) {
                continue;
            }
            String type = event.type();
            JsonNode payload = event.payload();
            if (Schedules.TIMER_EVENT.equals(type) || Schedules.FORWARDED_EVENT.equals(type)) {
                // A timer's event is the Inbox's own to write. It waits as what a schedule that is passed on looks like.
                boolean timer = Schedules.TIMER_EVENT.equals(type);
                String scheduleId = (timer ? payload.path("payload") : payload).path("schedule_id").asString(null);
                if (scheduleId == null) {
                    continue;
                }
                // A timer's event says when it was due; the Inbox does not say when it occurred.
                String dueAt = payload.path(timer ? "fire_at" : "due_at").asString(null);
                if (dueAt == null) {
                    dueAt = (event.occurredAt() != null ? event.occurredAt() : now).toString();
                }
                ObjectNode due = Json.STORED.createObjectNode();
                due.put("schedule_id", scheduleId).put("due_at", dueAt).put("late", true).put("waited", true);
                type = Schedules.FORWARDED_EVENT;
                payload = due;
                jdbc.sql("""
                        DELETE FROM held_work
                         WHERE app_id = :appId AND user_id = :userId AND merge_key = :mergeKey AND released_at IS NULL
                           AND type = :type AND payload ->> 'schedule_id' = :scheduleId
                           AND NOT (run_id = :runId AND run_seq = :runSeq)
                        """)
                        .param("appId", run.tenantId()).param("userId", run.inboxId()).param("mergeKey", run.mergeKey())
                        .param("type", type).param("scheduleId", scheduleId).param("runId", run.runId())
                        .param("runSeq", event.runSeq())
                        .update();
            }
            String waitedFor = reasonOf(event.sourceEventId());
            Instant since = waitedFor != null && event.occurredAt() != null ? event.occurredAt() : now;
            jdbc.sql("""
                    INSERT INTO held_work (app_id, user_id, run_id, run_seq, merge_key, lane, type, payload, held_at, reason,
                                           through_quiet, not_before)
                    VALUES (:appId, :userId, :runId, :runSeq, :mergeKey, :lane, :type, CAST(:payload AS jsonb), :since, :reason,
                            :quiet, :notBefore)
                    """)
                    .param("appId", run.tenantId()).param("userId", run.inboxId()).param("runId", run.runId())
                    .param("runSeq", event.runSeq()).param("mergeKey", run.mergeKey()).param("lane", run.lane().name())
                    .param("type", type).param("payload", Json.STORED.writeValueAsString(payload)).param("since", Db.ts(since))
                    .param("reason", pause.reason())
                    .param("quiet", Pauses.QUIET.equals(pause.reason()) || Pauses.QUIET.equals(waitedFor))
                    .param("notBefore", Db.ts(pause.until()))
                    .update();
            meters.counter("agent.work.put_aside", "reason", pause.reason()).increment();
        }
    }

    /** How many pieces of work are put aside for a user now, whatever holds them back. */
    public long waiting(String appId, String userId) {
        return jdbc.sql("SELECT count(*) FROM held_work WHERE app_id = :appId AND user_id = :userId AND released_at IS NULL")
                .param("appId", appId).param("userId", userId).query(Long.class).single();
    }

    /** @param waitedFor what the turn that takes it up is told it waited for: the quiet hours, if it waited through any */
    private record Waiting(String runId, int runSeq, String mergeKey, String lane, String type, String payload, Instant heldAt,
            String waitedFor) {
    }

    /**
     * Looks at the users for whom the time to look again has come. Where nothing holds a user's
     * agents back any more, what waits for them is announced; where something still does, or does
     * again, it says when to look next.
     *
     * @param limit how many users at most, in this pass
     * @return how many pieces of work were announced
     */
    public int releaseDue(int limit) {
        record Of(String appId, String userId) {
        }
        List<Of> due = jdbc.sql("""
                SELECT app_id, user_id FROM held_work
                 WHERE released_at IS NULL AND not_before <= :now
                 GROUP BY app_id, user_id
                 ORDER BY min(held_at)
                 LIMIT :limit
                """)
                .param("now", Db.ts(clock.now())).param("limit", limit)
                .query((rs, row) -> new Of(rs.getString("app_id"), rs.getString("user_id")))
                .list();
        int released = 0;
        for (Of user : due) {
            try {
                released += tx.execute(status -> release(user.appId(), user.userId()));
            } catch (RuntimeException e) {
                // One user's trouble, such as a user who was deleted a moment ago, does not keep the others waiting.
                log.warn("user {} of {}: what was put aside could not be announced now: {}", user.userId(), user.appId(),
                        e.toString());
            }
        }
        return released;
    }

    private int release(String appId, String userId) {
        users.lock(appId, userId);
        if (users.gone(appId, userId)) {
            return 0;
        }
        Instant now = clock.now();
        Optional<Pauses.Pause> pause = pauses.of(appId, userId);
        if (pause.isPresent()) {
            // Not yet, or not any more: all that waits for the user is held back by this now, and is looked at
            // again when it may be over.
            jdbc.sql("""
                    UPDATE held_work SET not_before = :until, reason = :reason, through_quiet = through_quiet OR :quiet
                     WHERE app_id = :appId AND user_id = :userId AND released_at IS NULL
                    """)
                    .param("until", Db.ts(pause.get().until())).param("reason", pause.get().reason())
                    .param("quiet", Pauses.QUIET.equals(pause.get().reason())).param("appId", appId).param("userId", userId)
                    .update();
            return 0;
        }
        List<Waiting> waiting = jdbc.sql("""
                SELECT run_id, run_seq, merge_key, lane, type, payload::text AS payload, held_at,
                       CASE WHEN through_quiet THEN :quiet ELSE reason END AS waited_for
                  FROM held_work
                 WHERE app_id = :appId AND user_id = :userId AND released_at IS NULL
                 ORDER BY held_at, run_id, run_seq
                 FOR UPDATE
                """)
                .param("appId", appId).param("userId", userId).param("quiet", Pauses.QUIET)
                .query((rs, row) -> new Waiting(rs.getString("run_id"), rs.getInt("run_seq"), rs.getString("merge_key"),
                        rs.getString("lane"), rs.getString("type"), rs.getString("payload"), Db.instant(rs, "held_at"),
                        rs.getString("waited_for")))
                .list();
        // Each line's work comes to one turn. Where the turns that nobody asked for are counted, only as many lines
        // go on as the hour has room for, those that waited longest first: the others would be put aside again as
        // soon as they came, and stay as they are until the next look.
        OptionalInt room = pauses.room(appId, userId);
        List<String> lines = waiting.stream().map(Waiting::mergeKey).distinct()
                .limit(room.isPresent() ? room.getAsInt() : Long.MAX_VALUE).toList();
        int announced = 0;
        for (Waiting work : waiting) {
            if (!lines.contains(work.mergeKey())) {
                continue;
            }
            JsonNode payload = InboxJson.mapper().readTree(work.payload());
            if (AppEvents.EVENT_TYPE.equals(work.type()) && !eventIsThere(appId, userId, payload.path("event_id").asString(null))) {
                // The application keeps its records for a limited time, and this event has gone meanwhile.
                continue;
            }
            if (Tasks.REPORT_EVENT.equals(work.type()) && !unread(appId, userId, payload.path("task_id").asString(null),
                    payload.path("seq").asInt(0))) {
                // A turn of the main agent that was not put off has been given this meanwhile, with the rest of its news.
                continue;
            }
            announced++;
            relay.enqueue(appId, userId, WriteEventRequest.builder(EventSource.AGENT_SELF, work.type())
                    .sourceEventId(RELEASED_PREFIX + work.waitedFor() + ":" + work.runId() + ":" + work.runSeq())
                    .mergeKey(work.mergeKey())
                    .lane(Lane.valueOf(work.lane()))
                    .interrupt(false)
                    .occurredAt(work.heldAt())
                    .payload(payload)
                    .build());
        }
        jdbc.sql("""
                UPDATE held_work SET released_at = :now
                 WHERE app_id = :appId AND user_id = :userId AND released_at IS NULL AND merge_key IN (:lines)
                """)
                .param("now", Db.ts(now)).param("appId", appId).param("userId", userId)
                .param("lines", lines.isEmpty() ? List.of("") : lines)
                .update();
        if (announced > 0) {
            meters.counter("agent.work.resumed").increment(announced);
            log.info("user {} of {}: {} pieces of work that had been put aside go on", userId, appId, announced);
        }
        return announced;
    }

    private boolean unread(String appId, String userId, String taskId, int seq) {
        return taskId != null && jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM task_note
                                WHERE app_id = :appId AND user_id = :userId AND task_id = :taskId AND seq = :seq AND read_at IS NULL)
                """)
                .param("appId", appId).param("userId", userId).param("taskId", taskId).param("seq", seq)
                .query(Boolean.class).single();
    }

    private boolean eventIsThere(String appId, String userId, String eventId) {
        return eventId != null && jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM app_event WHERE app_id = :appId AND user_id = :userId AND event_id = :eventId)
                """)
                .param("appId", appId).param("userId", userId).param("eventId", eventId)
                .query(Boolean.class).single();
    }

    /**
     * Gives up what has waited for too long to be worth doing, and forgets what was released long ago.
     *
     * @return how many pieces of work were given up
     */
    public int forgetOld() {
        Instant now = clock.now();
        int givenUp = jdbc.sql("DELETE FROM held_work WHERE released_at IS NULL AND held_at < :before")
                .param("before", Db.ts(now.minus(holdFor)))
                .update();
        if (givenUp > 0) {
            log.warn("{} pieces of work were put aside for more than {} without a time to go on, and were given up",
                    givenUp, holdFor);
        }
        jdbc.sql("DELETE FROM held_work WHERE released_at < :before").param("before", Db.ts(now.minus(KEPT_RELEASED))).update();
        return givenUp;
    }
}
