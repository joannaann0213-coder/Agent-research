package dev.agentflow.agent.server;

import static dev.agentflow.agent.cma.fake.ModelStep.say;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.AgentProfileView;
import dev.agentflow.agent.api.ConversationView;
import dev.agentflow.agent.api.MessageAccepted;
import dev.agentflow.agent.api.RetryResult;
import dev.agentflow.agent.api.StopResult;
import dev.agentflow.agent.api.Update;
import dev.agentflow.agent.api.UpdatePage;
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
 * An instant messenger never drops a message without saying so. When the turn that took the user's
 * messages fails, they have no answer: the conversation says {@code failed}, the user's next message
 * is answered together with them, and the application or the user can ask for an answer again. A
 * message that turns keep failing on is given up after a while, so that it cannot hold up its
 * conversation for good.
 */
class UnansweredMessagesIT extends AgentTestBase {

    private static final String USER = "u42";
    private static final String NOTE = "an earlier turn did not get to answer some of what the user wrote, because it failed";

    private TestApi acme;

    @BeforeEach
    void anAgentThatAnswersEverythingItIsGiven() {
        acme = app(ACME);
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", null, null))
                .as(AgentProfileView.class);
        cma.brain(UnansweredMessagesIT::answer);
    }

    private static ModelStep answer(ModelContext context) {
        List<String> said = Arrays.stream(context.userMessage().split("\n\n")).filter(part -> !part.startsWith("[From the service"))
                .toList();
        return say("Answer to: " + String.join(" + ", said));
    }

    /** The next turn fails before it reaches the agent: the platform refuses the agent's configuration, which it has to set up again. */
    private void theNextTurnFails() {
        jdbc.sql("UPDATE agent_profile SET provisioned_hash = 'outdated'").update();
        cma.failNext(Operation.UPDATE_ENVIRONMENT, CmaException.invalid("this configuration is not accepted any more"));
    }

    // ================================================================ answered with the next message

    @Test
    void whatATurnFailedOn_isAnsweredWithTheUsersNextMessage_andTheAgentIsToldWhy() {
        long book = says("book a table").seq();
        theNextTurnFails();
        settle();

        assertThat(repliesTo(acme, USER)).isEmpty();
        assertThat(types()).contains("run.failed");
        assertThat(now()).extracting(ConversationView::status, ConversationView::seenThrough)
                .as("the agent had taken the message up, and could not answer it").containsExactly("failed", book);

        long rest = says("for four").seq();
        settle();

        assertThat(repliesTo(acme, USER)).containsExactly("Answer to: book a table + for four");
        assertThat(givenToTheAgent().getLast()).as("it is told that an earlier turn failed on some of it")
                .contains(NOTE).endsWith("book a table\n\nfor four");
        assertThat(now()).extracting(ConversationView::status, ConversationView::seenThrough).containsExactly("idle", rest);
        assertThat(changes()).containsExactly("waiting 0", "answering " + book, "failed " + book, "waiting " + book,
                "answering " + rest, "idle " + rest);
    }

    // ================================================================ asked for again

    @Test
    void theApplicationOrTheUserAsksForTheAnswerAgain() {
        says("book a table");
        theNextTurnFails();
        settle();
        assertThat(now().status()).isEqualTo("failed");

        RetryResult retried = user(acme, USER).post("/v1/users/u42/conversations/default/retry", null).as(RetryResult.class);

        assertThat(retried.messages()).isEqualTo(1);
        assertThat(now().status()).isEqualTo("waiting");
        settle();
        assertThat(repliesTo(acme, USER)).containsExactly("Answer to: book a table");
        assertThat(now().status()).isEqualTo("idle");
        assertThat(acme.post("/v1/users/u42/conversations/default/retry", null).as(RetryResult.class).messages())
                .as("nothing is left without an answer").isZero();
        assertThat(settle()).isZero();
        assertThat(acme.post("/v1/users/nobody/conversations/default/retry", null).as(RetryResult.class).messages()).isZero();
    }

    @Test
    void aMessageThatTurnsKeepFailingOnIsGivenUp_andDoesNotHoldUpItsConversation() {
        says("book a table");
        theNextTurnFails();
        settle();
        acme.post("/v1/users/u42/conversations/default/retry", null).as(RetryResult.class);
        theNextTurnFails();
        settle();

        assertThat(types().stream().filter("run.failed"::equals)).hasSize(2);
        assertThat(now().status()).as("given up after the second failure: the application was told both times").isEqualTo("idle");
        assertThat(acme.post("/v1/users/u42/conversations/default/retry", null).as(RetryResult.class).messages()).isZero();

        says("hello");
        settle();
        assertThat(repliesTo(acme, USER)).as("and the next message is answered by itself").containsExactly("Answer to: hello");
    }

