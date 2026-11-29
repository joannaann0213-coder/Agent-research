package dev.agentflow.agent.server;

import static dev.agentflow.agent.cma.fake.ModelStep.mcp;
import static dev.agentflow.agent.cma.fake.ModelStep.say;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.agentflow.agent.api.ActionPage;
import dev.agentflow.agent.api.ActionView;
import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.AgentProfileView;
import dev.agentflow.agent.api.ConversationPage;
import dev.agentflow.agent.api.ConversationView;
import dev.agentflow.agent.api.CoordinatorConfig;
import dev.agentflow.agent.api.McpServerConfig;
import dev.agentflow.agent.api.AgentJson;
import dev.agentflow.agent.api.EventAccepted;
import dev.agentflow.agent.api.MessageAccepted;
import dev.agentflow.agent.api.PostEventRequest;
import dev.agentflow.agent.api.PostMessageRequest;
import dev.agentflow.agent.api.ProblemCodes;
import dev.agentflow.agent.api.ResolveActionRequest;
import dev.agentflow.agent.api.StopResult;
import dev.agentflow.agent.api.Update;
import dev.agentflow.agent.api.UpdatePage;
import dev.agentflow.agent.api.WorkerConfig;
import dev.agentflow.agent.cma.CmaException;
import dev.agentflow.agent.cma.fake.FakeManagedAgents.Operation;
import dev.agentflow.agent.cma.fake.ModelContext;
import dev.agentflow.agent.cma.fake.ModelStep;
import dev.agentflow.agent.server.bridge.TurnHooks.Point;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.SimulatedCrash;
import dev.agentflow.agent.server.support.TestApi;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A client shows how a conversation stands, as an instant messenger shows that the other side is
 * typing and which messages it has seen: the agent has the user's messages still to take up, answers
 * them, waits for the user's decision, or rests; and how far it has taken up what the user wrote. A
 * {@code conversation.updated} update says each change once, in its place among the user's updates.
 */
class ConversationStatusIT extends AgentTestBase {

    private static final String USER = "u42";

    private TestApi acme;

    @BeforeEach
    void anApplication() {
        acme = app(ACME);
    }

