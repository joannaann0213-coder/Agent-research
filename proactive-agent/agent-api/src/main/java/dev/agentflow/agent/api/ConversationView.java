package dev.agentflow.agent.api;

import java.time.Instant;

/**
 * How a conversation stands for its user: what a client shows next to it, as an instant messenger
 * shows that the other side is typing, and which of the user's messages have been seen.
 *
 * @param agent the agent that serves the conversation
 * @param status {@code idle}: nothing that the user wrote waits for an answer. {@code waiting}:
 *     messages of the user wait for the agent to take them up. {@code answering}: the agent works on
 *     its answer to them. {@code asking}: that answer waits for the user, who has an action of the
 *     conversation to decide. {@code failed}: the agent could not answer messages of the user, because
 *     the turn that took them failed; they are answered with the user's next message, or when they
 *     are asked for again
 * @param seenThrough the position of the last message of the user that the agent has taken up; it
 *     has taken up every earlier one of the conversation as well. 0 when it has taken up none. It
 *     only grows, also when an answer is ended because the user wrote again
 * @param updatedAt when the status or {@code seenThrough} last changed
 */
public record ConversationView(String conversationId, String agent, String status, long seenThrough, Instant updatedAt) {

    public static final String IDLE = "idle";
    public static final String WAITING = "waiting";
    public static final String ANSWERING = "answering";
    public static final String ASKING = "asking";
    public static final String FAILED = "failed";
}
