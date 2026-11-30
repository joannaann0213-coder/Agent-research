package dev.agentflow.agent.cma;

import static dev.agentflow.agent.cma.fake.ModelStep.builtin;
import static dev.agentflow.agent.cma.fake.ModelStep.custom;
import static dev.agentflow.agent.cma.fake.ModelStep.mcp;
import static dev.agentflow.agent.cma.fake.ModelStep.say;
import static dev.agentflow.agent.cma.fake.ModelStep.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.agentflow.agent.cma.AgentSpec.ToolPolicy;
import dev.agentflow.agent.cma.CmaEvent.Permission;
import dev.agentflow.agent.cma.CmaEvent.StopReason;
import dev.agentflow.agent.cma.fake.FakeBrains;
import dev.agentflow.agent.cma.fake.FakeManagedAgents;
import dev.agentflow.agent.cma.fake.FakeManagedAgents.Operation;
import dev.agentflow.agent.cma.fake.ModelStep;
import dev.agentflow.agent.cma.fake.ToolOutcome;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the agent service relies on from {@link ManagedAgents}, whichever implementation is behind
 * it. The suite runs twice: on the in-process fake, and on the SDK adapter talking HTTP to a stub
 * that answers in the API's wire format with the same fake behind it. A test scripts the fake and
 * observes through {@link #cma}.
 */
abstract class ManagedAgentsContract {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration WAIT = Duration.ofSeconds(10);

    /** A clock that moves a millisecond on every reading, so that event order and time order agree. */
    private final AtomicLong tick = new AtomicLong();

    protected FakeManagedAgents fake;
    protected ManagedAgents cma;
    private final List<EventStream> open = new ArrayList<>();

    /** The implementation under test, backed by {@code fake}. */
    protected abstract ManagedAgents connect(FakeManagedAgents fake);

    @BeforeEach
    void connect() {
        fake = new FakeManagedAgents(() -> Instant.parse("2026-11-20T10:00:00Z").plusMillis(tick.incrementAndGet()));
        cma = connect(fake);
    }

    @AfterEach
    void closeStreams() {
        open.forEach(EventStream::close);
    }

    // ================================================================ set-up

    @Test
    void anAgentIsCreatedWithEverythingTheSpecificationSays() {
        AgentSpec spec = new AgentSpec("Support assistant", "Answers customers", "claude-opus-5-5", "high",
                "You are a support assistant.", new AgentSpec.Sandbox(ToolPolicy.AUTO, false, true),
                List.of(new AgentSpec.McpServer("tickets", "https://mcp.example.com/tickets", ToolPolicy.ALWAYS_ASK),
                        new AgentSpec.McpServer("wiki", "https://mcp.example.com/wiki", ToolPolicy.ALWAYS_ALLOW)),
                List.of(new AgentSpec.CustomTool("notify_user", "Sends the user a notification.", schema("""
                        {"type": "object", "properties": {"text": {"type": "string", "description": "What to say"},
                         "urgent": {"type": "boolean"}}, "required": ["text"], "additionalProperties": false}"""))),
                Map.of("app", "acme", "profile", "support"));

        AgentRef agent = cma.createAgent(spec);

        assertThat(agent.id()).isNotBlank();
        assertThat(agent.version()).isEqualTo(1);
        assertThat(fake.agentSpec(agent)).isEqualTo(spec);
    }

    @Test
    void anAgentWithoutToolsServersOrOptionalFieldsIsFine() {
        AgentSpec bare = new AgentSpec("Bare", null, "claude-opus-5-5", null, null, null, null, null, null);

        assertThat(fake.agentSpec(cma.createAgent(bare))).isEqualTo(bare);
    }

    @Test
    void anUpdateMakesANewVersion_onlyWhenSomethingChanged_andOnlyFromTheCurrentVersion() {
        AgentSpec first = chatAgent();
        AgentRef v1 = cma.createAgent(first);

        AgentRef same = cma.updateAgent(v1, first);
        assertThat(same).isEqualTo(v1);

        AgentSpec second = new AgentSpec(first.name(), null, first.model(), "low", "Be brief.", null, List.of(),
                List.of(), Map.of());
        AgentRef v2 = cma.updateAgent(v1, second);
        assertThat(v2).isEqualTo(new AgentRef(v1.id(), 2));
        assertThat(fake.agentSpec(v2)).isEqualTo(second);
        assertThat(fake.agentSpec(v1)).as("the old version is untouched").isEqualTo(first);

        CmaException stale = catchThrowableOfType(CmaException.class, () -> cma.updateAgent(v1, first));
        assertThat(stale.kind()).isEqualTo(CmaException.Kind.CONFLICT);
        assertThat(stale.retryable()).isFalse();

        assertThat(cma.getAgent(v1.id())).as("the current version, to start the next update from").isEqualTo(v2);
        assertThat(cma.updateAgent(cma.getAgent(v1.id()), first)).isEqualTo(new AgentRef(v1.id(), 3));
        assertThat(kindOf(() -> cma.getAgent("agent_nope"))).isEqualTo(CmaException.Kind.NOT_FOUND);
    }

    @Test
    void anEnvironmentKeepsItsNetworkRules() {
        EnvironmentSpec limited = new EnvironmentSpec("acme", "Containers of app acme",
                List.of("api.example.com", "files.example.com"), true, false, Map.of("app", "acme"));
        String id = cma.createEnvironment(limited);
        assertThat(fake.environmentSpec(id)).isEqualTo(limited);

        EnvironmentSpec open = new EnvironmentSpec("acme", "Containers of app acme", null, false, false, Map.of("app", "acme"));
        cma.updateEnvironment(id, open);
        assertThat(fake.environmentSpec(id).unrestricted()).isTrue();

        assertThat(fake.environmentSpec(cma.createEnvironment(
                new EnvironmentSpec("closed", null, List.of(), false, false, null))).allowedHosts()).isEmpty();
    }

    @Test
    void aSessionStartsIdle_pinnedToItsAgentVersion_andDoesNothingUntilAnEventIsSent() {
        AgentRef v1 = cma.createAgent(chatAgent());
        cma.updateAgent(v1, new AgentSpec("Chat", null, "claude-opus-5-5", null, "Changed.", null, null, null, null));
        String environment = cma.createEnvironment(new EnvironmentSpec("env", null, null, false, false, null));

        String vault = cma.createVault("acme", Map.of());
        String session = cma.createSession(new SessionSpec(v1, environment, "conversation c1",
                Map.of("app", "acme", "user", "u42"), List.of(vault)));

        SessionInfo info = cma.getSession(session);
        assertThat(info.status()).isEqualTo(SessionInfo.Status.IDLE);
        assertThat(info.usable()).isTrue();
        assertThat(info.agent()).isEqualTo(v1);
        assertThat(info.metadata()).containsEntry("app", "acme").containsEntry("user", "u42");
        assertThat(fake.sessionSpec(session).vaultIds()).containsExactly(vault);
        assertThat(fake.sessionSpec(session).title()).isEqualTo("conversation c1");
        assertThat(cma.listEvents(session, null)).isEmpty();
    }

    @Test
    void whatDoesNotExistIsNotFound() {
        assertThat(kindOf(() -> cma.getSession("sesn_nope"))).isEqualTo(CmaException.Kind.NOT_FOUND);
        assertThat(kindOf(() -> cma.listEvents("sesn_nope", null))).isEqualTo(CmaException.Kind.NOT_FOUND);
        assertThat(kindOf(() -> cma.send("sesn_nope", List.of(new Outgoing.UserMessage("hi")))))
                .isEqualTo(CmaException.Kind.NOT_FOUND);
        assertThat(kindOf(() -> cma.openStream("sesn_nope"))).isEqualTo(CmaException.Kind.NOT_FOUND);
        assertThat(kindOf(() -> cma.createSession(new SessionSpec(new AgentRef("agent_nope", 1), "env_nope", null, null, null))))
                .isEqualTo(CmaException.Kind.NOT_FOUND);
    }

    // ================================================================ a turn

    @Test
    void aMessageIsAnswered_andTheStreamShowsTheTurnFromTheQueuedMessageToTheIdleSession() {
        fake.brain(context -> say("Hello, " + context.userMessage() + "!"));
        String session = newSession(chatAgent());
        EventStream stream = stream(session);

        List<CmaEvent> stored = cma.send(session, List.of(new Outgoing.UserMessage("world")));

        assertThat(stored).singleElement().isInstanceOfSatisfying(CmaEvent.UserMessage.class, message -> {
            assertThat(message.id()).isNotBlank();
            assertThat(message.text()).isEqualTo("world");
        });
        assertThat(stored.getFirst().processedAt()).as("the answer to the send has it as queued").isNull();
        List<CmaEvent> turn = until(stream, ManagedAgentsContract::turnOver);
        assertThat(types(turn)).as("the stream shows the message once, when the session takes it up")
                .containsExactly("session.status_running", "user.message", "agent.message", "span.model_request_end",
                        "session.status_idle");
        assertThat(turn.get(1).processedAt()).as("processed").isNotNull();
        assertThat(turn.get(1).id()).isEqualTo(stored.getFirst().id());
        assertThat(turn.get(2)).isInstanceOfSatisfying(CmaEvent.AgentMessage.class,
                message -> assertThat(message.text()).isEqualTo("Hello, world!"));
        assertThat(turn.get(4)).isInstanceOfSatisfying(CmaEvent.Idle.class, idle -> {
            assertThat(idle.reason()).isEqualTo(StopReason.END_TURN);
            assertThat(idle.awaiting()).isEmpty();
        });
        assertThat(cma.getSession(session).status()).isEqualTo(SessionInfo.Status.IDLE);
    }

    @Test
    void everyRequestToTheModelSaysWhatItUsed_inTheStreamAndInTheStoredList() {
        fake.usagePerRequest(1200, 85, 9000, 300);
        fake.brain(context -> context.step() == 0 ? ModelStep.of(custom("read_events", "{}")) : say("Nothing new."));
        String session = newSession(toolAgent());
        EventStream stream = stream(session);

        cma.send(session, List.of(new Outgoing.UserMessage("what is new?")));
        List<CmaEvent> first = until(stream, ManagedAgentsContract::idle);
        String call = lastOf(first, CmaEvent.CustomToolUse.class).id();
        cma.send(session, List.of(new Outgoing.CustomToolResult(call, "{}", false)));
        List<CmaEvent> second = until(stream, ManagedAgentsContract::turnOver);

        CmaEvent.ModelUsage used = lastOf(first, CmaEvent.ModelUsage.class);
        assertThat(used.id()).isNotBlank();
        assertThat(used.processedAt()).isNotNull();
        assertThat(List.of(used.inputTokens(), used.outputTokens(), used.cacheReadTokens(), used.cacheCreationTokens()))
                .containsExactly(1200, 85, 9000, 300);
        assertThat(second.stream().filter(CmaEvent.ModelUsage.class::isInstance)).as("one for the step that ended the turn").hasSize(1);
        assertThat(cma.listEvents(session, null).stream().filter(CmaEvent.ModelUsage.class::isInstance))
                .as("a request for each step of the agent, on record").hasSize(2).contains(used);
    }

    @Test
    void aSessionSaysWhatItHasCostSoFar() {
        fake.costPerRequest(7);
        fake.brain(context -> context.step() == 0 ? ModelStep.of(custom("read_events", "{}")) : say("Nothing new."));
        String session = newSession(toolAgent());
        EventStream stream = stream(session);
        assertThat(cma.getSession(session).listCostCents()).as("nothing yet").isZero();

        cma.send(session, List.of(new Outgoing.UserMessage("what is new?")));
        List<CmaEvent> first = until(stream, ManagedAgentsContract::idle);
        assertThat(cma.getSession(session).listCostCents()).as("one request to the model").isEqualTo(7);
        cma.send(session, List.of(new Outgoing.CustomToolResult(lastOf(first, CmaEvent.CustomToolUse.class).id(), "{}", false)));
        until(stream, ManagedAgentsContract::turnOver);

        assertThat(cma.getSession(session).listCostCents()).isEqualTo(14);
    }

    @Test
    void theStoredListHasEveryEventOnce_inOrder_andCanBeReadFromAPointInTime() {
        fake.brain(FakeBrains.echo());
        String session = newSession(chatAgent());
        cma.send(session, List.of(new Outgoing.UserMessage("one")));
        cma.send(session, List.of(new Outgoing.UserMessage("two")));

        List<CmaEvent> all = cma.listEvents(session, null);

        assertThat(types(all)).as("a message has its place where the session took it up").containsExactly(
                "session.status_running", "user.message", "agent.message", "span.model_request_end", "session.status_idle",
                "session.status_running", "user.message", "agent.message", "span.model_request_end", "session.status_idle");
        assertThat(all).allSatisfy(event -> assertThat(event.processedAt()).isNotNull());
        assertThat(all).extracting(CmaEvent::id).doesNotHaveDuplicates();
        assertThat(((CmaEvent.AgentMessage) all.get(7)).text()).isEqualTo("You said: two");

        Instant secondMessage = all.get(6).processedAt();
        assertThat(types(cma.listEvents(session, secondMessage))).startsWith("user.message").hasSizeLessThan(6);
        assertThat(cma.listEvents(session, all.getLast().processedAt().plusSeconds(60))).isEmpty();
    }

    @Test
    void aStreamShowsOnlyWhatHappensAfterItWasOpened() {
        fake.brain(FakeBrains.echo());
        String session = newSession(chatAgent());
        cma.send(session, List.of(new Outgoing.UserMessage("before")));

        EventStream late = stream(session);
        assertThat(late.poll(Duration.ofMillis(300))).as("nothing of the finished turn").isEmpty();

        cma.send(session, List.of(new Outgoing.UserMessage("after")));
        assertThat(until(late, ManagedAgentsContract::turnOver)).filteredOn(CmaEvent.AgentMessage.class::isInstance)
                .singleElement().extracting(event -> ((CmaEvent.AgentMessage) event).text()).isEqualTo("You said: after");
    }

    @Test
    void twoStreamsOfOneSessionBothSeeEverything() {
        fake.brain(FakeBrains.echo());
        String session = newSession(chatAgent());
        EventStream first = stream(session);
        EventStream second = stream(session);

        cma.send(session, List.of(new Outgoing.UserMessage("hi")));

        assertThat(types(until(first, ManagedAgentsContract::turnOver)))
                .isEqualTo(types(until(second, ManagedAgentsContract::turnOver)));
    }

    // ================================================================ custom tools

    @Test
    void aCustomToolCallWaitsForItsResult_andTheAgentGoesOnWithIt() {
        fake.brain(context -> context.step() == 0
                ? ModelStep.of(text("Let me look."), custom("read_events", "{\"limit\": 5}"))
                : say("The events say: " + context.resultOf("read_events").text()));
        String session = newSession(toolAgent());
        EventStream stream = stream(session);

        cma.send(session, List.of(new Outgoing.UserMessage("what is new?")));

        List<CmaEvent> first = until(stream, ManagedAgentsContract::idle);
        assertThat(types(first)).containsExactly("session.status_running", "user.message",
                "agent.message", "agent.custom_tool_use", "span.model_request_end", "session.status_idle");
        CmaEvent.CustomToolUse call = (CmaEvent.CustomToolUse) first.get(3);
        assertThat(call.name()).isEqualTo("read_events");
        assertThat(call.input().path("limit").asInt()).isEqualTo(5);
        assertThat(first.get(5)).isInstanceOfSatisfying(CmaEvent.Idle.class, idle -> {
            assertThat(idle.reason()).isEqualTo(StopReason.REQUIRES_ACTION);
            assertThat(idle.awaiting()).containsExactly(call.id());
        });
        assertThat(cma.getSession(session).status()).isEqualTo(SessionInfo.Status.IDLE);

        cma.send(session, List.of(new Outgoing.CustomToolResult(call.id(), "order 1234 is late", false)));

        List<CmaEvent> second = until(stream, ManagedAgentsContract::turnOver);
        assertThat(types(second)).containsExactly("user.custom_tool_result", "session.status_running",
                "agent.message", "span.model_request_end", "session.status_idle");
        assertThat(second.get(0)).isInstanceOfSatisfying(CmaEvent.UserCustomToolResult.class, result -> {
            assertThat(result.customToolUseId()).isEqualTo(call.id());
            assertThat(result.processedAt()).as("a result is processed on receipt").isNotNull();
        });
        assertThat(((CmaEvent.AgentMessage) second.get(2)).text()).isEqualTo("The events say: order 1234 is late");
    }

    @Test
    void aFailedCustomToolIsToldToTheAgentAsAnError() {
        fake.brain(context -> context.step() == 0 ? ModelStep.of(custom("notify_user", "{\"text\": \"hi\"}"))
                : say(context.resultOf("notify_user").error() ? "It failed: " + context.resultOf("notify_user").text() : "Sent."));
        String session = newSession(toolAgent());
        EventStream stream = stream(session);
        cma.send(session, List.of(new Outgoing.UserMessage("go")));
        String call = lastOf(until(stream, ManagedAgentsContract::idle), CmaEvent.CustomToolUse.class).id();

        cma.send(session, List.of(new Outgoing.CustomToolResult(call, "the user has no device", true)));

        assertThat(lastOf(until(stream, ManagedAgentsContract::turnOver), CmaEvent.AgentMessage.class).text())
                .isEqualTo("It failed: the user has no device");
    }

    @Test
    void severalCallsInOneStepAllWait_andTheTurnGoesOnWhenTheLastOneIsAnswered() {
        fake.brain(context -> context.step() == 0
                ? ModelStep.of(custom("read_events", "{}"), custom("notify_user", "{\"text\": \"a\"}"))
                : say("done with " + context.toolResults().size() + " results"));
        String session = newSession(toolAgent());
        EventStream stream = stream(session);
        cma.send(session, List.of(new Outgoing.UserMessage("go")));
        List<CmaEvent> waiting = until(stream, ManagedAgentsContract::idle);
        List<String> calls = waiting.stream().filter(CmaEvent.CustomToolUse.class::isInstance).map(CmaEvent::id).toList();
        assertThat(calls).hasSize(2);
        assertThat(((CmaEvent.Idle) waiting.getLast()).awaiting()).containsExactlyElementsOf(calls);

        cma.send(session, List.of(new Outgoing.CustomToolResult(calls.get(0), "first", false)));
        assertThat(stream.poll(Duration.ofMillis(300)).map(CmaEvent::type)).contains("user.custom_tool_result");
        assertThat(stream.poll(Duration.ofMillis(300))).as("the session still waits for the second answer").isEmpty();

        cma.send(session, List.of(new Outgoing.CustomToolResult(calls.get(1), "second", false)));
        assertThat(lastOf(until(stream, ManagedAgentsContract::turnOver), CmaEvent.AgentMessage.class).text())
                .isEqualTo("done with 2 results");
    }

    @Test
    void whileACallWaits_aMessageIsRefused_andSoIsAnAnswerToAnythingElse() {
        fake.brain(context -> context.step() == 0 ? ModelStep.of(custom("read_events", "{}")) : say("ok"));
        String session = newSession(toolAgent());
        EventStream stream = stream(session);
        cma.send(session, List.of(new Outgoing.UserMessage("go")));
        String call = lastOf(until(stream, ManagedAgentsContract::idle), CmaEvent.CustomToolUse.class).id();

        CmaException refused = catchThrowableOfType(CmaException.class,
                () -> cma.send(session, List.of(new Outgoing.UserMessage("are you there?"))));
        assertThat(refused.kind()).isEqualTo(CmaException.Kind.INVALID_REQUEST);
        assertThat(refused.maybeDelivered()).isFalse();
        assertThat(kindOf(() -> cma.send(session, List.of(new Outgoing.CustomToolResult("sevt_other", "x", false)))))
                .isEqualTo(CmaException.Kind.INVALID_REQUEST);
        assertThat(kindOf(() -> cma.send(session, List.of(new Outgoing.ToolConfirmation(call, true, null)))))
                .as("a custom tool call takes a result, not a confirmation").isEqualTo(CmaException.Kind.INVALID_REQUEST);
        assertThat(fake.userMessages(session)).as("nothing of the refused requests was stored").containsExactly("go");

        cma.send(session, List.of(new Outgoing.CustomToolResult(call, "fine", false)));
        until(stream, ManagedAgentsContract::turnOver);

        // An answer that comes a second time, as after a retry whose first attempt got through, is taken and changes nothing.
        cma.send(session, List.of(new Outgoing.CustomToolResult(call, "again", false)));
        assertThat(stream.poll(Duration.ofMillis(300))).as("nothing comes of it").isEmpty();
        assertThat(cma.getSession(session).status()).isEqualTo(SessionInfo.Status.IDLE);
    }

    // ================================================================ tools the platform runs

    @Test
    void anMcpCallThatNeedsPermissionWaits_runsOnceWhenAllowed_andNotAtAllWhenDenied() {
        fake.platformTool("tickets", "close_ticket", input -> ToolOutcome.ok("closed " + input.path("id").asString()));
        fake.brain(context -> context.step() == 0
                ? ModelStep.of(mcp("tickets", "close_ticket", "{\"id\": \"T-1\"}"), mcp("tickets", "close_ticket", "{\"id\": \"T-2\"}"))
                : say(context.toolResults().stream().map(result -> result.error() ? "refused: " + result.text() : result.text())
                        .toList().toString()));
        String session = newSession(mcpAgent(ToolPolicy.ALWAYS_ASK));
        EventStream stream = stream(session);
        cma.send(session, List.of(new Outgoing.UserMessage("close both")));

        List<CmaEvent> waiting = until(stream, ManagedAgentsContract::idle);
        List<CmaEvent.ToolUse> calls = waiting.stream().filter(CmaEvent.ToolUse.class::isInstance).map(CmaEvent.ToolUse.class::cast).toList();
        assertThat(calls).hasSize(2).allSatisfy(call -> {
            assertThat(call.mcpServer()).isEqualTo("tickets");
            assertThat(call.name()).isEqualTo("close_ticket");
            assertThat(call.permission()).isEqualTo(Permission.ASK);
            assertThat(call.type()).isEqualTo("agent.mcp_tool_use");
        });
        assertThat(calls.get(0).input().path("id").asString()).isEqualTo("T-1");
        assertThat(((CmaEvent.Idle) waiting.getLast()).awaiting()).containsExactly(calls.get(0).id(), calls.get(1).id());
        assertThat(fake.executions()).as("nothing ran yet").isEmpty();

        cma.send(session, List.of(new Outgoing.ToolConfirmation(calls.get(0).id(), true, null),
                new Outgoing.ToolConfirmation(calls.get(1).id(), false, "the customer objected")));

        List<CmaEvent> rest = until(stream, ManagedAgentsContract::turnOver);
        assertThat(lastOf(rest, CmaEvent.AgentMessage.class).text())
                .isEqualTo("[closed T-1, refused: the customer objected]");
        assertThat(rest.stream().filter(CmaEvent.ToolResult.class::isInstance).map(CmaEvent.ToolResult.class::cast))
                .extracting(CmaEvent.ToolResult::toolUseId, CmaEvent.ToolResult::error, CmaEvent.ToolResult::mcp)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(calls.get(0).id(), false, true),
                        org.assertj.core.groups.Tuple.tuple(calls.get(1).id(), true, true));
        assertThat(fake.executions()).singleElement().satisfies(execution -> {
            assertThat(execution.server()).isEqualTo("tickets");
            assertThat(execution.input().path("id").asString()).isEqualTo("T-1");
        });
    }

    @Test
    void aToolCanHaveAPolicyOfItsOwn_whichOverridesItsServers() {
        fake.brain(context -> context.step() == 0
                ? ModelStep.of(mcp("tickets", "list_tickets", "{}"), mcp("tickets", "close_ticket", "{\"id\": \"T-1\"}"))
                : say("done"));
        AgentSpec spec = new AgentSpec("Tickets", null, "claude-opus-5-5", null, null, null,
                List.of(new AgentSpec.McpServer("tickets", "https://mcp.example.com/tickets", ToolPolicy.ALWAYS_ASK,
                        Map.of("list_tickets", ToolPolicy.ALWAYS_ALLOW))), null, null);
        String session = newSession(spec);
        EventStream stream = stream(session);

        cma.send(session, List.of(new Outgoing.UserMessage("go")));

        List<CmaEvent> turn = until(stream, ManagedAgentsContract::idle);
        assertThat(turn.stream().filter(CmaEvent.ToolUse.class::isInstance).map(CmaEvent.ToolUse.class::cast))
                .extracting(CmaEvent.ToolUse::name, CmaEvent.ToolUse::permission)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("list_tickets", Permission.ALLOW),
                        org.assertj.core.groups.Tuple.tuple("close_ticket", Permission.ASK));
        assertThat(fake.agentSpec(fake.sessionSpec(session).agent()).mcpServers().getFirst().tools())
                .containsExactly(Map.entry("list_tickets", ToolPolicy.ALWAYS_ALLOW));
    }

    @Test
    void aCallThatIsAlwaysAllowedRunsWithoutAsking() {
        fake.brain(context -> context.step() == 0 ? ModelStep.of(mcp("tickets", "list_tickets", "{}"), builtin("bash", "{\"command\": \"ls\"}"))
                : say("ran " + context.toolResults().size()));
        AgentSpec agent = new AgentSpec("Ops", null, "claude-opus-5-5", null, null,
                new AgentSpec.Sandbox(ToolPolicy.ALWAYS_ALLOW, false, false),
                List.of(new AgentSpec.McpServer("tickets", "https://mcp.example.com/tickets", ToolPolicy.ALWAYS_ALLOW)), null, null);
        String session = newSession(agent);
        EventStream stream = stream(session);

        cma.send(session, List.of(new Outgoing.UserMessage("go")));

        List<CmaEvent> turn = until(stream, ManagedAgentsContract::turnOver);
        assertThat(types(turn)).containsExactly("session.status_running", "user.message",
                "agent.mcp_tool_use", "agent.mcp_tool_result", "agent.tool_use", "agent.tool_result", "span.model_request_end",
                "agent.message", "span.model_request_end", "session.status_idle");
        assertThat(turn.stream().filter(CmaEvent.ToolUse.class::isInstance).map(CmaEvent.ToolUse.class::cast))
                .extracting(CmaEvent.ToolUse::permission).containsOnly(Permission.ALLOW);
        assertThat(lastOf(turn, CmaEvent.ToolUse.class).mcpServer()).as("a built-in tool has no server").isNull();
        assertThat(fake.executions()).hasSize(2);
    }

    @Test
    void underTheAutoPolicyACallRunsIsDeniedOrAsks_asThePlatformJudgesIt() {
        fake.autoJudge((server, tool, input) -> switch (input.path("risk").asString("")) {
            case "low" -> Permission.ALLOW;
            case "high" -> Permission.DENY;
            default -> Permission.ASK;
        });
        fake.brain(context -> context.step() == 0
                ? ModelStep.of(mcp("tickets", "act", "{\"risk\": \"low\"}"), mcp("tickets", "act", "{\"risk\": \"high\"}"),
                        mcp("tickets", "act", "{\"risk\": \"unclear\"}"))
                : say("done"));
        String session = newSession(mcpAgent(ToolPolicy.AUTO));
        EventStream stream = stream(session);

        cma.send(session, List.of(new Outgoing.UserMessage("go")));

        List<CmaEvent> waiting = until(stream, ManagedAgentsContract::idle);
        List<CmaEvent.ToolUse> calls = waiting.stream().filter(CmaEvent.ToolUse.class::isInstance).map(CmaEvent.ToolUse.class::cast).toList();
        assertThat(calls).extracting(CmaEvent.ToolUse::permission)
                .containsExactly(Permission.ALLOW, Permission.DENY, Permission.ASK);
        assertThat(((CmaEvent.Idle) waiting.getLast()).awaiting()).as("only the unclear call waits").containsExactly(calls.get(2).id());
        assertThat(kindOf(() -> cma.send(session, List.of(new Outgoing.ToolConfirmation(calls.get(1).id(), true, null)))))
                .as("a denial by the platform cannot be overridden").isEqualTo(CmaException.Kind.INVALID_REQUEST);
        assertThat(fake.executions()).hasSize(1);
    }

    // ================================================================ interrupts and queues

    @Test
    void anInterruptStopsARunningTurn_whichThenEndsLikeAnyOther() {
        String session = newSession(chatAgent());
        EventStream stream = stream(session);
        fake.hold(session);
        cma.send(session, List.of(new Outgoing.UserMessage("write a long report")));
        until(stream, event -> event instanceof CmaEvent.UserMessage);
        assertThat(cma.getSession(session).status()).isEqualTo(SessionInfo.Status.RUNNING);

        cma.send(session, List.of(new Outgoing.Interrupt()));

        List<CmaEvent> stopped = until(stream, ManagedAgentsContract::idle);
        assertThat(types(stopped)).containsExactly("user.interrupt", "session.status_idle");
        assertThat(((CmaEvent.Idle) stopped.getLast()).reason()).isEqualTo(StopReason.END_TURN);
        assertThat(cma.getSession(session).status()).isEqualTo(SessionInfo.Status.IDLE);
        fake.release(session);
        assertThat(stream.poll(Duration.ofMillis(300))).as("the stopped turn produces nothing more").isEmpty();

        cma.send(session, List.of(new Outgoing.UserMessage("a short one instead")));
        assertThat(lastOf(until(stream, ManagedAgentsContract::turnOver), CmaEvent.AgentMessage.class).text())
                .as("the session works again").isEqualTo("You said: a short one instead");
    }

    @Test
    void anInterruptAlsoEndsATurnThatWaitsForAnAnswer_andTheSessionTakesMessagesAgain() {
        fake.brain(context -> context.userMessage().equals("go") && context.step() == 0
                ? ModelStep.of(custom("read_events", "{}")) : say("answer to " + context.userMessage()));
        String session = newSession(toolAgent());
        EventStream stream = stream(session);
        cma.send(session, List.of(new Outgoing.UserMessage("go")));
        String call = lastOf(until(stream, ManagedAgentsContract::idle), CmaEvent.CustomToolUse.class).id();

        cma.send(session, List.of(new Outgoing.Interrupt()));
        List<CmaEvent> stopped = until(stream, ManagedAgentsContract::idle);
        assertThat(((CmaEvent.Idle) stopped.getLast()).reason()).isEqualTo(StopReason.END_TURN);
        assertThat(stopped.getFirst()).as("the call that waited gets an error as its result")
                .isInstanceOfSatisfying(CmaEvent.ToolResult.class, result -> {
                    assertThat(result.toolUseId()).isEqualTo(call);
                    assertThat(result.error()).isTrue();
                });
        // The call is gone with the turn. An answer that comes for it all the same is taken, and nothing comes of it.
        cma.send(session, List.of(new Outgoing.CustomToolResult(call, "late", false)));
        assertThat(stream.poll(Duration.ofMillis(300))).isEmpty();

        cma.send(session, List.of(new Outgoing.UserMessage("next")));
        assertThat(lastOf(until(stream, ManagedAgentsContract::turnOver), CmaEvent.AgentMessage.class).text())
                .isEqualTo("answer to next");
    }

    @Test
    void anInterruptOfAnIdleSessionChangesNothing() {
        fake.brain(FakeBrains.echo());
        String session = newSession(chatAgent());
        EventStream stream = stream(session);

        cma.send(session, List.of(new Outgoing.Interrupt()));
        assertThat(until(stream, event -> event instanceof CmaEvent.UserInterrupt)).hasSize(1);
        assertThat(stream.poll(Duration.ofMillis(300))).isEmpty();

        cma.send(session, List.of(new Outgoing.UserMessage("still there?")));
        assertThat(lastOf(until(stream, ManagedAgentsContract::turnOver), CmaEvent.AgentMessage.class).text())
                .isEqualTo("You said: still there?");
    }

    @Test
    void aMessageSentDuringATurnWaitsItsTurn() {
        fake.brain(FakeBrains.echo());
        String session = newSession(chatAgent());
        EventStream stream = stream(session);
        fake.hold(session);
        cma.send(session, List.of(new Outgoing.UserMessage("first")));
        cma.send(session, List.of(new Outgoing.UserMessage("second")));
        assertThat(cma.listEvents(session, null).stream().filter(CmaEvent.UserMessage.class::isInstance))
                .extracting(CmaEvent::processedAt).as("the first is taken up, the second is queued")
                .satisfiesExactly(first -> assertThat(first).isNotNull(), second -> assertThat(second).isNull());

        fake.release(session);

        List<CmaEvent> both = until(stream, event -> event instanceof CmaEvent.AgentMessage message && message.text().endsWith("second"));
        assertThat(both.stream().filter(CmaEvent.AgentMessage.class::isInstance).map(event -> ((CmaEvent.AgentMessage) event).text()))
                .containsExactly("You said: first", "You said: second");
    }

    // ================================================================ failures

    @Test
    void aRefusalByTheServiceSaysHowLongToWait() {
        String session = newSession(chatAgent());
        fake.failNext(Operation.SEND, CmaException.rateLimited(Duration.ofSeconds(7)));

        CmaException limited = catchThrowableOfType(CmaException.class,
                () -> cma.send(session, List.of(new Outgoing.UserMessage("hi"))));

        assertThat(limited.kind()).isEqualTo(CmaException.Kind.RATE_LIMITED);
        assertThat(limited.retryAfter()).isEqualTo(Duration.ofSeconds(7));
        assertThat(limited.retryable()).isTrue();
        assertThat(limited.maybeDelivered()).isFalse();
        assertThat(fake.userMessages(session)).isEmpty();
    }

    @Test
    void anOverloadedServiceIsReportedAsSuch_andASendIsNotRepeatedBehindTheCallersBack() {
        String session = newSession(chatAgent());
        fake.failNext(Operation.SEND, CmaException.overloaded());

        CmaException overloaded = catchThrowableOfType(CmaException.class,
                () -> cma.send(session, List.of(new Outgoing.UserMessage("hi"))));

        assertThat(overloaded.kind()).isEqualTo(CmaException.Kind.OVERLOADED);
        assertThat(overloaded.retryable()).isTrue();
        assertThat(fake.count(Operation.SEND)).as("one attempt, no automatic retry").isEqualTo(1);
    }

    @Test
    void aSendWhoseAnswerIsLostMayHaveBeenDelivered_andTheStoredEventsTellWhether() {
        fake.brain(FakeBrains.echo());
        String session = newSession(chatAgent());
        fake.failNextAfterEffect(Operation.SEND, new CmaException(CmaException.Kind.SERVER, "the answer was lost"));

        CmaException lost = catchThrowableOfType(CmaException.class,
                () -> cma.send(session, List.of(new Outgoing.UserMessage("did you get this?"))));

        assertThat(lost.maybeDelivered()).isTrue();
        assertThat(cma.listEvents(session, null).stream().filter(CmaEvent.UserMessage.class::isInstance)
                .map(event -> ((CmaEvent.UserMessage) event).text())).containsExactly("did you get this?");
        assertThat(fake.count(Operation.SEND)).isEqualTo(1);
    }

    @Test
    void aBrokenStreamSaysSo_andANewOneWithTheStoredEventsCoversTheGap() {
        fake.brain(FakeBrains.echo());
        String session = newSession(chatAgent());
        EventStream stream = stream(session);
        cma.send(session, List.of(new Outgoing.UserMessage("one")));
        until(stream, ManagedAgentsContract::turnOver);

        fake.dropStreams(session);
        cma.send(session, List.of(new Outgoing.UserMessage("two")));

        CmaException lost = catchThrowableOfType(CmaException.class, () -> until(stream, ManagedAgentsContract::turnOver));
        assertThat(lost.kind()).isEqualTo(CmaException.Kind.CONNECTION);
        EventStream again = stream(session);
        assertThat(again.poll(Duration.ofMillis(300))).as("the new stream has no replay").isEmpty();
        assertThat(cma.listEvents(session, null).stream().filter(CmaEvent.AgentMessage.class::isInstance)
                .map(event -> ((CmaEvent.AgentMessage) event).text())).containsExactly("You said: one", "You said: two");
    }

    @Test
    void aTerminatedSessionSaysSoAndTakesNothingMore() {
        String session = newSession(chatAgent());
        EventStream stream = stream(session);

        fake.terminate(session);

        assertThat(until(stream, event -> event instanceof CmaEvent.Terminated)).hasSize(1);
        SessionInfo info = cma.getSession(session);
        assertThat(info.status()).isEqualTo(SessionInfo.Status.TERMINATED);
        assertThat(info.usable()).isFalse();
        assertThat(kindOf(() -> cma.send(session, List.of(new Outgoing.UserMessage("hello?")))))
                .isEqualTo(CmaException.Kind.INVALID_REQUEST);
    }

    @Test
    void aTurnThatEndsForAnotherReasonThanTheAgentBeingDoneSaysWhich() {
        String session = newSession(chatAgent());
        EventStream stream = stream(session);
        fake.brain(context -> switch (context.userMessage()) {
            case "refuse" -> ModelStep.stop(CmaEvent.StopReason.REFUSAL);
            case "break" -> ModelStep.stop(CmaEvent.StopReason.RETRIES_EXHAUSTED);
            default -> ModelStep.of(ModelStep.text("That was the last of the budget."), new ModelStep.Stop(CmaEvent.StopReason.BUDGET_REACHED));
        });

        cma.send(session, List.of(new Outgoing.UserMessage("refuse")));
        assertThat(lastOf(until(stream, ManagedAgentsContract::idle), CmaEvent.Idle.class).reason())
                .isEqualTo(CmaEvent.StopReason.REFUSAL);
        cma.send(session, List.of(new Outgoing.UserMessage("break")));
        assertThat(lastOf(until(stream, ManagedAgentsContract::idle), CmaEvent.Idle.class).reason())
                .isEqualTo(CmaEvent.StopReason.RETRIES_EXHAUSTED);
        assertThat(cma.getSession(session).status()).as("idle, and still usable").isEqualTo(SessionInfo.Status.IDLE);

        cma.send(session, List.of(new Outgoing.UserMessage("spend")));
        List<CmaEvent> last = until(stream, ManagedAgentsContract::idle);
        assertThat(lastOf(last, CmaEvent.AgentMessage.class).text()).isEqualTo("That was the last of the budget.");
        assertThat(lastOf(last, CmaEvent.Idle.class).reason()).isEqualTo(CmaEvent.StopReason.BUDGET_REACHED);
        assertThat(kindOf(() -> cma.send(session, List.of(new Outgoing.UserMessage("one more?")))))
                .as("a session whose budget is used up takes no further message").isEqualTo(CmaException.Kind.INVALID_REQUEST);
    }

    @Test
    void anErrorInsideASessionIsReportedWithWhatThePlatformDoesAboutIt() {
        String session = newSession(chatAgent());
        EventStream stream = stream(session);

        fake.reportError(session, "model_overloaded_error", "The model is overloaded.", CmaEvent.Error.Retry.RETRYING);
        fake.reportError(session, "mcp_connection_failed_error", "Cannot reach tickets.", null);

        List<CmaEvent> errors = until(stream, event -> event instanceof CmaEvent.Error error && error.retry() == null);
        assertThat(errors).hasSize(2);
        assertThat(errors.get(0)).isInstanceOfSatisfying(CmaEvent.Error.class, error -> {
            assertThat(error.errorType()).isEqualTo("model_overloaded_error");
            assertThat(error.message()).isEqualTo("The model is overloaded.");
            assertThat(error.retry()).isEqualTo(CmaEvent.Error.Retry.RETRYING);
        });
        assertThat(cma.listEvents(session, null)).hasSize(2).allSatisfy(event -> assertThat(event).isInstanceOf(CmaEvent.Error.class));
    }

    // ================================================================ credentials

    @Test
    void anMcpCallCarriesTheCredentialOfItsServer_fromTheFirstVaultThatHasOne() {
        String userVault = cma.createVault("acme / u42", Map.of("app", "acme", "user", "u42"));
        String appVault = cma.createVault("acme", Map.of("app", "acme"));
        cma.createCredential(userVault, new McpCredential("https://mcp.example.com/tickets", "tickets of u42", "user-token", null));
        cma.createCredential(appVault, new McpCredential("https://MCP.example.com:443/tickets/", "tickets", "app-token", null));
        fake.brain(context -> context.step() == 0 ? ModelStep.of(mcp("tickets", "list_tickets", "{}")) : say("Listed."));
        AgentRef agent = cma.createAgent(mcpAgent(ToolPolicy.ALWAYS_ALLOW));
        String environment = cma.createEnvironment(new EnvironmentSpec("env", null, null, false, false, null));

        for (List<String> vaults : List.of(List.of(userVault, appVault), List.of(appVault), List.<String>of())) {
            String session = cma.createSession(new SessionSpec(agent, environment, null, null, vaults));
            EventStream stream = stream(session);
            cma.send(session, List.of(new Outgoing.UserMessage("my tickets?")));
            until(stream, ManagedAgentsContract::turnOver);
        }

        assertThat(fake.executions()).extracting(FakeManagedAgents.Execution::credential)
                .as("the user's vault first; the application's, whose URL differs only in case, port and slash; none")
                .containsExactly("user-token", "app-token", null);
    }

    @Test
    void aVaultHoldsOneCredentialPerServer_andArchivingOneFreesItsPlace() {
        String vault = cma.createVault("acme", Map.of());
        String first = cma.createCredential(vault, new McpCredential("https://mcp.example.com/tickets", null, "one", null));

        assertThat(kindOf(() -> cma.createCredential(vault, new McpCredential("https://mcp.example.com/tickets/", null, "two", null))))
                .isEqualTo(CmaException.Kind.CONFLICT);
        assertThat(cma.listCredentials(vault)).extracting(McpCredential.Stored::id).containsExactly(first);

        cma.archiveCredential(vault, first);
        String second = cma.createCredential(vault, new McpCredential("https://mcp.example.com/tickets", null, "two", null));

        assertThat(cma.listCredentials(vault)).extracting(McpCredential.Stored::id).containsExactly(second);
        assertThat(fake.credentialsIn(vault)).extracting(FakeManagedAgents.StoredCredential::token, FakeManagedAgents.StoredCredential::archived)
                .as("an archived credential keeps no secret").containsExactly(org.assertj.core.groups.Tuple.tuple(null, true),
                        org.assertj.core.groups.Tuple.tuple("two", false));
        assertThat(kindOf(() -> cma.archiveCredential(vault, "vcrd_nothing"))).isEqualTo(CmaException.Kind.NOT_FOUND);
        assertThat(kindOf(() -> cma.createCredential("vlt_nothing", new McpCredential("https://x.example", null, "t", null))))
                .isEqualTo(CmaException.Kind.NOT_FOUND);
    }

    @Test
    void aReplacedTokenIsUsedFromTheNextCallOn() {
        String vault = cma.createVault("acme", Map.of());
        String credential = cma.createCredential(vault, new McpCredential("https://mcp.example.com/tickets", null, "old", null));
        fake.brain(context -> context.step() == 0 ? ModelStep.of(mcp("tickets", "list_tickets", "{}")) : say("Listed."));
        String session = cma.createSession(new SessionSpec(cma.createAgent(mcpAgent(ToolPolicy.ALWAYS_ALLOW)),
                cma.createEnvironment(new EnvironmentSpec("env", null, null, false, false, null)), null, null, List.of(vault)));
        EventStream stream = stream(session);

        cma.send(session, List.of(new Outgoing.UserMessage("one")));
        until(stream, ManagedAgentsContract::turnOver);
        cma.updateCredential(vault, credential, "new");
        cma.send(session, List.of(new Outgoing.UserMessage("two")));
        until(stream, ManagedAgentsContract::turnOver);

        assertThat(fake.executions()).extracting(FakeManagedAgents.Execution::credential).containsExactly("old", "new");
    }

    @Test
    void anOAuthCredentialIsStored_withWhatItTakesToRefreshIt() {
        String vault = cma.createVault("acme", Map.of());

        String id = cma.createCredential(vault, new McpCredential("https://mcp.example.com/notes", "notes", null,
                new McpCredential.OAuth("access-1", Instant.parse("2026-12-01T00:00:00Z"),
                        new McpCredential.Refresh("refresh-1", "client-1", "https://auth.example.com/token", "client_secret_post",
                                "secret-1", "notes.read"))));

        assertThat(fake.credentialsIn(vault)).singleElement().satisfies(stored -> {
            assertThat(stored.id()).isEqualTo(id);
            assertThat(stored.token()).isEqualTo("access-1");
            assertThat(stored.mcpServerUrl()).isEqualTo("https://mcp.example.com/notes");
        });
    }

    @Test
    void aSessionTakesOnlyVaultsThatExist_andCanHaveABudget() {
        AgentRef agent = cma.createAgent(chatAgent());
        String environment = cma.createEnvironment(new EnvironmentSpec("env", null, null, false, false, null));

        assertThat(kindOf(() -> cma.createSession(new SessionSpec(agent, environment, null, null, List.of("vlt_nothing")))))
                .isEqualTo(CmaException.Kind.NOT_FOUND);
        String session = cma.createSession(new SessionSpec(agent, environment, null, null, List.of(), new java.math.BigDecimal("2.50")));

        assertThat(fake.sessionSpec(session).budgetUsd()).isEqualByComparingTo("2.50");
    }

    // ================================================================ memory

    @Test
    void aMemoryStoreIsMountedInTheSessionsThatAreCreatedWithIt_readOnlyWhereSoAsked() {
        String store = cma.createMemoryStore("acme / u42", "What the agent remembers about u42", Map.of("app", "acme", "user", "u42"));
        AgentRef agent = cma.createAgent(chatAgent());
        String environment = cma.createEnvironment(new EnvironmentSpec("env", null, null, false, false, null));

        String writes = cma.createSession(new SessionSpec(agent, environment, null, null, List.of(), null,
                List.of(new SessionSpec.MemoryMount(store, false, "What you know about the user."))));
        String reads = cma.createSession(new SessionSpec(agent, environment, null, null, List.of(), null,
                List.of(new SessionSpec.MemoryMount(store, true, null))));

        assertThat(fake.memoryStores()).containsEntry(store, "acme / u42");
        assertThat(fake.sessionSpec(writes).memory()).containsExactly(new SessionSpec.MemoryMount(store, false, "What you know about the user."));
        assertThat(fake.sessionSpec(reads).memory()).containsExactly(new SessionSpec.MemoryMount(store, true, null));
        assertThat(kindOf(() -> cma.createSession(new SessionSpec(agent, environment, null, null, List.of(), null,
                List.of(new SessionSpec.MemoryMount("memstore_nothing", false, null)))))).isEqualTo(CmaException.Kind.NOT_FOUND);
    }

    @Test
    void memoriesAreCreatedReadChangedAndDeleted_andEveryChangeKeepsAVersion_untilItIsRedacted() {
        String store = cma.createMemoryStore("acme / u42", null, Map.of());
        Memory food = cma.createMemory(store, "/preferences/food.md", "Vegetarian.");
        Memory name = cma.createMemory(store, "/name.md", "Jo.");
        Memory trip = cma.createMemory(store, "/trips/2026/kyoto.md", "In April.");

        assertThat(cma.listMemories(store)).as("everything, however deep, in the order of the paths")
                .extracting(Memory::path, Memory::content)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("/name.md", "Jo."),
                        org.assertj.core.groups.Tuple.tuple("/preferences/food.md", "Vegetarian."),
                        org.assertj.core.groups.Tuple.tuple("/trips/2026/kyoto.md", "In April."));
        assertThat(cma.getMemory(store, food.id())).isEqualTo(food);
        assertThat(food.sha256()).isEqualTo(sha256("Vegetarian.")).isNotEqualTo(name.sha256());
        assertThat(food.sizeBytes()).isEqualTo(11);

        CmaException taken = catchThrowableOfType(CmaException.class, () -> cma.createMemory(store, "/name.md", "Joanna."));
        assertThat(taken.kind()).isEqualTo(CmaException.Kind.CONFLICT);
        assertThat(taken.type()).isEqualTo(CmaException.PATH_TAKEN);
        CmaException meanwhile = catchThrowableOfType(CmaException.class,
                () -> cma.updateMemory(store, food.id(), null, "Vegan.", sha256("something else")));
        assertThat(meanwhile.kind()).isEqualTo(CmaException.Kind.CONFLICT);
        assertThat(meanwhile.type()).isEqualTo(CmaException.CHANGED_MEANWHILE);
        assertThat(cma.getMemory(store, food.id()).content()).as("nothing changed").isEqualTo("Vegetarian.");
        assertThat(catchThrowableOfType(CmaException.class, () -> cma.updateMemory(store, food.id(), "/name.md", null, null)).type())
                .isEqualTo(CmaException.PATH_TAKEN);

        Memory vegan = cma.updateMemory(store, food.id(), null, "Vegan.", food.sha256());
        assertThat(vegan.content()).isEqualTo("Vegan.");
        assertThat(vegan.path()).isEqualTo("/preferences/food.md");
        assertThat(vegan.sha256()).isEqualTo(sha256("Vegan."));
        Memory moved = cma.updateMemory(store, trip.id(), "/trips/kyoto.md", null, null);
        assertThat(moved.content()).isEqualTo("In April.");
        cma.deleteMemory(store, food.id());

        assertThat(kindOf(() -> cma.getMemory(store, food.id()))).isEqualTo(CmaException.Kind.NOT_FOUND);
        assertThat(cma.listMemories(store)).extracting(Memory::path).containsExactly("/name.md", "/trips/kyoto.md");
        List<MemoryVersion> versions = cma.listMemoryVersions(store, food.id(), null, null);
        assertThat(versions).as("newest first").extracting(MemoryVersion::operation).containsExactly(
                MemoryVersion.Operation.DELETED, MemoryVersion.Operation.MODIFIED, MemoryVersion.Operation.CREATED);
        assertThat(versions).extracting(MemoryVersion::sessionId).as("made through the API").containsOnlyNulls();
        assertThat(versions).extracting(MemoryVersion::redacted).containsOnly(false);

        versions.forEach(version -> cma.redactMemoryVersion(store, version.id()));

        assertThat(cma.listMemoryVersions(store, food.id(), null, null)).extracting(MemoryVersion::redacted, MemoryVersion::path)
                .containsOnly(org.assertj.core.groups.Tuple.tuple(true, null));
        assertThat(fake.versionsIn(store)).filteredOn(stored -> stored.version().memoryId().equals(food.id()))
                .extracting(FakeManagedAgents.StoredVersion::content).as("what it held is gone").containsOnlyNulls();
        assertThat(cma.listMemoryVersions(store, null, null, null)).as("every memory's").hasSize(6);
        assertThat(kindOf(() -> cma.listMemories("memstore_nothing"))).isEqualTo(CmaException.Kind.NOT_FOUND);
    }

    @Test
    void whatTheAgentWritesUnderItsMountIsInTheStore_asItsSessionsChange_andAMountThatIsReadOnlyRefusesIt() {
        String store = cma.createMemoryStore("acme / u42", null, Map.of());
        cma.createMemory(store, "/name.md", "Jo.");
        fake.brain(context -> context.step() == 0
                ? ModelStep.of(ModelStep.write(context.memoryDir() + "/food.md", "Vegetarian, since " + context.remembered("/name.md")),
                        ModelStep.remove(context.memoryDir() + "/name.md"))
                : say(context.toolResults().stream().map(ToolOutcome::text).toList().toString()));
        AgentRef agent = cma.createAgent(new AgentSpec("Notes", null, "claude-opus-5-5", null, null,
                new AgentSpec.Sandbox(ToolPolicy.ALWAYS_ALLOW, false, false), List.of(), null, null));
        String environment = cma.createEnvironment(new EnvironmentSpec("env", null, null, false, false, null));
        String writes = cma.createSession(new SessionSpec(agent, environment, null, null, List.of(), null,
                List.of(new SessionSpec.MemoryMount(store, false, null))));
        String reads = cma.createSession(new SessionSpec(agent, environment, null, null, List.of(), null,
                List.of(new SessionSpec.MemoryMount(store, true, null))));
        Instant before = Instant.parse("2026-11-20T10:00:00Z");

        EventStream reading = stream(reads);
        cma.send(reads, List.of(new Outgoing.UserMessage("note it")));
        assertThat(lastOf(until(reading, ManagedAgentsContract::turnOver), CmaEvent.AgentMessage.class).text())
                .contains("Read-only file system");
        assertThat(cma.listMemories(store)).extracting(Memory::path).containsExactly("/name.md");

        EventStream writing = stream(writes);
        cma.send(writes, List.of(new Outgoing.UserMessage("note it")));
        until(writing, ManagedAgentsContract::turnOver);

        assertThat(cma.listMemories(store)).extracting(Memory::path, Memory::content)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("/food.md", "Vegetarian, since Jo."));
        assertThat(cma.listMemoryVersions(store, null, writes, before)).as("what the agent of the session changed")
                .extracting(MemoryVersion::operation, MemoryVersion::path)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(MemoryVersion.Operation.DELETED, "/name.md"),
                        org.assertj.core.groups.Tuple.tuple(MemoryVersion.Operation.CREATED, "/food.md"));
        assertThat(cma.listMemoryVersions(store, null, reads, null)).isEmpty();
        assertThat(cma.listMemoryVersions(store, null, writes, Instant.parse("2026-11-21T10:00:00Z"))).as("nothing since").isEmpty();
    }

    @Test
    void whatIsDeletedIsGone_aRunningSessionOnlyOnceItHasStopped() {
        fake.brain(context -> ModelStep.of(custom("probe", "{}")));
        String store = cma.createMemoryStore("acme / u42", null, Map.of());
        cma.createMemory(store, "/a.md", "One.");
        String vault = cma.createVault("u42", Map.of());
        AgentRef agent = cma.createAgent(new AgentSpec("Tools", null, "claude-opus-5-5", null, null, null, List.of(),
                List.of(new AgentSpec.CustomTool("probe", "Probes.", schema("{\"type\": \"object\"}"))), null));
        String environment = cma.createEnvironment(new EnvironmentSpec("env", null, null, false, false, null));
        String session = cma.createSession(new SessionSpec(agent, environment, null, null, List.of(vault), null,
                List.of(new SessionSpec.MemoryMount(store, false, null))));
        EventStream stream = stream(session);
        cma.send(session, List.of(new Outgoing.UserMessage("go")));
        until(stream, ManagedAgentsContract::idle);

        cma.deleteMemoryStore(store);
        cma.deleteVault(vault);
        cma.send(session, List.of(new Outgoing.Interrupt()));
        until(stream, ManagedAgentsContract::turnOver);
        cma.deleteSession(session);

        assertThat(kindOf(() -> cma.listMemories(store))).isEqualTo(CmaException.Kind.NOT_FOUND);
        assertThat(kindOf(() -> cma.listCredentials(vault))).isEqualTo(CmaException.Kind.NOT_FOUND);
        assertThat(kindOf(() -> cma.getSession(session))).isEqualTo(CmaException.Kind.NOT_FOUND);
        assertThat(kindOf(() -> cma.listEvents(session, null))).isEqualTo(CmaException.Kind.NOT_FOUND);
        assertThat(kindOf(() -> cma.deleteSession(session))).as("deleting again finds nothing").isEqualTo(CmaException.Kind.NOT_FOUND);
        assertThat(kindOf(() -> cma.deleteMemoryStore(store))).isEqualTo(CmaException.Kind.NOT_FOUND);
        assertThat(kindOf(() -> cma.deleteVault(vault))).isEqualTo(CmaException.Kind.NOT_FOUND);
    }

    @Test
    void aSessionThatRunsIsNotDeleted() {
        fake.brain(context -> say("done"));
        String session = newSession(chatAgent());
        fake.hold(session);
        cma.send(session, List.of(new Outgoing.UserMessage("go")));

        assertThat(kindOf(() -> cma.deleteSession(session))).isEqualTo(CmaException.Kind.INVALID_REQUEST);
        assertThat(cma.getSession(session).status()).isEqualTo(SessionInfo.Status.RUNNING);
    }

    private static String sha256(String content) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void whenThePlatformCondensesASession_theStreamAndTheStoredListSaySo() {
        fake.brain(context -> ModelStep.of(ModelStep.compacted(), text("Still here.")));
        String session = newSession(chatAgent());
        EventStream stream = stream(session);

        cma.send(session, List.of(new Outgoing.UserMessage("go")));

        List<CmaEvent> turn = until(stream, ManagedAgentsContract::turnOver);
        assertThat(types(turn)).containsSubsequence("agent.thread_context_compacted", "agent.message");
        assertThat(cma.listEvents(session, null)).filteredOn(CmaEvent.Compacted.class::isInstance).hasSize(1);
    }

    // ================================================================ the tail

    @Test
    void aTailHandsOutStoredEventsThenLiveOnes_eachOnce_acrossABrokenStream() {
        fake.brain(FakeBrains.echo());
        String session = newSession(chatAgent());
        cma.send(session, List.of(new Outgoing.UserMessage("one")));

        try (EventTail tail = EventTail.open(cma, session, null)) {
            List<CmaEvent> seen = new ArrayList<>();
            seen.addAll(untilTail(tail, ManagedAgentsContract::turnOver));
            assertThat(texts(seen)).containsExactly("You said: one");

            cma.send(session, List.of(new Outgoing.UserMessage("two")));
            seen.addAll(untilTail(tail, ManagedAgentsContract::turnOver));

            fake.dropStreams(session);
            cma.send(session, List.of(new Outgoing.UserMessage("three")));
            seen.addAll(untilTail(tail, ManagedAgentsContract::turnOver));
            cma.send(session, List.of(new Outgoing.UserMessage("four")));
            seen.addAll(untilTail(tail, ManagedAgentsContract::turnOver));

            assertThat(texts(seen)).containsExactly("You said: one", "You said: two", "You said: three", "You said: four");
            assertThat(seen.stream().filter(event -> event.processedAt() != null).map(CmaEvent::id)).doesNotHaveDuplicates();
            assertThat(tail.poll(Duration.ofMillis(200))).isEmpty();
        }
    }

    @Test
    void aTailGivesWhatIsStoredInOnePiece_soThatACallerKnowsThePastBeforeItActs() {
        fake.brain(FakeBrains.echo());
        String session = newSession(chatAgent());
        cma.send(session, List.of(new Outgoing.UserMessage("one")));

        try (EventTail tail = EventTail.open(cma, session, null)) {
            assertThat(types(tail.stored())).containsExactly("session.status_running", "user.message", "agent.message",
                    "span.model_request_end", "session.status_idle");
            assertThat(tail.stored()).as("handed out once").isEmpty();

            cma.send(session, List.of(new Outgoing.UserMessage("two")));
            assertThat(texts(untilTail(tail, ManagedAgentsContract::turnOver))).containsExactly("You said: two");
        }
    }

    @Test
    void aTailThatStartsAtAPointInTimeLeavesOutWhatCameBefore() {
        fake.brain(FakeBrains.echo());
        String session = newSession(chatAgent());
        cma.send(session, List.of(new Outgoing.UserMessage("old")));
        Instant mark = cma.listEvents(session, null).getLast().processedAt().plusMillis(1);

        try (EventTail tail = EventTail.open(cma, session, mark)) {
            cma.send(session, List.of(new Outgoing.UserMessage("new")));
            assertThat(texts(untilTail(tail, ManagedAgentsContract::turnOver))).containsExactly("You said: new");
        }
    }

    // ================================================================ helpers

    protected static AgentSpec chatAgent() {
        return new AgentSpec("Chat", null, "claude-opus-5-5", null, "You are helpful.", null, null, null, null);
    }

    protected static AgentSpec toolAgent() {
        return new AgentSpec("Tools", null, "claude-opus-5-5", null, null, null, null, List.of(
                new AgentSpec.CustomTool("read_events", "Reads the events that woke you.", schema("{\"type\": \"object\", \"properties\": {\"limit\": {\"type\": \"integer\"}}}")),
                new AgentSpec.CustomTool("notify_user", "Sends the user a notification.", schema("{\"type\": \"object\", \"properties\": {\"text\": {\"type\": \"string\"}}, \"required\": [\"text\"]}"))),
                null);
    }

    protected static AgentSpec mcpAgent(ToolPolicy policy) {
        return new AgentSpec("Tickets", null, "claude-opus-5-5", null, null, null,
                List.of(new AgentSpec.McpServer("tickets", "https://mcp.example.com/tickets", policy)), null, null);
    }

    protected String newSession(AgentSpec agent) {
        return cma.createSession(new SessionSpec(cma.createAgent(agent),
                cma.createEnvironment(new EnvironmentSpec("env", null, null, false, false, null)), null, null, null));
    }

    protected EventStream stream(String session) {
        EventStream stream = cma.openStream(session);
        open.add(stream);
        return stream;
    }

    /** Reads until an event matches, and returns everything read except events this service does not act on. */
    protected static List<CmaEvent> until(EventStream stream, Predicate<CmaEvent> last) {
        return read(stream::poll, last);
    }

    protected static List<CmaEvent> untilTail(EventTail tail, Predicate<CmaEvent> last) {
        return read(tail::poll, last);
    }

    private static List<CmaEvent> read(java.util.function.Function<Duration, Optional<CmaEvent>> source, Predicate<CmaEvent> last) {
        List<CmaEvent> events = new ArrayList<>();
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (System.nanoTime() < deadline) {
            Optional<CmaEvent> next = source.apply(Duration.ofMillis(100));
            if (next.isEmpty() || next.get() instanceof CmaEvent.Other) {
                continue;
            }
            events.add(next.get());
            if (last.test(next.get())) {
                return events;
            }
        }
        throw new AssertionError("the expected event did not arrive within " + WAIT + "; got " + types(events));
    }

    protected static boolean idle(CmaEvent event) {
        return event instanceof CmaEvent.Idle;
    }

    /** The session is idle and waits for nobody: the turn is over. */
    protected static boolean turnOver(CmaEvent event) {
        return event instanceof CmaEvent.Idle idle && idle.reason() != StopReason.REQUIRES_ACTION;
    }

    protected static List<String> types(List<CmaEvent> events) {
        return events.stream().map(CmaEvent::type).toList();
    }

    private static List<String> texts(List<CmaEvent> events) {
        return events.stream().filter(CmaEvent.AgentMessage.class::isInstance).map(event -> ((CmaEvent.AgentMessage) event).text()).toList();
    }

    protected static <T extends CmaEvent> T lastOf(List<CmaEvent> events, Class<T> type) {
        return events.reversed().stream().filter(type::isInstance).map(type::cast).findFirst()
                .orElseThrow(() -> new AssertionError("no " + type.getSimpleName() + " among " + types(events)));
    }

    protected static CmaException.Kind kindOf(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        CmaException error = catchThrowableOfType(CmaException.class, call);
        assertThat(error).as("a CmaException was expected").isNotNull();
        return error.kind();
    }

    protected static JsonNode schema(String json) {
        return JSON.readTree(json);
    }
}
