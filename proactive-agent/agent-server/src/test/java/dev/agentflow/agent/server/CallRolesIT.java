package dev.agentflow.agent.server;

import static dev.agentflow.agent.cma.fake.ModelStep.custom;
import static dev.agentflow.agent.cma.fake.ModelStep.mcp;
import static dev.agentflow.agent.cma.fake.ModelStep.say;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.agentflow.agent.api.ActionPage;
import dev.agentflow.agent.api.ActionView;
import dev.agentflow.agent.api.AgentJson;
import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.AgentProfileView;
import dev.agentflow.agent.api.CoordinatorConfig;
import dev.agentflow.agent.api.McpServerConfig;
import dev.agentflow.agent.api.PostEventRequest;
import dev.agentflow.agent.api.PostMessageRequest;
import dev.agentflow.agent.api.PreferencesRequest;
import dev.agentflow.agent.api.PreferencesView;
import dev.agentflow.agent.api.ResolveActionRequest;
import dev.agentflow.agent.api.StatsView;
import dev.agentflow.agent.api.StopResult;
import dev.agentflow.agent.api.TaskPage;
import dev.agentflow.agent.api.TaskView;
import dev.agentflow.agent.api.Update;
import dev.agentflow.agent.api.UpdatePage;
import dev.agentflow.agent.api.WorkerConfig;
import dev.agentflow.agent.api.EventAccepted;
import dev.agentflow.agent.cma.AgentRef;
import dev.agentflow.agent.cma.AgentSpec;
import dev.agentflow.agent.cma.AgentSpec.ToolPolicy;
import dev.agentflow.agent.cma.fake.FakeManagedAgents.Execution;
import dev.agentflow.agent.cma.fake.ModelContext;
import dev.agentflow.agent.cma.fake.ModelStep;
import dev.agentflow.agent.cma.fake.ToolOutcome;
import dev.agentflow.agent.server.bridge.TurnHooks.Point;
import dev.agentflow.agent.server.config.AgentProperties;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.SimulatedCrash;
import dev.agentflow.agent.server.support.TestApi;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Nothing holds up the main agent's session: it is the one that serves the user. A tool call that
 * waits for somebody's approval would, so the main agent's tool servers whose calls can wait are
 * not in its session. Each is a role of its own, with an agent behind it that the service keeps in
 * step with the main agent: the main agent hands it the call, the call waits for its approval in
 * that agent's session while the user is answered at once, and what came of the call is reported to
 * the main agent, which tells the user in its own words. The user sees the approval and the main
 * agent; nobody asks them anything twice.
 */
class CallRolesIT extends AgentTestBase {

    private static final String USER = "u42";
    private static final String TICKETS = "https://mcp.acme.example/tickets";
    private static final String WIKI = "https://mcp.acme.example/wiki";
    private static final String PREFERENCES = "/v1/users/u42/preferences";

    @Autowired
    private AgentProperties properties;

    private TestApi acme;
    private TestApi alice;
    /** What read_events gave the main agent in the background, call by call. */
    private final List<JsonNode> mainRead = new ArrayList<>();
    /** What the tools answered the main agent, call by call, as "tool: text" or "tool error: text". */
    private final List<String> answers = new ArrayList<>();
    /** The task of the call that the main agent handed over last. */
    private String lastCall;

    @BeforeEach
    void aMainAgentWithAResearcher_aTicketSystemWhoseCallsTheUserApproves_andAWiki() {
        acme = app(ACME);
        acme.put("/v1/agents/research", new AgentProfileRequest("Researcher", null, null, "You look things up.", null, null))
                .as(AgentProfileView.class);
        acme.put("/v1/agents/default", mainAgent("always_ask", "user")).as(AgentProfileView.class);
        alice = user(acme, USER);
        mainRead.clear();
        answers.clear();
        lastCall = null;
        cma.brain(context -> context.sessionMetadata().get("line").startsWith("work:") ? worker(context)
                : context.userMessage().contains("The user is not here") ? inTheBackground(context) : inConversation(context));
    }

    @AfterEach
    void theLimitsAsTheyWere() {
        properties.getTasks().setMaxUnaskedPerDay(new AgentProperties.Tasks().getMaxUnaskedPerDay());
        properties.getNotify().setPerUserPerDay(new AgentProperties.Notify().getPerUserPerDay());
    }