    @Test
    void whatTheUserStopsIsNotAnsweredLater() {
        says("book a table");
        theNextTurnFails();
        settle();

        acme.post("/v1/users/u42/conversations/default/stop", null).as(StopResult.class);

        assertThat(now().status()).isEqualTo("idle");
        assertThat(acme.post("/v1/users/u42/conversations/default/retry", null).as(RetryResult.class).messages()).isZero();
        says("hello");
        settle();
        assertThat(repliesTo(acme, USER)).containsExactly("Answer to: hello");
    }

    // ================================================================ every way a turn can fail

    @Test
    void aTurnThatRunsOutOfTime_leavesItsMessagesForTheNextOne() {
        says("book a table");
        deliver();
        hooks.once(Point.BOUNDARY_FIXED, run -> cma.hold(cma.sessionIds().getFirst()));
        hooks.once(Point.INPUT_RECORDED, run -> clock.advance(Duration.ofMinutes(11)));
        assertThat(worker.runOnce()).isTrue();
        assertThat(now().status()).isEqualTo("failed");
        cma.release(cma.sessionIds().getFirst());

        says("for four");
        settle();

        assertThat(repliesTo(acme, USER)).last().asString().isEqualTo("Answer to: book a table + for four");
    }

    @Test
    void whenTheInboxGivesUpTheRunOfATurn_theUsersNextMessageIsAnsweredWithWhatItHad() {
        long book = says("book a table").seq();
        deliver();
        // Every worker that takes the message up dies once its turn has begun, until the Inbox gives the run up.
        hooks.crashAlwaysAt(Point.INPUT_RECORDED);
        assertThatThrownBy(() -> worker.runOnce()).isInstanceOf(SimulatedCrash.class);
        for (int attempt = 2; attempt <= 5; attempt++) {
            leaseRunsOut();
            assertThatThrownBy(() -> worker.runOnce()).isInstanceOf(SimulatedCrash.class);
        }
        leaseRunsOut();
        hooks.reset();
        assertThat(runs()).containsExactly("dead attempt 5");

        // The turn of the next message finds the turn before it left behind, closes it, and takes up what it had.
        says("for four");
        settle();

        assertThat(repliesTo(acme, USER)).containsExactly("Answer to: book a table + for four");
        assertThat(now().status()).isEqualTo("idle");
        assertThat(now().seenThrough()).isGreaterThan(book);
    }

    @Test
    void whatTheSweeperFindsLeftBehind_isAnsweredWithTheNextMessage() {
        says("book a table");
        deliver();
        hooks.crashAlwaysAt(Point.INPUT_RECORDED);
        assertThatThrownBy(() -> worker.runOnce()).isInstanceOf(SimulatedCrash.class);
        for (int attempt = 2; attempt <= 5; attempt++) {
            leaseRunsOut();
            assertThatThrownBy(() -> worker.runOnce()).isInstanceOf(SimulatedCrash.class);
        }
        leaseRunsOut();
        hooks.reset();
        clock.advance(Duration.ofMinutes(3));
        assertThat(sweeper.runOnce()).isEqualTo(1);
        assertThat(now().status()).isEqualTo("failed");

        says("for four");
        settle();

        assertThat(repliesTo(acme, USER)).containsExactly("Answer to: book a table + for four");
    }

    // ================================================================ helpers

    private MessageAccepted says(String text) {
        return userSays(acme, USER, text);
    }

    private ConversationView now() {
        return acme.get("/v1/users/u42/conversations/default").as(ConversationView.class);
    }

    private List<Update> updates() {
        return acme.get("/v1/users/u42/updates?after=0&limit=500").as(UpdatePage.class).updates();
    }

    private List<String> types() {
        return updates().stream().map(Update::type).toList();
    }

    private List<String> changes() {
        return updates().stream().filter(update -> update.type().equals(Update.CONVERSATION_UPDATED))
                .map(update -> update.data().path("status").asString() + " " + update.data().path("seen_through").asLong())
                .toList();
    }
}
