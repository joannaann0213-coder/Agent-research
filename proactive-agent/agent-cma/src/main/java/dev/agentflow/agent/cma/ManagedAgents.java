package dev.agentflow.agent.cma;

import java.time.Instant;
import java.util.Map;
import java.util.List;

/**
 * The agent service's port to Claude Managed Agents: everything it asks of the platform that hosts
 * the agent loop, and nothing else.
 *
 * <p>Two implementations exist. {@code SdkManagedAgents} talks to the real service through the
 * official Java SDK. {@code FakeManagedAgents} is an in-process stand-in whose "model" is a script;
 * the tests run on it, and so does the local demo mode. One contract test suite runs against both.
 *
 * <p>Every method may throw {@link CmaException}. A method that creates something, or sends into a
 * session, is not retried inside the port: after a {@link CmaException#maybeDelivered() failure that
 * may have been delivered} the caller has to find out what happened, and only the caller can. Reads,
 * and changes that come out the same when they are made again, may be retried inside it.
 */
public interface ManagedAgents {

    // ------------------------------------------------------------------ set-up, once per app or profile

    /** Creates the template for the containers that sessions run their tools in. Returns its id. */
    String createEnvironment(EnvironmentSpec spec);

    /** Replaces an environment's name, description and networking. Sessions that are running keep what they have. */
    void updateEnvironment(String environmentId, EnvironmentSpec spec);

    /** Creates an agent: model, instructions and tools. Returns its id and first version. */
    AgentRef createAgent(AgentSpec spec);

    /**
     * Replaces an agent's configuration. The agent must still be at {@code current}'s version
     * ({@link CmaException.Kind#CONFLICT} otherwise). Returns the reference to use from now on; the
     * version is unchanged when the configuration is.
     */
    AgentRef updateAgent(AgentRef current, AgentSpec spec);

    /** The agent's current version: what an update has to start from when the stored reference is out of date. */
    AgentRef getAgent(String agentId);

    // ------------------------------------------------------------------ credentials

    /** Creates a vault, the platform's store of credentials. Returns its id. */
    String createVault(String displayName, Map<String, String> metadata);

    /**
     * Stores a credential in a vault. A vault holds one active credential per MCP server
     * ({@link CmaException.Kind#CONFLICT} otherwise) and at most 20. Returns the credential's id.
     */
    String createCredential(String vaultId, McpCredential credential);

    /**
     * Replaces the bearer token of a stored credential. Sessions that have the vault use the new token
     * from their next call on. The server and the kind of a credential cannot change: archive it and
     * create another.
     */
    void updateCredential(String vaultId, String credentialId, String bearerToken);

    /** Archives a credential: its secrets are gone, and its server is free for another one. */
    void archiveCredential(String vaultId, String credentialId);

    /** The vault's active credentials. */
    List<McpCredential.Stored> listCredentials(String vaultId);

    /**
     * Deletes a vault with every credential in it.
     *
     * @throws CmaException {@link CmaException.Kind#NOT_FOUND} when there is no such vault
     */
    void deleteVault(String vaultId);

    // ------------------------------------------------------------------ memory

    /**
     * Creates a memory store: small text documents that persist across sessions. A session that has
     * it mounted reads and writes it with its file tools. Returns its id.
     */
    String createMemoryStore(String name, String description, Map<String, String> metadata);

    /** Every memory of the store, with its content, in the order of their paths. */
    List<Memory> listMemories(String storeId);

    /**
     * A memory with its content.
     *
     * @throws CmaException {@link CmaException.Kind#NOT_FOUND} when the store has no such memory
     */
    Memory getMemory(String storeId, String memoryId);

    /**
     * Creates a memory at {@code path}.
     *
     * @throws CmaException {@link CmaException.Kind#CONFLICT}, of type {@link CmaException#PATH_TAKEN}, when
     *     another memory is at the path
     */
    Memory createMemory(String storeId, String path, String content);

    /**
     * Changes a memory's content, its path, or both.
     *
     * @param path where it goes; {@code null} where it is
     * @param content what it holds from now on; {@code null} for what it holds
     * @param expectedSha256 the content the change is meant for: when the memory holds other content
     *     now, nothing is changed and {@link CmaException.Kind#CONFLICT} of type
     *     {@link CmaException#CHANGED_MEANWHILE} is thrown. {@code null} to change it whatever it holds
     * @throws CmaException {@link CmaException.Kind#CONFLICT}, of type {@link CmaException#PATH_TAKEN}, when
     *     another memory is at the new path
     */
    Memory updateMemory(String storeId, String memoryId, String path, String content, String expectedSha256);

    /** Deletes a memory. The versions of what it held stay until they are redacted. */
    void deleteMemory(String storeId, String memoryId);

    /**
     * The versions of the store's memories, newest first: of one memory, of what one session made,
     * or of all of them.
     *
     * @param memoryId only the versions of this memory; {@code null} for every memory's
     * @param sessionId only the changes that the agent of this session made; {@code null} for everybody's
     * @param createdSince only versions made at or after this instant; {@code null} for all of them
     */
    List<MemoryVersion> listMemoryVersions(String storeId, String memoryId, String sessionId, Instant createdSince);

    /** Scrubs the content and the path of a version. That the change was made, by whom and when, stays. */
    void redactMemoryVersion(String storeId, String versionId);

    /**
     * Deletes a memory store with every memory and version in it.
     *
     * @throws CmaException {@link CmaException.Kind#NOT_FOUND} when there is no such store
     */
    void deleteMemoryStore(String storeId);

    // ------------------------------------------------------------------ sessions

    /**
     * Creates a session pinned to one version of an agent. It starts idle and does nothing until an
     * event is sent, so a session that is created and then forgotten costs nothing. Returns its id.
     */
    String createSession(SessionSpec spec);

    SessionInfo getSession(String sessionId);

    /**
     * Deletes a session with everything it holds: its events, and so what was said in it. A session
     * that is running is not deleted: interrupt it, and delete it once it is idle.
     *
     * @throws CmaException {@link CmaException.Kind#NOT_FOUND} when there is no such session;
     *     {@link CmaException.Kind#INVALID_REQUEST} when it is running
     */
    void deleteSession(String sessionId);

    /**
     * The session's stored events, oldest first.
     *
     * @param createdSince only events created at or after this instant; {@code null} for all of them
     */
    List<CmaEvent> listEvents(String sessionId, Instant createdSince);

    /**
     * Opens the live stream of a session. It delivers only what happens after it is open: there is no
     * replay, so open it before sending, and read {@link #listEvents} to cover a gap (see
     * {@link EventTail}, which does both).
     */
    EventStream openStream(String sessionId);

    /**
     * Sends events to a session, in order. A message is queued behind the work in progress. While the
     * session waits for an answer to a tool call it accepts only answers and an interrupt; a message
     * is then refused with {@link CmaException.Kind#INVALID_REQUEST}.
     *
     * @return the events as the service stored them, with their ids
     */
    List<CmaEvent> send(String sessionId, List<Outgoing> events);
}
