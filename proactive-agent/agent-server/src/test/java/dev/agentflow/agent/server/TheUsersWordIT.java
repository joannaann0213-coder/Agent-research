package dev.agentflow.agent.server;

import static dev.agentflow.agent.cma.fake.ModelStep.custom;
import static dev.agentflow.agent.cma.fake.ModelStep.mcp;
import static dev.agentflow.agent.cma.fake.ModelStep.say;
import static org.assertj.core.api.Assertions.assertThat;

import dev.agentflow.agent.api.AgentJson;
import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.AgentProfileView;
import dev.agentflow.agent.api.AppView;
import dev.agentflow.agent.api.CoordinatorConfig;
import dev.agentflow.agent.api.McpServerConfig;
import dev.agentflow.agent.api.MessageView;
import dev.agentflow.agent.api.PostEventRequest;
import dev.agentflow.agent.api.UpdateAppRequest;
import dev.agentflow.agent.api.UserSpendingView;
import dev.agentflow.agent.api.WorkerConfig;
import dev.agentflow.agent.cma.fake.FakeManagedAgents;
import dev.agentflow.agent.cma.fake.ModelContext;
import dev.agentflow.agent.cma.fake.ModelStep;
import dev.agentflow.agent.cma.fake.ToolOutcome;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.TestApi;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * What the user asks for reaches the workers as the user's word. A task that the main agent began on
 * its own stays its own initiative; but what it passes on to the task's worker in a turn of the
 * user's, because they wrote or pressed undo, is done as what the user asked for: it is not put off
 * for what the day has cost, a tool that cannot be undone runs for it, and the user hears how it went
 * whatever else they were sent.
 */
class TheUsersWordIT extends AgentTestBase {

    private static final String MAIL = "https://mcp.mail.example/mcp";
    /** A mail server whose calls run without asking; archiving can be undone, moving back cannot. */
    private static final McpServerConfig MAILBOX = new McpServerConfig("mail", MAIL, "always_allow", "user", List.of("archive_email"));
    private static final String ARCHIVED = "I archived the newsletter from Shop.";
    private static final String MOVED_BACK = "I moved the newsletter back to your inbox.";

    private TestApi acme;
    /** The task that the main agent handed to the mailer last. */
    private String lastTask;
    /** Whether the main agent undoes by handing the mailer a new task, rather than by a word on the task that did it. */
    private boolean undoesByANewTask;

    @BeforeEach
    void aMainAgentWithAMailer() {
        acme = app(ACME);
        lastTask = null;
        undoesByANewTask = false;
        cma.costPerRequest(10);
        cma.brain(context -> context.sessionMetadata().get("line").startsWith("work:") ? mailer(context) : mainAgent(context));
    }

    /** The mailer does what it is told with the mailbox: it archives, or moves back, and says so. */
    private ModelStep mailer(ModelContext context) {
        if (context.step() == 0) {
            return ModelStep.of(custom("read_events", "{}"));
        }
        ToolOutcome result = context.toolResults().getFirst();
        return switch (result.tool()) {
            case "read_events" -> ModelStep.of(mcp("mail", result.text().contains("Move it back") ? "unarchive_email"
                    : "archive_email", "{\"id\": \"m-1\"}"));
            case "archive_email" -> say("Archived the newsletter.");
            default -> say(result.error() ? "Could not: " + result.text() : "Moved it back.");
        };
    }

