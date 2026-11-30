package dev.agentflow.agent.api;

import java.time.Instant;

/**
 * Something an agent remembers about a user: one note of its memory. The agent writes its notes
 * itself, in conversations; the user and the application can read them, add to them, change them
 * and have them forgotten.
 *
 * @param memoryId the note's id; it stays when the note's content or path changes
 * @param agent the key of the agent whose memory it is
 * @param path where the note is in the agent's memory, like the name of a file: it starts with
 *     {@code /}, and the agent names its notes after what they are about
 * @param sha256 the SHA-256 of the content, in lowercase hex. A change sent with it in
 *     {@code If-Match} is made only while the note still holds what was read
 */
public record MemoryView(String memoryId, String agent, String path, String content, String sha256, int sizeBytes,
        Instant createdAt, Instant updatedAt) {
}
