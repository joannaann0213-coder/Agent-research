package dev.agentflow.agent.server.app;

import dev.agentflow.agent.api.AppSpendingView;
import dev.agentflow.agent.api.Update;
import dev.agentflow.agent.api.UpdateSpendingRequest;
import dev.agentflow.agent.api.UserSpendingView;
import dev.agentflow.agent.server.api.AgentException;
import dev.agentflow.agent.server.config.AgentProperties;
import dev.agentflow.agent.server.core.Db;
import dev.agentflow.agent.server.core.Names;
import dev.agentflow.agent.server.delivery.Outbound;
import dev.agentflow.agent.server.time.AgentClock;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What an application's users cost, and what they may cost in a day before their agents stop working
 * on their own initiative. Amounts are US cents at list rates, kept by the hour; a day is the current
 * hour and the 23 before it.
 *
 * <p>A limit holds back only what an agent would do unasked: a turn in the background that nothing
 * the user asked for led to, and a worker's turn on a task that nobody asked for. Whatever the user
 * asked for goes on, and so does every conversation: a user is never left without an answer. The
 * application is told, once a day, when a limit is near and when it is reached.
 */
@Service
public class Spending {

    public static final String USER = "user";
    public static final String APP = "app";
    public static final String NEAR = "near";
    public static final String REACHED = "reached";

    /** How many hours make a day: the current one and the 23 before it. */
    static final int HOURS = 24;
    /** The highest limit for all the users of an application, in cents. */
    static final long MAX_APP_LIMIT = 100_000_000;
    /** The highest limit for one user, in cents. */
    static final long MAX_USER_LIMIT = 1_000_000;

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Users users;
    private final Outbound outbound;
    private final AgentClock clock;
    private final double nearAt;

