package dev.agentflow.agent.cma;

import java.util.Map;

/**
 * A session's current state. Why an idle session is idle is not part of it: that is in its last
 * {@link CmaEvent.Idle} event.
 *
 * @param listCostCents what the session has cost so far, in US cents, as the platform prices it at
 *     public list rates: the model's tokens, web searches and the time the session ran. Rounded to the
 *     cent. {@code null} when the platform does not say
 */
public record SessionInfo(String id, Status status, boolean archived, AgentRef agent, Map<String, String> metadata,
        Long listCostCents) {

    public SessionInfo(String id, Status status, boolean archived, AgentRef agent, Map<String, String> metadata) {
        this(id, status, archived, agent, metadata, null);
    }

    public enum Status {
        IDLE,
        RUNNING,
        RESCHEDULING,
        /** Ended for good. A new session is needed. */
        TERMINATED,
        UNKNOWN
    }

    /** Whether the session can still take events. */
    public boolean usable() {
        return !archived && status != Status.TERMINATED;
    }
}
