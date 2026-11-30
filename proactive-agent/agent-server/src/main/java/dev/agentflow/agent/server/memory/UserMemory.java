package dev.agentflow.agent.server.memory;

import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.MemoryPage;
import dev.agentflow.agent.api.MemoryRequest;
import dev.agentflow.agent.api.MemoryView;
import dev.agentflow.agent.api.Update;
import dev.agentflow.agent.cma.CmaException;
import dev.agentflow.agent.cma.ManagedAgents;
import dev.agentflow.agent.cma.Memory;
import dev.agentflow.agent.cma.MemoryVersion;
import dev.agentflow.agent.server.api.AgentException;
import dev.agentflow.agent.server.app.Users;
import dev.agentflow.agent.server.chat.Threads;
import dev.agentflow.agent.server.core.Db;
import dev.agentflow.agent.server.core.Names;
import dev.agentflow.agent.server.delivery.Outbound;
import dev.agentflow.agent.server.profile.AgentProfiles;
import dev.agentflow.agent.server.time.AgentClock;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What a user sees of what their agents remember about them, and can change: every note of every
 * agent that keeps a memory of the user. The agent writes its notes itself, in conversations; the
 * user and the application read them here, add to them, correct them, and have them forgotten.
 *
 * <p>A session that has the memory sees every change at once, as its files change; what it may
 * have read before does not. So each session that has the memory is told, at its next turn, what
 * changed outside it since it last knew. And the user's clients are sent every change as it
 * happens, the ones the agent makes itself included, so that a client can show what the agent has
 * just noted and the user can correct it there and then.
 *
 * <p>A note that is forgotten is deleted, and every version that the platform kept of it is
 * redacted: what it said is gone. The service keeps that it was forgotten, not what it said; where
 * it was is kept until every session that has the memory has been told, and then cleared.
 */
@Service
public class UserMemory {

    private static final Logger log = LoggerFactory.getLogger(UserMemory.class);

    public static final String ADDED = "added";
    public static final String CHANGED = "changed";
    public static final String FORGOTTEN = "forgotten";

    public static final String BY_USER = "user";
    public static final String BY_APP = "app";
    public static final String BY_AGENT = "agent";

    /** Where a session finds its memory stores in its sandbox. */
    public static final String MOUNTS = "/mnt/memory/";

    /** A path like a file's: up to eight names, each of letters, digits, spaces, dots, dashes and underscores. */
    private static final Pattern PATH = Pattern.compile("(/[A-Za-z0-9_][A-Za-z0-9 ._-]{0,99}){1,8}");
    private static final int MAX_BYTES = 100 * 1024;
    /** The most changes a turn is told of by name; of more it is told how many. */
    private static final int TOLD_BY_NAME = 10;
    /** The platform's clock and this service's may differ by this much. */
    private static final Duration CLOCKS_APART = Duration.ofMinutes(2);

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ManagedAgents cma;
    private final Memories memories;
    private final AgentProfiles profiles;
    private final Users users;
    private final Outbound outbound;
    private final AgentClock clock;
    private final int remindAtTokens;

    public UserMemory(JdbcClient jdbc, TransactionTemplate tx, ManagedAgents cma, Memories memories, AgentProfiles profiles,
            Users users, Outbound outbound, AgentClock clock, dev.agentflow.agent.server.config.AgentProperties properties) {
        this.remindAtTokens = properties.getMemory().getRemindAtTokens();
        this.jdbc = jdbc;
        this.tx = tx;
        this.cma = cma;
        this.memories = memories;
        this.profiles = profiles;
        this.users = users;
        this.outbound = outbound;
        this.clock = clock;
    }

    // ================================================================ what the API serves

    /** Every note that the user's agents keep, or one agent's: by agent, then by path. */
    public MemoryPage list(String appId, String userId, String agent) {
        Names.userId(userId);
        if (agent != null) {
            Names.agentKey(agent);
        }
        List<MemoryView> all = new ArrayList<>();
        for (Map.Entry<String, String> store : stores(appId, userId, agent).entrySet()) {
            for (Memory memory : platform(() -> cma.listMemories(store.getValue()))) {
                all.add(view(store.getKey(), memory));
            }
        }
        return new MemoryPage(all);
    }

