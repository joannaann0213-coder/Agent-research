package dev.agentflow.agent.server.app;

import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.CoordinatorConfig;
import dev.agentflow.agent.api.PreferencesView;
import dev.agentflow.agent.api.Proactivity;
import dev.agentflow.agent.api.QuietHours;
import dev.agentflow.agent.api.Update;
import dev.agentflow.agent.server.api.AgentException;
import dev.agentflow.agent.server.config.AgentProperties;
import dev.agentflow.agent.server.core.Db;
import dev.agentflow.agent.server.core.Names;
import dev.agentflow.agent.server.delivery.Outbound;
import dev.agentflow.agent.server.profile.AgentProfiles;
import dev.agentflow.agent.server.time.AgentClock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * What a user wants of their agents: how much they hear from their main agent without having asked
 * ({@link Proactivity}), and the hours of their day in which they do not want to hear from their
 * agents unasked at all, which need to know where the user is. The user sets these, in their own
 * client or by telling the main agent; the application can set them for the user. Where the user
 * has no setting for how forward the main agent is, the agent's own default applies, and where that
 * has none, the service's. Nobody has quiet hours unless they were set.
 */
@Service
public class Preferences {

    public static final String BY_USER = "user";
    public static final String BY_APP = "app";
    public static final String BY_AGENT = "agent";

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Users users;
    private final AgentProfiles profiles;
    private final Outbound outbound;
    private final AgentClock clock;
    private final String serviceDefault;
    private final AgentProperties.Notify notify;
    private final Spending spending;

    public Preferences(JdbcClient jdbc, TransactionTemplate tx, Users users, AgentProfiles profiles, Outbound outbound,
            AgentClock clock, Spending spending, AgentProperties properties) {
        this.spending = spending;
        this.jdbc = jdbc;
        this.tx = tx;
        this.users = users;
        this.profiles = profiles;
        this.outbound = outbound;
        this.clock = clock;
        String configured = properties.getTasks().getProactivity();
        if (!Proactivity.LEVELS.contains(configured)) {
            throw new IllegalStateException("agent.tasks.proactivity is one of " + String.join(", ", Proactivity.LEVELS)
                    + ", not " + configured);
        }
        this.serviceDefault = configured;
        this.notify = properties.getNotify();
    }

    /**
     * How many notifications, and questions asked unasked, the user gets within 24 hours at most: fewer
     * for a user who wants their agent quiet.
     */
    public int notificationsPerDay(String appId, String userId, String agentKey) {
        return Proactivity.QUIET.equals(proactivity(appId, userId, agentKey))
                ? Math.min(notify.getPerUserPerDay(), notify.getQuietPerUserPerDay()) : notify.getPerUserPerDay();
    }

    /** The user's own settings. A user nobody mentioned yet has none. */
    public PreferencesView get(String appId, String userId) {
        Names.userId(userId);
        return jdbc.sql("""
                SELECT proactivity, proactivity_set_by, proactivity_updated_at, time_zone, quiet_from, quiet_until, quiet_set_by
                  FROM app_user WHERE app_id = :appId AND user_id = :userId
                """)
                .param("appId", appId).param("userId", userId)
                .query((rs, row) -> new PreferencesView(rs.getString("proactivity"), rs.getString("proactivity_set_by"),
                        Db.instant(rs, "proactivity_updated_at"), rs.getString("time_zone"),
                        rs.getObject("quiet_from", LocalTime.class) == null ? null
                                : new QuietHours(HOUR.format(rs.getObject("quiet_from", LocalTime.class)),
                                        HOUR.format(rs.getObject("quiet_until", LocalTime.class))),
                        rs.getString("quiet_set_by")))
                .optional().orElse(new PreferencesView(null, null, null));
    }

    // ================================================================ where the user is, and their quiet hours

    /** A time of the day as it is given and shown; 24:00 is not one. */
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm")
            .withResolverStyle(java.time.format.ResolverStyle.STRICT);
    private static final Set<String> FIELDS = Set.of("proactivity", "time_zone", "quiet_hours");

    /**
     * The hours in which a user wants quiet, as times of their day.
     *
     * @param zone where the user is
     */
    public record Quiet(ZoneId zone, LocalTime from, LocalTime until) {

