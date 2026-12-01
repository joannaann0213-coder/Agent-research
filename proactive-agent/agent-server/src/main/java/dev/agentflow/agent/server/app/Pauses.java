package dev.agentflow.agent.server.app;

import dev.agentflow.agent.server.time.AgentClock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Whether the agents' own work for a user rests now, and until when. It rests while what the user
 * costs is at a limit. What the user asked for or waits for, and what the application calls urgent,
 * is never put off for it: that is for the caller to tell apart.
 */
@Service
public class Pauses {

    /** What the user or the application may cost in a day is reached. */
    public static final String LIMIT = "daily_limit";

    /**
     * @param reason why the agents' own work rests
     * @param until when to look again at the earliest: by then it may be over
     */
    public record Pause(String reason, Instant until) {
    }

    private final Spending spending;
    private final AgentClock clock;

    public Pauses(Spending spending, AgentClock clock) {
        this.spending = spending;
        this.clock = clock;
    }

    public Optional<Pause> of(String appId, String userId) {
        Instant now = clock.now();
        if (spending.reached(appId, userId).isPresent()) {
            // What a day cost is kept by the hour: nothing changes before the next one begins.
            return Optional.of(new Pause(LIMIT, now.truncatedTo(ChronoUnit.HOURS).plus(1, ChronoUnit.HOURS)));
        }
        return Optional.empty();
    }
}