    public MemoryView get(String appId, String userId, String memoryId) {
        Names.userId(userId);
        Id id = Id.parse(memoryId);
        String store = storeOf(appId, userId, id);
        return view(id.agent(), platform(() -> cma.getMemory(store, id.memory())));
    }

    /** Adds a note to what an agent remembers about the user. */
    public MemoryView add(String appId, String userId, MemoryRequest request, String by) {
        Names.userId(userId);
        String agent = request.agent() == null ? "default" : Names.agentKey(request.agent());
        String path = path(request.path());
        String content = content(request.content());
        AgentProfileRequest config = profiles.configIfThere(appId, agent)
                .orElseThrow(() -> AgentException.notFound("the application has no agent " + agent));
        if (!Memories.PER_USER.equals(config.memory())) {
            throw AgentException.conflict("agent " + agent + " keeps no memory of its users: its memory is off");
        }
        tx.executeWithoutResult(status -> users.ensure(appId, userId));
        String store = memories.storeFor(appId, userId, agent);
        Memory made = platform(() -> cma.createMemory(store, path, content));
        record(appId, userId, agent, made.id(), made.path(), ADDED, by, null, null, null);
        return view(agent, made);
    }

    /**
     * Changes a note's content, its path, or both.
     *
     * @param expectedSha256 the content the change is meant for, from {@code If-Match}; {@code null} to change it whatever it holds
     */
    public MemoryView change(String appId, String userId, String memoryId, MemoryRequest request, String expectedSha256, String by) {
        Names.userId(userId);
        Id id = Id.parse(memoryId);
        if (request.agent() != null && !request.agent().equals(id.agent())) {
            throw AgentException.invalid("a note stays with its agent: leave agent out, or give " + id.agent());
        }
        if (request.path() == null && request.content() == null) {
            throw AgentException.invalid("give the note's new path, its new content, or both");
        }
        String path = request.path() == null ? null : path(request.path());
        String content = request.content() == null ? null : content(request.content());
        String store = storeOf(appId, userId, id);
        Memory changed = platform(() -> cma.updateMemory(store, id.memory(), path, content, expectedSha256));
        record(appId, userId, id.agent(), changed.id(), changed.path(), CHANGED, by, null, null, null);
        return view(id.agent(), changed);
    }

    /**
     * Forgets a note: it is deleted, and every version the platform kept of it is redacted. Asked
     * again, it redacts what is left, and the note is not reported forgotten twice.
     */
    public void forget(String appId, String userId, String memoryId, String by) {
        Names.userId(userId);
        Id id = Id.parse(memoryId);
        String store = storeOf(appId, userId, id);
        boolean existed;
        String path = null;
        try {
            path = cma.getMemory(store, id.memory()).path();
            cma.deleteMemory(store, id.memory());
            existed = true;
        } catch (CmaException e) {
            if (e.kind() != CmaException.Kind.NOT_FOUND) {
                throw platformError(e);
            }
            existed = false;
        }
        List<MemoryVersion> versions = platform(() -> cma.listMemoryVersions(store, id.memory(), null, null));
        if (!existed && versions.isEmpty()) {
            throw AgentException.notFound("there is no note " + memoryId);
        }
        if (existed) {
            // Recorded before the versions are redacted: if that fails half-way, a second request finishes it.
            record(appId, userId, id.agent(), id.memory(), path, FORGOTTEN, by, null, null, null);
        }
        scrub(store, versions);
    }

    // ================================================================ telling the sessions

