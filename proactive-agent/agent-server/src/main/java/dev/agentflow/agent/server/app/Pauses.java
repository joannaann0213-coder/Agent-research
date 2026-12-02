package dev.agentflow.agent.server.app;

import dev.agentflow.agent.api.Update;
import dev.agentflow.agent.server.config.AgentProperties;
import dev.agentflow.agent.server.core.Db;
import dev.agentflow.agent.server.delivery.Outbound;
import dev.agentflow.agent.server.time.AgentClock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Whether the agents' own work for a user rests now, and until when. It rests in the user's quiet
 * hours and until a time that they asked for quiet until, while what the user costs is at a limit, and while the user's agents have begun as many
 * turns unasked within the hour as they may. What the user asked for or waits for, and what the
 * application calls urgent, is never put off for it: that is for the caller to tell apart.
 */
@Service
public class Pauses {

    private static final Logger log = LoggerFactory.getLogger(Pauses.class);

    /** What the user or the application may cost in a day is reached. */
    public static final String LIMIT = "daily_limit";
    /** It is in the hours of the user's day in which they do not want to hear from their agents unasked. */
    public static final String QUIET = "quiet_hours";
    /** The user's agents have begun as many turns unasked within the hour as they may. */
    public static final String ACTIVITY = "activity_limit";

    /** Over how long the turns that nobody asked for are counted. */
    private static final Duration HOUR = Duration.ofHours(1);

    /**
     * @param reason why the agents' own work rests
     * @param until when to look again at the earliest: by then it may be over
     */
    public record Pause(String reason, Instant until) {
    }

    private final Spending spending;
    private final Preferences preferences;
    private final JdbcClient jdbc;
    private final Outbound outbound;
    private final AgentClock clock;
    private final AgentProperties.Turn limits;

    public Pauses(Spending spending, Preferences preferences, JdbcClient jdbc, Outbound outbound, AgentClock clock,
            AgentProperties properties) {
        this.spending = spending;
        this.preferences = preferences;
        this.jdbc = jdbc;
        this.outbound = outbound;
        this.clock = clock;
        this.limits = properties.getTurn();
    }

    public Optional<Pause> of(String appId, String userId) {
        Instant now = clock.now();
        // First, because it says the most about when the work goes on: when the user wants quiet no longer, which is at
        // the end of their quiet hours, or at the time until which they asked for quiet once.
        Optional<Instant> quietUntil = preferences.quietUntil(appId, userId);
        if (quietUntil.isPresent()) {
            return Optional.of(new Pause(QUIET, quietUntil.get()));
        }
        if (spending.reached(appId, userId).isPresent()) {
            // What a day cost is kept by the hour: nothing changes before the next one begins.
            return Optional.of(new Pause(LIMIT, now.truncatedTo(ChronoUnit.HOURS).plus(1, ChronoUnit.HOURS)));
        }
        return roomAgainAt(appId, userId, now).map(at -> new Pause(ACTIVITY, at));
    }

    /**
     * When the hour has room again for a turn that nobody asked for; empty when it has room now.
     * It is full when as many such turns as there may be began within the last hour, and has room
     * again when the oldest of those is an hour ago.
     */
    private Optional<Instant> roomAgainAt(String appId, String userId, Instant now) {
        int maxUnaskedPerHour = limits.getMaxUnaskedPerHour();
        if (maxUnaskedPerHour <= 0) {
            return Optional.empty();
        }
        return jdbc.sql("""
                SELECT created_at FROM turn
                 WHERE app_id = :appId AND user_id = :userId AND unasked AND created_at > :since
                 ORDER BY created_at DESC
                OFFSET :others LIMIT 1
                """)
                .param("appId", appId).param("userId", userId).param("since", Db.ts(now.minus(HOUR)))
                .param("others", maxUnaskedPerHour - 1)
                .query((rs, row) -> Db.instant(rs, "created_at"))
                .optional()
                .map(oldest -> oldest.plus(HOUR));
    }

    /**
     * For how many turns that nobody asked for the hour has room now; empty when nothing limits them.
     * Work that was put aside goes on for as many of the user's lines at a time: the others would be
     * put aside again as soon as they came.
     */
    public OptionalInt room(String appId, String userId) {
        int maxUnaskedPerHour = limits.getMaxUnaskedPerHour();
        if (maxUnaskedPerHour <= 0) {
            return OptionalInt.empty();
        }
        long begun = jdbc.sql("SELECT count(*) FROM turn WHERE app_id = :appId AND user_id = :userId AND unasked AND created_at > :since")
                .param("appId", appId).param("userId", userId).param("since", Db.ts(clock.now().minus(HOUR)))
                .query(Long.class).single();
        return OptionalInt.of((int) Math.max(0, maxUnaskedPerHour - begun));
    }

    /**
     * Tells the application that a user's agents had to be slowed down, when that is why work of
     * theirs was put aside: once an hour, however much is put aside in it. A user's agents do not
     * reach that many turns in an hour by what a user would want of them; something keeps them busy,
     * and the application is the one that can look. In the caller's transaction, under the user's
     * lock.
     */
    public void told(String appId, String userId, Pause pause) {
        if (!ACTIVITY.equals(pause.reason())) {
            return;
        }
        Instant now = clock.now();
        int marked = jdbc.sql("""
                UPDATE app_user SET activity_told_at = :now
                 WHERE app_id = :appId AND user_id = :userId AND (activity_told_at IS NULL OR activity_told_at <= :hourAgo)
                """)
                .param("now", Db.ts(now)).param("appId", appId).param("userId", userId).param("hourAgo", Db.ts(now.minus(HOUR)))
                .update();
        if (marked == 1) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("limit", limits.getMaxUnaskedPerHour());
            data.put("until", pause.until().toString());
            outbound.record(appId, userId, Update.ACTIVITY_LIMIT, data);
            log.warn("user {} of {}: their agents began {} turns unasked within an hour; what they would do unasked is put "
                    + "aside until {} at the earliest", userId, appId, limits.getMaxUnaskedPerHour(), pause.until());
        }
    }
}
