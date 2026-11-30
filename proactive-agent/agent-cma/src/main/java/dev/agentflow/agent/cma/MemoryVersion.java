package dev.agentflow.agent.cma;

import java.time.Instant;

/**
 * A change of a memory, as the platform keeps it. Every change makes a version, and the versions
 * stay when the memory is changed again or deleted, until they are redacted: a redacted version
 * keeps who made the change and when, but not the content or the path.
 *
 * @param path where the memory was after the change; {@code null} once redacted
 * @param sessionId the session whose agent made the change; {@code null} for a change made through the API
 */
public record MemoryVersion(String id, String memoryId, Operation operation, String path, String sessionId,
        Instant createdAt, boolean redacted) {

    public enum Operation {
        CREATED, MODIFIED, DELETED
    }
}
