package dev.agentflow.agent.server.app;

import dev.agentflow.agent.cma.CmaException;
import dev.agentflow.agent.cma.ManagedAgents;
import dev.agentflow.agent.server.core.Db;
import dev.agentflow.agent.server.time.AgentClock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Keeps an application's records of its users no longer than the application wants
 * ({@code retention_days}): what was said, the turns and what they used, the updates, the events,
 * the actions that were decided, the tasks that were closed, the schedules that ended. And the
 * sessions on the agent platform that hold what was said: the session of a line that has been
 * idle that long, and every earlier session of a line once its last turn is that old.
 *
 * <p>What an agent remembers about a user is kept: the user sees it and decides about it. So is
 * what still matters now: a line's state, an action that waits, a task that is open, a schedule
 * that will fire, an event that is still to come.
 */
@Service
public class Retention {

    private static final Logger log = LoggerFactory.getLogger(Retention.class);

    /** Rows deleted in one statement, so that no statement holds many locks for long. */
    private static final int BATCH = 1000;

    /** What is deleted, table by table: the rows of the application that ended before the cut-off. */
    private static final Map<String, String> OLD = new java.util.LinkedHashMap<>();

    static {
        OLD.put("task_note", "EXISTS (SELECT 1 FROM delegated_task d WHERE d.app_id = x.app_id AND d.user_id = x.user_id "
                + "AND d.task_id = x.task_id AND d.closed_at < :cutoff)");
        OLD.put("delegated_task", "closed_at < :cutoff");
        OLD.put("action", "status <> 'pending' AND resolved_at < :cutoff");
        OLD.put("app_event", "created_at < :cutoff AND (deliver_at IS NULL OR deliver_at < :cutoff)");
        OLD.put("message", "created_at < :cutoff");
        OLD.put("turn", "state <> 'open' AND finished_at < :cutoff");
        OLD.put("outbound_event", "created_at < :cutoff");
        OLD.put("webhook_delivery", "created_at < :cutoff AND status <> 'pending'");
        OLD.put("memory_change", "changed_at < :cutoff");
        OLD.put("inbox_relay", "status <> 'pending' AND created_at < :cutoff");
        OLD.put("schedule", "ended_at < :cutoff");
    }

    private final JdbcClient jdbc;
    private final ManagedAgents cma;
    private final AgentClock clock;

    public Retention(JdbcClient jdbc, ManagedAgents cma, AgentClock clock) {
        this.jdbc = jdbc;
        this.cma = cma;
        this.clock = clock;
    }

    /**
     * One pass over the applications that keep their records for a limited time.
     *
     * @return how many rows and sessions were deleted
     */
    public int runOnce() {
        int deleted = 0;
        Instant now = clock.now();
        // Tickets for a stream are good for a minute; nothing needs one that has expired.
        deleted += jdbc.sql("DELETE FROM stream_ticket WHERE expires_at < :now").param("now", Db.ts(now)).update();
        for (Map.Entry<String, Integer> app : jdbc.sql("SELECT app_id, retention_days FROM app WHERE retention_days IS NOT NULL")
                .query((rs, row) -> Map.entry(rs.getString("app_id"), rs.getInt("retention_days"))).list()) {
            Instant cutoff = now.minus(Duration.ofDays(app.getValue()));
            try {
                deleted += idleSessions(app.getKey(), cutoff) + earlierSessions(app.getKey(), cutoff);
            } catch (CmaException e) {
                // The platform refused now; the sessions are found again at the next pass. The rows wait for them.
                log.warn("application {}: old sessions could not be deleted yet: {} {}", app.getKey(), e.kind(), e.getMessage());
                continue;
            }
            deleted += rows(app.getKey(), cutoff);
        }
        return deleted;
    }

    /** The sessions of lines that have been idle since before the cut-off. The line's next turn starts a new one. */
    private int idleSessions(String appId, Instant cutoff) {
        int deleted = 0;
        for (String[] line : jdbc.sql("""
                SELECT user_id, merge_key, cma_session_id FROM thread th
                 WHERE app_id = :appId AND cma_session_id IS NOT NULL AND updated_at < :cutoff
                   AND NOT EXISTS (SELECT 1 FROM turn t WHERE t.app_id = th.app_id AND t.user_id = th.user_id
                                      AND t.merge_key = th.merge_key AND (t.state = 'open' OR t.finished_at >= :cutoff))
                 LIMIT 100
                """)
                .param("appId", appId).param("cutoff", Db.ts(cutoff))
                .query((rs, row) -> new String[] {rs.getString("user_id"), rs.getString("merge_key"), rs.getString("cma_session_id")})
                .list()) {
            if (!delete(line[2])) {
                continue;
            }
            jdbc.sql("""
                    UPDATE thread SET cma_session_id = NULL, last_event_id = NULL, last_event_at = NULL
                     WHERE app_id = :appId AND user_id = :userId AND merge_key = :mergeKey AND cma_session_id = :sessionId
                    """)
                    .param("appId", appId).param("userId", line[0]).param("mergeKey", line[1]).param("sessionId", line[2])
                    .update();
            deleted++;
        }
        return deleted;
    }

    /** The sessions that lines left for newer ones, once their last turn ended before the cut-off. */
    private int earlierSessions(String appId, Instant cutoff) {
        int deleted = 0;
        for (String session : jdbc.sql("""
                SELECT DISTINCT t.cma_session_id FROM turn t
                 WHERE t.app_id = :appId AND t.cma_session_id IS NOT NULL AND t.state <> 'open' AND t.finished_at < :cutoff
                   AND NOT EXISTS (SELECT 1 FROM thread th WHERE th.app_id = t.app_id AND th.cma_session_id = t.cma_session_id)
                   AND NOT EXISTS (SELECT 1 FROM turn later WHERE later.app_id = t.app_id AND later.cma_session_id = t.cma_session_id
                                      AND (later.state = 'open' OR later.finished_at >= :cutoff))
                 LIMIT 100
                """)
                .param("appId", appId).param("cutoff", Db.ts(cutoff))
                .query(String.class).list()) {
            if (delete(session)) {
                deleted++;
            }
        }
        return deleted;
    }

    /** @return whether the session is gone: deleted now, or not there any more; not when it is still running */
    private boolean delete(String session) {
        try {
            cma.deleteSession(session);
            return true;
        } catch (CmaException e) {
            return switch (e.kind()) {
                case NOT_FOUND -> true;
                case INVALID_REQUEST -> false;
                default -> throw e;
            };
        }
    }

    private int rows(String appId, Instant cutoff) {
        int deleted = 0;
        for (Map.Entry<String, String> table : OLD.entrySet()) {
            int batch;
            do {
                // In the subquery, a column without a table is the row's own: x.
                batch = jdbc.sql("DELETE FROM " + table.getKey() + " WHERE ctid IN (SELECT ctid FROM " + table.getKey()
                                + " x WHERE x.app_id = :appId AND " + table.getValue() + " LIMIT " + BATCH + ")")
                        .param("appId", appId).param("cutoff", Db.ts(cutoff))
                        .update();
                deleted += batch;
            } while (batch == BATCH);
        }
        return deleted;
    }

    /** The tables of user records that a pass looks at; for the tests. */
    static List<String> tables() {
        return List.copyOf(OLD.keySet());
    }
}
