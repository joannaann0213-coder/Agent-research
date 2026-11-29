package dev.agentflow.agent.api;

/**
 * What asking for an answer again did.
 *
 * @param messages how many messages of the user, which had no answer because a turn failed on them,
 *     wait for one again now; 0 when there were none
 */
public record RetryResult(String conversationId, int messages) {
}