    /**
     * What changed in the memory of the line's session outside it, since the session last knew: the
     * words that start its next turn, and how far they go.
     *
     * @return {@code null} when the line's session has no memory or knows of every change
     */
    public Told changesFor(Threads.Thread thread) {
        if (thread.memory().isEmpty() || thread.sessionId() == null) {
            return null;
        }
        long known = jdbc.sql("SELECT memory_known FROM thread WHERE app_id = :appId AND user_id = :userId AND merge_key = :mergeKey")
                .param("appId", thread.appId()).param("userId", thread.userId()).param("mergeKey", thread.mergeKey())
                .query(Long.class).optional().orElse(0L);
        List<Change> changes = jdbc.sql("""
                SELECT change_id, cma_memory_id, path, change, changed_by, cma_session_id FROM memory_change
                 WHERE app_id = :appId AND user_id = :userId AND agent_key = :agentKey AND change_id > :known
                 ORDER BY change_id
                """)
                .param("appId", thread.appId()).param("userId", thread.userId()).param("agentKey", thread.agentKey())
                .param("known", known)
                .query((rs, row) -> new Change(rs.getLong("change_id"), rs.getString("cma_memory_id"), rs.getString("path"),
                        rs.getString("change"), rs.getString("changed_by"), rs.getString("cma_session_id")))
                .list();
        if (changes.isEmpty()) {
            return null;
        }
        long through = changes.getLast().changeId();
        // Per note, the last change counts. A note that came and went since the session last knew, it never read.
        Map<String, Change> last = new LinkedHashMap<>();
        Map<String, Boolean> cameSince = new LinkedHashMap<>();
        for (Change change : changes) {
            if (thread.sessionId().equals(change.sessionId())) {
                // The session made it itself, and knows the note as it left it.
                last.remove(change.memoryId());
                continue;
            }
            cameSince.putIfAbsent(change.memoryId(), ADDED.equals(change.change()));
            last.remove(change.memoryId());
            last.put(change.memoryId(), change);
        }
        last.values().removeIf(change -> FORGOTTEN.equals(change.change()) && cameSince.get(change.memoryId()));
        return new Told(last.isEmpty() ? "" : inWords(List.copyOf(last.values()), thread.chat()), through);
    }

    /** What a turn is told of the memory, and the last change it covers. */
    public record Told(String text, long through) {
    }

    /**
     * Notes that the line's session has been told of the changes up to {@code through}. Where every
     * session that has the memory knows of a note that was forgotten, where it was is cleared.
     */
    public void told(Threads.Thread thread, long through) {
        tx.executeWithoutResult(status -> {
            jdbc.sql("""
                    UPDATE thread SET memory_known = GREATEST(memory_known, :through)
                     WHERE app_id = :appId AND user_id = :userId AND merge_key = :mergeKey AND cma_session_id = :sessionId
                    """)
                    .param("through", through).param("appId", thread.appId()).param("userId", thread.userId())
                    .param("mergeKey", thread.mergeKey()).param("sessionId", thread.sessionId())
                    .update();
            clearWhatAllKnow(thread.appId(), thread.userId(), thread.agentKey());
        });
    }

    /**
     * Clears where the forgotten notes were, of those that every session which has the memory knows
     * were forgotten, because it was told or forgot the note itself: no session is told of them any more.
     */
    private void clearWhatAllKnow(String appId, String userId, String agentKey) {
        jdbc.sql("""
                UPDATE memory_change c SET path = NULL
                 WHERE c.app_id = :appId AND c.user_id = :userId AND c.agent_key = :agentKey AND c.change = 'forgotten'
                   AND c.path IS NOT NULL
                   AND NOT EXISTS (SELECT 1 FROM thread t
                                    WHERE t.app_id = c.app_id AND t.user_id = c.user_id AND t.agent_key = c.agent_key
                                      AND t.cma_session_id IS NOT NULL AND t.cma_memory <> ''
                                      AND t.memory_known < c.change_id
                                      AND t.cma_session_id IS DISTINCT FROM c.cma_session_id)
                """)
                .param("appId", appId).param("userId", userId).param("agentKey", agentKey)
                .update();
    }

    /**
     * In the transaction that gives a line a new session: the session sees the memory as it is, so
     * it knows of every change made so far.
     */
    public void knowsAll(String appId, String userId, String mergeKey, String agentKey) {
        jdbc.sql("""
                UPDATE thread SET memory_known = (SELECT coalesce(max(change_id), 0) FROM memory_change
                                                   WHERE app_id = :appId AND user_id = :userId AND agent_key = :agentKey),
                       memory_read_at = :now
                 WHERE app_id = :appId AND user_id = :userId AND merge_key = :mergeKey
                """)
                .param("appId", appId).param("userId", userId).param("agentKey", agentKey).param("mergeKey", mergeKey)
                .param("now", Db.ts(clock.now()))
                .update();
        clearWhatAllKnow(appId, userId, agentKey);
    }

