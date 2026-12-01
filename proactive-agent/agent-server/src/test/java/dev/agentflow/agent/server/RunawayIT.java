package dev.agentflow.agent.server;

import static dev.agentflow.agent.cma.fake.ModelStep.custom;
import static dev.agentflow.agent.cma.fake.ModelStep.say;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.agentflow.agent.api.AgentJson;
import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.AgentProfileView;
import dev.agentflow.agent.api.CoordinatorConfig;
import dev.agentflow.agent.api.EventAccepted;
import dev.agentflow.agent.api.PauseView;
import dev.agentflow.agent.api.PostEventRequest;
import dev.agentflow.agent.api.Update;
import dev.agentflow.agent.api.UpdatePage;
import dev.agentflow.agent.api.WorkerConfig;
import dev.agentflow.agent.cma.fake.ModelContext;
import dev.agentflow.agent.cma.fake.ModelStep;
import dev.agentflow.agent.cma.fake.ToolOutcome;
import dev.agentflow.agent.server.app.HeldWork;
import dev.agentflow.agent.server.bridge.TurnHooks.Point;
import dev.agentflow.agent.server.config.AgentProperties;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.SimulatedCrash;
import dev.agentflow.inbox.server.support.MutableClock;
import dev.agentflow.agent.server.support.TestApi;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/**
 * Agents that keep each other busy, or an application that sends events without end, are slowed
 * down however little a turn costs: the turns that a user's agents begin unasked are counted by the
 * hour, and beyond what an hour may hold, what they would do unasked is put aside until it has room
 * again. The application is told. What the user asks for is neither counted nor held back.
 */
class RunawayIT extends AgentTestBase {

    private static final Instant START = MutableClock.T0;

    @Autowired
    private AgentProperties properties;

    @Autowired
    private HeldWork heldWork;

    private TestApi acme;
    /** What read_events gave an agent in the background, turn by turn: the types of the events. */
    private final List<List<String>> read = new ArrayList<>();

    @BeforeEach
    void anApplication() {
        acme = app(ACME);
        read.clear();
        cma.brain(context -> context.sessionMetadata().get("line").startsWith("work:") ? tracker(context) : agent(context));
    }

    @AfterEach
    void theLimitAsItWas() {
        properties.getTurn().setMaxUnaskedPerHour(new AgentProperties.Turn().getMaxUnaskedPerHour());
    }

    /**
     * In the background the agent reads what there is. A worker's report it answers with more work
     * for the worker, every time; of anything else it tells the user. In a conversation it answers.
     */
    private ModelStep agent(ModelContext context) {
        if (context.step() == 0) {
            return context.userMessage().contains("The user is not here") ? ModelStep.of(custom("read_events", "{}"))
                    : say("You said: " + context.userMessage().lines().reduce((first, second) -> second).orElse(""));
        }
        ToolOutcome result = context.toolResults().getFirst();
        if (!"read_events".equals(result.tool())) {
            return say("Done.");
        }
        JsonNode waiting = AgentJson.mapper().readTree(result.text());
        List<String> types = new ArrayList<>();
        waiting.path("events").forEach(event -> types.add(event.path("type").asString()));
        read.add(types);
        for (JsonNode report : waiting.path("reports")) {
            if ("report".equals(report.path("kind").asString())) {
                return ModelStep.of(custom("message_worker", "{\"task_id\": \"" + report.path("task_id").asString()
                        + "\", \"text\": \"Look again.\"}"));
            }
        }
        return types.isEmpty() ? say("Noted.")
                : ModelStep.of(custom("notify_user", "{\"text\": \"News: " + String.join(", ", types) + "\"}"));
    }

    /** The worker reads what it was handed, and reports, every time. */
    private ModelStep tracker(ModelContext context) {
        return context.step() == 0 ? ModelStep.of(custom("read_events", "{}")) : say("Nothing new.");
    }

    private void anAgent() {
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", null, null))
                .as(AgentProfileView.class);
    }

