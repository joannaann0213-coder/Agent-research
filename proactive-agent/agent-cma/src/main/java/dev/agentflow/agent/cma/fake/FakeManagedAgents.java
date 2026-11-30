package dev.agentflow.agent.cma.fake;

import dev.agentflow.agent.cma.AgentRef;
import dev.agentflow.agent.cma.AgentSpec;
import dev.agentflow.agent.cma.AgentSpec.ToolPolicy;
import dev.agentflow.agent.cma.CmaEvent;
import dev.agentflow.agent.cma.CmaEvent.Permission;
import dev.agentflow.agent.cma.CmaEvent.StopReason;
import dev.agentflow.agent.cma.CmaException;
import dev.agentflow.agent.cma.EnvironmentSpec;
import dev.agentflow.agent.cma.EventStream;
import dev.agentflow.agent.cma.ManagedAgents;
import dev.agentflow.agent.cma.McpCredential;
import dev.agentflow.agent.cma.Memory;
import dev.agentflow.agent.cma.MemoryVersion;
import dev.agentflow.agent.cma.Outgoing;
import dev.agentflow.agent.cma.SessionInfo;
import dev.agentflow.agent.cma.SessionSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;

/**
 * An in-process stand-in for Claude Managed Agents. It keeps environments, agents and sessions in
 * memory and behaves like the service does at the level the agent service depends on: queued
 * messages, tool calls that wait for an answer, permission policies, interrupts, streams without
 * replay. The model is a {@link FakeBrain}, a script.
 *
 * <p>Everything happens inside the call that causes it: by the time {@link #send} returns, the
 * events of the resulting work are already on the open streams. That keeps tests deterministic. To
 * get a session that is still working when a call returns, freeze its model with {@link #hold}.
 *
 * <p>Where the service's documentation does not say what happens, the fake does what the live
 * check ({@code scripts/cma-live-check.sh}) saw the real service do, in November 2026:
 *
 * <ul>
 *   <li>A call that is approved runs at once, also while other calls of the same step still wait;
 *       the session then goes idle again and names the calls that remain.
 *   <li>An interrupt ends a turn that waits for answers: the waiting calls get an error as their
 *       result, and the session goes idle with end_turn.
 *   <li>A message sent while the session waits for answers is refused, and the whole request with
 *       it, even when the same request carries the answers.
 *   <li>An answer to a call that the session never made is refused. An answer to a call that no
 *       longer waits, because it was answered or its turn was interrupted, is accepted and changes
 *       nothing: the call does not run and the model is not asked again. For a confirmation the
 *       session shows itself running and idle once more; for the result of a custom tool it shows
 *       nothing.
 *   <li>The stream shows a message when the session takes it up, once, after it has said that it
 *       is running. The answer to the send has it as queued.
 *   <li>After every request to the model the session reports what the request used, after what the
 *       model wrote and before the session goes idle.
 * </ul>
 *
 * <p>Used by the tests of the agent service and by its local demo mode. It is not a simulator of
 * the model's behaviour, limits or cost.
 */
public final class FakeManagedAgents implements ManagedAgents {

    /** The calls of the port, for fault injection and for assertions. */
    public enum Operation {
        CREATE_ENVIRONMENT,
        UPDATE_ENVIRONMENT,
        CREATE_AGENT,
        UPDATE_AGENT,
        GET_AGENT,
        CREATE_SESSION,
        GET_SESSION,
        LIST_EVENTS,
        OPEN_STREAM,
        SEND,
        CREATE_VAULT,
        CREATE_CREDENTIAL,
        UPDATE_CREDENTIAL,
        ARCHIVE_CREDENTIAL,
        LIST_CREDENTIALS,
        CREATE_MEMORY_STORE,
        LIST_MEMORIES,
        GET_MEMORY,
        CREATE_MEMORY,
        UPDATE_MEMORY,
        DELETE_MEMORY,
        LIST_MEMORY_VERSIONS,
        REDACT_MEMORY_VERSION,
        DELETE_MEMORY_STORE,
        DELETE_VAULT,
        DELETE_SESSION
    }

    /**
     * A call that was made on the port.
     *
     * @param target the session, agent or environment the call was about; {@code null} for a create
     */
    public record Call(Operation operation, String target, Object argument) {
    }

    /**
     * A tool call that the platform ran.
     *
     * @param credential for an MCP tool: the token the platform sent with the call, taken from the
     *     session's vaults; {@code null} when none of them had one for the server
     */
    public record Execution(String sessionId, String server, String tool, JsonNode input, String credential) {
    }

    /** A credential as the fake keeps it, secrets included, for tests to look at. */
    public record StoredCredential(String id, String mcpServerUrl, String token, boolean archived) {
    }

    private static final int MAX_CREDENTIALS_PER_VAULT = 20;

    private record Vault(String displayName, Map<String, String> metadata, Map<String, StoredCredential> credentials) {
    }

    /** Decides a call under the {@code auto} policy. */
    @FunctionalInterface
    public interface AutoJudge {
        Permission judge(String server, String tool, JsonNode input);
    }

    private static final int MAX_STEPS_PER_TURN = 50;

    /** The tokens a request to the model is reported to have used unless a test says otherwise. */
    private static final int[] DEFAULT_USAGE = {100, 20, 0, 0};

    private static final Set<String> BUILT_IN_TOOLS =
            Set.of("bash", "read", "write", "edit", "glob", "grep", "web_fetch", "web_search");

    private final Object lock = new Object();
    private final Supplier<Instant> clock;
    private final Map<String, EnvironmentSpec> environments = new LinkedHashMap<>();
    private final Map<String, List<AgentSpec>> agents = new LinkedHashMap<>();
    private final Map<String, Session> sessions = new LinkedHashMap<>();
    private final Map<String, Vault> vaults = new LinkedHashMap<>();
    private final Map<String, Store> memoryStores = new LinkedHashMap<>();
    private final Map<Operation, Deque<Fault>> faults = new EnumMap<>(Operation.class);
    private final Map<Operation, Deque<Runnable>> during = new EnumMap<>(Operation.class);
    private final Map<String, Function<JsonNode, ToolOutcome>> platformTools = new LinkedHashMap<>();
    private final List<Call> calls = new ArrayList<>();
    private final List<Execution> executions = new ArrayList<>();
    private final List<String> deleted = new ArrayList<>();
    private FakeBrain brain = FakeBrains.echo();
    private AutoJudge autoJudge = (server, tool, input) -> Permission.ALLOW;
    private boolean interruptsHaveIds = true;
    /** What every request to the model is reported to have used: input, output, read from the cache, written to it. */
    private int[] usage = DEFAULT_USAGE.clone();
    /** What every request to the model adds to the session's list cost, in cents. */
    private int centsPerRequest;
    private long nextId = 1;
    /** Set in the demo mode of the service: finds the configuration of an agent that a restart made this platform forget. */
    private Function<String, Optional<AgentSpec>> forgotten;

    public FakeManagedAgents() {
        this(Instant::now);
    }

