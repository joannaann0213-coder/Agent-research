package dev.agentflow.agent.api;

import java.time.Instant;

/**
 * An end user of the application, as this service knows them.
 *
 * @param status {@code active}, or {@code deleting} once the application has asked for everything
 *     about the user to be deleted. When that is done, the user is not found any more
 * @param deletionRequestedAt when the deletion was asked for; {@code null} when it was not
 */
public record UserView(String userId, String status, Instant createdAt, Instant deletionRequestedAt) {
}
