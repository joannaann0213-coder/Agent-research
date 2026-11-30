package dev.agentflow.agent.server.app;

import dev.agentflow.agent.api.UserView;
import dev.agentflow.agent.cma.CmaException;
import dev.agentflow.agent.cma.ManagedAgents;
import dev.agentflow.agent.cma.Outgoing;
import dev.agentflow.agent.server.api.AgentException;
import dev.agentflow.agent.server.core.Db;
import dev.agentflow.agent.server.core.Names;
import dev.agentflow.agent.server.time.AgentClock;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Deletes everything about a user, when the application asks: what this service has on record, and
 * what the agent platform keeps for the user (the sessions, with everything said in them, the
 * memory stores and the user's own vault).
 *
 * <p>The request only marks the user: from then on nothing is written for them, their tokens are
 * revoked, and a run of theirs ends without a turn. The deletion itself happens in the background,
 * one user at a time under the user's lock; what the platform refuses is tried again at the next
 * pass, and nothing of the user is deleted here until everything on the platform is. Once the user's
 * row is gone, the id is free: a message for it makes a new user.
 *
 * <p>The Event Inbox keeps the user's events. They hold ids, not what anybody said.
 */
@Service
public class UserErasure {

    private static final Logger log = LoggerFactory.getLogger(UserErasure.class);

    public static final String ACTIVE = "active";
    public static final String DELETING = "deleting";

    /** Every table that holds rows of a user, in an order that deletes the referring rows first. */
    private static final List<String> TABLES = List.of("task_note", "delegated_task", "task_grant", "action", "schedule",
            "app_event", "message", "turn", "thread", "memory_change", "memory_store", "mcp_credential", "vault",
            "webhook_delivery", "outbound_event", "inbox_relay", "stream_ticket", "user_spend", "held_work");

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ManagedAgents cma;
    private final AgentClock clock;

    public UserErasure(JdbcClient jdbc, TransactionTemplate tx, ManagedAgents cma, AgentClock clock) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.cma = cma;
        this.clock = clock;
    }

    /** The user, as the API shows them. */
    public UserView get(String appId, String userId) {
        Names.userId(userId);
        return find(appId, userId).orElseThrow(() -> AgentException.notFound("there is no user " + userId));
    }

    /**
     * Marks the user for deletion and revokes their tokens. Asked again, it changes nothing.
     *
     * @throws AgentException 404 when there is no such user, or the deletion is done already
     */
    public UserView delete(String appId, String userId) {
        Names.userId(userId);
        tx.executeWithoutResult(status -> {
            int marked = jdbc.sql("""
                    UPDATE app_user SET deletion_requested_at = coalesce(deletion_requested_at, :now),
                           token_epoch = token_epoch + CASE WHEN deletion_requested_at IS NULL THEN 1 ELSE 0 END
                     WHERE app_id = :appId AND user_id = :userId
                    """)
                    .param("now", Db.ts(clock.now())).param("appId", appId).param("userId", userId)
                    .update();
            if (marked == 0) {
                throw AgentException.notFound("there is no user " + userId);
            }
        });
        log.info("user {}/{} is to be deleted", appId, userId);
        return get(appId, userId);
    }

    private Optional<UserView> find(String appId, String userId) {
        return jdbc.sql("SELECT created_at, deletion_requested_at FROM app_user WHERE app_id = :appId AND user_id = :userId")
                .param("appId", appId).param("userId", userId)
                .query((rs, row) -> new UserView(userId, rs.getTimestamp("deletion_requested_at") == null ? ACTIVE : DELETING,
                        Db.instant(rs, "created_at"), Db.instant(rs, "deletion_requested_at")))
                .optional();
    }

    /**
     * One pass: deletes the users that are marked, at most {@code limit} of them.
     *
     * @return how many users were deleted
     */
    public int runOnce(int limit) {
        int deleted = 0;
        for (int i = 0; i < limit; i++) {
            try {
                if (!eraseOne()) {
                    break;
                }
                deleted++;
            } catch (CmaException e) {
                // The platform refused something now. Nothing of the user was deleted here; the next pass tries again.
                log.warn("a user could not be deleted yet: the agent platform answered {} {}", e.kind(), e.getMessage());
                break;
            }
        }
        return deleted;
    }

    /** Deletes the first user that is marked and that no other instance is deleting. */
    private boolean eraseOne() {
        return Boolean.TRUE.equals(tx.execute(status -> {
            Db.forPlatformCalls(jdbc);
            Optional<String[]> next = jdbc.sql("""
                    SELECT app_id, user_id FROM app_user WHERE deletion_requested_at IS NOT NULL
                     ORDER BY deletion_requested_at LIMIT 1 FOR UPDATE SKIP LOCKED
                    """)
                    .query((rs, row) -> new String[] {rs.getString("app_id"), rs.getString("user_id")})
                    .optional();
            if (next.isEmpty()) {
                return false;
            }
            String appId = next.get()[0];
            String userId = next.get()[1];
            // The platform first: what it refuses rolls this back, and the user is deleted at the next pass.
            for (String session : column(appId, userId, """
                    SELECT cma_session_id FROM thread WHERE app_id = :appId AND user_id = :userId AND cma_session_id IS NOT NULL
                    UNION SELECT cma_session_id FROM turn WHERE app_id = :appId AND user_id = :userId AND cma_session_id IS NOT NULL
                    UNION SELECT cma_session_id FROM action WHERE app_id = :appId AND user_id = :userId
                    """)) {
                deleteSession(session);
            }
            for (String store : column(appId, userId,
                    "SELECT cma_memory_store_id FROM memory_store WHERE app_id = :appId AND user_id = :userId")) {
                gone(() -> cma.deleteMemoryStore(store));
            }
            for (String vault : column(appId, userId, "SELECT cma_vault_id FROM vault WHERE app_id = :appId AND user_id = :userId")) {
                gone(() -> cma.deleteVault(vault));
            }
            for (String table : TABLES) {
                jdbc.sql("DELETE FROM " + table + " WHERE app_id = :appId AND user_id = :userId")
                        .param("appId", appId).param("userId", userId)
                        .update();
            }
            jdbc.sql("DELETE FROM app_user WHERE app_id = :appId AND user_id = :userId")
                    .param("appId", appId).param("userId", userId)
                    .update();
            log.info("user {}/{} is deleted", appId, userId);
            return true;
        }));
    }

    /** Deletes a session. One that is still running is stopped first. */
    private void deleteSession(String session) {
        try {
            cma.deleteSession(session);
        } catch (CmaException e) {
            if (e.kind() == CmaException.Kind.NOT_FOUND) {
                return;
            }
            if (e.kind() != CmaException.Kind.INVALID_REQUEST) {
                throw e;
            }
            // It runs. Stopped, it is deleted at the next pass if it has not come to rest by then.
            gone(() -> cma.send(session, List.of(new Outgoing.Interrupt())));
            cma.deleteSession(session);
        }
    }

    /** Runs a deletion; what the platform does not know is gone already. */
    private static void gone(Runnable deletion) {
        try {
            deletion.run();
        } catch (CmaException e) {
            if (e.kind() != CmaException.Kind.NOT_FOUND) {
                throw e;
            }
        }
    }

    private List<String> column(String appId, String userId, String sql) {
        return jdbc.sql(sql).param("appId", appId).param("userId", userId).query(String.class).list();
    }
}