    private static AgentProfileRequest mainAgent(String ticketsApproval, String approver) {
        return new AgentProfileRequest("Assistant", null, null, "You look after the user.", null,
                List.of(new McpServerConfig("tickets", TICKETS, ticketsApproval, approver),
                        new McpServerConfig("wiki", WIKI, "always_allow", "app")),
                null, null, new CoordinatorConfig(List.of(new WorkerConfig("researcher", "research",
                        "Looks things up and reports what it found.")), null));
    }

    // ================================================================ where the calls are made

    @Test
    void aServerWhoseCallsWaitIsNotInTheMainAgentsSession_butARoleWithAnAgentOfItsOwn() {
        AgentSpec main = platformAgentOf("default");
        assertThat(main.mcpServers()).as("the main agent keeps only what never waits")
                .containsExactly(new AgentSpec.McpServer("wiki", WIKI, ToolPolicy.ALWAYS_ASK));
        assertThat(roles(main)).containsExactly("researcher", "tickets");
        assertThat(main.system()).contains("The tools of tickets are not in this session")
                .contains("do not ask the user for it yourself").doesNotContain("ends the wait");
        String described = main.customTools().stream().filter(tool -> tool.name().equals("delegate_task")).findFirst()
                .orElseThrow().description();
        assertThat(described).contains("- tickets: Makes calls to the tools of tickets for you, in a session of its own. "
                + "Each call waits for the user's approval before it runs")
                .as("its calls are approved one by one: no rule about starting applies").doesNotContain("start without");

        AgentSpec calls = platformAgentOf("default~tickets");
        assertThat(calls.mcpServers()).containsExactly(new AgentSpec.McpServer("tickets", TICKETS, ToolPolicy.ALWAYS_ASK));
        assertThat(calls.customTools()).extracting(AgentSpec.CustomTool::name).as("it asks nobody anything and tells nobody")
                .containsExactly("read_events");
        assertThat(calls.model()).isEqualTo(main.model());
        assertThat(calls.system()).startsWith("You make calls to the tools of tickets for Assistant")
                .contains("Nobody but the main agent sees what you write").doesNotContain("notify_user");
        assertThat(calls.metadata()).isEqualTo(Map.of("app", "acme", "agent", "default~tickets"));
        assertThat(count("SELECT count(*) FROM agent_profile WHERE agent_key LIKE 'default~%'"))
                .as("none for the wiki, whose calls never wait").isEqualTo(1);

        // The agent behind the role is the service's part of the main agent, not an agent of the application.
        assertThat(acme.get("/v1/agents").as(AgentProfileView[].class)).extracting(AgentProfileView::agentKey)
                .containsExactly("default", "research");
        assertThat(acme.get("/v1/agents/default~tickets").status()).isEqualTo(404);
        assertThat(acme.put("/v1/agents/default~tickets", new AgentProfileRequest("Mine", null, null, "Mine.", null, null))
                .status()).isEqualTo(400);
        assertThat(acme.get("/v1/agents/default").as(AgentProfileView.class).mcpServers())
                .as("the application sees what it configured").extracting(McpServerConfig::name).containsExactly("tickets", "wiki");
        assertThat(acme.post("/v1/users/u42/events", new PostEventRequest(null, "ticket.reported", "printer", "default~tickets",
                null, AgentJson.mapper().readTree("{}"), null)).status()).as("nor can it be sent work").isEqualTo(400);
        assertThat(acme.post("/v1/users/u42/messages", new PostMessageRequest(null, "side", "default~tickets", "hello")).status())
                .isEqualTo(400);
    }

    @Test
    void aCallWaitsForItsApprovalInASessionOfItsOwn_andTheUsersNextMessageIsAnsweredAtOnce() {
        userSays(acme, USER, "close ticket T-1");
        untilQuiet();

        assertThat(repliesTo(acme, USER)).as("the main agent has answered").containsExactly("I have asked to close T-1.");
        ActionView approval = theApproval();
        assertThat(approval.approver()).isEqualTo("user");
        assertThat(approval.conversationId()).as("it belongs to the conversation").isEqualTo("default");
        assertThat(approval.tool().server()).isEqualTo("tickets");
        assertThat(approval.tool().input().path("id").asString()).isEqualTo("T-1");
        assertThat(answers).hasSize(1);
        assertThat(answers.getFirst()).startsWith("delegate_task: ").contains("\"role\":\"tickets\"")
                .contains("waits for the user's approval in a session of its own")
                .contains("it is put before the user in the application, so do not ask them for it yourself")
                .endsWith("Tell the user in your reply what you have asked for.\"}");
        assertThat(mainTurns()).as("the main agent is not woken because the call it handed over waits").isEmpty();

        userSays(acme, USER, "how are you");
        assertThat(settle()).as("one turn: nothing waits on the main agent's line").isEqualTo(1);

        assertThat(repliesTo(acme, USER)).containsExactly("I have asked to close T-1.", "Fine, thanks.");
        assertThat(conversationOutcomes()).as("no reply was ended for it").containsExactly("replied", "replied");
        assertThat(theApproval().actionId()).as("and the approval still waits for the user").isEqualTo(approval.actionId());
        assertThat(cma.executions()).as("nothing was called yet").isEmpty();
    }

