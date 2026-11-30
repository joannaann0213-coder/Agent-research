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
 */
public record AppSpendingView(BigDecimal spentUsd, BigDecimal dailyLimitUsd, BigDecimal userDailyLimitUsd, boolean paused) {
}