        /** When the quiet hours that {@code now} falls in are over; empty when it falls in none. */
        public Optional<Instant> endsAfter(Instant now) {
            ZonedDateTime there = now.atZone(zone);
            LocalTime time = there.toLocalTime();
            boolean overnight = from.isAfter(until);
            boolean quiet = overnight ? !time.isBefore(from) || time.isBefore(until) : !time.isBefore(from) && time.isBefore(until);
            if (!quiet) {
                return Optional.empty();
            }
            // Hours that began yesterday evening end today; hours that began today end today, or tomorrow when they run overnight.
            LocalDate ends = overnight && !time.isBefore(from) ? there.toLocalDate().plusDays(1) : there.toLocalDate();
            return Optional.of(ZonedDateTime.of(ends, until, zone).toInstant());
        }
    }

    /** The user's quiet hours; empty when they have none. */
    public Optional<Quiet> quietHours(String appId, String userId) {
        return jdbc.sql("SELECT time_zone, quiet_from, quiet_until FROM app_user WHERE app_id = :appId AND user_id = :userId")
                .param("appId", appId).param("userId", userId)
                .query((rs, row) -> rs.getObject("quiet_from", LocalTime.class) == null ? Optional.<Quiet>empty()
                        : Optional.of(new Quiet(ZoneId.of(rs.getString("time_zone")), rs.getObject("quiet_from", LocalTime.class),
                                rs.getObject("quiet_until", LocalTime.class))))
                .optional().flatMap(found -> found);
    }

    /** Where the user is; empty when nobody said. */
    public Optional<ZoneId> zone(String appId, String userId) {
        return jdbc.sql("SELECT time_zone FROM app_user WHERE app_id = :appId AND user_id = :userId")
                .param("appId", appId).param("userId", userId)
                .query((rs, row) -> Optional.ofNullable(rs.getString("time_zone")).map(ZoneId::of))
                .optional().flatMap(found -> found);
    }

    /**
     * Changes some of the user's settings: what the body names is set, what it names as {@code null}
     * is taken away, and what it leaves out stays. Takes the user's lock itself.
     *
     * @param by {@code user} or {@code app}
     */
    public PreferencesView change(String appId, String userId, JsonNode body, String by) {
        Names.userId(userId);
        if (body == null || !body.isObject()) {
            throw AgentException.invalid("a JSON object is required: any of proactivity, time_zone and quiet_hours");
        }
        for (String name : body.propertyNames()) {
            if (!FIELDS.contains(name)) {
                throw AgentException.invalid("unknown field " + name + ": a user's settings are proactivity, time_zone and quiet_hours");
            }
        }
        if (body.isEmpty()) {
            throw AgentException.invalid("nothing to change: give proactivity, time_zone, quiet_hours, or several of them");
        }
        String proactivity = textOrNull(body, "proactivity");
        check(proactivity);
        ZoneId zone = body.hasNonNull("time_zone") ? zoneOf(textOrNull(body, "time_zone")) : null;
        Hours hours = body.hasNonNull("quiet_hours") ? hoursOf(body.get("quiet_hours")) : null;
        return tx.execute(status -> {
            users.ensure(appId, userId);
            users.lock(appId, userId);
            PreferencesView before = get(appId, userId);
            if (body.has("proactivity")) {
                setIn(appId, userId, proactivity, by);
            }
            String zoneThen = body.has("time_zone") ? (zone == null ? null : zone.getId()) : before.timeZone();
            QuietHours hoursThen = body.has("quiet_hours") ? (hours == null ? null : hours.view()) : before.quietHours();
            quietIn(appId, userId, zoneThen, hoursThen, by);
            return get(appId, userId);
        });
    }

    /**
     * Sets where the user is and their quiet hours, both as they are to be from now on, in the
     * caller's transaction and under the user's lock. Setting what is set already changes nothing and
     * records nothing. What waits for the user's quiet hours is looked at again at once.
     *
     * @param timeZone the name of a time zone, or {@code null} for none
     * @param hours the quiet hours, or {@code null} for none
     */
    public PreferencesView quietIn(String appId, String userId, String timeZone, QuietHours hours, String by) {
        if (hours != null && timeZone == null) {
            throw AgentException.invalid("quiet_hours are times of the user's day and need a time_zone: set one before or "
                    + "with them, and take them away before or with it");
        }
        PreferencesView before = get(appId, userId);
        if (java.util.Objects.equals(before.timeZone(), timeZone) && java.util.Objects.equals(before.quietHours(), hours)) {
            return before;
        }
        boolean hoursChanged = !java.util.Objects.equals(before.quietHours(), hours);
        jdbc.sql("""
                UPDATE app_user SET time_zone = :zone, quiet_from = :from, quiet_until = :until,
                       quiet_set_by = CASE WHEN :hoursChanged THEN CAST(:by AS text) ELSE quiet_set_by END
                 WHERE app_id = :appId AND user_id = :userId
                """)
                .param("zone", timeZone).param("from", hours == null ? null : LocalTime.parse(hours.from()))
                .param("until", hours == null ? null : LocalTime.parse(hours.until())).param("hoursChanged", hoursChanged)
                .param("by", hours == null ? null : by)
                .param("appId", appId).param("userId", userId)
                .update();
        spending.lookAgain(appId, userId);
        PreferencesView now = get(appId, userId);
        outbound.record(appId, userId, Update.PREFERENCES_UPDATED, now);
        return now;
    }