    /** @param clock gives the time that events are stamped with */
    public FakeManagedAgents(Supplier<Instant> clock) {
        this.clock = clock;
    }

    // ================================================================ scripting

    /** Forgets everything: environments, agents, sessions, scripts, faults and records. For use between tests. */
    public void reset() {
        synchronized (lock) {
            sessions.values().forEach(session -> session.streams.forEach(FakeStream::drop));
            environments.clear();
            agents.clear();
            sessions.clear();
            vaults.clear();
            memoryStores.clear();
            faults.clear();
            during.clear();
            platformTools.clear();
            calls.clear();
            executions.clear();
            deleted.clear();
            brain = FakeBrains.echo();
            autoJudge = (server, tool, input) -> Permission.ALLOW;
            interruptsHaveIds = true;
            usage = DEFAULT_USAGE.clone();
            centsPerRequest = 0;
            forgotten = null;
        }
    }

    /**
     * For the demo mode of the service, where this platform lives in the service's memory: it forgets
     * everything when the service restarts, while the service's database still names what it made.
     * With this set, an environment, agent, vault, credential or memory store that the platform is
     * asked about and does not know is taken as one it made before the restart. An agent comes back
     * with the configuration that {@code agents} finds for its id, and stays unknown when that finds
     * none; the others come back empty. Sessions do not come back: the service replaces a session
     * that the platform does not know.
     */
    public void restoreForgotten(Function<String, Optional<AgentSpec>> agents) {
        synchronized (lock) {
            this.forgotten = agents;
        }
    }

    /** Ids from here on count from {@code first}, so that a platform made anew does not repeat the ids of one before it. */
    public void startIdsAt(long first) {
        synchronized (lock) {
            this.nextId = first;
        }
    }

    /** The current version of every agent, in the order they were created. */
    public List<AgentRef> agents() {
        synchronized (lock) {
            return agents.entrySet().stream().map(entry -> new AgentRef(entry.getKey(), entry.getValue().size())).toList();
        }
    }

    public List<String> environmentIds() {
        synchronized (lock) {
            return List.copyOf(environments.keySet());
        }
    }

    /** Sets the script that plays the model, for every session. */
    public void brain(FakeBrain brain) {
        synchronized (lock) {
            this.brain = brain;
        }
    }

    /**
     * Says what a tool that the platform runs returns: a tool of an MCP server, or a built-in tool
     * when {@code server} is {@code null}. A tool nothing was said about returns {@code ok}.
     */
    public void platformTool(String server, String tool, Function<JsonNode, ToolOutcome> behaviour) {
        synchronized (lock) {
            platformTools.put(toolKey(server, tool), behaviour);
        }
    }

    /** Sets how calls are judged under the {@code auto} policy. By default all of them are allowed. */
    public void autoJudge(AutoJudge judge) {
        synchronized (lock) {
            this.autoJudge = judge;
        }
    }

    /**
     * What every request to the model is reported to have used from now on. Without this it is 100
     * tokens of input and 20 of output, and nothing from or to the cache.
     */
    public void usagePerRequest(int inputTokens, int outputTokens, int cacheReadTokens, int cacheCreationTokens) {
        synchronized (lock) {
            usage = new int[] {inputTokens, outputTokens, cacheReadTokens, cacheCreationTokens};
        }
    }

    /** What every request to the model adds to its session's list cost from now on, in cents. Nothing without this. */
    public void costPerRequest(int cents) {
        synchronized (lock) {
            centsPerRequest = cents;
        }
    }

    /** The service stores some interrupts without an id. Pass {@code false} to get those. */
    public void interruptsHaveIds(boolean value) {
        synchronized (lock) {
            this.interruptsHaveIds = value;
        }
    }

    /**
     * Freezes the model of a session: work that reaches the model stops there, and the session stays
     * {@code running} until {@link #release}, or until an interrupt ends the frozen turn. A message
     * sent meanwhile is taken up but not answered.
     */
    public void hold(String sessionId) {
        synchronized (lock) {
            session(sessionId).held = true;
        }
    }

    /** Lets a frozen model continue. The events of the work that follows are emitted by this call. */
    public void release(String sessionId) {
        synchronized (lock) {
            Session session = session(sessionId);
            session.held = false;
            drive(session);
        }
    }

    /** Ends a session for good, as the service does after an error it cannot recover from. */
    public void terminate(String sessionId) {
        synchronized (lock) {
            Session session = session(sessionId);
            session.status = SessionInfo.Status.TERMINATED;
            session.inTurn = false;
            session.awaiting.clear();
            emit(session, new CmaEvent.Terminated(newEventId(), clock.get()));
        }
    }

    /** Reports an error inside a session, as the service does. The session's state does not change. */
    public void reportError(String sessionId, String errorType, String message, CmaEvent.Error.Retry retry) {
        synchronized (lock) {
            emit(session(sessionId), new CmaEvent.Error(newEventId(), clock.get(), errorType, message, retry));
        }
    }

    /** Breaks every open stream of a session, as a network failure would. */
    public void dropStreams(String sessionId) {
        synchronized (lock) {
            Session session = session(sessionId);
            session.streams.forEach(FakeStream::drop);
            session.streams.clear();
        }
    }

    /** Makes the next call of {@code operation} fail before it does anything. */
    public void failNext(Operation operation, CmaException error) {
        synchronized (lock) {
            faults.computeIfAbsent(operation, o -> new ArrayDeque<>()).add(new Fault(error, false));
        }
    }

    /**
     * Makes the next call of {@code operation} take effect and then fail, as when the response is
     * lost on the way back.
     */
    public void failNextAfterEffect(Operation operation, CmaException error) {
        synchronized (lock) {
            faults.computeIfAbsent(operation, o -> new ArrayDeque<>()).add(new Fault(error, true));
        }
    }

    /**
     * Runs {@code action} in the next call of {@code operation}, before it takes effect, on the
     * caller's thread: to see what the caller holds while it waits for the platform.
     */
    public void duringNext(Operation operation, Runnable action) {
        synchronized (lock) {
            during.computeIfAbsent(operation, o -> new ArrayDeque<>()).add(action);
        }
    }

    // ================================================================ inspection

    /** Every call made on the port so far, including the ones that were made to fail. */
    public List<Call> calls() {
        synchronized (lock) {
            return List.copyOf(calls);
        }
    }

    public long count(Operation operation) {
        synchronized (lock) {
            return calls.stream().filter(call -> call.operation() == operation).count();
        }
    }

    /** Every tool call the platform ran, in order. */
    public List<Execution> executions() {
        synchronized (lock) {
            return List.copyOf(executions);
        }
    }

    public List<String> sessionIds() {
        synchronized (lock) {
            return List.copyOf(sessions.keySet());
        }
    }

    public SessionSpec sessionSpec(String sessionId) {
        synchronized (lock) {
            return session(sessionId).spec;
        }
    }