    private void aMainAgentWithATracker() {
        acme.put("/v1/agents/tracker", new AgentProfileRequest("Tracker", null, null, "You track parcels.", null, null))
                .as(AgentProfileView.class);
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You look after the user.", null, null,
                null, null, new CoordinatorConfig(List.of(new WorkerConfig("tracker", "tracker", "Tracks parcels.")), null)))
                .as(AgentProfileView.class);
    }

    private EventAccepted event(String type, String subject, String priority) {
        return acme.post("/v1/users/u42/events", new PostEventRequest(null, type, subject, null, null,
                AgentJson.mapper().readTree("{}"), null, priority)).as(EventAccepted.class);
    }

    private PauseView pause() {
        return acme.get("/v1/users/u42/pause").as(PauseView.class);
    }

    private List<Update> told(TestApi caller) {
        return caller.get("/v1/users/u42/updates").as(UpdatePage.class).updates().stream()
                .filter(update -> update.type().equals("activity.limit")).toList();
    }

    private long unaskedTurns() {
        return count("SELECT count(*) FROM turn WHERE unasked");
    }

    /** When the hour has room again once the nth turn that nobody asked for is an hour ago; the first is number 1. */
    private Instant anHourAfterTurn(int nth) {
        return jdbc.sql("SELECT created_at FROM turn WHERE unasked ORDER BY created_at OFFSET :before LIMIT 1")
                .param("before", nth - 1).query(java.sql.Timestamp.class).single().toInstant().plus(Duration.ofHours(1));
    }

    private void untilQuiet() {
        int rounds = 0;
        for (int settled = settle(); settled > 0; settled = settle()) {
            if (++rounds > 30) {
                throw new AssertionError("the agents keep each other busy");
            }
        }
    }

    @Test
    void beyondWhatAnHourMayHold_whatAgentsWouldDoUnasked_isPutAside_andGoesOnAsTheHourHasRoom() {
        properties.getTurn().setMaxUnaskedPerHour(3);
        anAgent();
        for (int order = 1; order <= 3; order++) {
            event("order.shipped", "order-" + order, null);
            untilQuiet();
            clock.advance(Duration.ofMinutes(10));
        }
        assertThat(read).hasSize(3);
        Instant roomAgain = anHourAfterTurn(1);
        assertThat(roomAgain).isBetween(START.plus(Duration.ofHours(1)), START.plus(Duration.ofMinutes(61)));
        assertThat(pause()).as("the hour is full, but nothing waits").isEqualTo(new PauseView(true, "activity_limit", roomAgain, 0));

        event("order.shipped", "order-4", null);
        untilQuiet();
        event("order.shipped", "order-5", null);
        untilQuiet();

        assertThat(read).as("half an hour after the first of three: not now").hasSize(3);
        assertThat(pause()).as("until the first of the three is an hour ago").isEqualTo(
                new PauseView(true, "activity_limit", roomAgain, 2));
        assertThat(told(acme)).as("the application is told, once though two were put aside").hasSize(1).first().satisfies(update -> {
            assertThat(update.data().path("limit").asInt()).isEqualTo(3);
            assertThat(update.data().path("until").asString()).isEqualTo(roomAgain.toString());
        });
        assertThat(told(user(acme, "u42"))).as("the user's own client is not").isEmpty();
        assertThat(user(acme, "u42").get("/v1/users/u42/pause").as(PauseView.class)).as("nor why their agents rest")
                .isEqualTo(new PauseView(true, null, roomAgain, 2));

        clock.advance(Duration.between(clock.now(), roomAgain.minusSeconds(60)));
        assertThat(heldWork.releaseDue(100)).as("a minute before").isZero();
        clock.advance(Duration.ofSeconds(60));
        assertThat(heldWork.releaseDue(100)).as("room for one: the one that waited longest").isEqualTo(1);
        untilQuiet();
        assertThat(read).hasSize(4);
        Instant roomForTheNext = anHourAfterTurn(2);
        assertThat(pause()).as("the next has to wait for the second of the three").isEqualTo(
                new PauseView(true, "activity_limit", roomForTheNext, 1));
        assertThat(heldWork.releaseDue(100)).isZero();

        clock.advance(Duration.between(clock.now(), roomForTheNext));
        assertThat(heldWork.releaseDue(100)).isEqualTo(1);
        untilQuiet();
        assertThat(read).hasSize(5);
        assertThat(repliesTo(acme, "u42")).as("nothing was lost, and nothing came twice").hasSize(5);
        assertThat(pause().waiting()).isZero();
        assertThat(told(acme)).hasSize(1);
    }

    @Test
    void whatTheUserAsksFor_andWhatCannotWait_isNeitherCountedNorHeldBack() {
        properties.getTurn().setMaxUnaskedPerHour(2);
        anAgent();
        for (int message = 1; message <= 4; message++) {
            userSays(acme, "u42", "hello " + message);
            untilQuiet();
        }
        assertThat(unaskedTurns()).as("the user's own turns are not counted").isZero();
        event("order.shipped", "order-1", null);
        event("order.shipped", "order-2", null);
        untilQuiet();
        assertThat(unaskedTurns()).isEqualTo(2);

        event("order.shipped", "order-3", null);
        untilQuiet();
        assertThat(pause()).extracting(PauseView::reason, PauseView::waiting).containsExactly("activity_limit", 1L);

        userSays(acme, "u42", "are you there?");
        event("payment.failed", "payment-9", "urgent");
        untilQuiet();

        assertThat(repliesTo(acme, "u42")).as("the user is answered, and told of what cannot wait")
                .contains("You said: are you there?", "News: payment.failed");
        assertThat(unaskedTurns()).as("neither is a turn that nobody asked for").isEqualTo(2);
        assertThat(pause().waiting()).isEqualTo(1);

        // An hour on the user talks a lot again: that takes no room from what their agents do unasked.
        clock.advance(Duration.ofMinutes(61));
        for (int message = 1; message <= 3; message++) {
            userSays(acme, "u42", "and now " + message);
            untilQuiet();
        }
        assertThat(heldWork.releaseDue(100)).isEqualTo(1);
        untilQuiet();
        assertThat(read).last().isEqualTo(List.of("order.shipped"));
        assertThat(unaskedTurns()).isEqualTo(3);
    }

    @Test
    void aTurnThatIsDeliveredAgain_isCountedOnce_asWhatItWas() {
        properties.getTurn().setMaxUnaskedPerHour(1);
        anAgent();
        event("order.shipped", "order-1", null);
        deliver();
        hooks.crashAt(Point.INPUT_RECORDED);
        assertThatThrownBy(() -> worker.runOnce()).isInstanceOf(SimulatedCrash.class);
        assertThat(unaskedTurns()).isEqualTo(1);

        leaseRunsOut();
        untilQuiet();

        assertThat(read).as("the hour is full, of this very turn: it goes on all the same").containsExactly(List.of("order.shipped"));
        assertThat(unaskedTurns()).isEqualTo(1);
        assertThat(pause()).extracting(PauseView::reason, PauseView::waiting).containsExactly("activity_limit", 0L);
    }

    @Test
    void agentsThatKeepEachOtherBusy_areSlowedDown() {
        properties.getTurn().setMaxUnaskedPerHour(6);
        aMainAgentWithATracker();

        acme.post("/v1/users/u42/events", new PostEventRequest(null, "parcel.moved", "parcel-1", "tracker", null,
                AgentJson.mapper().readTree("{}"), null)).as(EventAccepted.class);
        untilQuiet();

        assertThat(unaskedTurns()).as("the worker reports, the main agent asks it to look again, and so on: six turns, not more")
                .isEqualTo(6);
        assertThat(pause().reason()).isEqualTo("activity_limit");
        assertThat(pause().waiting()).isPositive();
        assertThat(told(acme)).hasSize(1);

        userSays(acme, "u42", "what is going on?");
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).as("the user is answered all the same").contains("You said: what is going on?");
    }

    @Test
    void withNoLimit_nothingIsCounted_andSixtyAnHourIsWhatTheServiceStartsWith() {
        assertThat(new AgentProperties.Turn().getMaxUnaskedPerHour()).isEqualTo(60);
        properties.getTurn().setMaxUnaskedPerHour(0);
        anAgent();
        for (int order = 1; order <= 5; order++) {
            event("order.shipped", "order-" + order, null);
        }
        untilQuiet();

        assertThat(read).hasSize(5);
        assertThat(pause()).isEqualTo(new PauseView(false, null, null, 0));
        assertThat(told(acme)).isEmpty();
    }
}