    /**
     * The main agent has no mailbox of its own. On an event it has the mailer archive the newsletter;
     * told that this is done, it tells the user, as something that can be undone. Asked to undo, in
     * the conversation or with the button, it has the mailer move the newsletter back, and tells the
     * user when that is done.
     */
    private ModelStep mainAgent(ModelContext context) {
        String input = context.userMessage();
        if (context.step() == 0) {
            if (input.contains("With the undo button") || input.endsWith("undo that")) {
                return ModelStep.of(undoesByANewTask
                        ? custom("delegate_task", "{\"role\": \"mailer\", \"title\": \"Undo\", \"instructions\": \"Move it back.\"}")
                        : custom("message_worker", "{\"task_id\": \"" + lastTask + "\", \"text\": \"Move it back.\"}"));
            }
            if (input.contains("Call read_events")) {
                return ModelStep.of(custom("read_events", "{}"));
            }
            return say("You said: " + input.lines().reduce((first, second) -> second).orElse(""));
        }
        ToolOutcome result = context.toolResults().getFirst();
        return switch (result.tool()) {
            case "read_events" -> {
                JsonNode read = AgentJson.mapper().readTree(result.text());
                if ("archive".equals(read.path("events").path(0).path("data").path("do").asString())) {
                    yield ModelStep.of(custom("delegate_task",
                            "{\"role\": \"mailer\", \"title\": \"Archive\", \"instructions\": \"Archive the newsletter.\"}"));
                }
                String report = read.path("reports").toString();
                yield report.contains("Archived the newsletter.")
                        ? ModelStep.of(custom("notify_user", "{\"text\": \"" + ARCHIVED + "\", \"undoable\": true}"))
                        : report.contains("Moved it back.") ? ModelStep.of(custom("notify_user", "{\"text\": \"" + MOVED_BACK + "\"}"))
                        : say("Noted.");
            }
            case "delegate_task" -> {
                if (!result.error()) {
                    lastTask = AgentJson.mapper().readTree(result.text()).path("task_id").asString();
                }
                yield say(result.error() ? "Could not: " + result.text() : "On it.");
            }
            default -> say(result.error() ? "Could not: " + result.text() : "Done.");
        };
    }