    /** The configuration of one version of an agent. */
    public AgentSpec agentSpec(AgentRef agent) {
        synchronized (lock) {
            return version(agent);
        }
    }

    public EnvironmentSpec environmentSpec(String environmentId) {
        synchronized (lock) {
            return environment(environmentId);
        }
    }

    /** The texts of every message a session has received, oldest first. */
    public List<String> userMessages(String sessionId) {
        synchronized (lock) {
            return session(sessionId).log.stream()
                    .filter(event -> event instanceof CmaEvent.UserMessage)
                    .map(event -> ((CmaEvent.UserMessage) event).text())
                    .toList();
        }
    }

    /** How many streams of a session are open. */
    public int openStreams(String sessionId) {
        synchronized (lock) {
            return session(sessionId).streams.size();
        }
    }

    // ================================================================ the port: set-up

    @Override
    public String createEnvironment(EnvironmentSpec spec) {
        synchronized (lock) {
            Fault fault = begin(Operation.CREATE_ENVIRONMENT, null, spec);
            require(spec.name() != null && !spec.name().isBlank(), "an environment needs a name");
            String id = "env_" + sequence();
            environments.put(id, spec);
            end(fault);
            return id;
        }
    }

    @Override
    public void updateEnvironment(String environmentId, EnvironmentSpec spec) {
        synchronized (lock) {
            Fault fault = begin(Operation.UPDATE_ENVIRONMENT, environmentId, spec);
            environment(environmentId);
            environments.put(environmentId, spec);
            end(fault);
        }
    }

    @Override
    public AgentRef createAgent(AgentSpec spec) {
        synchronized (lock) {
            Fault fault = begin(Operation.CREATE_AGENT, null, spec);
            validate(spec);
            String id = "agent_" + sequence();
            List<AgentSpec> versions = new ArrayList<>();
            versions.add(spec);
            agents.put(id, versions);
            end(fault);
            return new AgentRef(id, 1);
        }
    }

    @Override
    public AgentRef updateAgent(AgentRef current, AgentSpec spec) {
        synchronized (lock) {
            Fault fault = begin(Operation.UPDATE_AGENT, current.id(), spec);
            List<AgentSpec> versions = known(current.id(), current.version());
            if (versions == null) {
                throw CmaException.notFound("no such agent: " + current.id());
            }
            if (current.version() != versions.size()) {
                throw CmaException.conflict("agent " + current.id() + " is at version " + versions.size()
                        + ", not " + current.version());
            }
            validate(spec);
            if (!versions.getLast().equals(spec)) {
                versions.add(spec);
            }
            end(fault);
            return new AgentRef(current.id(), versions.size());
        }
    }

    @Override
    public AgentRef getAgent(String agentId) {
        synchronized (lock) {
            Fault fault = begin(Operation.GET_AGENT, agentId, null);
            List<AgentSpec> versions = known(agentId, 1);
            if (versions == null) {
                throw CmaException.notFound("no such agent: " + agentId);
            }
            end(fault);
            return new AgentRef(agentId, versions.size());
        }
    }

    // ================================================================ the port: sessions

    @Override
    public String createSession(SessionSpec spec) {
        synchronized (lock) {
            Fault fault = begin(Operation.CREATE_SESSION, null, spec);
            AgentSpec agent = version(spec.agent());
            environment(spec.environmentId());
            require(spec.metadata().size() <= 8, "a session takes at most 8 metadata entries");
            for (String vaultId : spec.vaultIds()) {
                vault(vaultId);
            }
            require(spec.budgetUsd() == null || spec.budgetUsd().signum() > 0, "a budget is more than nothing");
            require(spec.memory().size() <= 8, "a session takes at most 8 memory stores");
            for (SessionSpec.MemoryMount mount : spec.memory()) {
                store(mount.storeId());
            }
            String id = "sesn_" + sequence();
            sessions.put(id, new Session(id, spec, agent));
            end(fault);
            return id;
        }
    }

    @Override
    public SessionInfo getSession(String sessionId) {
        synchronized (lock) {
            Fault fault = begin(Operation.GET_SESSION, sessionId, null);
            Session session = session(sessionId);
            end(fault);
            return new SessionInfo(session.id, session.status, false, session.spec.agent(), session.spec.metadata(),
                    session.listCostCents);
        }
    }

    @Override
    public List<CmaEvent> listEvents(String sessionId, Instant createdSince) {
        synchronized (lock) {
            Fault fault = begin(Operation.LIST_EVENTS, sessionId, createdSince);
            Session session = session(sessionId);
            List<CmaEvent> found = new ArrayList<>();
            for (int i = 0; i < session.log.size(); i++) {
                if (createdSince == null || !session.createdAt.get(i).isBefore(createdSince)) {
                    found.add(session.log.get(i));
                }
            }
            end(fault);
            return found;
        }
    }

    @Override
    public EventStream openStream(String sessionId) {
        synchronized (lock) {
            Fault fault = begin(Operation.OPEN_STREAM, sessionId, null);
            Session session = session(sessionId);
            FakeStream stream = new FakeStream(session);
            session.streams.add(stream);
            end(fault);
            return stream;
        }
    }

    @Override
    public List<CmaEvent> send(String sessionId, List<Outgoing> events) {
        synchronized (lock) {
            Fault fault = begin(Operation.SEND, sessionId, List.copyOf(events));
            Session session = session(sessionId);
            check(session, events);
            List<CmaEvent> stored = new ArrayList<>();
            boolean wasWaiting = !session.awaiting.isEmpty();
            for (Outgoing event : events) {
                stored.add(accept(session, event));
            }
            if (wasWaiting && session.inTurn) {
                if (session.awaiting.isEmpty()) {
                    // every call has its answer: the session picks the turn up again
                    running(session);
                } else if (session.status == SessionInfo.Status.RUNNING) {
                    // an approved call ran, others still wait
                    idle(session, StopReason.REQUIRES_ACTION, List.copyOf(session.awaiting.keySet()));
                }
            }
            drive(session);
            end(fault);
            return stored;
        }
    }

    /** Refuses the whole request when any of its events is not acceptable; nothing is applied then. */
    private void check(Session session, List<Outgoing> events) {
        require(!events.isEmpty(), "a request needs at least one event");
        if (session.status == SessionInfo.Status.TERMINATED) {
            throw CmaException.invalid("session " + session.id + " is terminated");
        }
        Set<String> answered = new HashSet<>();
        for (Outgoing event : events) {
            switch (event) {
                case Outgoing.UserMessage message -> {
                    require(message.text() != null && !message.text().isEmpty(), "a message needs text");
                    if (session.spent) {
                        throw CmaException.invalid("session " + session.id + " has used up its budget and takes no "
                                + "further message");
                    }
                    if (!session.awaiting.isEmpty()) {
                        throw CmaException.invalid("session " + session.id + " is waiting for the answer to "
                                + session.awaiting.keySet() + "; until then it accepts only user.tool_confirmation, "
                                + "user.custom_tool_result and user.interrupt");
                    }
                }
                case Outgoing.Interrupt interrupt -> {
                }
                case Outgoing.ToolConfirmation confirmation ->
                        checkAnswer(session, confirmation.toolUseId(), false, answered);
                case Outgoing.CustomToolResult result ->
                        checkAnswer(session, result.customToolUseId(), true, answered);
            }
        }
    }

