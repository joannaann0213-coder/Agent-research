package dev.agentflow.agent.api;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * An application that uses the agent service.
 *
 * @param status {@code active} or {@code suspended}
 * @param retentionDays how many days the application's records of its users are kept; {@code null}
 *     when they are kept for good
 * @param dailyLimitUsd what all the application's users may cost in a day before their agents stop
 *     working on their own initiative, in US dollars at list rates; {@code null} for no limit
 * @param userDailyLimitUsd the same for each user, unless the application gives a user a limit of
 *     their own; {@code null} for no limit
 */
public record AppView(String appId, String name, String status, Instant createdAt, Integer retentionDays,
        BigDecimal dailyLimitUsd, BigDecimal userDailyLimitUsd) {

    public AppView(String appId, String name, String status, Instant createdAt) {
        this(appId, name, status, createdAt, null, null, null);
    }
}
