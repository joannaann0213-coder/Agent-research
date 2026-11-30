package dev.agentflow.agent.api;

import java.math.BigDecimal;

/**
 * Changes an application. A field that is absent stays as it is.
 *
 * @param status {@code active} or {@code suspended}. A suspended application's API keys and user
 *     tokens are refused until it is active again
 * @param retentionDays how many days the application's records of its users are kept, from 1 to
 *     3650; {@code 0} to keep them for good, as they are at first
 * @param dailyLimitUsd what all the application's users may cost in a day before their agents stop
 *     working on their own initiative, in US dollars, from 0.01 to 1,000,000; {@code 0} for no limit,
 *     as at first
 * @param userDailyLimitUsd the same for each user, unless the application gives a user a limit of
 *     their own; from 0.01 to 10,000, {@code 0} for no limit
 */
public record UpdateAppRequest(String name, String status, Integer retentionDays, BigDecimal dailyLimitUsd,
        BigDecimal userDailyLimitUsd) {

    public UpdateAppRequest(String name, String status) {
        this(name, status, null, null, null);
    }

    public UpdateAppRequest(String name, String status, Integer retentionDays) {
        this(name, status, retentionDays, null, null);
    }
}
