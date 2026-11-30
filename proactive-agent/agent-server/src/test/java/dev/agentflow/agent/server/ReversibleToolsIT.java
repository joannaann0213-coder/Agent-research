package dev.agentflow.agent.server;

import static dev.agentflow.agent.cma.fake.ModelStep.custom;
import static dev.agentflow.agent.cma.fake.ModelStep.mcp;
import static dev.agentflow.agent.cma.fake.ModelStep.say;
import static org.assertj.core.api.Assertions.assertThat;

import dev.agentflow.agent.api.ActionView;
import dev.agentflow.agent.api.AgentJson;
import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.AgentProfileView;
import dev.agentflow.agent.api.CoordinatorConfig;
import dev.agentflow.agent.api.McpServerConfig;
import dev.agentflow.agent.api.PostEventRequest;
import dev.agentflow.agent.api.ResolveActionRequest;
import dev.agentflow.agent.api.WorkerConfig;
import dev.agentflow.agent.cma.AgentSpec;
import dev.agentflow.agent.cma.AgentSpec.ToolPolicy;
import dev.agentflow.agent.cma.fake.FakeManagedAgents;
import dev.agentflow.agent.cma.fake.ModelContext;
import dev.agentflow.agent.cma.fake.ModelStep;
import dev.agentflow.agent.cma.fake.ToolOutcome;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.TestApi;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Tools whose effect cannot be undone. The application names the tools of a server that can be
 * undone; every other one runs for what the user asked, and on the agent's own initiative only once
 * the approver has agreed. A main agent, which stands by for the user, is declined such a call in
 * the background and proposes it instead.
 */
class ReversibleToolsIT extends AgentTestBase {

    private static final String MAIL = "https://mcp.mail.example/mcp";
    /** A mail server whose calls run without asking; archiving can be undone, sending cannot. */
    private static final McpServerConfig MAILBOX = new McpServerConfig("mail", MAIL, "always_allow", "user", List.of("archive_email"));

    private TestApi acme;
    /** What the tools answered, call by call. */
    private final List<String> answers = new ArrayList<>();

    @BeforeEach
    void anApplication() {
        acme = app(ACME);
        answers.clear();
        cma.brain(this::play);
    }

    /**
     * In a conversation, "send" sends an email, "archive" archives one, "mail it" hands Bob's mail to
     * the mailer and "look for offers" hands a search to it. In the background, the event says what to
     * do; a worker's report of what it found is acted on by sending the email. A worker sends the mail
     * it is asked to send, and reports what it found otherwise.
     */
    private ModelStep play(ModelContext context) {
        return context.sessionMetadata().get("line").startsWith("work:") ? worker(context) : agent(context);
    }

    private ModelStep worker(ModelContext context) {
        if (context.step() == 0) {
            return ModelStep.of(custom("read_events", "{}"));
        }
        ToolOutcome result = context.toolResults().getFirst();
        if ("read_events".equals(result.tool())) {
            return result.text().contains("Send Bob") ? ModelStep.of(mcp("mail", "send_email", "{\"to\": \"bob@example.com\"}"))
                    : say("Found three offers.");
        }
        answers.add((result.error() ? "error: " : "") + result.text());
        return say("Sent.");
    }

