package dev.agentflow.agent.server.bridge;

import static dev.agentflow.agent.cma.fake.ModelStep.say;
import static org.assertj.core.api.Assertions.assertThat;

import dev.agentflow.agent.server.api.AgentException;
import dev.agentflow.agent.server.bridge.TurnHooks.Point;
import dev.agentflow.agent.server.config.AgentProperties;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.EmbeddedInbox;
import dev.agentflow.agent.server.support.TestApi;
import dev.agentflow.inbox.client.InboxClient;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * An instance that stops leaves nothing behind that would have to wait for a lease to run out. What
 * its last claims bring goes back at once, and so does the run of a turn that is still under way
 * after a moment: the next instance goes on with that turn. Neither costs the run anything: it is not
 * the run that failed.
 */
class WorkerStopIT extends AgentTestBase {

    @Autowired
    InboxClient inbox;

    @Autowired
    TurnRunner runner;

    @Autowired
    AgentProperties properties;

    @AfterEach
    void theStopWaitAsItWas() {
        properties.getWorker().setStopWait(new AgentProperties.Worker().getStopWait());
    }

    @Test
    void aRunThatAStoppingInstanceClaims_goesBackAtOnce_andTheNextInstanceAnswersIt() {
        TestApi acme = app(ACME);
        defaultAgent(acme);
        cma.brain(context -> say("Hello."));
        userSays(acme, "u42", "hi");
        relay.runOnce();
        clock.advance(QUIET_WINDOW);

        TurnWorker stopping = new TurnWorker(inbox, runner, cma, properties);
        stopping.stopClaiming();
        assertThat(stopping.runOnce()).as("it claimed the run").isTrue();
        assertThat(cma.sessionIds()).as("and did not work on it").isEmpty();
        assertThat(runs()).as("the run has the attempt it had").containsExactly("queued attempt 1");

        assertThat(settle()).as("the run is ready again at once, without waiting for its lease").isEqualTo(1);
        assertThat(repliesTo(acme, "u42")).containsExactly("Hello.");
    }

    @Test
    void aRunIsNotLostToAnInstanceWhoseClaimsStillWaitWhileItStops() {
        TestApi acme = app(ACME);
        defaultAgent(acme);
        cma.brain(context -> say("Hello."));
        userSays(acme, "u42", "hi");
        relay.runOnce();
        clock.advance(QUIET_WINDOW);

        // Every claim loop of the instance has a claim waiting at the Inbox when it stops, and the run that one of
        // them gives back is handed to the next. More of them than a run has attempts.
        TurnWorker stopping = new TurnWorker(inbox, runner, cma, properties);
        stopping.stopClaiming();
        for (int loop = 1; loop <= properties.getWorker().getConcurrency(); loop++) {
            assertThat(stopping.runOnce()).as("claim %d is handed the run", loop).isTrue();
        }

        assertThat(runs()).as("the run is not dead, and has all its attempts").containsExactly("queued attempt 1");
        assertThat(settle()).isEqualTo(1);
        assertThat(repliesTo(acme, "u42")).as("the next instance answers the user").containsExactly("Hello.");
    }

    @Test
    void aTurnThatIsStillUnderWayWhenItsInstanceStops_goesBackAtOnce_andTheNextInstanceGoesOnWithIt() throws Exception {
        TestApi acme = app(ACME);
        defaultAgent(acme);
        cma.brain(context -> say("Hello."));
        userSays(acme, "u42", "hi");
        relay.runOnce();
        clock.advance(QUIET_WINDOW);
        properties.getWorker().setStopWait(Duration.ofMillis(200));

        // The turn has given the agent its input and waits for the answer when the instance is told to stop.
        CountDownLatch underWay = new CountDownLatch(1);
        hooks.once(Point.INPUT_RECORDED, run -> {
            underWay.countDown();
            await(new CountDownLatch(1));
        });
        TurnWorker stopping = new TurnWorker(inbox, runner, cma, properties);
        Thread turn = Thread.ofPlatform().start(stopping::runOnce);
        assertThat(underWay.await(20, TimeUnit.SECONDS)).isTrue();

        stopping.stop();
        turn.join(20_000);

        assertThat(turn.isAlive()).as("the turn is cut short in the instance that stops").isFalse();
        assertThat(runs()).as("its run is back in the Inbox, with the attempt it had").containsExactly("queued attempt 1");
        assertThat(deferred()).isEqualTo(1);
        assertThat(repliesTo(acme, "u42")).isEmpty();
        assertThat(count("SELECT count(*) FROM turn WHERE state = 'open'")).as("the turn is still to be ended").isEqualTo(1);

        assertThat(settle()).as("the next instance is handed the run at once: no lease has to run out").isEqualTo(1);

        assertThat(repliesTo(acme, "u42")).containsExactly("Hello.");
        assertThat(givenToTheAgent()).as("it went on with the turn where the session stood: the agent was asked once")
                .containsExactly("hi");
        assertThat(cma.sessionIds()).hasSize(1);
        assertThat(runs()).as("and the run has cost no attempt").containsExactly("done attempt 1");
        assertThat(count("SELECT count(*) FROM turn WHERE state <> 'done' OR outcome <> 'replied'")).isZero();
    }

