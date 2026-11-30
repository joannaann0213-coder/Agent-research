package dev.agentflow.agent.api;

/**
 * Changes an application. A field that is absent stays as it is.
 *
 * @param status {@code active} or {@code suspended}. A suspended application's API keys and user
 *     tokens are refused until it is active again
 * @param retentionDays how many days the application's records of its users are kept, from 1 to
 *     3650; {@code 0} to keep them for good, as they are at first
 */
public record UpdateAppRequest(String name, String status, Integer retentionDays) {

    public UpdateAppRequest(String name, String status) {
        this(name, status, null);
    }
}