    private ModelStep agent(ModelContext context) {
        if (context.step() > 0) {
            ToolOutcome result = context.toolResults().getFirst();
            if ("read_events".equals(result.tool())) {
                JsonNode read = AgentJson.mapper().readTree(result.text());
                if (read.path("reports").size() > 0) {
                    // What the worker found is mailed to Bob; that the worker sent something is only told.
                    return read.path("reports").toString().contains("Found")
                            ? ModelStep.of(mcp("mail", "send_email", "{\"to\": \"bob@example.com\"}")) : say("Told the user.");
                }
                JsonNode data = read.path("events").path(0).path("data");
                return switch (data.path("do").asString("")) {
                    case "send" -> ModelStep.of(mcp("mail", "send_email", "{\"to\": \"bob@example.com\"}"));
                    case "archive" -> ModelStep.of(mcp("mail", "archive_email", "{\"id\": \"m-1\"}"));
                    case "hand" -> ModelStep.of(custom("delegate_task", "{\"role\": \"mailer\", \"title\": \"Mail Bob\", "
                            + "\"instructions\": \"Send Bob the invoice.\"}"));
                    default -> say("Nothing to do.");
                };
            }
            answers.add((result.error() ? "error: " : "") + result.text());
            return say("Done.");
        }
        String said = context.userMessage().lines().reduce((first, second) -> second).orElse("");
        if (context.userMessage().contains("Call read_events")) {
            return ModelStep.of(custom("read_events", "{}"));
        }
        return switch (said) {
            case "send" -> ModelStep.of(mcp("mail", "send_email", "{\"to\": \"bob@example.com\"}"));
            case "archive" -> ModelStep.of(mcp("mail", "archive_email", "{\"id\": \"m-1\"}"));
            case "mail it" -> ModelStep.of(custom("delegate_task", "{\"role\": \"mailer\", \"title\": \"Mail Bob\", "
                    + "\"instructions\": \"Send Bob the invoice.\"}"));
            case "look for offers" -> ModelStep.of(custom("delegate_task", "{\"role\": \"mailer\", \"title\": \"Offers\", "
                    + "\"instructions\": \"Look for offers.\"}"));
            default -> say("You said: " + said);
        };
    }

    private void anAgentWithAMailbox() {
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", null, List.of(MAILBOX)))
                .as(AgentProfileView.class);
    }

