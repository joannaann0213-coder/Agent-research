package dev.agentflow.agent.server;

import static org.assertj.core.api.Assertions.assertThat;

import dev.agentflow.agent.api.ActionPage;
import dev.agentflow.agent.api.ActionView;
import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.AgentProfileView;
import dev.agentflow.agent.api.CoordinatorConfig;
import dev.agentflow.agent.api.McpServerConfig;
import dev.agentflow.agent.api.MessageAccepted;
import dev.agentflow.agent.api.PostMessageRequest;
import dev.agentflow.agent.api.ResolveActionRequest;
import dev.agentflow.agent.api.TaskPage;
import dev.agentflow.agent.api.TaskView;
import dev.agentflow.agent.api.WorkerConfig;
import dev.agentflow.agent.server.bridge.TurnHooks.Point;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.TestApi;
import dev.agentflow.agent.server.tools.DemoAgent;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The agent of demo mode in a conversation whose user writes more than once before the answer is
 * there. It is a script, and what it shows has to be what the service does: every message of a turn
 * is answered, every task of the user is handed on, and none of them twice.
 */
class DemoAgentIT extends AgentTestBase {

    private static final String USER = "u42";

    private TestApi acme;

    @BeforeEach
    void aMainAgentWithAResearcher_andAnOrdinaryAgent_inDemoMode() {
        acme = app(ACME);
        acme.put("/v1/agents/research", new AgentProfileRequest("Researcher", null, null, "You look things up.", null, null))
                .as(AgentProfileView.class);
        acme.put("/v1/agents/helper", new AgentProfileRequest("Helper", null, null, "You help.", null, null))
                .as(AgentProfileView.class);
        acme.put("/v1/agents/default", mainAgent("You look after the user.")).as(AgentProfileView.class);
        cma.brain(new DemoAgent());
    }

    private static AgentProfileRequest mainAgent(String instructions) {
        return new AgentProfileRequest("Assistant", null, null, instructions, null, null, null, null,
                new CoordinatorConfig(List.of(new WorkerConfig("researcher", "research",
                        "Looks things up and reports what it found.")), null));
    }

    @Test
    void everyTaskOfATurnIsHandedOn_andOneReplyAnswersEverything() {
        userSays(acme, USER, "task: find the order");
        userSays(acme, USER, "task: check the stock");
        userSays(acme, USER, "and thanks");

        untilQuiet();

        assertThat(titles()).containsExactlyInAnyOrder("find the order", "check the stock");
        assertThat(repliesTo(acme, USER).getFirst()).isEqualTo("You said: task: find the order / task: check the stock / and thanks "
                + "I have handed 2 things to workers (" + id("find the order") + ", " + id("check the stock")
                + "). I will tell you what comes of them.");
        assertThat(String.join(" ", repliesTo(acme, USER))).as("and what comes of them is told")
                .contains("Your task \"find the order\" is back from the researcher",
                        "Your task \"check the stock\" is back from the researcher");
        assertThat(outcomes()).as("one turn answered the three messages").startsWith("replied").containsOnlyOnce("replied");
    }

    @Test
    void whatCannotBeHandedOnIsNamed_soThatTheUserKnowsWhichOfTheirTasksIsNotUnderWay() {
        for (int number = 1; number <= 5; number++) {
            userSays(acme, USER, "task: look up number " + number);
        }

        untilQuiet();

        assertThat(titles()).as("as many as may be worked on at a time").containsExactlyInAnyOrder("look up number 1",
                "look up number 2", "look up number 3", "look up number 4");
        assertThat(replyOfTheConversation()).startsWith("I have handed 4 things to workers (")
                .contains("I could not hand \"look up number 5\" on. Not delegated: 4 tasks are queued or being worked on, which is "
                        + "the limit.");
    }

    @Test
    void whatWasRefusedInATurnThatWasEnded_isNotTakenForHandedOn() {
        for (int number = 1; number <= 5; number++) {
            userSays(acme, USER, "task: look up number " + number);
        }
        deliver();
        // Four are handed on and the fifth is refused; the agent is writing its answer when the user writes again.
        hooks.once(Point.ANSWERS_SENT, run -> userSays(acme, USER, "and thanks"));
        assertThat(worker.runOnce()).isTrue();
        assertThat(outcomes()).containsExactly("superseded");
        assertThat(titles()).hasSize(4);

        deliver();
        assertThat(worker.runOnceForUsers()).as("the turn of all six messages, before any worker has worked").isTrue();

        assertThat(titles()).as("none of the four a second time").hasSize(4);
        assertThat(replyOfTheConversation())
                .contains("\"look up number 1\" is with a worker already.", "\"look up number 4\" is with a worker already.",
                        "I could not hand \"look up number 5\" on. Not delegated: 4 tasks are queued or being worked on")
                .doesNotContain("\"look up number 5\" is with a worker already");
        untilQuiet();
    }