    @Test
    void whateverATurnFailsInWhenItIsCutShort_isNotAFailureOfItsRun() throws Exception {
        TestApi acme = app(ACME);
        defaultAgent(acme);
        cma.brain(context -> say("Hello."));
        userSays(acme, "u42", "hi");
        relay.runOnce();
        clock.advance(QUIET_WINDOW);
        properties.getWorker().setStopWait(Duration.ZERO);

        // What the turn was doing when it was cut short fails in a way that would end a run for good.
        CountDownLatch underWay = new CountDownLatch(1);
        hooks.once(Point.INPUT_RECORDED, run -> {
            underWay.countDown();
            try {
                await(new CountDownLatch(1));
            } catch (IllegalStateException cut) {
                throw AgentException.invalid("what the turn was doing could not be done");
            }
        });
        TurnWorker stopping = new TurnWorker(inbox, runner, cma, properties);
        Thread turn = Thread.ofPlatform().start(stopping::runOnce);
        assertThat(underWay.await(20, TimeUnit.SECONDS)).isTrue();

        stopping.stop();
        turn.join(20_000);

        assertThat(turn.isAlive()).isFalse();
        assertThat(runs()).containsExactly("queued attempt 1");
        assertThat(count("SELECT count(*) FROM turn WHERE state = 'open'")).as("the turn has not failed").isEqualTo(1);
        assertThat(count("SELECT count(*) FROM outbound_event WHERE type = 'run.failed'")).as("and the application is told of none")
                .isZero();

        assertThat(settle()).isEqualTo(1);
        assertThat(repliesTo(acme, "u42")).containsExactly("Hello.");
        assertThat(runs()).containsExactly("done attempt 1");
    }

    @Test
    void aTurnThatEndsWhileItsInstanceWaitsForIt_endsWhereItIs() throws Exception {
        TestApi acme = app(ACME);
        defaultAgent(acme);
        cma.brain(context -> say("Hello."));
        userSays(acme, "u42", "hi");
        relay.runOnce();
        clock.advance(QUIET_WINDOW);
        properties.getWorker().setStopWait(Duration.ofSeconds(60));

        CountDownLatch underWay = new CountDownLatch(1);
        CountDownLatch goesOn = new CountDownLatch(1);
        hooks.once(Point.INPUT_RECORDED, run -> {
            underWay.countDown();
            await(goesOn);
        });
        TurnWorker stopping = new TurnWorker(inbox, runner, cma, properties);
        Thread turn = Thread.ofPlatform().start(stopping::runOnce);
        assertThat(underWay.await(20, TimeUnit.SECONDS)).isTrue();
        Thread stop = Thread.ofPlatform().start(stopping::stop);
        stop.join(300);
        assertThat(stop.isAlive()).as("the instance waits for the turn that is under way").isTrue();
        assertThat(runs()).as("which keeps its run").containsExactly("active attempt 1");

        goesOn.countDown();
        turn.join(20_000);
        stop.join(20_000);

        assertThat(stop.isAlive()).as("and stops as soon as the turn has ended, not when the wait is over").isFalse();
        assertThat(repliesTo(acme, "u42")).containsExactly("Hello.");
        assertThat(runs()).containsExactly("done attempt 1");
        assertThat(deferred()).as("nothing was handed back").isZero();
    }

    /** How often a run was handed back to the Inbox deferred. */
    private long deferred() {
        return EmbeddedInbox.jdbc().sql("SELECT count(DISTINCT (run_id, at)) FROM event_transition WHERE reason = 'defer'")
                .query(Long.class).single();
    }

    /** Stays where it is until the latch opens; a thread that is interrupted there fails, as one that is cut short does. */
    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(60, TimeUnit.SECONDS)) {
                throw new IllegalStateException("nobody opened the latch");
            }
        } catch (InterruptedException cut) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("cut short", cut);
        }
    }
}
