package dev.agentflow.agent.api;

/**
 * A note to add to what an agent remembers about a user, or a change of one.
 *
 * @param agent for a new note: the key of the agent that is to remember it; {@code default} when
 *     absent. A change keeps the note with its agent and leaves this out
 * @param path where the note goes, like the name of a file, such as {@code /preferences/food.md}.
 *     Required for a new note; for a change, {@code null} keeps the note where it is
 * @param content what the note says. Required for a new note; for a change, {@code null} keeps it
 */
public record MemoryRequest(String agent, String path, String content) {
}