    // ================================================================ before the platform condenses a session

    private static final String NOTE_WHAT_MATTERS = "[From the service that runs you, not from the user's message: this "
            + "session has grown long, and the platform will soon condense what it holds. Before it does, make sure your notes "
            + "about the user hold what you should keep knowing: their preferences, their situation, what you agreed with them, "
            + "and what is still open. Then go on as you would.]\n\n";

    /**
     * The words that ask the line's session, once, to note what matters about the user before the
     * platform condenses it; empty when it need not be asked. Only a session that writes the memory
     * is asked, once it holds as much as {@code agent.memory.remind-at-tokens}.
     */
    public String noteBeforeCondensing(Threads.Thread thread) {
        if (!"rw".equals(thread.memory()) || thread.sessionId() == null || remindAtTokens <= 0) {
            return "";
        }
        boolean due = jdbc.sql("""
                SELECT context_tokens >= :limit AND NOT asked_to_note FROM thread
                 WHERE app_id = :appId AND user_id = :userId AND merge_key = :mergeKey AND cma_session_id = :sessionId
                """)
                .param("limit", remindAtTokens).param("appId", thread.appId()).param("userId", thread.userId())
                .param("mergeKey", thread.mergeKey()).param("sessionId", thread.sessionId())
                .query(Boolean.class).optional().orElse(false);
        return due ? NOTE_WHAT_MATTERS : "";
    }

    /** Notes that the line's session has been asked. */
    public void askedToNote(Threads.Thread thread) {
        jdbc.sql("""
                UPDATE thread SET asked_to_note = true
                 WHERE app_id = :appId AND user_id = :userId AND merge_key = :mergeKey AND cma_session_id = :sessionId
                """)
                .param("appId", thread.appId()).param("userId", thread.userId()).param("mergeKey", thread.mergeKey())
                .param("sessionId", thread.sessionId())
                .update();
    }

    // ================================================================ what the agent changed itself

    /**
     * Reads from the platform what the agent of the line's session has written or removed in the
     * memory itself since the line last asked, records it, and sends it to the user's clients. A
     * note the agent removed is forgotten like one the user had forgotten: its versions are
     * redacted. Best effort: what cannot be read now is read after the next turn that touches the memory.
     */
    public void readOwnChanges(Threads.Thread thread) {
        if (!"rw".equals(thread.memory()) || thread.sessionId() == null) {
            return;
        }
        Optional<String> store = memories.find(thread.appId(), thread.userId(), thread.agentKey());
        if (store.isEmpty()) {
            return;
        }
        Instant readAt = jdbc.sql("""
                SELECT memory_read_at FROM thread
                 WHERE app_id = :appId AND user_id = :userId AND merge_key = :mergeKey AND cma_session_id = :sessionId
                """)
                .param("appId", thread.appId()).param("userId", thread.userId()).param("mergeKey", thread.mergeKey())
                .param("sessionId", thread.sessionId())
                .query((rs, row) -> Optional.ofNullable(Db.instant(rs, "memory_read_at"))).optional().flatMap(found -> found)
                .orElse(null);
        Instant now = clock.now();
        List<MemoryVersion> versions;
        try {
            versions = cma.listMemoryVersions(store.get(), null, thread.sessionId(), readAt == null ? null : readAt.minus(CLOCKS_APART));
        } catch (CmaException e) {
            log.warn("line {} of {}/{}: what the agent changed in the memory could not be read: {}", thread.mergeKey(),
                    thread.appId(), thread.userId(), e.getMessage());
            return;
        }
        List<String> forgotten = new ArrayList<>();
        for (MemoryVersion version : versions.reversed()) {
            String change = switch (version.operation()) {
                case CREATED -> ADDED;
                case MODIFIED -> CHANGED;
                case DELETED -> FORGOTTEN;
            };
            if (record(thread.appId(), thread.userId(), thread.agentKey(), version.memoryId(), version.path(), change, BY_AGENT,
                    thread.chat() ? thread.conversationId() : null, thread.sessionId(), version.id())
                    && FORGOTTEN.equals(change)) {
                forgotten.add(version.memoryId());
            }
        }
        jdbc.sql("""
                UPDATE thread SET memory_read_at = :now
                 WHERE app_id = :appId AND user_id = :userId AND merge_key = :mergeKey AND cma_session_id = :sessionId
                """)
                .param("now", Db.ts(now)).param("appId", thread.appId()).param("userId", thread.userId())
                .param("mergeKey", thread.mergeKey()).param("sessionId", thread.sessionId())
                .update();
        for (String memoryId : forgotten) {
            try {
                scrub(store.get(), cma.listMemoryVersions(store.get(), memoryId, null, null));
            } catch (CmaException e) {
                log.warn("the versions of a note that the agent removed could not all be redacted: {}", e.getMessage());
            }
        }
    }

