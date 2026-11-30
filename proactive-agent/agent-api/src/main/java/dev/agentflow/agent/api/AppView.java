package dev.agentflow.agent.api;

import java.time.Instant;

/**
 * An application that uses the agent service.
 *
 * @param status {@code active} or {@code suspended}
 * @param retentionDays how many days the application's records of its users are kept; {@code null}
 *     when they are kept for good
 */
public record AppView(String appId, String name, String status, Instant createdAt, Integer retentionDays) {

    public AppView(String appId, String name, String status, Instant createdAt) {
        this(appId, name, status, createdAt, null);
    }
}