    private void aMainAgentWithAMailboxAndAMailer() {
        acme.put("/v1/agents/mailer", new AgentProfileRequest("Mailer", null, null, "You send mail.", null, List.of(MAILBOX)))
                .as(AgentProfileView.class);
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You look after the user.", null,
                List.of(MAILBOX), null, null, new CoordinatorConfig(List.of(new WorkerConfig("mailer", "mailer",
                        "Sends mail for the user.", WorkerConfig.ALWAYS_ALLOW)), null))).as(AgentProfileView.class);
    }

    /** Settles until nothing more is under way: a worker's turn comes after the turn that handed it the task. */
    private int untilQuiet() {
        int runs = 0;
        for (int settled = settle(); settled > 0; settled = settle()) {
            runs += settled;
        }
        return runs;
    }

    private void event(String what, String subject) {
        acme.post("/v1/users/u42/events", new PostEventRequest(null, "mail.due", subject, null, null,
                AgentJson.mapper().readTree("{\"do\": \"" + what + "\"}"), null)).as(Object.class);
    }

    @Test
    void onThePlatform_everyToolThatCannotBeUndoneWaits_andTheOthersHaveTheServersPolicy() {
        anAgentWithAMailbox();

        AgentSpec.McpServer server = cma.agentSpec(cma.agents().getLast()).mcpServers().getFirst();

        assertThat(server.policy()).isEqualTo(ToolPolicy.ALWAYS_ASK);
        assertThat(server.tools()).containsExactly(Map.entry("archive_email", ToolPolicy.ALWAYS_ALLOW));
        assertThat(acme.get("/v1/agents/default").as(AgentProfileView.class).mcpServers().getFirst().reversibleTools())
                .containsExactly("archive_email");
    }

    @Test
    void whatTheUserAsksForRuns_evenWhatCannotBeUndone() {
        anAgentWithAMailbox();

        userSays(acme, "u42", "send");
        settle();

        assertThat(cma.executions()).extracting(FakeManagedAgents.Execution::tool).containsExactly("send_email");
        assertThat(count("SELECT count(*) FROM action")).as("nobody is asked").isZero();
        assertThat(repliesTo(acme, "u42")).containsExactly("Done.");
    }

    @Test
    void inTheBackground_whatCanBeUndoneRuns_andWhatCannotWaitsForTheApprover() {
        anAgentWithAMailbox();

        event("archive", "inbox-cleanup");
        event("send", "invoice-77");
        settle();

        assertThat(cma.executions()).extracting(FakeManagedAgents.Execution::tool).containsExactly("archive_email");
        ActionView waiting = acme.get("/v1/users/u42/actions").as(dev.agentflow.agent.api.ActionPage.class).actions()
                .getFirst();
        assertThat(waiting.tool().name()).isEqualTo("send_email");
        assertThat(waiting.approver()).isEqualTo("user");

        acme.post("/v1/users/u42/actions/" + waiting.actionId() + "/resolve", new ResolveActionRequest("approve", null, null))
                .as(Object.class);
        settle();

        assertThat(cma.executions()).extracting(FakeManagedAgents.Execution::tool).containsExactly("archive_email", "send_email");
    }

    @Test
    void aMainAgentInTheBackground_isDeclinedWhatCannotBeUndone_andProposesItInstead() {
        aMainAgentWithAMailboxAndAMailer();

        event("send", "invoice-77");
        settle();
        event("archive", "inbox-cleanup");
        settle();

        assertThat(cma.executions()).extracting(FakeManagedAgents.Execution::tool).containsExactly("archive_email");
        assertThat(answers).anyMatch(answer -> answer.contains("Not done: send_email cannot be undone, and the user did not "
                + "ask for it. Propose it to the user"));
        assertThat(count("SELECT count(*) FROM action")).as("its session waits for nobody").isZero();
    }

    @Test
    void aWorker_sendsWhatTheUserAskedFor_butWaitsForTheApprover_onTheMainAgentsOwnInitiative() {
        aMainAgentWithAMailboxAndAMailer();

        userSays(acme, "u42", "mail it");
        untilQuiet();
        assertThat(cma.executions()).extracting(FakeManagedAgents.Execution::tool).as("asked for in the conversation")
                .containsExactly("send_email");

        event("hand", "invoice-78");
        untilQuiet();

        assertThat(cma.executions()).as("begun on its own initiative").hasSize(1);
        assertThat(acme.get("/v1/users/u42/actions").as(dev.agentflow.agent.api.ActionPage.class).actions())
                .singleElement().satisfies(action -> assertThat(action.tool().name()).isEqualTo("send_email"));
    }

    @Test
    void whatTheMainAgentDoesWithTheReportOfATaskTheUserAskedFor_isWhatTheUserAskedFor() {
        aMainAgentWithAMailboxAndAMailer();

        userSays(acme, "u42", "look for offers");
        untilQuiet();

        assertThat(cma.executions()).extracting(FakeManagedAgents.Execution::tool).as("in the background, on the report")
                .containsExactly("send_email");
        assertThat(count("SELECT count(*) FROM action")).isZero();
    }

    @Test
    void aToolThatCanBeUndone_waitsForWhomItsServerNames_whenThePlatformAsks() {
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", null,
                List.of(new McpServerConfig("mail", MAIL, "auto", "user", List.of("archive_email"))))).as(AgentProfileView.class);
        cma.autoJudge((server, tool, input) -> dev.agentflow.agent.cma.CmaEvent.Permission.ASK);

        userSays(acme, "u42", "archive");
        settle();

        assertThat(cma.executions()).as("the user asked, but the platform asks the approver").isEmpty();
        assertThat(acme.get("/v1/users/u42/actions").as(dev.agentflow.agent.api.ActionPage.class).actions())
                .singleElement().satisfies(action -> assertThat(action.tool().name()).isEqualTo("archive_email"));
    }

    @Test
    void theToolsThatCanBeUndone_areNamedAsTheServerNamesThem() {
        assertThat(acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", null,
                List.of(new McpServerConfig("mail", MAIL, "always_allow", "user", List.of("archive email"))))).status())
                .isEqualTo(400);
        assertThat(acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", null,
                List.of(new McpServerConfig("mail", MAIL, "always_allow", "user", List.of("archive_email", "archive_email")))))
                .as(AgentProfileView.class).mcpServers().getFirst().reversibleTools()).as("each once").containsExactly("archive_email");
    }
}
