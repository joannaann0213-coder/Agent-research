package dev.agentflow.agent.server;

import static dev.agentflow.agent.cma.fake.ModelStep.custom;
import static dev.agentflow.agent.cma.fake.ModelStep.say;
import static org.assertj.core.api.Assertions.assertThat;

import dev.agentflow.agent.api.AgentJson;
import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.AgentProfileView;
import dev.agentflow.agent.api.CoordinatorConfig;
import dev.agentflow.agent.api.EventAccepted;
import dev.agentflow.agent.api.PauseView;
import dev.agentflow.agent.api.PostEventRequest;
import dev.agentflow.agent.api.PreferencesView;
import dev.agentflow.agent.api.QuietHours;
import dev.agentflow.agent.api.Update;
import dev.agentflow.agent.api.UpdatePage;
import dev.agentflow.agent.api.WorkerConfig;
import dev.agentflow.agent.cma.fake.ModelContext;
import dev.agentflow.agent.cma.fake.ModelStep;
import dev.agentflow.agent.cma.fake.ToolOutcome;
import dev.agentflow.agent.server.app.HeldWork;
import dev.agentflow.agent.server.config.AgentProperties;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.TestApi;
import dev.agentflow.inbox.server.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A user asks for quiet until a time, once: "do not disturb me for two hours". Until then their
 * agents' own work rests as it does in the quiet hours, and it is over by itself. It is a moment,
 * and needs nobody to know where the user is.
 *
 * <p>The tests begin on Friday, 20 November 2026, at 10:00 UTC, and tell a turn the time in UTC
 * where nobody said where the user is, as the service does unless configured otherwise.
 */
class QuietUntilIT extends AgentTestBase {

    private static final String PREFERENCES = "/v1/users/u42/preferences";
    private static final Instant START = MutableClock.T0;
    private static final Instant AT_NOON = START.plus(Duration.ofHours(2));

    @Autowired
    private AgentProperties properties;

    @Autowired
    private HeldWork heldWork;

    private TestApi acme;
    /** What read_events gave an agent in the background, turn by turn: the types of the events. */
    private final List<List<String>> read = new ArrayList<>();
    /** What started each turn of the user's own agent, turn by turn. */
    private final List<String> told = new ArrayList<>();

    @BeforeEach
    void anApplication() {
        acme = app(ACME);
        read.clear();
        told.clear();
        properties.getTurn().setTellUtcTime(true);
        cma.brain(context -> context.sessionMetadata().get("line").startsWith("work:") ? tracker(context) : agent(context));
    }

    @AfterEach
    void theNoticeAsTheOtherTestsHaveIt() {
        properties.getTurn().setTellUtcTime(false);
    }

    /**
     * In a conversation, "quiet for N" asks for quiet for N minutes, "quiet until T" until the moment
     * T, "quiet end" ends it; anything else is answered in one go. In the background the agent reads
     * what there is and tells the user of all of it in one message.
     */
    private ModelStep agent(ModelContext context) {
        if (context.step() == 0) {
            told.add(context.userMessage());
            if (context.userMessage().contains("The user is not here")) {
                return ModelStep.of(custom("read_events", "{}"));
            }
            String said = context.userMessage().lines().reduce((first, second) -> second).orElse("");
            if (said.startsWith("quiet ")) {
                return ModelStep.of(custom("set_quiet_until", quiet(said.substring("quiet ".length()))));
            }
            return say("You said: " + said);
        }
        ToolOutcome result = context.toolResults().getFirst();
        if ("set_quiet_until".equals(result.tool())) {
            return say((result.error() ? "error: " : "") + result.text());
        }
        if (!"read_events".equals(result.tool())) {
            return say("Done.");
        }
        JsonNode waiting = AgentJson.mapper().readTree(result.text());
        List<String> types = new ArrayList<>();
        waiting.path("events").forEach(event -> types.add(event.path("type").asString()));
        read.add(types);
        for (JsonNode event : waiting.path("events")) {
            if (event.path("data").has("quiet")) {
                return ModelStep.of(custom("set_quiet_until", quiet(event.path("data").path("quiet").asString())));
            }
        }
        return types.isEmpty() ? say("Noted.")
                : ModelStep.of(custom("notify_user", "{\"text\": \"News: " + String.join(", ", types) + "\"}"));
    }