    private void checkAnswer(Session session, String eventId, boolean custom, Set<String> answered) {
        Boolean known = session.asked.get(eventId);
        if (known == null || known != custom || !answered.add(eventId)) {
            throw CmaException.invalid("no " + (custom ? "custom tool call" : "tool call that waits for permission")
                    + " with id " + eventId + " in session " + session.id);
        }
    }

    private CmaEvent accept(Session session, Outgoing outgoing) {
        Instant now = clock.get();
        switch (outgoing) {
            case Outgoing.UserMessage message -> {
                // Stored as queued. The stream shows it when the session takes it up.
                CmaEvent.UserMessage queued = new CmaEvent.UserMessage(newEventId(), null, message.text());
                session.log.add(queued);
                session.createdAt.add(now);
                session.queued.add(queued.id());
                return queued;
            }
            case Outgoing.Interrupt interrupt -> {
                CmaEvent.UserInterrupt stored = new CmaEvent.UserInterrupt(interruptsHaveIds ? newEventId() : "", now);
                if (session.inTurn) {
                    // The calls that waited get an error as their result first: nobody is going to answer them.
                    for (Waiting waiting : List.copyOf(session.awaiting.values())) {
                        emit(session, new CmaEvent.ToolResult(newEventId(), now, waiting.eventId, true, waiting.server != null));
                    }
                }
                emit(session, stored);
                if (session.inTurn) {
                    // The turn stops where it is. An interrupted turn ends like any other one. A model that
                    // was frozen was frozen in this turn, so it is free again for the next one.
                    session.inTurn = false;
                    session.held = false;
                    session.awaiting.clear();
                    session.results.clear();
                    idle(session, StopReason.END_TURN, List.of());
                }
                return stored;
            }
            case Outgoing.ToolConfirmation confirmation -> {
                CmaEvent.UserToolConfirmation stored = new CmaEvent.UserToolConfirmation(newEventId(), now,
                        confirmation.toolUseId(), confirmation.allow());
                Waiting waiting = session.awaiting.remove(confirmation.toolUseId());
                if (waiting == null) {
                    // The call no longer waits. The service takes the confirmation all the same: the call does
                    // not run, and a session that is at rest shows itself running and idle once more.
                    if (!session.inTurn) {
                        running(session);
                        idle(session, StopReason.END_TURN, List.of());
                    }
                    return stored;
                }
                emit(session, stored);
                if (confirmation.allow()) {
                    // an approved call runs at once, whether or not other calls still wait
                    running(session);
                    run(session, waiting.eventId, waiting.server, waiting.tool, waiting.input);
                } else {
                    String why = confirmation.denyMessage() != null ? confirmation.denyMessage()
                            : "Permission to use " + waiting.tool + " has been denied.";
                    result(session, waiting.eventId, waiting.server, waiting.tool, ToolOutcome.failed(why));
                }
                return stored;
            }
            case Outgoing.CustomToolResult result -> {
                CmaEvent.UserCustomToolResult stored =
                        new CmaEvent.UserCustomToolResult(newEventId(), now, result.customToolUseId());
                Waiting waiting = session.awaiting.remove(result.customToolUseId());
                if (waiting == null) {
                    // The call no longer waits. The service takes the result all the same, and nothing comes of it.
                    return stored;
                }
                emit(session, stored);
                session.results.add(new ToolOutcome(waiting.eventId, null, waiting.tool, result.text(), result.error()));
                return stored;
            }
        }
    }

    // ================================================================ credentials

    @Override
    public String createVault(String displayName, Map<String, String> metadata) {
        synchronized (lock) {
            Fault fault = begin(Operation.CREATE_VAULT, null, displayName);
            require(displayName != null && !displayName.isBlank(), "a vault needs a display name");
            String id = "vlt_" + sequence();
            vaults.put(id, new Vault(displayName, metadata == null ? Map.of() : Map.copyOf(metadata), new LinkedHashMap<>()));
            end(fault);
            return id;
        }
    }

    @Override
    public String createCredential(String vaultId, McpCredential credential) {
        synchronized (lock) {
            Fault fault = begin(Operation.CREATE_CREDENTIAL, vaultId, credential.mcpServerUrl());
            Vault vault = vault(vaultId);
            require(credential.mcpServerUrl() != null && credential.mcpServerUrl().startsWith("https://"),
                    "an MCP credential needs the server's https URL");
            String key = dev.agentflow.agent.cma.McpUrls.normalised(credential.mcpServerUrl());
            List<StoredCredential> active = vault.credentials().values().stream().filter(stored -> !stored.archived()).toList();
            if (active.stream().anyMatch(stored -> dev.agentflow.agent.cma.McpUrls.normalised(stored.mcpServerUrl()).equals(key))) {
                throw CmaException.conflict("vault " + vaultId + " has an active credential for " + credential.mcpServerUrl() + " already");
            }
            require(active.size() < MAX_CREDENTIALS_PER_VAULT, "a vault holds at most " + MAX_CREDENTIALS_PER_VAULT + " active credentials");
            String id = "vcrd_" + sequence();
            String token = credential.bearerToken() != null ? credential.bearerToken() : credential.oauth().accessToken();
            vault.credentials().put(id, new StoredCredential(id, credential.mcpServerUrl(), token, false));
            end(fault);
            return id;
        }
    }

    @Override
    public void updateCredential(String vaultId, String credentialId, String bearerToken) {
        synchronized (lock) {
            Fault fault = begin(Operation.UPDATE_CREDENTIAL, credentialId, null);
            StoredCredential stored = credential(vaultId, credentialId);
            require(!stored.archived(), "credential " + credentialId + " is archived");
            require(bearerToken != null && !bearerToken.isEmpty(), "a token is required");
            vault(vaultId).credentials().put(credentialId, new StoredCredential(credentialId, stored.mcpServerUrl(), bearerToken, false));
            end(fault);
        }
    }

    @Override
    public void archiveCredential(String vaultId, String credentialId) {
        synchronized (lock) {
            Fault fault = begin(Operation.ARCHIVE_CREDENTIAL, credentialId, null);
            StoredCredential stored = credential(vaultId, credentialId);
            vault(vaultId).credentials().put(credentialId, new StoredCredential(credentialId, stored.mcpServerUrl(), null, true));
            end(fault);
        }
    }

    @Override
    public List<McpCredential.Stored> listCredentials(String vaultId) {
        synchronized (lock) {
            Fault fault = begin(Operation.LIST_CREDENTIALS, vaultId, null);
            List<McpCredential.Stored> list = vault(vaultId).credentials().values().stream().filter(stored -> !stored.archived())
                    .map(stored -> new McpCredential.Stored(stored.id(), stored.mcpServerUrl(), false)).toList();
            end(fault);
            return list;
        }
    }

