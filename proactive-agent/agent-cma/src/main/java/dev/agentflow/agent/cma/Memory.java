package dev.agentflow.agent.cma;

import java.time.Instant;

/**
 * A memory of a memory store: a small text document, addressed by its path. A session that has the
 * store mounted sees it as a file under the mount, and the agent reads and writes it with its file
 * tools.
 *
 * @param path where it is in the store, starting with {@code /}
 * @param sha256 the SHA-256 of the content, in lowercase hex: a change can be made to depend on it
 */
public record Memory(String id, String path, String content, String sha256, int sizeBytes, Instant createdAt,
        Instant updatedAt) {
}