    /** @param start the rule by which the mailer's tasks may start when the main agent begins them on its own */
    private void agents(String start) {
        acme.put("/v1/agents/mailer", new AgentProfileRequest("Mailer", null, null, "You keep the mailbox.", null, List.of(MAILBOX)))
                .as(AgentProfileView.class);
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You look after the user.", null, null,
                null, null, new CoordinatorConfig(List.of(new WorkerConfig("mailer", "mailer", "Keeps the mailbox.", start)), null)))
                .as(AgentProfileView.class);
    }

    /** The main agent has the mailer archive the newsletter on its own initiative, and tells the user. */
    private MessageView theNewsletterWasArchivedUnasked() {
        acme.post("/v1/users/u42/events", new PostEventRequest(null, "mail.arrived", "newsletters", null, null,
                AgentJson.mapper().readTree("{\"do\": \"archive\"}"), null)).as(Object.class);
        untilQuiet();
        assertThat(jdbc.sql("SELECT authorized_by FROM delegated_task").query(String.class).single()).isEqualTo("policy");
        return messagesOf(acme, "u42").stream().filter(message -> message.text().equals(ARCHIVED)).findFirst().orElseThrow();
    }

    /** From here on the user's day has cost what it may: whatever the agents would do unasked waits. */
    private void theDayHasCostWhatItMay() {
        admin.patch("/v1/admin/apps/acme", new UpdateAppRequest(null, null, null, null, new BigDecimal("0.10"))).as(AppView.class);
        assertThat(acme.get("/v1/users/u42/spending").as(UserSpendingView.class).paused()).isTrue();
    }

    private void untilQuiet() {
        int rounds = 0;
        for (int settled = settle(); settled > 0; settled = settle()) {
            if (++rounds > 30) {
                throw new AssertionError("the agents keep each other busy");
            }
        }
    }

    private List<String> toolsRun() {
        return cma.executions().stream().map(FakeManagedAgents.Execution::tool).toList();
    }

    @Test
    void anUndoThatAWorkerHasToDo_isTheUsersWordAllTheWay_thereAndBack() {
        agents(WorkerConfig.ALWAYS_ALLOW);
        MessageView archived = theNewsletterWasArchivedUnasked();
        theDayHasCostWhatItMay();

        acme.post("/v1/users/u42/conversations/default/messages/" + archived.messageId() + "/undo", null).as(MessageView.class);
        untilQuiet();

        assertThat(toolsRun()).as("moving back cannot be undone, and runs for the user; nothing waits for the day")
                .containsExactly("archive_email", "unarchive_email");
        assertThat(count("SELECT count(*) FROM action")).as("nobody is asked again").isZero();
        assertThat(repliesTo(acme, "u42")).containsExactly(ARCHIVED, MOVED_BACK);
        assertThat(jdbc.sql("SELECT asked FROM message WHERE text = :text").param("text", MOVED_BACK).query(Boolean.class).single())
                .as("how it went is what the user waits for").isTrue();
        assertThat(jdbc.sql("SELECT kind || ' ' || asked FROM task_note ORDER BY seq").query(String.class).list())
                .as("the main agent's own word, the report on it; then the user's word, and the report on that")
                .containsExactly("assignment false", "report false", "message true", "report true");
        assertThat(count("SELECT count(*) FROM held_work")).isZero();
    }

    @Test
    void whatTheUserTellsTheMainAgentToPassOn_isTheirWordToo() {
        agents(WorkerConfig.ALWAYS_ALLOW);
        theNewsletterWasArchivedUnasked();
        theDayHasCostWhatItMay();

        userSays(acme, "u42", "undo that");
        untilQuiet();

        assertThat(toolsRun()).containsExactly("archive_email", "unarchive_email");
        assertThat(count("SELECT count(*) FROM action")).isZero();
        assertThat(repliesTo(acme, "u42")).containsExactly(ARCHIVED, "Done.", MOVED_BACK);
    }

    @Test
    void whatTheMainAgentPassesOnOfItsOwnAccord_staysItsOwnInitiative() {
        agents(WorkerConfig.ALWAYS_ALLOW);
        theNewsletterWasArchivedUnasked();
        String task = lastTask;
        // Nobody asked: an event has the main agent hand the same worker more work. Whatever else wakes it, it only notes.
        cma.brain(context -> context.sessionMetadata().get("line").startsWith("work:") ? mailer(context)
                : context.step() == 0 && context.userMessage().contains("An event from the application's systems")
                        ? ModelStep.of(custom("message_worker", "{\"task_id\": \"" + task + "\", \"text\": \"Move it back.\"}"))
                : say("Noted."));

        acme.post("/v1/users/u42/events", new PostEventRequest(null, "mail.arrived", "newsletters", null, null,
                AgentJson.mapper().readTree("{}"), null)).as(Object.class);
        untilQuiet();

        assertThat(toolsRun()).as("moving back cannot be undone: it waits for the user").containsExactly("archive_email");
        assertThat(count("SELECT count(*) FROM action WHERE status = 'pending'")).isEqualTo(1);
        assertThat(jdbc.sql("SELECT asked FROM task_note WHERE kind = 'message'").query(Boolean.class).single()).isFalse();
    }

    @Test
    void aTaskThatTheMainAgentBeginsToUndoSomething_startsAtTheUsersWord() {
        // The mailer's tasks wait for the user's confirmation, unless the user asked for them.
        agents(WorkerConfig.ASK);
        undoesByANewTask = true;
        acme.put("/v1/users/u42/grants/default/mailer", null).as(Object.class);
        MessageView archived = theNewsletterWasArchivedUnasked("grant");
        acme.delete("/v1/users/u42/grants/default/mailer").as(Object.class);

        acme.post("/v1/users/u42/conversations/default/messages/" + archived.messageId() + "/undo", null).as(MessageView.class);
        untilQuiet();

        assertThat(jdbc.sql("SELECT authorized_by FROM delegated_task ORDER BY created_at").query(String.class).list())
                .as("the second task is the undo: the user pressed the button for it").containsExactly("grant", "conversation");
        assertThat(messagesOf(acme, "u42")).as("nothing is put before the user to confirm").noneMatch(message -> "proposal".equals(message.kind()));
        assertThat(toolsRun()).containsExactly("archive_email", "unarchive_email");
        assertThat(repliesTo(acme, "u42")).containsExactly(ARCHIVED, MOVED_BACK);
    }

    private MessageView theNewsletterWasArchivedUnasked(String authorizedBy) {
        acme.post("/v1/users/u42/events", new PostEventRequest(null, "mail.arrived", "newsletters", null, null,
                AgentJson.mapper().readTree("{\"do\": \"archive\"}"), null)).as(Object.class);
        untilQuiet();
        assertThat(jdbc.sql("SELECT authorized_by FROM delegated_task").query(String.class).single()).isEqualTo(authorizedBy);
        return messagesOf(acme, "u42").stream().filter(message -> message.text().equals(ARCHIVED)).findFirst().orElseThrow();
    }
}