    @Test
    void approved_theCallIsMade_andTheUserHearsWhatCameOfItOnce() {
        userSays(acme, USER, "close ticket T-1");
        untilQuiet();
        String conversationSession = sessionOf("conv:default");

        resolve(theApproval(), new ResolveActionRequest("approve", null, null));
        untilQuiet();

        assertThat(cma.executions()).extracting(Execution::server, Execution::tool).containsExactly(
                org.assertj.core.groups.Tuple.tuple("tickets", "close_ticket"));
        assertThat(cma.executions().getFirst().sessionId()).as("in the session of the agent that makes the calls")
                .isNotEqualTo(conversationSession).isEqualTo(sessionOf("work:" + theTask().taskId()));
        assertThat(repliesTo(acme, USER)).as("told once, in the main agent's words")
                .containsExactly("I have asked to close T-1.", "About Close ticket T-1: Closed T-1.");
        assertThat(mainTurns()).containsExactly("notified");
        assertThat(mainRead.getFirst().path("reports")).extracting(report -> report.path("kind").asString())
                .as("what was decided, and what came of it; nothing about the wait").containsExactly("decided", "report");
        assertThat(mainRead.getFirst().path("reports").path(0).path("text").asString())
                .isEqualTo("The user approved tickets.close_ticket, the call you handed over on \"Close ticket T-1\". It is "
                        + "being made; you hear what came of it.");

        TaskView task = theTask();
        assertThat(task.status()).as("one call, one task").isEqualTo("closed");
        assertThat(task.closedBy()).isEqualTo("service");
        assertThat(task.closedReason()).isEqualTo("the call is done");
        assertThat(task.role()).isEqualTo("tickets");
        assertThat(task.agent()).isEqualTo("default~tickets");
        assertThat(task.authorizedBy()).isEqualTo("conversation");
        assertThat(count("SELECT count(*) FROM task_note WHERE kind = 'closed'"))
                .as("the main agent is not told of the closing, which is part of the call").isZero();

        // The user's client sees the approval and the main agent, not the main agent's way of making the call.
        assertThat(alice.get("/v1/users/u42/tasks?status=all").as(TaskPage.class).tasks()).isEmpty();
        assertThat(alice.get("/v1/users/u42/tasks/" + task.taskId()).status()).isEqualTo(404);
        assertThat(alice.post("/v1/users/u42/tasks/" + task.taskId() + "/close", null).status()).isEqualTo(404);
        assertThat(updates()).doesNotContain(Update.TASK_CREATED, Update.TASK_UPDATED)
                .contains(Update.ACTION_CREATED, Update.ACTION_RESOLVED);
        assertThat(acme.get("/v1/users/u42/stats").as(StatsView.class).tasks().made())
                .as("nor is it counted among the tasks of workers: it is an action").isZero();
    }

    @Test
    void declined_theCallIsNotMade_andTheMainAgentKnowsWhoDeclinedIt() {
        userSays(acme, USER, "close ticket T-1");
        untilQuiet();

        resolve(theApproval(), new ResolveActionRequest("deny", null, "not today"));
        untilQuiet();

        assertThat(cma.executions()).isEmpty();
        assertThat(mainRead.getFirst().path("reports").path(0).path("text").asString())
                .isEqualTo("The user declined tickets.close_ticket, the call you handed over on \"Close ticket T-1\": not "
                        + "today. It is not made.");
        assertThat(mainRead.getFirst().path("reports").path(1).path("text").asString()).startsWith("Not closed:");
        assertThat(repliesTo(acme, USER)).as("the user declined it themselves: they know")
                .containsExactly("I have asked to close T-1.");
        assertThat(theTask().status()).isEqualTo("closed");
    }