    /** An agent that repeats what it is given, and closes a ticket when it is told to, which needs the user's approval. */
    private void anOrdinaryAgent() {
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", null,
                List.of(new McpServerConfig("tickets", "https://mcp.acme.example/tickets", "always_ask", "user"))))
                .as(AgentProfileView.class);
        cma.brain(ConversationStatusIT::answer);
    }

    private void aMainAgent() {
        acme.put("/v1/agents/research", new AgentProfileRequest("Researcher", null, null, "You look things up.", null, null))
                .as(AgentProfileView.class);
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You look after the user.", null, null,
                null, null, new CoordinatorConfig(List.of(new WorkerConfig("researcher", "research", "Looks things up.")), null)))
                .as(AgentProfileView.class);
        cma.brain(ConversationStatusIT::answer);
    }

    private static ModelStep answer(ModelContext context) {
        if (context.userMessage().contains("The user is not here")) {
            return say("Noted.");
        }
        List<String> said = Arrays.stream(context.userMessage().split("\n\n")).filter(part -> !part.startsWith("[From the service"))
                .toList();
        if (said.getLast().startsWith("close ticket ")) {
            return context.step() == 0 ? ModelStep.of(mcp("tickets", "close_ticket", "{\"id\": \"T-1\"}"))
                    : say(context.toolResults().getFirst().error() ? "Not closed." : "Closed T-1.");
        }
        return say("Answer to: " + String.join(" + ", said));
    }

    // ================================================================ a reply

    @Test
    void aMessageWaits_isAnswered_andIsSeen_andTheConversationRests() {
        anOrdinaryAgent();
        long hello = says("hello").seq();

        assertThat(changes()).as("the client hears that the message waits").containsExactly("waiting 0");

        settle();

        assertThat(changes()).containsExactly("waiting 0", "answering " + hello, "idle " + hello);
        assertThat(typesOf(acme)).as("each change in its place among the user's updates").containsExactly(
                "message.created", "conversation.updated", "conversation.updated", "message.created", "conversation.updated");
        ConversationView now = acme.get("/v1/users/u42/conversations/default").as(ConversationView.class);
        assertThat(now.status()).isEqualTo(ConversationView.IDLE);
        assertThat(now.seenThrough()).isEqualTo(hello);
        assertThat(now.agent()).isEqualTo("default");
        assertThat(now.updatedAt()).isEqualTo(clock.now());
    }

    @Test
    void messagesThatComeTogetherAreOneChange() {
        anOrdinaryAgent();
        says("book a table");
        long rest = says("for four").seq();

        settle();

        assertThat(changes()).as("the second message changes nothing: the conversation waits already")
                .containsExactly("waiting 0", "answering " + rest, "idle " + rest);
    }

    @Test
    void whenTheUserWritesWhileTheAnswerIsUnderWay_theConversationWaitsForTheNextAnswer() {
        anOrdinaryAgent();
        long first = says("book a table").seq();
        long[] second = new long[1];
        hooks.once(Point.INPUT_RECORDED, run -> second[0] = says("for four").seq());

        untilQuiet();

        assertThat(changes()).as("the answer under way is finished, and the new message waits for its own")
                .containsExactly("waiting 0", "answering " + first, "waiting " + first, "answering " + second[0],
                        "idle " + second[0]);
    }

    @Test
    void whenTheUserWritesAgain_theMainAgentsAnswerIsEnded_andWhatItHadSeenStaysSeen() {
        aMainAgent();
        long first = says("book a table").seq();
        long[] second = new long[1];
        hooks.once(Point.INPUT_RECORDED, run -> second[0] = says("for four").seq());

        untilQuiet();

        assertThat(repliesTo(acme, USER)).containsExactly("Answer to: book a table + for four");
        assertThat(changes()).as("the ended answer gives the messages back; the agent had seen the first all the same")
                .containsExactly("waiting 0", "answering " + first, "waiting " + first, "answering " + second[0],
                        "idle " + second[0]);
    }

    // ================================================================ waiting for the user

    @Test
    void anAnswerThatWaitsForTheUsersDecisionIsAsking_untilTheyDecide() {
        anOrdinaryAgent();
        long close = says("close ticket T-1").seq();
        settle();

        assertThat(changes()).containsExactly("waiting 0", "answering " + close, "asking " + close);
        assertThat(acme.get("/v1/users/u42/conversations/default").as(ConversationView.class).status())
                .isEqualTo(ConversationView.ASKING);

        ActionView approval = acme.get("/v1/users/u42/actions").as(ActionPage.class).actions().getFirst();
        acme.post("/v1/users/u42/actions/" + approval.actionId() + "/resolve", new ResolveActionRequest("approve", null, null))
                .as(ActionView.class);
        untilQuiet();

        assertThat(repliesTo(acme, USER)).containsExactly("Closed T-1.");
        assertThat(changes()).containsExactly("waiting 0", "answering " + close, "asking " + close, "answering " + close,
                "idle " + close);
    }

    // ================================================================ the end of an answer that is not a reply

    @Test
    void aStopEndsTheWait_andTheAnswerThatHadNotBegunDoesNotBegin() {
        anOrdinaryAgent();
        says("hello");

        assertThat(acme.post("/v1/users/u42/conversations/default/stop", null).as(StopResult.class).inProgress()).isTrue();

        assertThat(changes()).as("the message waits no more").containsExactly("waiting 0", "idle 0");
        settle();
        assertThat(repliesTo(acme, USER)).isEmpty();
        assertThat(changes()).as("and nothing changes when its run comes").containsExactly("waiting 0", "idle 0");
    }

    @Test
    void aStopEndsTheAnswerUnderWay() {
        anOrdinaryAgent();
        long hello = says("hello").seq();
        deliver();
        hooks.once(Point.BOUNDARY_FIXED, run -> cma.hold(cma.sessionIds().getFirst()));
        hooks.once(Point.INPUT_RECORDED, run -> acme.post("/v1/users/u42/conversations/default/stop", null).as(StopResult.class));

        assertThat(worker.runOnce()).isTrue();

        assertThat(repliesTo(acme, USER)).isEmpty();
        assertThat(changes()).containsExactly("waiting 0", "answering " + hello, "idle " + hello);
    }

    @Test
    void aStopAfterTheAgentTookUpTheMessage_butBeforeItsTurnBegan() {
        anOrdinaryAgent();
        long hello = says("hello").seq();
        deliver();
        hooks.once(Point.BOUNDARY_FIXED, run -> acme.post("/v1/users/u42/conversations/default/stop", null).as(StopResult.class));

        assertThat(worker.runOnce()).isTrue();

        assertThat(givenToTheAgent()).as("the turn did not begin").isEmpty();
        assertThat(changes()).containsExactly("waiting 0", "answering " + hello, "idle " + hello);
    }

    @Test
    void aTurnThatFails_endsTheConversationsWaitAsWellAsItsRun() {
        anOrdinaryAgent();
        long hello = says("hello").seq();
        // The agent's configuration has to be set up again on the platform, which refuses it now.
        jdbc.sql("UPDATE agent_profile SET provisioned_hash = 'outdated'").update();
        cma.failNext(Operation.UPDATE_ENVIRONMENT, CmaException.invalid("this configuration is not accepted any more"));

        settle();

        assertThat(typesOf(acme)).contains("run.failed");
        assertThat(changes()).as("the message has no answer").containsExactly("waiting 0", "answering " + hello, "failed " + hello);
    }

    @Test
    void anAnswerThatRunsOutOfTime_endsTheConversationsWaitAsWellAsItsRun() {
        anOrdinaryAgent();
        long hello = says("hello").seq();
        deliver();
        hooks.once(Point.BOUNDARY_FIXED, run -> cma.hold(cma.sessionIds().getFirst()));
        hooks.once(Point.INPUT_RECORDED, run -> clock.advance(Duration.ofMinutes(11)));

        assertThat(worker.runOnce()).isTrue();

        assertThat(typesOf(acme)).contains("run.failed");
        assertThat(changes()).containsExactly("waiting 0", "answering " + hello, "failed " + hello);
    }

    @Test
    void aTurnWhoseRunTheInboxGaveUp_isClosedByTheNextTurnOfItsLine_andTheConversationRests() {
        aMainAgent();
        long hello = says("hello").seq();
        deliver();
        // Every worker that takes the message up dies once its turn has begun, until the Inbox gives the run up.
        hooks.crashAlwaysAt(Point.INPUT_RECORDED);
        assertThatThrownBy(() -> worker.runOnce()).isInstanceOf(SimulatedCrash.class);
        for (int attempt = 2; attempt <= 5; attempt++) {
            leaseRunsOut();
            assertThatThrownBy(() -> worker.runOnce()).isInstanceOf(SimulatedCrash.class);
        }
        leaseRunsOut();
        assertThat(runs()).containsExactly("dead attempt 5");
        hooks.reset();
        assertThat(changes()).as("as far as anybody can tell, the agent is still at it").containsExactly("waiting 0", "answering " + hello);

        // The application hands the researcher something, which the main agent hears of on the conversation's line.
        String[] meanwhile = new String[1];
        hooks.once(Point.INPUT_RECORDED, run -> meanwhile[0] = acme.get("/v1/users/u42/conversations/default")
                .as(ConversationView.class).status());
        acme.post("/v1/users/u42/events", new PostEventRequest(null, "order.delayed", "order-1", "research", null,
                AgentJson.mapper().readTree("{}"), null)).as(EventAccepted.class);
        untilQuiet();

        assertThat(meanwhile[0]).as("from the moment it was closed, while the turn that closed it went on").isEqualTo("failed");
        assertThat(typesOf(acme)).contains("run.failed");
        assertThat(changes()).as("that turn found the turn before it left behind, and closed it: the message has no answer")
                .containsExactly("waiting 0", "answering " + hello, "failed " + hello);
    }

    // ================================================================ once

    @Test
    void aWorkerThatDiesIsReplaced_andEachChangeIsSaidOnce() {
        anOrdinaryAgent();
        long hello = says("hello").seq();
        deliver();
        hooks.crashAt(Point.INPUT_RECORDED);

        assertThatThrownBy(() -> worker.runOnce()).isInstanceOf(SimulatedCrash.class);
        leaseRunsOut();
        assertThat(worker.runOnce()).isTrue();

        assertThat(repliesTo(acme, USER)).containsExactly("Answer to: hello");
        assertThat(changes()).containsExactly("waiting 0", "answering " + hello, "idle " + hello);
    }

    // ================================================================ reading it

    @Test
    void theUsersConversationsAndHowEachStands() {
        anOrdinaryAgent();
        says("hello");
        settle();
        clock.advance(Duration.ofMinutes(1));
        long elsewhere = acme.post("/v1/users/u42/messages", new PostMessageRequest(null, "support", null, "and here"))
                .as(MessageAccepted.class).seq();

        assertThat(acme.get("/v1/users/u42/conversations").as(ConversationPage.class).conversations())
                .as("the one whose state changed last first")
                .extracting(ConversationView::conversationId, ConversationView::status, ConversationView::seenThrough)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("support", "waiting", 0L),
                        org.assertj.core.groups.Tuple.tuple("default", "idle", 1L));
        assertThat(acme.get("/v1/users/u42/conversations?limit=1").as(ConversationPage.class).conversations()).hasSize(1);

        // A user's client reads its own conversations, and nobody else's.
        TestApi alice = user(acme, USER);
        assertThat(alice.get("/v1/users/u42/conversations/support").as(ConversationView.class).status()).isEqualTo("waiting");
        assertThat(alice.get("/v1/users/u43/conversations").status()).isEqualTo(403);
        TestApi.Reply unknown = acme.get("/v1/users/u42/conversations/nowhere");
        assertThat(unknown.status()).isEqualTo(404);
        assertThat(unknown.code()).isEqualTo(ProblemCodes.NOT_FOUND);
        assertThat(acme.get("/v1/users/nobody/conversations").as(ConversationPage.class).conversations()).isEmpty();

        settle();
        assertThat(changes("support")).containsExactly("waiting 0", "answering " + elsewhere, "idle " + elsewhere);
    }

    // ================================================================ helpers

    private MessageAccepted says(String text) {
        return userSays(acme, USER, text);
    }

    private int untilQuiet() {
        int runs = 0;
        for (int settled = settle(); settled > 0; settled = settle()) {
            runs += settled;
        }
        return runs;
    }

    /** What the updates said of the conversation {@code default}, in order, as "status seen_through". */
    private List<String> changes() {
        return changes("default");
    }

    private List<String> changes(String conversationId) {
        return updates().stream()
                .filter(update -> update.type().equals(Update.CONVERSATION_UPDATED))
                .filter(update -> update.data().path("conversation_id").asString().equals(conversationId))
                .map(update -> update.data().path("status").asString() + " " + update.data().path("seen_through").asLong())
                .toList();
    }

    private List<Update> updates() {
        return acme.get("/v1/users/u42/updates?after=0&limit=500").as(UpdatePage.class).updates();
    }

    private List<String> typesOf(TestApi caller) {
        return caller.get("/v1/users/u42/updates?after=0&limit=500").as(UpdatePage.class).updates().stream().map(Update::type)
                .toList();
    }
}
