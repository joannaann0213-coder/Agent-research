package dev.agentflow.agent.api;

import java.math.BigDecimal;

/**
 * Gives a user a limit of their own.
 *
 * @param dailyLimitUsd what the user may cost in a day before their agents stop working on their own
 *     initiative, in US dollars, from 0.01 to 10,000; {@code 0} to take the user's own limit away, so
 *     that the application's for each user applies again
 */
public record UpdateSpendingRequest(BigDecimal dailyLimitUsd) {
}
