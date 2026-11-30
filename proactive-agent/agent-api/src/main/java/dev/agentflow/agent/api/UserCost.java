package dev.agentflow.agent.api;

import java.math.BigDecimal;

/**
 * What one user's turns cost in a span of time.
 *
 * @param costUsd in US dollars at list rates, see {@link TurnStats}
 * @param turns how many turns that was
 */
public record UserCost(String userId, BigDecimal costUsd, long turns) {
}