    @Override
    public String createMemoryStore(String name, String description, Map<String, String> metadata) {
        synchronized (lock) {
            Fault fault = begin(Operation.CREATE_MEMORY_STORE, null, name);
            require(name != null && !name.isBlank(), "a memory store needs a name");
            String id = "memstore_" + sequence();
            memoryStores.put(id, new Store(name));
            end(fault);
            return id;
        }
    }

    @Override
    public List<Memory> listMemories(String storeId) {
        synchronized (lock) {
            Fault fault = begin(Operation.LIST_MEMORIES, storeId, null);
            List<Memory> list = store(storeId).memories.values().stream()
                    .sorted(java.util.Comparator.comparing(Memory::path)).toList();
            end(fault);
            return list;
        }
    }

    @Override
    public Memory getMemory(String storeId, String memoryId) {
        synchronized (lock) {
            Fault fault = begin(Operation.GET_MEMORY, storeId, memoryId);
            Memory memory = memory(store(storeId), memoryId);
            end(fault);
            return memory;
        }
    }

    @Override
    public Memory createMemory(String storeId, String path, String content) {
        synchronized (lock) {
            Fault fault = begin(Operation.CREATE_MEMORY, storeId, path);
            Store store = store(storeId);
            requireMemory(path, content);
            Memory memory = write(store, null, path, content, null);
            end(fault);
            return memory;
        }
    }

    @Override
    public Memory updateMemory(String storeId, String memoryId, String path, String content, String expectedSha256) {
        synchronized (lock) {
            Fault fault = begin(Operation.UPDATE_MEMORY, storeId, memoryId);
            Store store = store(storeId);
            Memory memory = memory(store, memoryId);
            if (expectedSha256 != null && !expectedSha256.equals(memory.sha256())) {
                throw CmaException.conflict(CmaException.CHANGED_MEANWHILE,
                        "the memory's content is not the one the change was meant for");
            }
            String to = path == null ? memory.path() : path;
            String holding = content == null ? memory.content() : content;
            requireMemory(to, holding);
            Memory changed = write(store, memory, to, holding, null);
            end(fault);
            return changed;
        }
    }

    @Override
    public void deleteMemory(String storeId, String memoryId) {
        synchronized (lock) {
            Fault fault = begin(Operation.DELETE_MEMORY, storeId, memoryId);
            Store store = store(storeId);
            delete(store, memory(store, memoryId), null);
            end(fault);
        }
    }

    @Override
    public List<MemoryVersion> listMemoryVersions(String storeId, String memoryId, String sessionId, Instant createdSince) {
        synchronized (lock) {
            Fault fault = begin(Operation.LIST_MEMORY_VERSIONS, storeId, memoryId);
            List<MemoryVersion> list = new ArrayList<>();
            for (StoredVersion stored : store(storeId).versions.reversed()) {
                MemoryVersion version = stored.version();
                if ((memoryId == null || memoryId.equals(version.memoryId()))
                        && (sessionId == null || sessionId.equals(version.sessionId()))
                        && (createdSince == null || !version.createdAt().isBefore(createdSince))) {
                    list.add(version);
                }
            }
            end(fault);
            return list;
        }
    }

    @Override
    public void redactMemoryVersion(String storeId, String versionId) {
        synchronized (lock) {
            Fault fault = begin(Operation.REDACT_MEMORY_VERSION, storeId, versionId);
            List<StoredVersion> versions = store(storeId).versions;
            int at = -1;
            for (int i = 0; i < versions.size(); i++) {
                if (versions.get(i).version().id().equals(versionId)) {
                    at = i;
                }
            }
            if (at < 0) {
                throw CmaException.notFound("no memory version " + versionId);
            }
            MemoryVersion version = versions.get(at).version();
            versions.set(at, new StoredVersion(new MemoryVersion(version.id(), version.memoryId(), version.operation(), null,
                    version.sessionId(), version.createdAt(), true), null));
            end(fault);
        }
    }

    @Override
    public void deleteMemoryStore(String storeId) {
        synchronized (lock) {
            Fault fault = begin(Operation.DELETE_MEMORY_STORE, storeId, null);
            if (memoryStores.remove(storeId) == null) {
                throw CmaException.notFound("no memory store " + storeId);
            }
            end(fault);
        }
    }

    @Override
    public void deleteVault(String vaultId) {
        synchronized (lock) {
            Fault fault = begin(Operation.DELETE_VAULT, vaultId, null);
            if (vaults.remove(vaultId) == null) {
                throw CmaException.notFound("no vault " + vaultId);
            }
            end(fault);
        }
    }

    @Override
    public void deleteSession(String sessionId) {
        synchronized (lock) {
            Fault fault = begin(Operation.DELETE_SESSION, sessionId, null);
            Session session = sessions.get(sessionId);
            if (session == null) {
                throw CmaException.notFound("no session " + sessionId);
            }
            if (session.status == SessionInfo.Status.RUNNING) {
                throw CmaException.invalid("session " + sessionId + " is running: interrupt it first");
            }
            session.streams.forEach(FakeStream::drop);
            sessions.remove(sessionId);
            deleted.add(sessionId);
            end(fault);
        }
    }

    /** The sessions that were deleted, in the order they were. For tests. */
    public List<String> deletedSessions() {
        synchronized (lock) {
            return List.copyOf(deleted);
        }
    }

    /** The name of every memory store, by id, in the order they were made. For tests. */
    public Map<String, String> memoryStores() {
        synchronized (lock) {
            Map<String, String> names = new LinkedHashMap<>();
            memoryStores.forEach((id, store) -> names.put(id, store.name));
            return names;
        }
    }

    /** What a memory store holds now, in the order of the paths. For tests. */
    public List<Memory> memoriesIn(String storeId) {
        synchronized (lock) {
            return store(storeId).memories.values().stream().sorted(java.util.Comparator.comparing(Memory::path)).toList();
        }
    }

    /** Every version a memory store has kept, oldest first, with what each held; {@code null} where there is nothing. For tests. */
    public List<StoredVersion> versionsIn(String storeId) {
        synchronized (lock) {
            return List.copyOf(store(storeId).versions);
        }
    }