    public Spending(JdbcClient jdbc, TransactionTemplate tx, Users users, Outbound outbound, AgentClock clock,
            AgentProperties properties) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.users = users;
        this.outbound = outbound;
        this.clock = clock;
        this.nearAt = properties.getSpending().getNearAt();
    }

    /**
     * Adds what a turn of the user cost, and tells the application when a limit is near or reached:
     * once a day each. In the caller's transaction, under the user's lock.
     */
    public void charged(String appId, String userId, long cents) {
        if (cents <= 0) {
            return;
        }
        Instant hour = clock.now().truncatedTo(ChronoUnit.HOURS);
        jdbc.sql("""
                INSERT INTO user_spend (app_id, user_id, hour, cents) VALUES (:appId, :userId, :hour, :cents)
                ON CONFLICT (app_id, user_id, hour) DO UPDATE SET cents = user_spend.cents + EXCLUDED.cents
                """)
                .param("appId", appId).param("userId", userId).param("hour", Db.ts(hour)).param("cents", cents)
                .update();
        jdbc.sql("""
                INSERT INTO app_spend (app_id, hour, cents) VALUES (:appId, :hour, :cents)
                ON CONFLICT (app_id, hour) DO UPDATE SET cents = app_spend.cents + EXCLUDED.cents
                """)
                .param("appId", appId).param("hour", Db.ts(hour)).param("cents", cents)
                .update();
        Limits limits = limits(appId, userId);
        tell(appId, userId, USER, spentBy(appId, userId), limits.user());
        tell(appId, userId, APP, spentByApp(appId), limits.app());
    }

    /**
     * Which limit holds the agents' own work for the user back now: {@link #USER} or {@link #APP};
     * empty when none does.
     */
    public Optional<String> reached(String appId, String userId) {
        Limits limits = limits(appId, userId);
        if (limits.user() != null && spentBy(appId, userId) >= limits.user()) {
            return Optional.of(USER);
        }
        if (limits.app() != null && spentByApp(appId) >= limits.app()) {
            return Optional.of(APP);
        }
        return Optional.empty();
    }

    public AppSpendingView ofApp(String appId) {
        Limits limits = limits(appId, null);
        long spent = spentByApp(appId);
        long waiting = jdbc.sql("SELECT count(*) FROM held_work WHERE app_id = :appId AND released_at IS NULL AND reason = :limit")
                .param("appId", appId).param("limit", Pauses.LIMIT).query(Long.class).single();
        return new AppSpendingView(dollars(spent), dollars(limits.app()), dollars(limits.perUser()),
                limits.app() != null && spent >= limits.app(), waiting);
    }

    public UserSpendingView ofUser(String appId, String userId) {
        Names.userId(userId);
        Limits limits = limits(appId, userId);
        long spent = spentBy(appId, userId);
        boolean paused = limits.user() != null && spent >= limits.user()
                || limits.app() != null && spentByApp(appId) >= limits.app();
        long waiting = jdbc.sql("""
                SELECT count(*) FROM held_work
                 WHERE app_id = :appId AND user_id = :userId AND released_at IS NULL AND reason = :limit
                """)
                .param("appId", appId).param("userId", userId).param("limit", Pauses.LIMIT).query(Long.class).single();
        return new UserSpendingView(userId, dollars(spent), dollars(limits.user()), limits.own(), paused, waiting);
    }

    /** Gives the user a limit of their own, or takes it away. */
    public UserSpendingView setUserLimit(String appId, String userId, UpdateSpendingRequest request) {
        Names.userId(userId);
        if (request == null || request.dailyLimitUsd() == null) {
            throw AgentException.invalid("daily_limit_usd is required: an amount of US dollars, or 0 to take the user's own limit away");
        }
        Long cents = cents("daily_limit_usd", request.dailyLimitUsd(), MAX_USER_LIMIT);
        tx.executeWithoutResult(status -> {
            users.ensure(appId, userId);
            users.lock(appId, userId);
            jdbc.sql("UPDATE app_user SET daily_limit_cents = :cents WHERE app_id = :appId AND user_id = :userId")
                    .param("cents", cents).param("appId", appId).param("userId", userId)
                    .update();
            lookAgain(appId, userId);
        });
        return ofUser(appId, userId);
    }

    /**
     * An amount of US dollars as cents, for a limit: {@code null} for 0, which takes a limit away.
     *
     * @param max the highest limit, in cents
     */
    public static Long cents(String field, BigDecimal usd, long max) {
        if (usd.signum() < 0 || usd.stripTrailingZeros().scale() > 2) {
            throw AgentException.invalid(field + " is an amount of US dollars and cents, or 0 for no limit");
        }
        long cents = usd.movePointRight(2).longValue();
        if (cents > max) {
            throw AgentException.invalid(field + " is at most " + dollars(max).toPlainString());
        }
        return cents == 0 ? null : cents;
    }

    /**
     * Has what waits for a user looked at again at once, or what waits for every user of an
     * application: something that may have held it back has changed. In the caller's transaction.
     *
     * @param userId one user; {@code null} for all of the application's
     */
    public void lookAgain(String appId, String userId) {
        jdbc.sql("""
                UPDATE held_work SET not_before = :now
                 WHERE app_id = :appId AND (CAST(:userId AS text) IS NULL OR user_id = :userId)
                   AND released_at IS NULL AND not_before > :now
                """)
                .param("now", Db.ts(clock.now())).param("appId", appId).param("userId", userId)
                .update();
    }

    /** Forgets the hours that no day reaches any more. */
    public int forgetOld() {
        Instant before = dayStart().minus(Duration.ofHours(HOURS));
        return jdbc.sql("DELETE FROM user_spend WHERE hour < :before").param("before", Db.ts(before)).update()
                + jdbc.sql("DELETE FROM app_spend WHERE hour < :before").param("before", Db.ts(before)).update();
    }

    // ================================================================ the day

    /**
     * The limits that apply to a user: their own or else the application's for each user, and the
     * application's in all. With no user, only the application's.
     */
    private record Limits(Long user, boolean own, Long perUser, Long app) {
    }

    private Limits limits(String appId, String userId) {
        return jdbc.sql("""
                SELECT u.daily_limit_cents AS own, a.user_daily_limit_cents AS per_user, a.daily_limit_cents AS app
                  FROM app a LEFT JOIN app_user u ON u.app_id = a.app_id AND u.user_id = :userId
                 WHERE a.app_id = :appId
                """)
                .param("appId", appId).param("userId", userId)
                .query((rs, row) -> {
                    Long own = rs.getObject("own", Long.class);
                    Long perUser = rs.getObject("per_user", Long.class);
                    return new Limits(own != null ? own : perUser, own != null, perUser, rs.getObject("app", Long.class));
                })
                .optional()
                .orElse(new Limits(null, false, null, null));
    }

    /** The first hour of the day that ends now. */
    private Instant dayStart() {
        return clock.now().truncatedTo(ChronoUnit.HOURS).minus(Duration.ofHours(HOURS - 1));
    }

    private long spentBy(String appId, String userId) {
        return jdbc.sql("SELECT COALESCE(sum(cents), 0) FROM user_spend WHERE app_id = :appId AND user_id = :userId AND hour >= :since")
                .param("appId", appId).param("userId", userId).param("since", Db.ts(dayStart()))
                .query(Long.class).single();
    }

    private long spentByApp(String appId) {
        return jdbc.sql("SELECT COALESCE(sum(cents), 0) FROM app_spend WHERE app_id = :appId AND hour >= :since")
                .param("appId", appId).param("since", Db.ts(dayStart()))
                .query(Long.class).single();
    }

    /**
     * Tells the application that a limit is near or reached, with an update of the user whose turn
     * brought it there: once a day for each. Told that it is reached, it is not told that it is near
     * any more that day.
     */
    private void tell(String appId, String userId, String scope, long spent, Long limit) {
        if (limit == null) {
            return;
        }
        String level = spent >= limit ? REACHED : spent >= Math.ceil(limit * nearAt) ? NEAR : null;
        if (level == null) {
            return;
        }
        Instant now = clock.now();
        String told = REACHED.equals(level) ? "reached_told_at" : "near_told_at";
        String set = REACHED.equals(level) ? "reached_told_at = :now, near_told_at = :now" : "near_told_at = :now";
        String where = APP.equals(scope) ? "app_id = :appId" : "app_id = :appId AND user_id = :userId";
        int marked = jdbc.sql("UPDATE " + (APP.equals(scope) ? "app" : "app_user") + " SET " + set + " WHERE " + where
                        + " AND (" + told + " IS NULL OR " + told + " <= :dayAgo)")
                .param("now", Db.ts(now)).param("appId", appId).param("userId", userId)
                .param("dayAgo", Db.ts(now.minus(Duration.ofHours(HOURS))))
                .update();
        if (marked == 1) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("scope", scope);
            data.put("level", level);
            data.put("limit_usd", dollars(limit));
            data.put("spent_usd", dollars(spent));
            outbound.record(appId, userId, Update.SPENDING_LIMIT, data);
        }
    }

    static BigDecimal dollars(Long cents) {
        return cents == null ? null : BigDecimal.valueOf(cents, 2);
    }
}