    @Test
    void aCallIsHandedOverToTheServer_whichWaitsForTheUsersApprovalInItsOwnSession() {
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You look after the user.", null,
                List.of(new McpServerConfig("tickets", "https://mcp.acme.example/tickets", "always_ask", "user")), null, null,
                new CoordinatorConfig(List.of(new WorkerConfig("researcher", "research",
                        "Looks things up and reports what it found.")), null))).as(AgentProfileView.class);
        userSays(acme, USER, "call: close ticket T-1");
        untilQuiet();

        assertThat(repliesTo(acme, USER)).containsExactly("I have asked for \"close ticket T-1\": it waits for an approval, and "
                + "I will tell you what comes of it.");
        ActionView approval = acme.get("/v1/users/u42/actions").as(ActionPage.class).actions().getFirst();
        assertThat(approval.tool().server()).isEqualTo("tickets");
        assertThat(approval.tool().name()).isEqualTo("demo");

        userSays(acme, USER, "hello");
        untilQuiet();
        assertThat(repliesTo(acme, USER)).as("the conversation goes on meanwhile").last().isEqualTo("You said: hello");

        user(acme, USER).post("/v1/users/u42/actions/" + approval.actionId() + "/resolve",
                new ResolveActionRequest("approve", null, null)).as(ActionView.class);
        untilQuiet();
        assertThat(repliesTo(acme, USER)).last().isEqualTo("[demo] Your task \"close ticket T-1\" is back from the tickets: "
                + "[demo] Done. The call of tickets.demo was approved and made.");
    }

    @Test
    void aCallThatATurnWhichWasEndedHadHandedOver_isNotHandedOverAgain() {
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You look after the user.", null,
                List.of(new McpServerConfig("tickets", "https://mcp.acme.example/tickets", "always_ask", "user")), null, null,
                new CoordinatorConfig(List.of(new WorkerConfig("researcher", "research",
                        "Looks things up and reports what it found.")), null))).as(AgentProfileView.class);
        userSays(acme, USER, "call: close ticket T-1");
        deliver();
        // The agent has handed the call over and is writing its answer when the user writes again.
        hooks.once(Point.ANSWERS_SENT, run -> userSays(acme, USER, "and thanks"));

        assertThat(worker.runOnce()).isTrue();
        assertThat(outcomes()).containsExactly("superseded");
        untilQuiet();

        assertThat(acme.get("/v1/users/u42/actions").as(ActionPage.class).actions()).as("one call, one approval").hasSize(1);
        assertThat(count("SELECT count(*) FROM delegated_task")).isEqualTo(1);
        assertThat(replyOfTheConversation()).isEqualTo("You said: call: close ticket T-1 / and thanks I have asked for \"close "
                + "ticket T-1\" already: it waits for an approval.");
    }

    @Test
    void anOrdinaryAgentRepeatsEverythingItsTurnIsGiven() {
        sideSays("task: find the order");
        sideSays("and thanks");

        untilQuiet();

        assertThat(repliesTo(acme, USER)).containsExactly("You said: task: find the order / and thanks");
        assertThat(titles()).as("it has nobody to hand anything to").isEmpty();
    }

    @Test
    void whatATurnThatWasEndedHadHandedOn_isNotHandedOnAgain() {
        userSays(acme, USER, "task: find the order");
        deliver();
        // The agent has handed the work on and is writing its answer when the user writes again.
        hooks.once(Point.ANSWERS_SENT, run -> userSays(acme, USER, "task: check the stock"));

        assertThat(worker.runOnce()).isTrue();
        assertThat(outcomes()).containsExactly("superseded");
        assertThat(titles()).containsExactly("find the order");
        assertThat(repliesTo(acme, USER)).as("the answer that was under way is not given").isEmpty();

        untilQuiet();

        assertThat(titles()).as("the first task once, and the second").containsExactlyInAnyOrder("find the order", "check the stock");
        assertThat(replyOfTheConversation()).startsWith("\"find the order\" is with a worker already. I have handed that to a "
                + "worker (" + id("check the stock") + "). I will tell you what comes of it.");
    }

    @Test
    void whatATurnThatWasEndedHadAskedForAndTheServiceHadNotDone_isHandedOnByTheNext() {
        userSays(acme, USER, "task: find the order");
        deliver();
        // The agent has asked for the task to be handed on; the user writes again before the service gets to it.
        hooks.once(Point.INPUT_RECORDED, run -> userSays(acme, USER, "task: check the stock"));

        assertThat(worker.runOnce()).isTrue();
        assertThat(outcomes()).containsExactly("superseded");
        assertThat(titles()).as("the turn was ended before the call was made").isEmpty();

        untilQuiet();

        assertThat(titles()).containsExactlyInAnyOrder("find the order", "check the stock");
        assertThat(replyOfTheConversation()).startsWith("I have handed 2 things to workers (" + id("find the order") + ", "
                + id("check the stock") + "). I will tell you what comes of them.");
    }

    @Test
    void theSameTaskAskedForAgainLater_isATaskOfItsOwn_alsoWhenItsTurnIsEnded() {
        userSays(acme, USER, "task: find the order");
        untilQuiet();
        assertThat(titles()).containsExactly("find the order");

        // The user asks for the same again, and writes on before the service has made the agent's call.
        userSays(acme, USER, "task: find the order");
        deliver();
        hooks.once(Point.INPUT_RECORDED, run -> userSays(acme, USER, "and quickly"));
        assertThat(worker.runOnce()).isTrue();
        assertThat(outcomes()).containsExactly("replied", "superseded");
        untilQuiet();

        assertThat(titles()).as("what was handed on in a turn long over is not what the ended turn did")
                .containsExactly("find the order", "find the order");
        assertThat(messagesOf(acme, USER).stream().filter(message -> message.kind().equals("reply")).map(message -> message.text()))
                .last().asString().startsWith("You said: task: find the order / and quickly I have handed that to a worker (");
    }

    @Test
    void whatTheServicePutsBeforeTheUsersWordsIsNotTakenForThem() {
        userSays(acme, USER, "task: find the order");
        deliver();
        hooks.once(Point.INPUT_RECORDED, run -> userSays(acme, USER, "and thanks"));
        assertThat(worker.runOnce()).isTrue();
        untilQuiet();

        assertThat(replyOfTheConversation()).as("the note that the turn before was ended is the service's, not the user's")
                .startsWith("You said: task: find the order / and thanks I have handed that to a worker (");
    }

    @Test
    void inASessionThatReplacedTheOneOfTheEndedTurn_theRecordSaysWhatWasHandedOn() {
        userSays(acme, USER, "task: find the order");
        deliver();
        hooks.once(Point.ANSWERS_SENT, run -> userSays(acme, USER, "task: check the stock"));
        assertThat(worker.runOnce()).isTrue();
        assertThat(titles()).containsExactly("find the order");

        // The agent is configured anew: the conversation goes on in another session, which has none of this in it.
        acme.put("/v1/agents/default", mainAgent("You look after the user, briefly.")).as(AgentProfileView.class);
        untilQuiet();

        assertThat(cma.sessionIds().stream().filter(session -> "conv:default".equals(cma.sessionSpec(session).metadata().get("line"))))
                .as("the conversation has had two sessions").hasSize(2);
        assertThat(titles()).as("the first task once, and the second").containsExactlyInAnyOrder("find the order", "check the stock");
        assertThat(replyOfTheConversation())
                .startsWith("\"find the order\" is with a worker already. I have handed that to a worker (" + id("check the stock")
                        + "). I will tell you what comes of it.")
                .contains("(This is a new session of mine. From the service's records I know of");
    }

    // ================================================================ helpers

    /** The user writes to a conversation that an ordinary agent serves. */
    private MessageAccepted sideSays(String text) {
        return acme.post("/v1/users/" + USER + "/messages", new PostMessageRequest(null, "side", "helper", text))
                .as(MessageAccepted.class);
    }

    private int untilQuiet() {
        int runs = 0;
        for (int settled = settle(); settled > 0; settled = settle()) {
            runs += settled;
        }
        return runs;
    }

    private List<TaskView> tasks() {
        return acme.get("/v1/users/" + USER + "/tasks?status=all").as(TaskPage.class).tasks();
    }

    private List<String> titles() {
        return tasks().stream().map(TaskView::title).toList();
    }

    private String id(String title) {
        return tasks().stream().filter(task -> task.title().equals(title)).findFirst().orElseThrow().taskId();
    }

    /** The agent's answer to what the user wrote: its turns in the background tell the user things as well. */
    private String replyOfTheConversation() {
        return messagesOf(acme, USER).stream().filter(message -> message.kind().equals("reply")).findFirst().orElseThrow().text();
    }

    /** How the turns of the conversation ended, in the order in which they began. */
    private List<String> outcomes() {
        return jdbc.sql("SELECT outcome FROM turn WHERE merge_key LIKE 'conv:%' AND kind = 'chat' ORDER BY created_at, run_id")
                .query(String.class).list();
    }
}