    /**
     * Where a session finds a memory store in its sandbox: {@code /mnt/memory/} and a directory
     * named after the store.
     */
    public static String mountOf(String storeName) {
        String dir = storeName.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9._-]+", "-").replaceAll("^-+|-+$", "");
        return MOUNTS + (dir.isEmpty() ? "store" : dir);
    }

    /** A version of a memory, with the content it held; {@code null} for a deletion or once redacted. */
    public record StoredVersion(MemoryVersion version, String content) {
    }

    /** Where the memory stores of a session are, in its sandbox. */
    public static final String MOUNTS = "/mnt/memory/";

    private static final int MEMORY_BYTES = 100 * 1024;

    private Store store(String id) {
        Store store = memoryStores.get(id);
        if (store == null && forgotten != null) {
            store = new Store("made before a restart");
            memoryStores.put(id, store);
        }
        if (store == null) {
            throw CmaException.notFound("no memory store " + id);
        }
        return store;
    }

    private static Memory memory(Store store, String memoryId) {
        Memory memory = store.memories.get(memoryId);
        if (memory == null) {
            throw CmaException.notFound("no memory " + memoryId);
        }
        return memory;
    }

    private void requireMemory(String path, String content) {
        require(path != null && path.startsWith("/") && !path.endsWith("/") && !path.contains("//"),
                "a memory's path starts with / and names a file: " + path);
        require(content != null && content.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= MEMORY_BYTES,
                "a memory holds at most 100KB");
    }

    /** Puts content at a path, as a new memory or a change of {@code existing}, and keeps the version. */
    private Memory write(Store store, Memory existing, String path, String content, String sessionId) {
        for (Memory other : store.memories.values()) {
            if (other.path().equals(path) && (existing == null || !other.id().equals(existing.id()))) {
                throw CmaException.conflict(CmaException.PATH_TAKEN, "memory " + other.id() + " is at " + path);
            }
        }
        Instant now = clock.get();
        String id = existing == null ? "mem_" + sequence() : existing.id();
        Memory memory = new Memory(id, path, content, sha256(content),
                content.getBytes(java.nio.charset.StandardCharsets.UTF_8).length, existing == null ? now : existing.createdAt(), now);
        store.memories.put(id, memory);
        store.versions.add(new StoredVersion(new MemoryVersion("memver_" + sequence(), id,
                existing == null ? MemoryVersion.Operation.CREATED : MemoryVersion.Operation.MODIFIED, path, sessionId, now, false),
                content));
        return memory;
    }

    private void delete(Store store, Memory memory, String sessionId) {
        store.memories.remove(memory.id());
        store.versions.add(new StoredVersion(new MemoryVersion("memver_" + sequence(), memory.id(),
                MemoryVersion.Operation.DELETED, memory.path(), sessionId, clock.get(), false), null));
    }

    static String sha256(String content) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * A built-in tool call on a file of a mounted memory store, done as the platform does it: the
     * store changes with what the agent writes there. {@code null} when the call is not about a
     * memory: {@code read}, {@code write} and {@code edit} of a file under {@link #MOUNTS}, and
     * {@code bash} with nothing but {@code rm} of one.
     */
    private ToolOutcome onMemory(Session session, String tool, JsonNode input) {
        String file = switch (tool) {
            case "read", "write", "edit" -> input.path("file_path").asString(null);
            case "bash" -> {
                java.util.regex.Matcher rm = java.util.regex.Pattern.compile("rm (?:-f )?(\\S+)").matcher(input.path("command").asString("").trim());
                yield rm.matches() ? rm.group(1) : null;
            }
            default -> null;
        };
        if (file == null || !file.startsWith(MOUNTS)) {
            return null;
        }
        SessionSpec.MemoryMount mount = null;
        String path = null;
        for (SessionSpec.MemoryMount candidate : session.spec.memory()) {
            String dir = mountOf(store(candidate.storeId()).name);
            if (file.startsWith(dir + "/")) {
                mount = candidate;
                path = file.substring(dir.length());
            }
        }
        if (mount == null) {
            return ToolOutcome.failed("No such file or directory: " + file);
        }
        Store store = store(mount.storeId());
        String at = path;
        Memory existing = store.memories.values().stream().filter(memory -> memory.path().equals(at)).findFirst().orElse(null);
        if (tool.equals("read")) {
            return existing == null ? ToolOutcome.failed("No such file or directory: " + file) : ToolOutcome.ok(existing.content());
        }
        if (mount.readOnly()) {
            return ToolOutcome.failed("Read-only file system: " + file);
        }
        switch (tool) {
            case "write" -> write(store, existing, path, input.path("content").asString(""), session.id);
            case "edit" -> {
                String old = input.path("old_string").asString("");
                if (existing == null || old.isEmpty() || !existing.content().contains(old)) {
                    return ToolOutcome.failed("The text to replace was not found in " + file);
                }
                write(store, existing, path, existing.content().replace(old, input.path("new_string").asString("")), session.id);
            }
            default -> {
                if (existing == null) {
                    return ToolOutcome.failed("No such file or directory: " + file);
                }
                delete(store, existing, session.id);
            }
        }
        return ToolOutcome.ok("ok");
    }

    /** A memory store of this platform: its memories by id, and every version of them, oldest first. */
    private static final class Store {
        final String name;
        final Map<String, Memory> memories = new LinkedHashMap<>();
        final List<StoredVersion> versions = new ArrayList<>();

        Store(String name) {
            this.name = name;
        }
    }

    /** Every credential of a vault, archived ones included, with its secret. For tests. */
    public List<StoredCredential> credentialsIn(String vaultId) {
        synchronized (lock) {
            return List.copyOf(vault(vaultId).credentials().values());
        }
    }

    /** Every vault, in the order they were made. For tests. */
    public List<String> vaultIds() {
        synchronized (lock) {
            return List.copyOf(vaults.keySet());
        }
    }

    /** The token the session's vaults have for the agent's server {@code server}: the first vault that has one wins. */
    private String credentialFor(Session session, String server) {
        String url = session.agent.mcpServers().stream().filter(candidate -> candidate.name().equals(server))
                .map(AgentSpec.McpServer::url).findFirst().orElse(null);
        if (url == null) {
            return null;
        }
        for (String vaultId : session.spec.vaultIds()) {
            Vault vault = vaults.get(vaultId);
            if (vault == null) {
                continue;
            }
            for (StoredCredential stored : vault.credentials().values()) {
                if (!stored.archived() && dev.agentflow.agent.cma.McpUrls.normalised(stored.mcpServerUrl()).equals(dev.agentflow.agent.cma.McpUrls.normalised(url))) {
                    return stored.token();
                }
            }
        }
        return null;
    }

    private Vault vault(String vaultId) {
        Vault vault = vaults.get(vaultId);
        if (vault == null && forgotten != null && vaultId != null) {
            vault = new Vault("made before a restart", Map.of(), new LinkedHashMap<>());
            vaults.put(vaultId, vault);
        }
        if (vault == null) {
            throw CmaException.notFound("no vault " + vaultId);
        }
        return vault;
    }

    private StoredCredential credential(String vaultId, String credentialId) {
        StoredCredential stored = vault(vaultId).credentials().get(credentialId);
        if (stored == null && forgotten != null && credentialId != null) {
            // Its server is not known any more; an address that matches no server stands in for it.
            stored = new StoredCredential(credentialId, "https://made-before-a-restart.invalid/", null, false);
            vault(vaultId).credentials().put(credentialId, stored);
        }
        if (stored == null) {
            throw CmaException.notFound("no credential " + credentialId + " in vault " + vaultId);
        }
        return stored;
    }

    // ================================================================ the engine

    /** Advances a session as far as it can go: until it waits for the caller, is frozen, or has nothing to do. */
    private void drive(Session session) {
        while (session.status != SessionInfo.Status.TERMINATED && session.awaiting.isEmpty()) {
            if (!session.inTurn) {
                String next = session.queued.poll();
                if (next == null) {
                    return;
                }
                running(session);
                session.turnMessage = processed(session, next);
                session.inTurn = true;
                session.step = 0;
                session.results.clear();
            }
            if (session.held) {
                return;
            }
            if (session.step >= MAX_STEPS_PER_TURN) {
                throw new IllegalStateException("the script made " + MAX_STEPS_PER_TURN
                        + " steps in one turn of session " + session.id + " without ending it");
            }
            ModelStep step = brain.next(new ModelContext(session.id, session.agent, session.spec.metadata(),
                    session.turnMessage, session.step, List.copyOf(session.results), List.copyOf(session.log), mounted(session)));
            session.step++;
            session.results.clear();
            if (session.status == SessionInfo.Status.TERMINATED) {
                // the script ended the session from inside its step, as an unrecoverable error would
                return;
            }
            for (ModelStep.Block block : step.blocks()) {
                perform(session, block);
            }
            emit(session, new CmaEvent.ModelUsage(newEventId(), clock.get(), usage[0], usage[1], usage[2], usage[3]));
            session.listCostCents += centsPerRequest;
            if (step.stop().isPresent()) {
                // The turn is over whatever it had begun; calls that wait are not going to be asked about again.
                session.inTurn = false;
                session.awaiting.clear();
                session.results.clear();
                session.spent |= step.stop().get() == StopReason.BUDGET_REACHED;
                idle(session, step.stop().get(), List.of());
            } else if (!session.awaiting.isEmpty()) {
                idle(session, StopReason.REQUIRES_ACTION, List.copyOf(session.awaiting.keySet()));
            } else if (!step.callsTools()) {
                session.inTurn = false;
                idle(session, StopReason.END_TURN, List.of());
            }
        }
    }

    private void perform(Session session, ModelStep.Block block) {
        Instant now = clock.get();
        switch (block) {
            case ModelStep.Text text -> emit(session, new CmaEvent.AgentMessage(newEventId(), now, text.text()));
            case ModelStep.Stop stop -> {
            }
            case ModelStep.Compact compact -> emit(session, new CmaEvent.Compacted(newEventId(), now));
            case ModelStep.Custom call -> {
                if (session.agent.customTools().stream().noneMatch(tool -> tool.name().equals(call.name()))) {
                    throw new IllegalStateException("the script calls the custom tool " + call.name()
                            + ", which the agent of session " + session.id + " does not have");
                }
                String id = newEventId();
                emit(session, new CmaEvent.CustomToolUse(id, now, call.name(), call.input()));
                session.awaiting.put(id, new Waiting(id, true, null, call.name(), call.input()));
                session.asked.put(id, true);
            }
            case ModelStep.Mcp call -> platformCall(session, call.server(), call.name(), call.input(),
                    session.agent.mcpServers().stream().filter(server -> server.name().equals(call.server()))
                            .map(server -> server.policyOf(call.name())).findFirst().orElse(null));
            case ModelStep.Builtin call -> platformCall(session, null, call.name(), call.input(),
                    session.agent.sandbox() == null || !enabled(session.agent.sandbox(), call.name())
                            ? null : session.agent.sandbox().policy());
        }
    }

    /** The memory stores of the session, as its agent finds them in its sandbox now. */
    private List<ModelContext.Mounted> mounted(Session session) {
        List<ModelContext.Mounted> mounted = new ArrayList<>();
        for (SessionSpec.MemoryMount mount : session.spec.memory()) {
            Store store = store(mount.storeId());
            Map<String, String> files = new java.util.TreeMap<>();
            store.memories.values().forEach(memory -> files.put(memory.path(), memory.content()));
            mounted.add(new ModelContext.Mounted(mountOf(store.name), mount.readOnly(), files));
        }
        return mounted;
    }

    private static boolean enabled(AgentSpec.Sandbox sandbox, String tool) {
        return switch (tool) {
            case "web_search" -> sandbox.webSearch();
            case "web_fetch" -> sandbox.webFetch();
            default -> BUILT_IN_TOOLS.contains(tool);
        };
    }

    /** @param policy the policy that applies to the tool; {@code null} when the agent does not have it */
    private void platformCall(Session session, String server, String tool, JsonNode input, ToolPolicy policy) {
        Permission permission = policy == null ? Permission.DENY : switch (policy) {
            case ALWAYS_ALLOW -> Permission.ALLOW;
            case ALWAYS_ASK -> Permission.ASK;
            case AUTO -> autoJudge.judge(server, tool, input);
        };
        String id = newEventId();
        emit(session, new CmaEvent.ToolUse(id, clock.get(), tool, server, input, permission));
        switch (permission) {
            case ALLOW -> run(session, id, server, tool, input);
            case ASK -> {
                session.awaiting.put(id, new Waiting(id, false, server, tool, input));
                session.asked.put(id, false);
            }
            case DENY -> result(session, id, server, tool,
                    ToolOutcome.failed("Permission to use " + tool + " has been denied."));
        }
    }

    private void run(Session session, String eventId, String server, String tool, JsonNode input) {
        executions.add(new Execution(session.id, server, tool, input, server == null ? null : credentialFor(session, server)));
        ToolOutcome onMemory = server == null ? onMemory(session, tool, input) : null;
        Function<JsonNode, ToolOutcome> behaviour = platformTools.get(toolKey(server, tool));
        result(session, eventId, server, tool,
                onMemory != null ? onMemory : behaviour == null ? ToolOutcome.ok("ok") : behaviour.apply(input));
    }

    private void result(Session session, String eventId, String server, String tool, ToolOutcome outcome) {
        emit(session, new CmaEvent.ToolResult(newEventId(), clock.get(), eventId, outcome.error(), server != null));
        session.results.add(outcome.of(eventId, server, tool));
    }

    private void running(Session session) {
        if (session.status != SessionInfo.Status.RUNNING) {
            session.status = SessionInfo.Status.RUNNING;
            emit(session, new CmaEvent.Running(newEventId(), clock.get()));
        }
    }

    private void idle(Session session, StopReason reason, List<String> awaiting) {
        session.status = SessionInfo.Status.IDLE;
        emit(session, new CmaEvent.Idle(newEventId(), clock.get(), reason, awaiting));
    }

    /**
     * Stamps a queued message as processed. The stream shows it now, for the first time. The stored
     * list shows it once, at the place where it was taken up: after the session said that it runs.
     */
    private String processed(Session session, String eventId) {
        for (int i = 0; i < session.log.size(); i++) {
            if (session.log.get(i) instanceof CmaEvent.UserMessage message && message.id().equals(eventId)) {
                session.log.remove(i);
                session.createdAt.remove(i);
                emit(session, new CmaEvent.UserMessage(eventId, clock.get(), message.text()));
                return message.text();
            }
        }
        throw new IllegalStateException("queued message " + eventId + " is not in the log");
    }

    private void emit(Session session, CmaEvent event) {
        session.log.add(event);
        // an event that is processed at once was created at that same moment; a queued one, now
        session.createdAt.add(event.processedAt() != null ? event.processedAt() : clock.get());
        session.streams.forEach(stream -> stream.offer(event));
    }

    // ================================================================ helpers

    private Fault begin(Operation operation, String target, Object argument) {
        calls.add(new Call(operation, target, argument));
        Deque<Runnable> actions = during.get(operation);
        Runnable action = actions == null ? null : actions.poll();
        if (action != null) {
            action.run();
        }
        Deque<Fault> pending = faults.get(operation);
        Fault fault = pending == null ? null : pending.poll();
        if (fault != null && !fault.afterEffect) {
            throw fault.error;
        }
        return fault;
    }

    private static void end(Fault fault) {
        if (fault != null) {
            throw fault.error;
        }
    }

    private Session session(String sessionId) {
        Session session = sessions.get(sessionId);
        if (session == null) {
            throw CmaException.notFound("no such session: " + sessionId);
        }
        return session;
    }

    private EnvironmentSpec environment(String environmentId) {
        EnvironmentSpec environment = environments.get(environmentId);
        if (environment == null && forgotten != null && environmentId != null) {
            environment = new EnvironmentSpec("made before a restart", null, List.of(), true, true, Map.of());
            environments.put(environmentId, environment);
        }
        if (environment == null) {
            throw CmaException.notFound("no such environment: " + environmentId);
        }
        return environment;
    }

    /** The versions of an agent. One that a restart made this platform forget comes back, at {@code version}, if it can. */
    private List<AgentSpec> known(String agentId, int version) {
        List<AgentSpec> versions = agents.get(agentId);
        if (versions != null || forgotten == null || version < 1) {
            return versions;
        }
        Optional<AgentSpec> spec = forgotten.apply(agentId);
        if (spec.isEmpty()) {
            return null;
        }
        versions = new ArrayList<>(Collections.nCopies(version, spec.get()));
        agents.put(agentId, versions);
        return versions;
    }

    private AgentSpec version(AgentRef agent) {
        List<AgentSpec> versions = known(agent.id(), agent.version());
        if (versions == null || agent.version() < 1 || agent.version() > versions.size()) {
            throw CmaException.notFound("no such agent version: " + agent);
        }
        return versions.get(agent.version() - 1);
    }

    /** The limits the service documents, so that a configuration it would refuse is refused here too. */
    private static void validate(AgentSpec spec) {
        require(spec.name() != null && !spec.name().isEmpty() && spec.name().length() <= 256,
                "an agent's name has 1 to 256 characters");
        require(spec.model() != null && !spec.model().isBlank(), "an agent needs a model");
        require(spec.system() == null || spec.system().length() <= 100_000,
                "an agent's system prompt has at most 100,000 characters");
        require(spec.description() == null || spec.description().length() <= 2048,
                "an agent's description has at most 2048 characters");
        require(spec.metadata().size() <= 16, "an agent takes at most 16 metadata entries");
        spec.metadata().forEach((key, value) -> require(key.length() <= 64 && value.length() <= 512,
                "an agent's metadata keys have at most 64 characters and its values at most 512"));
        require(spec.mcpServers().size() <= 20, "an agent takes at most 20 MCP servers");
        Set<String> servers = new HashSet<>();
        for (AgentSpec.McpServer server : spec.mcpServers()) {
            require(servers.add(server.name()), "MCP server names are unique: " + server.name());
            require(server.url() != null && server.url().startsWith("https://"), "an MCP server needs an https URL");
        }
        Set<String> tools = new HashSet<>();
        for (AgentSpec.CustomTool tool : spec.customTools()) {
            require(tools.add(tool.name()), "custom tool names are unique: " + tool.name());
            require(!tool.name().startsWith("mcp__") && !tool.name().startsWith("ant__")
                            && !BUILT_IN_TOOLS.contains(tool.name()),
                    "a custom tool's name cannot start with mcp__ or ant__ or be a built-in tool's name: " + tool.name());
            require(tool.inputSchema() != null && "object".equals(tool.inputSchema().path("type").asString("")),
                    "a custom tool needs an input schema of type object: " + tool.name());
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw CmaException.invalid(message);
        }
    }

    private static String toolKey(String server, String tool) {
        return (server == null ? "" : server) + "/" + tool;
    }

    private String sequence() {
        return String.format("%06d", nextId++);
    }

    private String newEventId() {
        return "sevt_" + sequence();
    }

    private record Fault(CmaException error, boolean afterEffect) {
    }

    /** A call that waits for the caller: a custom tool call, or a platform call that needs permission. */
    private record Waiting(String eventId, boolean custom, String server, String tool, JsonNode input) {
    }

    private static final class Session {
        final String id;
        final SessionSpec spec;
        final AgentSpec agent;
        final List<CmaEvent> log = new ArrayList<>();
        final List<Instant> createdAt = new ArrayList<>();
        final Deque<String> queued = new ArrayDeque<>();
        final Map<String, Waiting> awaiting = new LinkedHashMap<>();
        /** Every call that ever waited for an answer, and whether it was a custom tool's. */
        final Map<String, Boolean> asked = new HashMap<>();
        final List<ToolOutcome> results = new ArrayList<>();
        final List<FakeStream> streams = new ArrayList<>();
        SessionInfo.Status status = SessionInfo.Status.IDLE;
        boolean inTurn;
        boolean held;
        /** The session's budget is used up: it takes no further message. */
        boolean spent;
        /** What the session has cost so far, in cents. */
        long listCostCents;
        int step;
        String turnMessage;

        Session(String id, SessionSpec spec, AgentSpec agent) {
            this.id = id;
            this.spec = spec;
            this.agent = agent;
        }
    }

    private final class FakeStream implements EventStream {

        private static final Object DROPPED = new Object();

        private final Session session;
        private final LinkedBlockingQueue<Object> queue = new LinkedBlockingQueue<>();
        private volatile boolean closed;

        FakeStream(Session session) {
            this.session = session;
        }

        void offer(CmaEvent event) {
            queue.add(event);
        }

        void drop() {
            queue.add(DROPPED);
        }

        @Override
        public Optional<CmaEvent> poll(Duration timeout) {
            if (closed) {
                throw CmaException.connection("the stream is closed", null);
            }
            Object next;
            try {
                next = queue.poll(timeout.toNanos(), TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw CmaException.connection("interrupted while waiting for an event", e);
            }
            if (next == DROPPED) {
                closed = true;
                throw CmaException.connection("the stream of session " + session.id + " was lost", null);
            }
            return Optional.ofNullable((CmaEvent) next);
        }

        @Override
        public void close() {
            closed = true;
            synchronized (lock) {
                session.streams.remove(this);
            }
        }
    }
}
