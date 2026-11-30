package dev.agentflow.agent.server.core;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/** Small helpers for reading and writing timestamps with JDBC. */
public final class Db {

    private Db() {
    }

    /** How long a transaction that calls the agent platform between its statements may stand idle. */
    public static final String PLATFORM_IDLE = "10min";

    /**
     * For a transaction that calls the agent platform between its statements. The database gives an
     * idle transaction 60 seconds (agent-server.yml), and one call to the platform alone may take as
     * long: a transaction that the database ended there would leave on the platform what it made, and
     * nothing of it here. Within this transaction only, it may stand idle for {@link #PLATFORM_IDLE}.
     */
    public static void forPlatformCalls(org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        jdbc.sql("SET LOCAL idle_in_transaction_session_timeout = '" + PLATFORM_IDLE + "'").update();
    }

    public static OffsetDateTime ts(Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    public static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