    // ================================================================ helpers

    /** The id of a note in the API: the agent's key and the platform's id of the memory. */
    private record Id(String agent, String memory) {

        static Id parse(String memoryId) {
            int dot = memoryId == null ? -1 : memoryId.indexOf('.');
            if (dot <= 0 || dot == memoryId.length() - 1) {
                throw AgentException.notFound("there is no note " + memoryId);
            }
            String agent = memoryId.substring(0, dot);
            if (!Names.AGENT_KEY.matcher(agent).matches()) {
                throw AgentException.notFound("there is no note " + memoryId);
            }
            return new Id(agent, memoryId.substring(dot + 1));
        }

        @Override
        public String toString() {
            return agent + "." + memory;
        }
    }

    private record Change(long changeId, String memoryId, String path, String change, String by, String sessionId) {
    }

    /**
     * A change of a note, as a {@code memory.changed} update tells it.
     *
     * @param path where the note is now; {@code null} for a note that is forgotten
     * @param change {@code added}, {@code changed} or {@code forgotten}
     * @param by {@code user}, {@code app}, or {@code agent} for a note the agent wrote or removed itself
     * @param conversationId for a change the agent made in a conversation: that conversation
     */
    record Changed(String memoryId, String agent, String path, String change, String by, String conversationId) {
    }

