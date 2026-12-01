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
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * What an agent would do unasked, put aside while its user's day has cost what it may.
 *
 * <p>The run that brought the work is acknowledged, and the work is kept here: a run that waited in
 * the Event Inbox would be handed back only so often before the Inbox gave it up, and would hold up
 * whatever else comes in on its line, the report of a task that the user asked for among it. When
 * the day has moved on, or a limit is raised, what waits is announced to the Inbox anew, as events of
 * the same line. They come to a turn like any others, which is held again if a limit is back by then.
 */
@Service
public class HeldWork {

    private static final Logger log = LoggerFactory.getLogger(HeldWork.class);

    /** The source id of an event that announces work that waited: {@code held:<run>:<place in the run>}. */
    public static final String RELEASED_PREFIX = "held:";

    /** The events that announce work. Anything else in a run, such as a ring for a turn that has ended, is not kept. */
    private static final Set<String> WORK = Set.of(AppEvents.EVENT_TYPE, Schedules.TIMER_EVENT, Schedules.FORWARDED_EVENT,
            Tasks.REPORT_EVENT, Tasks.MESSAGE_EVENT);

    /** For how long a released row is kept, so that a late delivery of its run finds it. */
    private static final Duration KEPT_RELEASED = Duration.ofDays(2);

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Users users;
    private final InboxRelay relay;
    private final AgentClock clock;
    private final Duration holdFor;

    public HeldWork(JdbcClient jdbc, TransactionTemplate tx, Users users, InboxRelay relay, AgentClock clock,
            AgentProperties properties) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.users = users;
        this.relay = relay;
        this.clock = clock;
        this.holdFor = properties.getSpending().getHoldFor();
    }

    /** Whether the work of this run was put aside before: then the run has nothing left to do, whatever the day costs now. */
    public boolean holds(String runId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM held_work WHERE run_id = :runId)").param("runId", runId)
                .query(Boolean.class).single();
    }

    /**
     * Puts the work of a run aside. A schedule waits once, however often it fell due meanwhile. In the
     * caller's transaction, under the user's lock, and once for a run: see {@link #holds}.
     */
    public void hold(ClaimedRun run) {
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
            jdbc.sql("""
                    INSERT INTO held_work (app_id, user_id, run_id, run_seq, merge_key, lane, type, payload, held_at)
                    VALUES (:appId, :userId, :runId, :runSeq, :mergeKey, :lane, :type, CAST(:payload AS jsonb), :now)
                    """)
                    .param("appId", run.tenantId()).param("userId", run.inboxId()).param("runId", run.runId())
                    .param("runSeq", event.runSeq()).param("mergeKey", run.mergeKey()).param("lane", run.lane().name())
                    .param("type", type).param("payload", Json.STORED.writeValueAsString(payload)).param("now", Db.ts(now))
                    .update();
        }
    }

    private record Waiting(String runId, int runSeq, String mergeKey, String lane, String type, String payload, Instant heldAt) {
    }

    /**
     * Announces what waits for the users whose day lets their agents go on by now: because it has
     * moved on, or because a limit was raised or taken away.
     *
     * @param limit how many users at most, in this pass
     * @return how many pieces of work were announced
     */
    public int releaseDue(int limit) {
        Instant since = clock.now().truncatedTo(ChronoUnit.HOURS).minus(Duration.ofHours(Spending.HOURS - 1));
        record Of(String appId, String userId) {
        }
        List<Of> free = jdbc.sql("""
                SELECT h.app_id, h.user_id
                  FROM (SELECT app_id, user_id, min(held_at) AS first FROM held_work WHERE released_at IS NULL
                         GROUP BY app_id, user_id) h
                  JOIN app a ON a.app_id = h.app_id
                  JOIN app_user u ON u.app_id = h.app_id AND u.user_id = h.user_id
                 WHERE (COALESCE(u.daily_limit_cents, a.user_daily_limit_cents) IS NULL
                        OR (SELECT COALESCE(sum(s.cents), 0) FROM user_spend s
                             WHERE s.app_id = h.app_id AND s.user_id = h.user_id AND s.hour >= :since)
                           < COALESCE(u.daily_limit_cents, a.user_daily_limit_cents))
                   AND (a.daily_limit_cents IS NULL
                        OR (SELECT COALESCE(sum(s.cents), 0) FROM app_spend s WHERE s.app_id = h.app_id AND s.hour >= :since)
                           < a.daily_limit_cents)
                 ORDER BY h.first
                 LIMIT :limit
                """)
                .param("since", Db.ts(since)).param("limit", limit)
                .query((rs, row) -> new Of(rs.getString("app_id"), rs.getString("user_id")))
                .list();
        int released = 0;
        for (Of user : free) {
            try {
                released += tx.execute(status -> release(user.appId(), user.userId()));
            } catch (RuntimeException e) {
                // One user's trouble, such as a user who was deleted a moment ago, does not keep the others waiting.
                log.warn("user {} of {}: what waits for the day could not be announced now: {}", user.userId(), user.appId(),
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
        // Should a limit be back by now, the turn that this leads to is put aside again before it begins.
        List<Waiting> waiting = jdbc.sql("""
                SELECT run_id, run_seq, merge_key, lane, type, payload::text AS payload, held_at FROM held_work
                 WHERE app_id = :appId AND user_id = :userId AND released_at IS NULL
                 ORDER BY held_at, run_id, run_seq
                 FOR UPDATE
                """)
                .param("appId", appId).param("userId", userId)
                .query((rs, row) -> new Waiting(rs.getString("run_id"), rs.getInt("run_seq"), rs.getString("merge_key"),
                        rs.getString("lane"), rs.getString("type"), rs.getString("payload"), Db.instant(rs, "held_at")))
                .list();
        Instant now = clock.now();
        int announced = 0;
        for (Waiting work : waiting) {
            JsonNode payload = InboxJson.mapper().readTree(work.payload());
            if (AppEvents.EVENT_TYPE.equals(work.type()) && !eventIsThere(appId, userId, payload.path("event_id").asString(null))) {
                // The application keeps its records for a limited time, and this event has gone meanwhile.
                continue;
            }
            announced++;
            relay.enqueue(appId, userId, WriteEventRequest.builder(EventSource.AGENT_SELF, work.type())
                    .sourceEventId(RELEASED_PREFIX + work.runId() + ":" + work.runSeq())
                    .mergeKey(work.mergeKey())
                    .lane(Lane.valueOf(work.lane()))
                    .interrupt(false)
                    .occurredAt(work.heldAt())
                    .payload(payload)
                    .build());
        }
        jdbc.sql("UPDATE held_work SET released_at = :now WHERE app_id = :appId AND user_id = :userId AND released_at IS NULL")
                .param("now", Db.ts(now)).param("appId", appId).param("userId", userId)
                .update();
        if (announced > 0) {
            log.info("user {} of {}: {} pieces of work that waited for the day go on", userId, appId, announced);
        }
        return announced;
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
            log.warn("{} pieces of work waited for more than {} for their users' day to let them go on, and were given up",
                    givenUp, holdFor);
        }
        jdbc.sql("DELETE FROM held_work WHERE released_at < :before").param("before", Db.ts(now.minus(KEPT_RELEASED))).update();
        return givenUp;
    }
}
