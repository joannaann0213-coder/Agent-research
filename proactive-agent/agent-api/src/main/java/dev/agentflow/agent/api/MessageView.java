package dev.agentflow.agent.api;

import java.time.Instant;

/**
 * A message of a conversation, from the user or from the agent.
 *
 * @param seq the position in the user's stream, across the user's conversations; it only grows
 * @param role {@code user} or {@code agent}
 * @param kind {@code message} for what the user said, {@code reply} for the agent's answer to it,
 *     {@code notification} for something the agent said of its own accord, {@code question} for a
 *     question the agent waits for the user to answer, {@code proposal} for work a main agent
 *     offers to do and that waits for the user's confirmation, {@code undo} for the user's request
 *     to undo what a notification reported
 * @param actionId for a question: the action that waits for the answer. For a message of the user:
 *     the question it answered, if it did
 * @param taskId for a proposal: the task that waits for the confirmation
 * @param undo for a notification that reports something the agent can undo: {@code available}
 *     until the user asks for it, {@code requested} from then on; {@code null} for any other message
 * @param undoes for a request to undo: the notification it is about
 */
public record MessageView(long seq, String messageId, String conversationId, String role, String kind, String text,
        Instant createdAt, String actionId, String taskId, String undo, String undoes) {
}