    /** "for 120", "until 2026-11-20T12:00:00Z", "end", "for 30 until ..." (both at once) or "somehow" (nothing). */
    private static String quiet(String wanted) {
        ObjectNode input = AgentJson.mapper().createObjectNode();
        String[] words = wanted.split(" ");
        for (int i = 0; i + 1 < words.length; i += 2) {
            if ("for".equals(words[i])) {
                if (words[i + 1].matches("-?\\d+")) {
                    input.put("for_minutes", Long.parseLong(words[i + 1]));
                } else {
                    input.put("for_minutes", words[i + 1]);
                }
            } else if ("until".equals(words[i])) {
                input.put("until", words[i + 1]);
            }
        }
        if ("end".equals(words[0])) {
            input.put("off", true);
        }
        return input.toString();
    }

    private ModelStep tracker(ModelContext context) {
        return context.step() == 0 ? ModelStep.of(custom("read_events", "{}")) : say("The parcel is lost.");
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

    private static JsonNode json(String body) {
        return AgentJson.mapper().readTree(body);
    }

    private EventAccepted event(String type, String subject, String priority) {
        return acme.post("/v1/users/u42/events", new PostEventRequest(null, type, subject, null, null, json("{}"), null, priority))
                .as(EventAccepted.class);
    }

    private PauseView pause() {
        return acme.get("/v1/users/u42/pause").as(PauseView.class);
    }

    private PreferencesView preferences() {
        return acme.get(PREFERENCES).as(PreferencesView.class);
    }

    private List<Update> updates(String type) {
        return acme.get("/v1/users/u42/updates").as(UpdatePage.class).updates().stream()
                .filter(update -> update.type().equals(type)).toList();
    }

    private void untilQuiet() {
        int rounds = 0;
        for (int settled = settle(); settled > 0; settled = settle()) {
            if (++rounds > 30) {
                throw new AssertionError("the agents keep each other busy");
            }
        }
    }

    // ================================================================ what waits, and until when

    @Test
    void untilTheTimeTheUserAskedForQuietUntil_whatAnAgentWouldDoUnaskedWaits_andThenItIsOverByItself() {
        anAgent();
        PreferencesView set = user(acme, "u42").patch(PREFERENCES, json("{\"quiet_until\": \"2026-11-20T13:00:00+01:00\"}"))
                .as(PreferencesView.class);
        assertThat(set).as("nobody has to know where the user is").isEqualTo(
                new PreferencesView(null, null, null, null, null, null, AT_NOON, "user"));
        assertThat(updates("preferences.updated")).hasSize(1).first()
                .satisfies(update -> assertThat(update.data().path("quiet_until").asString()).isEqualTo(AT_NOON.toString()));

        event("order.shipped", "order-1", null);
        untilQuiet();
        userSays(acme, "u42", "hello");
        event("payment.failed", "payment-9", "urgent");
        untilQuiet();

        assertThat(read).as("what cannot wait is looked at; the parcel is not").containsExactly(List.of("payment.failed"));
        assertThat(repliesTo(acme, "u42")).as("and the user is answered").contains("You said: hello", "News: payment.failed");
        assertThat(pause()).isEqualTo(new PauseView(true, "quiet_hours", AT_NOON, 1));
        assertThat(told).filteredOn(turn -> turn.endsWith("hello")).singleElement().asString()
                .as("a conversation's turn knows of it").contains("UTC; where the user is, and so what time it is for them, the "
                        + "service does not know. The user asked for quiet until 12:00 UTC.]");
        assertThat(told).filteredOn(turn -> turn.contains("The user is not here")).singleElement().asString()
                .contains("the service does not know. The user asked for quiet until 12:00 UTC. Tell them now only what cannot "
                        + "wait until then; for what can, set a follow-up for when that time has come.");

        clock.advance(Duration.between(clock.now(), AT_NOON.minusSeconds(60)));
        assertThat(heldWork.releaseDue(100)).as("a minute before").isZero();
        clock.advance(Duration.ofSeconds(60));
        assertThat(preferences()).as("the time has come: it is over, and no longer shown").isEqualTo(new PreferencesView(null, null, null));
        assertThat(heldWork.releaseDue(100)).isEqualTo(1);
        untilQuiet();

        assertThat(read).last().isEqualTo(List.of("order.shipped"));
        assertThat(told.getLast()).contains("Some of this has waited since Friday, 20 November 2026, 10:00 UTC, through the "
                + "user's quiet hours, which are over now.");
        assertThat(pause()).isEqualTo(new PauseView(false, null, null, 0));
        assertThat(updates("preferences.updated")).as("that it is over is no change that anybody made").hasSize(1);
    }

    @Test
    void whenItIsEndedBeforeItsTime_whatWaitsGoesOnAtOnce() {
        anAgent();
        acme.patch(PREFERENCES, json("{\"quiet_until\": \"2026-11-27T10:00:00Z\"}")).as(PreferencesView.class);
        event("order.shipped", "order-1", null);
        untilQuiet();
        assertThat(pause()).isEqualTo(new PauseView(true, "quiet_hours", Instant.parse("2026-11-27T10:00:00Z"), 1));
        assertThat(preferences().quietUntilSetBy()).isEqualTo("app");

        acme.patch(PREFERENCES, json("{\"quiet_until\": \"2026-11-27T10:00:00Z\"}")).as(PreferencesView.class);
        assertThat(updates("preferences.updated")).as("what is set already changes nothing").hasSize(1);
        PreferencesView ended = acme.patch(PREFERENCES, json("{\"quiet_until\": null}")).as(PreferencesView.class);

        assertThat(ended).isEqualTo(new PreferencesView(null, null, null));
        assertThat(pause().paused()).isFalse();
        assertThat(heldWork.releaseDue(100)).isEqualTo(1);
        untilQuiet();
        assertThat(read).containsExactly(List.of("order.shipped"));
        assertThat(updates("preferences.updated")).hasSize(2);
    }

    @Test
    void theQuietLastsUntilTheLaterOfTheTwo_whenTheUserAlsoHasQuietHours() {
        anAgent();
        acme.patch(PREFERENCES, json("{\"time_zone\": \"Europe/Berlin\", \"quiet_hours\": {\"from\": \"22:00\", \"until\": \"08:00\"}, "
                + "\"quiet_until\": \"2026-11-20T23:30:00+01:00\"}")).as(PreferencesView.class);

        assertThat(acme.patch(PREFERENCES, json("{\"proactivity\": \"quiet\"}")).as(PreferencesView.class).quietUntil())
                .as("what a request leaves out stays as it is").isEqualTo(Instant.parse("2026-11-20T22:30:00Z"));
        acme.patch(PREFERENCES, json("{\"proactivity\": null}")).as(PreferencesView.class);

        event("order.shipped", "order-1", null);
        untilQuiet();
        assertThat(pause()).as("in the morning: quiet until half past eleven at night, as asked")
                .isEqualTo(new PauseView(true, "quiet_hours", Instant.parse("2026-11-20T22:30:00Z"), 1));
        userSays(acme, "u42", "hello");
        untilQuiet();
        assertThat(told.getLast()).startsWith("[From the service that runs you, not from the user: for the user it is Friday, 20 "
                + "November 2026, 11:00 (Europe/Berlin, UTC+01:00). Their quiet hours are from 22:00 until 08:00. They asked for "
                + "quiet until 23:30.]\n\nhello");

        clock.advance(Duration.between(clock.now(), Instant.parse("2026-11-20T22:00:00Z")));
        assertThat(pause()).as("by eleven at night the quiet hours have begun, and last longer")
                .isEqualTo(new PauseView(true, "quiet_hours", Instant.parse("2026-11-21T07:00:00Z"), 1));
        assertThat(heldWork.releaseDue(100)).isZero();
        event("payment.failed", "payment-9", "urgent");
        untilQuiet();
        assertThat(told.getLast()).contains("within their quiet hours, which last until 08:00. Tell them now only what cannot "
                + "wait until then; for what can, set a follow-up for when the hours are over.");

        acme.patch(PREFERENCES, json("{\"quiet_until\": \"2026-11-23T09:00:00+01:00\"}")).as(PreferencesView.class);
        assertThat(pause().until()).as("and quiet until Monday morning lasts longer than the night").isEqualTo(Instant.parse("2026-11-23T08:00:00Z"));
        event("payment.failed", "payment-10", "urgent");
        untilQuiet();
        assertThat(told.getLast()).contains("For the user it is Friday, 20 November 2026, 23:00 (Europe/Berlin, UTC+01:00), and "
                + "they asked for quiet until Monday, 23 November 2026, 09:00. Tell them now only what cannot wait until then; "
                + "for what can, set a follow-up for when that time has come.");
        assertThat(preferences()).extracting(PreferencesView::timeZone, PreferencesView::quietHours, PreferencesView::quietHoursSetBy,
                PreferencesView::quietUntil, PreferencesView::quietUntilSetBy)
                .containsExactly("Europe/Berlin", new QuietHours("22:00", "08:00"), "app", Instant.parse("2026-11-23T08:00:00Z"), "app");
    }

    @Test
    void whatIsNoMomentToCome_isRefused() {
        anAgent();
        for (String wrong : List.of(
                "{\"quiet_until\": \"2026-11-20T09:59:59Z\"}",
                "{\"quiet_until\": \"2026-11-20T10:00:00Z\"}",
                "{\"quiet_until\": \"2026-12-20T10:00:01Z\"}",
                "{\"quiet_until\": \"2026-11-20T12:00:00\"}",
                "{\"quiet_until\": \"at noon\"}",
                "{\"quiet_until\": 120}",
                "{\"quiet_until\": {\"until\": \"2026-11-20T12:00:00Z\"}}")) {
            assertThat(acme.patch(PREFERENCES, json(wrong)).code()).as(wrong).isEqualTo("invalid_request");
        }
        assertThat(acme.patch(PREFERENCES, json("{\"quiet_until\": \"2026-12-20T10:00:00Z\"}")).as(PreferencesView.class).quietUntil())
                .as("thirty days ahead is the most").isEqualTo(Instant.parse("2026-12-20T10:00:00Z"));
        assertThat(user(acme, "u7").patch(PREFERENCES, json("{\"quiet_until\": null}")).status()).isEqualTo(403);
    }

    // ================================================================ the user tells the main agent

    @Test
    void theUserTellsTheirMainAgentNotToDisturbThemForAWhile() {
        aMainAgentWithATracker();

        userSays(acme, "u42", "quiet for 120");
        untilQuiet();
        Instant inTwoHours = preferences().quietUntil();
        assertThat(inTwoHours).isBetween(START.plus(Duration.ofHours(2)), START.plus(Duration.ofMinutes(121)));
        assertThat(repliesTo(acme, "u42")).last().asString().isEqualTo("Set: quiet until Friday, 20 November 2026, 12:00 UTC. "
                + "Until then your work of your own for the user rests; what they ask you for, and what cannot wait, does not.");
        assertThat(preferences().quietUntilSetBy()).isEqualTo("agent");
        event("order.shipped", "order-1", null);
        untilQuiet();
        assertThat(pause()).isEqualTo(new PauseView(true, "quiet_hours", inTwoHours, 1));

        userSays(acme, "u42", "quiet end");
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).last().asString().isEqualTo("Ended: the user wants to hear from you again. Any quiet "
                + "hours of theirs stay as they are.");
        assertThat(preferences().quietUntil()).isNull();
        assertThat(heldWork.releaseDue(100)).isEqualTo(1);
        untilQuiet();
        assertThat(read).containsExactly(List.of("order.shipped"));

        acme.patch(PREFERENCES, json("{\"time_zone\": \"Europe/Berlin\"}")).as(PreferencesView.class);
        userSays(acme, "u42", "quiet until 2026-11-23T09:00:00+01:00");
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).last().asString().as("where the user is known, in their time")
                .startsWith("Set: quiet until Monday, 23 November 2026, 09:00, the user's time.");
        assertThat(preferences().quietUntil()).isEqualTo(Instant.parse("2026-11-23T08:00:00Z"));
    }

    @Test
    void aCallThatSaysNoTimeToCome_orMoreThanOneThing_isRefused_andSoIsWhatAnEventSays() {
        aMainAgentWithATracker();
        for (String wrong : List.of("quiet somehow", "quiet for 30 until 2026-11-20T12:00:00Z")) {
            userSays(acme, "u42", wrong);
            untilQuiet();
            assertThat(repliesTo(acme, "u42")).last().asString().as(wrong)
                    .isEqualTo("error: Not set: give for_minutes, or until, or off to end it; exactly one of them.");
        }
        for (String wrong : List.of("quiet for 0", "quiet for soon")) {
            userSays(acme, "u42", wrong);
            untilQuiet();
            assertThat(repliesTo(acme, "u42")).last().asString().as(wrong)
                    .isEqualTo("error: Not set: for_minutes is a whole number of minutes, at least 1.");
        }
        userSays(acme, "u42", "quiet until noon");
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).last().asString().startsWith("error: Not set: until is a moment in ISO-8601");
        for (String wrong : List.of("quiet until 2026-11-20T09:00:00Z", "quiet until 2026-12-21T10:00:00Z", "quiet for 50000")) {
            userSays(acme, "u42", wrong);
            untilQuiet();
            assertThat(repliesTo(acme, "u42")).last().asString().as(wrong)
                    .startsWith("error: Not set: the time is in the future, at most 30 days from now");
        }
        assertThat(preferences().quietUntil()).isNull();

        acme.post("/v1/users/u42/events", new PostEventRequest(null, "note.added", "note-1", null, null,
                json("{\"quiet\": \"for 600\"}"), null)).as(EventAccepted.class);
        untilQuiet();

        assertThat(preferences().quietUntil()).as("an event cannot silence the agent").isNull();
        assertThat(cma.agents().stream().filter(agent -> cma.agentSpec(agent).customTools().stream()
                .anyMatch(tool -> "set_quiet_until".equals(tool.name()))).count())
                .as("of the two agents, only the main agent has the tool").isEqualTo(1);
    }
}