    /** Quiet hours as they are given: two times of the day that differ. */
    public record Hours(LocalTime from, LocalTime until) {

        public QuietHours view() {
            return new QuietHours(HOUR.format(from), HOUR.format(until));
        }
    }

    /** @throws AgentException when it is no time zone that this service knows */
    public static ZoneId zoneOf(String name) {
        try {
            if (name == null || name.isBlank() || name.length() > 64) {
                throw new java.time.DateTimeException("empty");
            }
            return ZoneId.of(name);
        } catch (java.time.DateTimeException e) {
            throw AgentException.invalid("time_zone is the name of a time zone, such as Europe/Berlin or Asia/Shanghai");
        }
    }

    /** @throws AgentException when the hours are not two times of the day that differ */
    public static Hours hoursOf(JsonNode given) {
        if (given == null || !given.isObject() || given.size() != 2 || !given.hasNonNull("from") || !given.hasNonNull("until")) {
            throw AgentException.invalid("quiet_hours has from and until, and nothing else");
        }
        return hoursOf(given.get("from").asString(""), given.get("until").asString(""));
    }

    public static Hours hoursOf(String from, String until) {
        try {
            Hours hours = new Hours(LocalTime.parse(from == null ? "" : from, HOUR), LocalTime.parse(until == null ? "" : until, HOUR));
            if (hours.from().equals(hours.until())) {
                throw new java.time.DateTimeException("the same");
            }
            return hours;
        } catch (java.time.DateTimeException e) {
            throw AgentException.invalid("quiet_hours are two times of the day that differ, on a 24-hour clock, such as 22:00 "
                    + "and 08:00");
        }
    }

    private static String textOrNull(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw AgentException.invalid(field + " is a string, or null to take it away");
        }
        return value.asString();
    }

    /**
     * Sets how forward the user wants their main agent, or takes the user's own setting away. Takes
     * the user's lock itself.
     *
     * @param proactivity a level, or {@code null} to go back to the agent's default
     * @param by {@code user} or {@code app}
     */
    public PreferencesView set(String appId, String userId, String proactivity, String by) {
        Names.userId(userId);
        check(proactivity);
        return tx.execute(status -> {
            users.ensure(appId, userId);
            users.lock(appId, userId);
            return setIn(appId, userId, proactivity, by);
        });
    }

    /**
     * The same in the caller's transaction, under the user's lock. Setting what is set already
     * changes nothing and records nothing.
     */
    public PreferencesView setIn(String appId, String userId, String proactivity, String by) {
        check(proactivity);
        PreferencesView before = get(appId, userId);
        if (java.util.Objects.equals(before.proactivity(), proactivity)) {
            return before;
        }
        jdbc.sql("""
                UPDATE app_user SET proactivity = :level, proactivity_set_by = :by, proactivity_updated_at = :now
                 WHERE app_id = :appId AND user_id = :userId
                """)
                .param("level", proactivity).param("by", by).param("now", Db.ts(clock.now()))
                .param("appId", appId).param("userId", userId)
                .update();
        PreferencesView now = get(appId, userId);
        outbound.record(appId, userId, Update.PREFERENCES_UPDATED, now);
        return now;
    }

    /**
     * How forward a main agent is with a user: the user's own setting, else the agent's default,
     * else the service's.
     */
    public String proactivity(String appId, String userId, String agentKey) {
        Optional<String> own = jdbc.sql("SELECT proactivity FROM app_user WHERE app_id = :appId AND user_id = :userId")
                .param("appId", appId).param("userId", userId)
                .query((rs, row) -> Optional.ofNullable(rs.getString("proactivity")))
                .optional().flatMap(found -> found);
        return own.orElseGet(() -> profiles.configIfThere(appId, agentKey).map(AgentProfileRequest::coordinator)
                .map(CoordinatorConfig::proactivity).orElse(serviceDefault));
    }

    private static void check(String proactivity) {
        if (proactivity != null && !Proactivity.LEVELS.contains(proactivity)) {
            throw AgentException.invalid("proactivity is one of " + String.join(", ", Proactivity.LEVELS)
                    + "; leave it out to go back to the agent's default");
        }
    }
}