    @Test
    void aCallIsNotPutBeforeTheUserTwice_evenWhenTheMainAgentWouldHaveThemConfirmItFirst() {
        userSays(acme, USER, "carefully close ticket T-2");
        untilQuiet();

        assertThat(answers.getFirst()).startsWith("delegate_task: ").contains("Handed over.");
        assertThat(count("SELECT count(*) FROM delegated_task WHERE status = 'proposed'")).isZero();
        assertThat(repliesTo(acme, USER)).as("no proposal in the conversation: the approval is what the user decides")
                .containsExactly("I am on it.");
        assertThat(theApproval().tool().input().path("id").asString()).isEqualTo("T-2");
    }

    @Test
    void whenTheUserChangesTheirMind_theMainAgentWithdrawsTheCall_andItsApprovalWithIt() {
        userSays(acme, USER, "close ticket T-1");
        untilQuiet();
        ActionView approval = theApproval();

        userSays(acme, USER, "never mind");
        untilQuiet();

        assertThat(acme.get("/v1/users/u42/actions").as(ActionPage.class).actions()).as("nothing waits for the user").isEmpty();
        assertThat(acme.get("/v1/users/u42/actions/" + approval.actionId()).as(ActionView.class).status()).isEqualTo("withdrawn");
        assertThat(cma.executions()).isEmpty();
        assertThat(theTask().status()).isEqualTo("closed");
        assertThat(theTask().closedBy()).isEqualTo("agent");
        assertThat(repliesTo(acme, USER)).containsExactly("I have asked to close T-1.", "As you wish.");
        assertThat(mainTurns()).as("nothing more comes of it").isEmpty();
        assertThat(count("SELECT count(*) FROM task_note WHERE kind = 'report'")).isZero();
    }

    @Test
    void stoppingTheReplyLeavesTheCallThatWasHandedOver_toTheApproval() {
        userSays(acme, USER, "close ticket T-1");
        untilQuiet();
        ActionView approval = theApproval();

        alice.post("/v1/users/u42/conversations/default/stop", null).as(StopResult.class);
        untilQuiet();

        assertThat(theApproval().actionId()).as("what the user decides is still theirs to decide").isEqualTo(approval.actionId());
        resolve(approval, new ResolveActionRequest("approve", null, null));
        untilQuiet();
        assertThat(cma.executions()).hasSize(1);
    }

    @Test
    void aCallThatTheApplicationApproves_isNothingForTheUserToDo() {
        acme.put("/v1/agents/default", mainAgent("always_ask", "app")).as(AgentProfileView.class);
        userSays(acme, USER, "close ticket T-1");
        untilQuiet();

        assertThat(answers.getFirst()).contains("waits for the application's approval")
                .contains("the application decides it, and the user has nothing to do");
        assertThat(alice.get("/v1/users/u42/actions").as(ActionPage.class).actions()).as("not the user's to decide").isEmpty();
        ActionView approval = acme.get("/v1/users/u42/actions").as(ActionPage.class).actions().getFirst();
        assertThat(approval.approver()).isEqualTo("app");

        resolve(approval, new ResolveActionRequest("approve", null, null));
        untilQuiet();
        assertThat(cma.executions()).hasSize(1);
        assertThat(repliesTo(acme, USER)).last().isEqualTo("About Close ticket T-1: Closed T-1.");
    }

    // ================================================================ on the main agent's own initiative

    @Test
    void inTheBackground_aCallStartsAtOnceToo_andDoesNotCountAsWorkStartedUnasked() {
        properties.getTasks().setMaxUnaskedPerDay(0);
        event("{\"close\": \"T-5\"}");
        untilQuiet();

        assertThat(answers.getLast()).startsWith("delegate_task: ").doesNotContain("held");
        assertThat(theTask().authorizedBy()).isEqualTo("policy");
        assertThat(theApproval().tool().input().path("id").asString()).isEqualTo("T-5");
    }

    @Test
    void aCallThatTheUserApproved_isWhatTheyWaitFor_soWhatCameOfItReachesThemPastTheDailyLimit() {
        event("{\"close\": \"T-5\"}");
        untilQuiet();
        properties.getNotify().setPerUserPerDay(0);

        resolve(theApproval(), new ResolveActionRequest("approve", null, null));
        untilQuiet();

        assertThat(theTask().authorizedBy()).as("the user's approval is their word for it").isEqualTo("user");
        assertThat(repliesTo(acme, USER)).containsExactly("About Close ticket T-5: Closed T-5.");
        assertThat(count("SELECT count(*) FROM message WHERE kind = 'notification' AND asked")).isEqualTo(1);
    }