    /** The user's stores, by agent, of one agent or of all of them. */
    private Map<String, String> stores(String appId, String userId, String agent) {
        Map<String, String> stores = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT agent_key, cma_memory_store_id FROM memory_store
                 WHERE app_id = :appId AND user_id = :userId AND (CAST(:agent AS text) IS NULL OR agent_key = :agent)
                 ORDER BY agent_key
                """)
                .param("appId", appId).param("userId", userId).param("agent", agent)
                .query((rs, row) -> stores.put(rs.getString("agent_key"), rs.getString("cma_memory_store_id")))
                .list();
        return stores;
    }

    private String storeOf(String appId, String userId, Id id) {
        return memories.find(appId, userId, id.agent())
                .orElseThrow(() -> AgentException.notFound("there is no note " + id));
    }

    /**
     * Records a change and sends it to the user's clients, under the user's lock. A change of the
     * agent's own that is on record already is not recorded again.
     *
     * @return whether it was recorded now
     */
    private boolean record(String appId, String userId, String agent, String memoryId, String path, String change, String by,
            String conversationId, String sessionId, String versionId) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            users.lock(appId, userId);
            int made = jdbc.sql("""
                    INSERT INTO memory_change (app_id, user_id, agent_key, cma_memory_id, path, change, changed_by, cma_session_id,
                                               cma_version_id, changed_at)
                    VALUES (:appId, :userId, :agent, :memoryId, :path, :change, :by, :sessionId, :versionId, :now)
                    ON CONFLICT (cma_version_id) DO NOTHING
                    """)
                    .param("appId", appId).param("userId", userId).param("agent", agent).param("memoryId", memoryId)
                    .param("path", path).param("change", change).param("by", by).param("sessionId", sessionId)
                    .param("versionId", versionId).param("now", Db.ts(clock.now()))
                    .update();
            if (made == 0) {
                return false;
            }
            boolean forgotten = FORGOTTEN.equals(change);
            if (forgotten) {
                // What else the service has on record of the note keeps no trace of where it was.
                jdbc.sql("""
                        UPDATE memory_change SET path = NULL
                         WHERE app_id = :appId AND user_id = :userId AND agent_key = :agent AND cma_memory_id = :memoryId
                           AND change <> 'forgotten'
                        """)
                        .param("appId", appId).param("userId", userId).param("agent", agent).param("memoryId", memoryId)
                        .update();
                clearWhatAllKnow(appId, userId, agent);
            }
            outbound.record(appId, userId, Update.MEMORY_CHANGED, new Changed(new Id(agent, memoryId).toString(), agent,
                    forgotten ? null : path, change, by, conversationId));
            return true;
        }));
    }

    /** Redacts every version that is not redacted yet. */
    private void scrub(String store, List<MemoryVersion> versions) {
        for (MemoryVersion version : versions) {
            if (!version.redacted()) {
                platform(() -> {
                    cma.redactMemoryVersion(store, version.id());
                    return null;
                });
            }
        }
    }

    private String inWords(List<Change> changes, boolean chat) {
        Map<String, List<String>> byWho = new LinkedHashMap<>();
        int named = 0;
        for (Change change : changes) {
            if (named == TOLD_BY_NAME) {
                break;
            }
            String who = switch (change.by()) {
                case BY_USER -> "The user";
                case BY_APP -> "The application, for the user,";
                default -> "You, in another conversation,";
            };
            String note = change.path() == null ? "a note" : change.path();
            byWho.computeIfAbsent(who, key -> new ArrayList<>()).add(switch (change.change()) {
                case ADDED -> "added " + note;
                case CHANGED -> "changed " + note;
                default -> "removed " + note;
            });
            named++;
        }
        StringBuilder text = new StringBuilder("[From the service that runs you, not from the user's message: what you "
                + "remember about the user has changed since this session last looked at it.");
        byWho.forEach((who, what) -> text.append(' ').append(who).append(' ').append(series(what)).append('.'));
        if (changes.size() > named) {
            text.append(" And ").append(changes.size() - named).append(changes.size() - named == 1 ? " more note" : " more notes")
                    .append(" changed.");
        }
        text.append(" Your notes as they are now are what counts: read the ones that changed before you go by them, and do "
                + "not go by what a removed note said, even if you read it before.]\n\n");
        return text.toString();
    }

    private static String series(List<String> items) {
        if (items.size() == 1) {
            return items.getFirst();
        }
        return String.join(", ", items.subList(0, items.size() - 1)) + " and " + items.getLast();
    }

    private static MemoryView view(String agent, Memory memory) {
        return new MemoryView(new Id(agent, memory.id()).toString(), agent, memory.path(), memory.content(), memory.sha256(),
                memory.sizeBytes(), memory.createdAt(), memory.updatedAt());
    }

    private static String path(String path) {
        if (path == null || !PATH.matcher(path).matches()) {
            throw AgentException.invalid("a note's path is like a file's, such as /preferences/food.md: up to eight names "
                    + "of letters, digits, spaces, dots, dashes and underscores, each after a /");
        }
        return path;
    }

    private static String content(String content) {
        if (content == null || content.isBlank()) {
            throw AgentException.invalid("a note says something: content is required");
        }
        if (content.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw AgentException.tooLarge("a note holds at most 100 KB");
        }
        return content;
    }

    private static <T> T platform(Supplier<T> call) {
        try {
            return call.get();
        } catch (CmaException e) {
            throw platformError(e);
        }
    }

    private static AgentException platformError(CmaException e) {
        return switch (e.kind()) {
            case NOT_FOUND -> AgentException.notFound("there is no such note");
            case CONFLICT -> CmaException.CHANGED_MEANWHILE.equals(e.type())
                    ? AgentException.preconditionFailed("the note has changed since it was read: read it again")
                    : AgentException.conflict("another note is at that path: change that one, or choose another path");
            case INVALID_REQUEST -> AgentException.invalid("the agent platform refused it: " + e.getMessage());
            default -> AgentException.unavailable("the agent platform is not available right now; try again");
        };
    }
}
