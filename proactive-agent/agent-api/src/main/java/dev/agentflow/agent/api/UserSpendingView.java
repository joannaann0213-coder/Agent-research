package dev.agentflow.agent.api;

import java.math.BigDecimal;

/**
 * What a user cost in the last day, and the limit on it. A day is the current hour and the 23 before
 * it; amounts are US dollars at list rates.
 *
 * @param spentUsd what the turns of the user's agents cost in that time
 * @param dailyLimitUsd what they may cost in a day before the agents stop working on their own
 *     initiative: the user's own limit, or else the application's for each user; {@code null} for none
 * @param ownLimit whether {@code dailyLimitUsd} is the user's own
 * @param paused whether the agents' own work for the user waits, because the user's limit or the
 *     application's is reached
 * @param waiting how many pieces of the agents' own work for the user wait for a limit to let them
 *     go on
 */
public record UserSpendingView(String userId, BigDecimal spentUsd, BigDecimal dailyLimitUsd, boolean ownLimit,
        boolean paused, long waiting) {
}