    @Test
    void callsHandedOverInTheBackground_leaveTheWorkersTheirRoomToStartUnasked() {
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You look after the user.", null,
                List.of(new McpServerConfig("tickets", TICKETS, "always_ask", "user")), null, null,
                new CoordinatorConfig(List.of(new WorkerConfig("researcher", "research", "Looks things up.",
                        WorkerConfig.ALWAYS_ALLOW)), null))).as(AgentProfileView.class);
        properties.getTasks().setMaxUnaskedPerDay(1);
        event("{\"close\": \"T-5\"}");
        untilQuiet();

        event("{\"look_into\": \"the printer\"}");
        untilQuiet();

        assertThat(jdbc.sql("SELECT authorized_by FROM delegated_task WHERE role = 'researcher'").query(String.class).single())
                .as("the one task a day that may start unasked is still there").isEqualTo("policy");
    }

    @Test
    void aQuietUserIsNotPutBeforeACallThatTheyDidNotAskFor() {
        assertThat(acme.put(PREFERENCES, new PreferencesRequest("quiet")).as(PreferencesView.class).proactivity()).isEqualTo("quiet");
        event("{\"close\": \"T-5\"}");
        untilQuiet();

        assertThat(answers.getLast()).startsWith("delegate_task error: Not handed over: the call would wait for the user's "
                + "approval, and so be put before them, and they have asked to hear from you only what is key");
        assertThat(alice.get("/v1/users/u42/actions").as(ActionPage.class).actions()).isEmpty();
        assertThat(count("SELECT count(*) FROM delegated_task")).isZero();
    }

    @Test
    void butWhatComesOfWorkTheyAskedFor_isStillTheirs() {
        acme.put(PREFERENCES, new PreferencesRequest("quiet")).as(PreferencesView.class);
        userSays(acme, USER, "find and close the ticket about the printer");
        untilQuiet();

        assertThat(answers).hasSize(2);
        assertThat(answers.getLast()).as("handed over when the researcher's report came").startsWith("delegate_task: ");
        assertThat(theApproval().tool().input().path("id").asString()).isEqualTo("T-9");
    }

    @Test
    void aCallOfAnApplicationThatApproves_isNotKeptFromAQuietUser() {
        acme.put("/v1/agents/default", mainAgent("always_ask", "app")).as(AgentProfileView.class);
        acme.put(PREFERENCES, new PreferencesRequest("quiet")).as(PreferencesView.class);
        event("{\"close\": \"T-5\"}");
        untilQuiet();

        assertThat(answers.getLast()).startsWith("delegate_task: ");
        assertThat(acme.get("/v1/users/u42/actions").as(ActionPage.class).actions()).hasSize(1);
    }

    // ================================================================ in step with the main agent

    @Test
    void aServerWhoseCallsNoLongerWait_isBackInTheMainAgentsSession() {
        acme.put("/v1/agents/default", mainAgent("always_allow", "user")).as(AgentProfileView.class);

        AgentSpec main = platformAgentOf("default");
        assertThat(main.mcpServers()).extracting(AgentSpec.McpServer::name).containsExactly("tickets", "wiki");
        assertThat(roles(main)).containsExactly("researcher");
        assertThat(main.system()).doesNotContain("are not in this session");
    }

    @Test
    void whatTheMainAgentRunsOnIsWhatItsCallsRunOn() {
        AgentProfileRequest changed = new AgentProfileRequest("Concierge", "another-model", "low", "You look after the user.",
                null, List.of(new McpServerConfig("tickets", TICKETS, "auto", "user")), new java.math.BigDecimal("2.50"), null,
                new CoordinatorConfig(List.of(), null));
        acme.put("/v1/agents/default", changed).as(AgentProfileView.class);

        AgentSpec calls = platformAgentOf("default~tickets");
        assertThat(calls.model()).isEqualTo("another-model");
        assertThat(calls.effort()).isEqualTo("low");
        // Its tools cannot be undone, as far as the configuration says: they wait on the platform, for the service to decide.
        assertThat(calls.mcpServers()).containsExactly(new AgentSpec.McpServer("tickets", TICKETS, ToolPolicy.ALWAYS_ASK));
        assertThat(calls.system()).contains("for Concierge").contains("The call may wait for the user's approval");
        assertThat(roles(platformAgentOf("default"))).as("a main agent with no workers, only calls to hand over")
                .containsExactly("tickets");
        assertThat(count("SELECT revision FROM agent_profile WHERE agent_key = 'default~tickets'")).isEqualTo(2);
    }

    @Test
    void afterAnUpgrade_aMainAgentGetsTheAgentsOfItsCallsAtItsNextTurn() {
        // As an earlier version of the service left it: the server was in the main agent's session, and had no agent.
        jdbc.sql("DELETE FROM agent_profile WHERE agent_key = 'default~tickets'").update();
        jdbc.sql("UPDATE agent_profile SET provisioned_hash = 'before the upgrade' WHERE agent_key = 'default'").update();

        userSays(acme, USER, "close ticket T-1");
        untilQuiet();

        assertThat(roles(platformAgentOf("default"))).containsExactly("researcher", "tickets");
        assertThat(platformAgentOf("default~tickets").mcpServers()).extracting(AgentSpec.McpServer::name).containsExactly("tickets");
        assertThat(theApproval().tool().input().path("id").asString()).isEqualTo("T-1");
    }

    @Test
    void aServerNameThatCannotBeARoleIsRefused() {
        String long33 = "a".repeat(33);
        TestApi.Reply tooLong = acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", null,
                List.of(new McpServerConfig(long33, TICKETS, "always_ask", "user")), null, null,
                new CoordinatorConfig(List.of(), null)));
        assertThat(tooLong.status()).isEqualTo(400);
        assertThat(tooLong.body().path("detail").asString()).contains("at most 32 characters");

        TestApi.Reply clash = acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", null,
                List.of(new McpServerConfig("researcher", TICKETS, "always_ask", "user")), null, null,
                new CoordinatorConfig(List.of(new WorkerConfig("researcher", "research", "Looks things up.")), null)));
        assertThat(clash.status()).isEqualTo(400);
        assertThat(clash.body().path("detail").asString()).contains("the role of one of its workers already");

        assertThat(acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", null,
                List.of(new McpServerConfig(long33, TICKETS, "always_allow", "user")), null, null,
                new CoordinatorConfig(List.of(), null))).status()).as("a server whose calls never wait is no role").isEqualTo(200);
        assertThat(acme.put("/v1/agents/plain", new AgentProfileRequest("Plain", null, null, "You help.", null,
                List.of(new McpServerConfig(long33, TICKETS, "always_ask", "user")))).status())
                .as("nor is one of an agent that is not a main agent").isEqualTo(201);
    }

    // ================================================================ once

    @ParameterizedTest
    @EnumSource(value = Point.class, names = {"TOOLS_RUN", "ANSWERS_SENT", "RESULT_STORED"})
    void whereverTheAgentOfTheCallDiesAfterTheApproval_theCallIsMadeOnce_andTheUserToldOnce(Point point) {
        userSays(acme, USER, "close ticket T-1");
        untilQuiet();
        resolve(theApproval(), new ResolveActionRequest("approve", null, null));
        deliver();
        hooks.crashAt(point);

        assertThatThrownBy(() -> worker.runOnce()).isInstanceOf(SimulatedCrash.class);
        leaseRunsOut();
        untilQuiet();

        assertThat(cma.executions()).hasSize(1);
        assertThat(repliesTo(acme, USER)).containsExactly("I have asked to close T-1.", "About Close ticket T-1: Closed T-1.");
        assertThat(count("SELECT count(*) FROM task_note WHERE kind = 'report'")).isEqualTo(1);
        assertThat(theTask().status()).isEqualTo("closed");
    }

    @ParameterizedTest
    @ValueSource(strings = {"approve", "deny"})
    void whatWasDecidedAboutACallWhoseSessionWasLost_standsInTheNewSession_andNobodyIsAskedAgain(String decision) {
        userSays(acme, USER, "close ticket T-1");
        untilQuiet();
        ActionView approval = theApproval();
        String lost = sessionOf("work:" + theTask().taskId());
        // The call's session ends while the call waits, as when the platform loses it.
        cma.terminate(lost);

        resolve(approval, new ResolveActionRequest(decision, null, decision.equals("deny") ? "not today" : null));
        untilQuiet();

        assertThat(sessionOf("work:" + theTask().taskId())).as("the turn started over in a new session").isNotEqualTo(lost);
        assertThat(count("SELECT count(*) FROM action")).as("and made the call again, which nobody was asked about").isEqualTo(1);
        assertThat(cma.executions()).as("the decision stands").hasSize(decision.equals("approve") ? 1 : 0);
        assertThat(repliesTo(acme, USER)).last().isEqualTo(decision.equals("approve") ? "About Close ticket T-1: Closed T-1."
                : "I have asked to close T-1.");
        assertThat(theTask().status()).isEqualTo("closed");
    }

    // ================================================================ the agents

    /**
     * The main agent in a conversation. "close ticket T" hands the call over, and "carefully close
     * ticket T" asks to have the user confirm it first; "never mind" withdraws the last call; "find
     * and close the ticket about X" hands the finding to the researcher; anything else it answers.
     */
    private ModelStep inConversation(ModelContext context) {
        String said = context.userMessage().lines().reduce((first, second) -> second).orElse("");
        if (context.step() > 0) {
            context.toolResults().forEach(this::heard);
            ToolOutcome done = context.toolResults().getFirst();
            return say(done.error() ? "I could not: " + done.text()
                    : said.startsWith("close ticket ") ? "I have asked to close " + said.substring("close ticket ".length()) + "."
                    : said.equals("never mind") ? "As you wish." : "I am on it.");
        }
        if (said.startsWith("close ticket ")) {
            return ModelStep.of(handOver(said.substring("close ticket ".length())));
        }
        if (said.startsWith("carefully close ticket ")) {
            String ticket = said.substring("carefully close ticket ".length());
            ObjectNode input = AgentJson.mapper().createObjectNode();
            input.put("role", "tickets").put("title", "Close ticket " + ticket).put("instructions", "close_ticket " + ticket)
                    .put("summary", "I would close " + ticket + ".").put("ask_first", true);
            return ModelStep.of(custom("delegate_task", input.toString()));
        }
        if (said.equals("never mind") && lastCall != null) {
            return ModelStep.of(custom("close_task", args("task_id", lastCall, "reason", "the user changed their mind")));
        }
        if (said.startsWith("find and close the ticket about ")) {
            return ModelStep.of(custom("delegate_task", args("role", "researcher", "title", "Find the ticket about "
                    + said.substring("find and close the ticket about ".length()), "instructions", "Find it.")));
        }
        return say("Fine, thanks.");
    }

    /**
     * The main agent in the background. An event that says {@code close} makes it hand that call over
     * by itself, and one that says {@code look_into} makes it hand that to the researcher. A report of
     * the researcher's makes it hand over the closing of what was found; one of a call it tells the
     * user about, unless the user declined the call themselves.
     */
    private ModelStep inTheBackground(ModelContext context) {
        if (context.step() == 0) {
            return context.userMessage().contains("Call read_events") ? ModelStep.of(custom("read_events", "{}")) : say("Looked.");
        }
        ToolOutcome read = context.resultOf("read_events");
        if (read == null) {
            context.toolResults().forEach(this::heard);
            return say("Done for now.");
        }
        JsonNode waiting = AgentJson.mapper().readTree(read.text());
        mainRead.add(waiting);
        for (JsonNode event : waiting.path("events")) {
            if (event.path("data").has("close")) {
                return ModelStep.of(handOver(event.path("data").path("close").asString()));
            }
            if (event.path("data").has("look_into")) {
                String what = event.path("data").path("look_into").asString();
                ObjectNode input = AgentJson.mapper().createObjectNode();
                input.put("role", "researcher").put("title", "Look into " + what).put("instructions", "Look into " + what)
                        .put("summary", "I can look into " + what + ".");
                return ModelStep.of(custom("delegate_task", input.toString()));
            }
        }
        boolean declinedByTheUser = false;
        for (JsonNode report : waiting.path("reports")) {
            declinedByTheUser |= report.path("text").asString().startsWith("The user declined");
        }
        for (JsonNode report : waiting.path("reports")) {
            if (!"report".equals(report.path("kind").asString())) {
                continue;
            }
            if (report.path("role").asString().equals("researcher")) {
                return ModelStep.of(handOver(report.path("text").asString()));
            }
            if (!declinedByTheUser) {
                return ModelStep.of(custom("notify_user", args("text", "About " + report.path("title").asString() + ": "
                        + report.path("text").asString())));
            }
        }
        return say("Noted.");
    }

    /** The researcher finds T-9. The agent of the ticket system's calls makes the call it is handed. */
    private ModelStep worker(ModelContext context) {
        if (context.step() == 0) {
            return ModelStep.of(custom("read_events", "{}"));
        }
        if (!context.agent().metadata().getOrDefault("agent", "").contains("~")) {
            return say("T-9");
        }
        ToolOutcome read = context.resultOf("read_events");
        if (read != null) {
            String asked = AgentJson.mapper().readTree(read.text()).path("messages").path(0).path("text").asString();
            return ModelStep.of(mcp("tickets", "close_ticket", args("id", asked.substring("close_ticket ".length()))));
        }
        ToolOutcome closed = context.toolResults().getFirst();
        String id = AgentJson.mapper().readTree(context.history().stream()
                .filter(event -> event instanceof dev.agentflow.agent.cma.CmaEvent.ToolUse)
                .map(event -> ((dev.agentflow.agent.cma.CmaEvent.ToolUse) event).input().toString())
                .reduce((first, second) -> second).orElse("{}")).path("id").asString();
        return say(closed.error() ? "Not closed: " + closed.text() : "Closed " + id + ".");
    }

    private static ModelStep.Block handOver(String ticket) {
        return custom("delegate_task", args("role", "tickets", "title", "Close ticket " + ticket,
                "instructions", "close_ticket " + ticket));
    }

    private void heard(ToolOutcome answer) {
        answers.add(answer.tool() + (answer.error() ? " error: " : ": ") + answer.text());
        if ("delegate_task".equals(answer.tool()) && !answer.error()) {
            JsonNode handed = AgentJson.mapper().readTree(answer.text());
            if ("tickets".equals(handed.path("role").asString())) {
                lastCall = handed.path("task_id").asString();
            }
        }
    }

    // ================================================================ helpers

    private AgentSpec platformAgentOf(String agentKey) {
        return jdbc.sql("SELECT cma_agent_id, cma_agent_version FROM agent_profile WHERE app_id = 'acme' AND agent_key = :key")
                .param("key", agentKey)
                .query((rs, n) -> cma.agentSpec(new AgentRef(rs.getString(1), rs.getInt(2))))
                .single();
    }

    private static List<String> roles(AgentSpec agent) {
        List<String> roles = new ArrayList<>();
        agent.customTools().stream().filter(tool -> tool.name().equals("delegate_task")).findFirst()
                .ifPresent(tool -> tool.inputSchema().path("properties").path("role").path("enum")
                        .forEach(role -> roles.add(role.asString())));
        return roles;
    }

    /** The one approval that waits, as the application sees it. */
    private ActionView theApproval() {
        List<ActionView> waiting = acme.get("/v1/users/u42/actions").as(ActionPage.class).actions();
        assertThat(waiting).hasSize(1);
        return waiting.getFirst();
    }

    private void resolve(ActionView action, ResolveActionRequest decision) {
        TestApi decider = "user".equals(action.approver()) ? alice : acme;
        decider.post("/v1/users/u42/actions/" + action.actionId() + "/resolve", decision).as(ActionView.class);
    }

    /** The one task there is, as the application sees it: with its API key, the application sees all of them. */
    private TaskView theTask() {
        List<TaskView> tasks = acme.get("/v1/users/u42/tasks?status=all").as(TaskPage.class).tasks();
        return tasks.stream().filter(task -> task.agent().contains("~")).reduce((first, second) -> second).orElseThrow();
    }

    private EventAccepted event(String data) {
        return acme.post("/v1/users/u42/events", new PostEventRequest(null, "ticket.reported", "printer", null, null,
                AgentJson.mapper().readTree(data), null)).as(EventAccepted.class);
    }

    private String sessionOf(String line) {
        return cma.sessionIds().stream().filter(session -> line.equals(cma.sessionSpec(session).metadata().get("line")))
                .reduce((first, second) -> second).orElseThrow();
    }

    /** How the main agent's turns in the background ended, in order. */
    private List<String> mainTurns() {
        return jdbc.sql("""
                SELECT outcome FROM turn WHERE merge_key = 'conv:default' AND outcome IN ('silent', 'notified')
                 ORDER BY created_at, run_id
                """).query(String.class).list();
    }

    private List<String> conversationOutcomes() {
        return jdbc.sql("SELECT outcome FROM turn WHERE merge_key = 'conv:default' ORDER BY created_at, run_id")
                .query(String.class).list();
    }

    private List<String> updates() {
        return acme.get("/v1/users/u42/updates?after=0&limit=500").as(UpdatePage.class).updates().stream().map(Update::type).toList();
    }

    private int untilQuiet() {
        int runs = 0;
        for (int settled = settle(); settled > 0; settled = settle()) {
            runs += settled;
        }
        return runs;
    }

    private static String args(String... namesAndValues) {
        ObjectNode input = AgentJson.mapper().createObjectNode();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            input.put(namesAndValues[i], namesAndValues[i + 1]);
        }
        return input.toString();
    }
}
