package dev.agentflow.agent.api;

import java.math.BigDecimal;

/**
 * What an application's users cost in the last day, and the limits on it. A day is the current hour
 * and the 23 before it; amounts are US dollars at list rates.
 *
 * @param spentUsd what the turns of all the application's users cost in that time
 * @param dailyLimitUsd what they may cost in a day before their agents stop working on their own
 *     initiative; {@code null} for no limit
 * @param userDailyLimitUsd the same for each user, unless the user has a limit of their own;
 *     {@code null} for no limit
 * @param paused whether the application's limit is reached: its agents' own work waits
 * @param waiting how many pieces of the agents' own work wait, over all users, for a limit to let
 *     them go on: events, schedules that fell due, and what workers have to say or were told
 */
public record AppSpendingView(BigDecimal spentUsd, BigDecimal dailyLimitUsd, BigDecimal userDailyLimitUsd, boolean paused,
        long waiting) {
}
