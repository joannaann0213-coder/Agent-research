package dev.agentflow.agent.server;

import static dev.agentflow.agent.cma.fake.ModelStep.custom;
import static dev.agentflow.agent.cma.fake.ModelStep.say;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.agentflow.agent.api.AgentJson;
import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.AgentProfileView;
import dev.agentflow.agent.api.AppSpendingView;
import dev.agentflow.agent.api.AppView;
import dev.agentflow.agent.api.CoordinatorConfig;
import dev.agentflow.agent.api.CreateScheduleRequest;
import dev.agentflow.agent.api.EventAccepted;
import dev.agentflow.agent.api.PauseView;
import dev.agentflow.agent.api.PostEventRequest;
import dev.agentflow.agent.api.PreferencesRequest;
import dev.agentflow.agent.api.PreferencesView;
import dev.agentflow.agent.api.QuietHours;
import dev.agentflow.agent.api.ScheduleView;
import dev.agentflow.agent.api.Update;
import dev.agentflow.agent.api.UpdateAppRequest;
import dev.agentflow.agent.api.UpdatePage;
import dev.agentflow.agent.api.UpdateSpendingRequest;
import dev.agentflow.agent.api.UserSpendingView;
import dev.agentflow.agent.api.WorkerConfig;
import dev.agentflow.agent.cma.fake.ModelContext;
import dev.agentflow.agent.cma.fake.ModelStep;
import dev.agentflow.agent.cma.fake.ToolOutcome;
import dev.agentflow.agent.server.app.HeldWork;
import dev.agentflow.agent.server.bridge.TurnHooks.Point;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.EmbeddedInbox;
import dev.agentflow.agent.server.support.SimulatedCrash;
import dev.agentflow.agent.server.support.TestApi;
import dev.agentflow.inbox.server.timer.TimerScheduler;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A user says in which hours of their day they do not want to hear from their agents unasked. In
 * those hours, what an agent would do unasked waits, and comes to it in one turn when they are over;
 * what the user asks for goes on, and so does what the application calls urgent. Nobody has quiet
 * hours unless they were set, and they need to know where the user is.
 *
 * <p>The tests begin on Friday, 20 November 2026, at 11:00 in Berlin.
 */
class QuietHoursIT extends AgentTestBase {

    private static final String PREFERENCES = "/v1/users/u42/preferences";
    /** Half past eleven in the evening in Berlin, from the start of a test. */
    private static final Duration UNTIL_LATE_EVENING = Duration.ofHours(12).plusMinutes(30);
    /** Eight in the morning in Berlin, on the day after the test began. */
    private static final Instant EIGHT_IN_THE_MORNING = Instant.parse("2026-11-21T07:00:00Z");

    @Autowired
    private HeldWork heldWork;

    private TestApi acme;
    /** What read_events gave an agent in the background, turn by turn: the types of the events. */
    private final List<List<String>> read = new ArrayList<>();
    /** What started each turn of the user's own agent, turn by turn. */
    private final List<String> told = new ArrayList<>();
    /** What started each turn of a worker. */
    private final List<String> toldTheWorker = new ArrayList<>();

    @BeforeEach
    void anApplication() {
        acme = app(ACME);
        read.clear();
        told.clear();
        toldTheWorker.clear();
        cma.costPerRequest(10);
        cma.brain(context -> context.sessionMetadata().get("line").startsWith("work:") ? tracker(context) : agent(context));
    }

    /**
     * In a conversation, "quiet ..." records when the user wants quiet, "i am in ..." where they are, "remind me" sets a follow-up,
     * "track X" hands X to the tracker, and anything else is answered in one go. In the background the
     * agent reads what there is and tells the user of all of it in one message.
     */
    private ModelStep agent(ModelContext context) {
        if (context.step() == 0) {
            told.add(context.userMessage());
            if (context.userMessage().contains("It is time for \"Morning briefing\"")) {
                return ModelStep.of(custom("notify_user", "{\"text\": \"Good morning: your day.\"}"));
            }
            if (context.userMessage().contains("It is time for \"Morning digest\"")) {
                return ModelStep.of(custom("notify_user", "{\"text\": \"What is new in the shop.\"}"));
            }
            if (context.userMessage().contains("The user is not here")) {
                return ModelStep.of(custom("read_events", "{}"));
            }
            String said = context.userMessage().lines().reduce((first, second) -> second).orElse("");
            if (said.startsWith("quiet ")) {
                return ModelStep.of(custom("set_quiet_hours", quiet(said.substring("quiet ".length()))));
            }
            if (said.startsWith("i am in ")) {
                return ModelStep.of(custom("set_quiet_hours", AgentJson.mapper().createObjectNode()
                        .put("time_zone", said.substring("i am in ".length())).toString()));
            }
            if (said.startsWith("remind me")) {
                return ModelStep.of(custom("schedule_followup", "{\"in_minutes\": 60, \"note\": \"stretch\"}"));
            }
            if (said.startsWith("track ")) {
                ObjectNode input = AgentJson.mapper().createObjectNode();
                input.put("role", "tracker").put("title", said).put("instructions", said);
                return ModelStep.of(custom("delegate_task", input.toString()));
            }
            return say("You said: " + said);
        }
        ToolOutcome result = context.toolResults().getFirst();
        if ("set_quiet_hours".equals(result.tool())) {
            return say((result.error() ? "error: " : "") + result.text());
        }
        if (!"read_events".equals(result.tool())) {
            return say("schedule_followup".equals(result.tool()) ? "I will." : "Done.");
        }
        JsonNode waiting = AgentJson.mapper().readTree(result.text());
        List<String> types = new ArrayList<>();
        waiting.path("events").forEach(event -> types.add(event.path("type").asString()));
        read.add(types);
        for (JsonNode event : waiting.path("events")) {
            if (event.path("data").has("quiet")) {
                return ModelStep.of(custom("set_quiet_hours", quiet(event.path("data").path("quiet").asString())));
            }
        }
        if (waiting.path("followups").size() > 0) {
            return ModelStep.of(custom("notify_user", "{\"text\": \"As promised: "
                    + waiting.path("followups").path(0).path("note").asString() + "\"}"));
        }
        for (JsonNode report : waiting.path("reports")) {
            if ("report".equals(report.path("kind").asString())) {
                return ModelStep.of(custom("notify_user", "{\"text\": \"" + report.path("text").asString() + "\"}"));
            }
        }
        return types.isEmpty() ? say("Noted.")
                : ModelStep.of(custom("notify_user", "{\"text\": \"News: " + String.join(", ", types) + "\"}"));
    }

    /** "22:00 08:00", "22:00 08:00 Europe/Berlin" or "off", as the input of set_quiet_hours; "off 22:00 08:00" is both at once. */
    private static String quiet(String wanted) {
        ObjectNode input = AgentJson.mapper().createObjectNode();
        String[] words = wanted.split(" ");
        if ("somehow".equals(words[0])) {
            return input.toString();
        }
        if ("off".equals(words[0])) {
            input.put("off", true);
            if (words.length == 1) {
                return input.toString();
            }
            words = java.util.Arrays.copyOfRange(words, 1, words.length);
        }
        input.put("from", words[0]).put("until", words[1]);
        if (words.length > 2) {
            input.put("time_zone", words[2]);
        }
        return input.toString();
    }

    /** The worker that tracks parcels: it reads what it was handed, and reports. */
    private ModelStep tracker(ModelContext context) {
        if (context.step() == 0) {
            toldTheWorker.add(context.userMessage());
            return ModelStep.of(custom("read_events", "{}"));
        }
        return say("The parcel is lost.");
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

    /** The user is in Berlin, and wants quiet from ten in the evening until eight in the morning. */
    private PreferencesView quietAtNight() {
        return acme.patch(PREFERENCES, json("{\"time_zone\": \"Europe/Berlin\", \"quiet_hours\": {\"from\": \"22:00\", \"until\": \"08:00\"}}"))
                .as(PreferencesView.class);
    }

    private EventAccepted event(String type, String subject, String priority) {
        return acme.post("/v1/users/u42/events", new PostEventRequest(null, type, subject, null, null, json("{}"), null, priority))
                .as(EventAccepted.class);
    }

    private PauseView pause() {
        return acme.get("/v1/users/u42/pause").as(PauseView.class);
    }

    private UserSpendingView spending() {
        return acme.get("/v1/users/u42/spending").as(UserSpendingView.class);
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

    // ================================================================ what waits, and what does not

    @Test
    void nobodyHasQuietHours_unlessTheyWereSet_andKnowingWhereTheUserIsSetsNone() {
        anAgent();
        clock.advance(Duration.ofHours(15));

        event("order.shipped", "order-1", null);
        untilQuiet();

        assertThat(read).as("in the middle of the night, for all the service knows").containsExactly(List.of("order.shipped"));
        assertThat(told.getFirst()).as("it does not know what time it is for the user, and does not guess")
                .doesNotContain("For the user it is");
        assertThat(acme.get(PREFERENCES).as(PreferencesView.class)).isEqualTo(new PreferencesView(null, null, null));
        assertThat(pause()).isEqualTo(new PauseView(false, null, null, 0));

        PreferencesView there = acme.patch(PREFERENCES, json("{\"time_zone\": \"Asia/Shanghai\"}")).as(PreferencesView.class);
        event("order.shipped", "order-2", null);
        untilQuiet();

        assertThat(there).isEqualTo(new PreferencesView(null, null, null, "Asia/Shanghai", null, null));
        assertThat(read).hasSize(2);
        assertThat(told.getLast()).as("but it says what time it is there")
                .contains("\nFor the user it is Saturday, 21 November 2026, 09:00 (Asia/Shanghai, UTC+08:00).\n")
                .doesNotContain("quiet hours");
        assertThat(pause().paused()).isFalse();
    }

    @Test
    void inTheUsersQuietHours_whatAnAgentWouldDoUnasked_waitsForTheMorning_andComesInOneTurn() {
        aMainAgentWithATracker();
        quietAtNight();
        event("order.created", "order-0", null);
        untilQuiet();
        assertThat(read).as("in the daytime, at once").containsExactly(List.of("order.created"));
        assertThat(told.getLast()).contains("For the user it is Friday, 20 November 2026, 11:00 (Europe/Berlin, UTC+01:00). "
                + "Their quiet hours are from 22:00 until 08:00.");

        clock.advance(UNTIL_LATE_EVENING);
        event("order.shipped", "order-1", null);
        untilQuiet();
        clock.advance(Duration.ofHours(3));
        event("order.delayed", "order-2", "normal");
        untilQuiet();

        assertThat(read).as("neither is looked at in the night").hasSize(1);
        assertThat(repliesTo(acme, "u42")).containsExactly("News: order.created");
        assertThat(pause()).isEqualTo(new PauseView(true, "quiet_hours", EIGHT_IN_THE_MORNING, 2));
        assertThat(user(acme, "u42").get("/v1/users/u42/pause").as(PauseView.class)).as("the user's own client sees the same")
                .isEqualTo(pause());
        assertThat(spending()).as("no limit holds anything back").extracting(UserSpendingView::paused, UserSpendingView::waiting)
                .containsExactly(false, 0L);
        assertThat(updates("activity.limit")).as("and nobody is told of agents that had to be slowed down").isEmpty();
        assertThat(acme.get("/v1/spending").as(AppSpendingView.class).waiting()).isZero();

        clock.advance(Duration.between(clock.now(), EIGHT_IN_THE_MORNING.minusSeconds(60)));
        assertThat(heldWork.releaseDue(100)).as("a minute before eight").isZero();
        untilQuiet();
        assertThat(read).hasSize(1);

        clock.advance(Duration.ofSeconds(60));
        assertThat(heldWork.releaseDue(100)).isEqualTo(2);
        untilQuiet();

        assertThat(read).as("one turn for the night").hasSize(2).last().isEqualTo(List.of("order.shipped", "order.delayed"));
        assertThat(repliesTo(acme, "u42")).as("and one message").containsExactly("News: order.created",
                "News: order.shipped, order.delayed");
        assertThat(told.getLast())
                .contains("Some of this has waited since Friday, 20 November 2026, 23:30 (the user's time), through the user's "
                        + "quiet hours, which are over now. Check what is still worth doing before you do it. If the user needs "
                        + "to know of any of it, tell them of all of it in one message, and leave out what is out of date.")
                .contains("For the user it is Saturday, 21 November 2026, 08:00 (Europe/Berlin, UTC+01:00). Their quiet hours "
                        + "are from 22:00 until 08:00.");
        assertThat(pause()).isEqualTo(new PauseView(false, null, null, 0));
    }

    @Test
    void whatTheUserAsksFor_andWhatCannotWait_goOnInTheQuietHours_andTheTurnIsToldWhatTimeItIs() {
        anAgent();
        quietAtNight();
        clock.advance(UNTIL_LATE_EVENING);

        userSays(acme, "u42", "remind me in an hour to stretch");
        untilQuiet();

        assertThat(repliesTo(acme, "u42")).as("the user is awake, and is answered").containsExactly("I will.");
        assertThat(told.getFirst()).startsWith("[From the service that runs you, not from the user: for the user it is Friday, "
                + "20 November 2026, 23:30 (Europe/Berlin, UTC+01:00). Their quiet hours are from 22:00 until 08:00.]\n\n"
                + "remind me in an hour to stretch");

        clock.advance(Duration.ofMinutes(60));
        EmbeddedInbox.bean(TimerScheduler.class).runOnce();
        untilQuiet();

        assertThat(repliesTo(acme, "u42")).as("what they asked for themselves is not put off").containsExactly("I will.",
                "As promised: stretch");
        assertThat(told.getLast()).contains("For the user it is Saturday, 21 November 2026, 00:30 (Europe/Berlin, UTC+01:00), "
                + "within their quiet hours, which last until 08:00. What they asked for at this hour, do as they asked. Of "
                + "anything else, tell them now only what cannot wait until then; for what can, set a follow-up for when the "
                + "hours are over.");

        event("order.shipped", "order-1", null);
        event("payment.failed", "payment-9", "urgent");
        untilQuiet();

        assertThat(read).as("the payment cannot wait; the parcel can").containsExactly(List.of(), List.of("payment.failed"));
        assertThat(repliesTo(acme, "u42")).last().isEqualTo("News: payment.failed");
        assertThat(told.getLast()).as("nobody asked for this at this hour: it is told because it cannot wait")
                .contains("within their quiet hours, which last until 08:00. Tell them now only what cannot wait until then; for "
                        + "what can, set a follow-up for when the hours are over.");
        assertThat(pause().waiting()).isEqualTo(1);
    }

    @Test
    void aWorkersTurnOnWorkThatNobodyAskedFor_restsInTheQuietHours_andTheOneOnWhatTheUserAsksForDoesNot() {
        aMainAgentWithATracker();
        quietAtNight();
        clock.advance(UNTIL_LATE_EVENING);

        acme.post("/v1/users/u42/events", new PostEventRequest(null, "parcel.moved", "parcel-1", "tracker", null, json("{}"), null))
                .as(EventAccepted.class);
        untilQuiet();

        assertThat(toldTheWorker).as("the worker does not begin in the night").isEmpty();
        assertThat(repliesTo(acme, "u42")).isEmpty();
        assertThat(pause().waiting()).isPositive();

        userSays(acme, "u42", "track parcel-2");
        untilQuiet();

        assertThat(toldTheWorker).as("on what the user asks for, it works at any hour").hasSize(1);
        assertThat(repliesTo(acme, "u42")).as("and the user hears what came of it").contains("The parcel is lost.");
        int before = repliesTo(acme, "u42").size();

        clock.advance(Duration.between(clock.now(), EIGHT_IN_THE_MORNING));
        heldWork.releaseDue(100);
        untilQuiet();

        assertThat(toldTheWorker).hasSize(2).last().asString()
                .contains("Some of this has waited since Friday, 20 November 2026, 23:30 (the user's time), through the user's "
                        + "quiet hours, which are over now. Check what is still worth doing before you do it.")
                .as("a worker tells the user nothing").doesNotContain("tell them of all of it");
        assertThat(repliesTo(acme, "u42")).as("in the morning the other parcel is looked at, and told once").hasSize(before + 1);
        assertThat(pause()).isEqualTo(new PauseView(false, null, null, 0));
    }

    @Test
    void whenTheQuietHoursChange_whatWaitsFollowsAtOnce() {
        anAgent();
        quietAtNight();
        clock.advance(UNTIL_LATE_EVENING);
        event("order.shipped", "order-1", null);
        untilQuiet();
        assertThat(pause().waiting()).isEqualTo(1);
        assertThat(heldWork.releaseDue(100)).as("nothing has changed").isZero();

        user(acme, "u42").patch(PREFERENCES, json("{\"quiet_hours\": null}")).as(PreferencesView.class);
        assertThat(pause()).as("no hours, no pause; what waits goes on with the next look").isEqualTo(new PauseView(false, null, null, 1));
        assertThat(heldWork.releaseDue(100)).isEqualTo(1);
        untilQuiet();
        assertThat(read).containsExactly(List.of("order.shipped"));

        quietAtNight();
        event("order.delayed", "order-2", null);
        untilQuiet();
        assertThat(pause().waiting()).isEqualTo(1);

        acme.patch(PREFERENCES, json("{\"time_zone\": \"America/New_York\"}")).as(PreferencesView.class);
        assertThat(pause().paused()).as("the user turns out to be where it is afternoon").isFalse();
        assertThat(heldWork.releaseDue(100)).isEqualTo(1);
        untilQuiet();
        assertThat(read).hasSize(2).last().isEqualTo(List.of("order.delayed"));
        assertThat(told.getLast()).contains("For the user it is Friday, 20 November 2026, 17:30 (America/New_York, UTC-05:00). "
                + "Their quiet hours are from 22:00 until 08:00.");
    }

    @Test
    void whatHoldsWorkBack_mayChangeWhileItWaits_andItSaysWhatDoesNow() {
        anAgent();
        quietAtNight();
        clock.advance(Duration.ofHours(8).plusMinutes(10));
        event("order.created", "order-0", null);
        untilQuiet();
        admin.patch("/v1/admin/apps/acme", new UpdateAppRequest(null, null, null, null, new BigDecimal("0.10"))).as(AppView.class);

        event("order.shipped", "order-1", null);
        untilQuiet();
        assertThat(pause()).as("ten past seven in the evening: the day has cost what it may, which is looked at with the next hour")
                .isEqualTo(new PauseView(true, "daily_limit", Instant.parse("2026-11-20T19:00:00Z"), 1));
        assertThat(spending().waiting()).isEqualTo(1);

        clock.advance(Duration.between(clock.now(), Instant.parse("2026-11-20T22:30:00Z")));
        assertThat(heldWork.releaseDue(100)).as("by now it is night for the user").isZero();
        assertThat(pause()).isEqualTo(new PauseView(true, "quiet_hours", EIGHT_IN_THE_MORNING, 1));
        assertThat(spending()).as("the limit is reached still, but it is the night that holds the work back")
                .extracting(UserSpendingView::paused, UserSpendingView::waiting).containsExactly(true, 0L);
        event("order.delayed", "order-2", null);
        untilQuiet();
        assertThat(pause().waiting()).as("and what comes in the night waits for it from the first").isEqualTo(2);

        clock.advance(Duration.between(clock.now(), EIGHT_IN_THE_MORNING.plusSeconds(600)));
        assertThat(heldWork.releaseDue(100)).as("the night is over, the day's cost is not").isZero();
        assertThat(pause()).isEqualTo(new PauseView(true, "daily_limit", Instant.parse("2026-11-21T08:00:00Z"), 2));
        assertThat(spending().waiting()).isEqualTo(2);

        admin.patch("/v1/admin/apps/acme", new UpdateAppRequest(null, null, null, null, BigDecimal.ZERO)).as(AppView.class);
        assertThat(heldWork.releaseDue(100)).as("the limit is taken away").isEqualTo(2);
        untilQuiet();
        assertThat(read.subList(read.size() - 2, read.size())).containsExactly(List.of("order.shipped"), List.of("order.delayed"));
        assertThat(told.get(told.size() - 2)).as("it waited through a night, whatever else held it back before and after")
                .contains("Some of this has waited since Friday, 20 November 2026, 19:10 (the user's time), through the user's "
                        + "quiet hours, which are over now.");
        assertThat(told.getLast()).as("and so did what the night was the first to hold back")
                .contains("Some of this has waited since Friday, 20 November 2026, 23:30 (the user's time), through the user's "
                        + "quiet hours, which are over now.");
        assertThat(pause()).isEqualTo(new PauseView(false, null, null, 0));
    }

    @Test
    void whatIsPutAsideAgainOnItsWayToATurn_hasWaitedSinceTheFirstTime_andThroughWhatItWaitedThroughThen() {
        anAgent();
        quietAtNight();
        admin.patch("/v1/admin/apps/acme", new UpdateAppRequest(null, null, null, null, new BigDecimal("0.30"))).as(AppView.class);
        clock.advance(UNTIL_LATE_EVENING);
        event("order.shipped", "order-1", null);
        event("order.delayed", "order-2", null);
        untilQuiet();
        assertThat(pause()).isEqualTo(new PauseView(true, "quiet_hours", EIGHT_IN_THE_MORNING, 2));

        clock.advance(Duration.between(clock.now(), EIGHT_IN_THE_MORNING));
        assertThat(heldWork.releaseDue(100)).isEqualTo(2);
        untilQuiet();
        assertThat(read).as("the first of the two turns costs what the day may: the second is put aside again").hasSize(1);
        assertThat(pause()).extracting(PauseView::reason, PauseView::waiting).containsExactly("daily_limit", 1L);

        clock.advance(Duration.ofHours(2));
        acme.patch("/v1/users/u42/spending", new UpdateSpendingRequest(new BigDecimal("5"))).as(UserSpendingView.class);
        assertThat(heldWork.releaseDue(100)).isEqualTo(1);
        untilQuiet();

        assertThat(read).hasSize(2);
        assertThat(told.getLast()).as("not since eight, when it was put aside the second time")
                .contains("Some of this has waited since Friday, 20 November 2026, 23:30 (the user's time), through the user's "
                        + "quiet hours, which are over now.");
    }

    @Test
    void aTurnThatStartsOverInTheMorning_stillKnowsThatItsWorkWaitedThroughTheNight() {
        anAgent();
        quietAtNight();
        clock.advance(UNTIL_LATE_EVENING);
        event("order.shipped", "order-1", null);
        untilQuiet();
        clock.advance(Duration.between(clock.now(), EIGHT_IN_THE_MORNING));
        assertThat(heldWork.releaseDue(100)).isEqualTo(1);
        deliver();
        // The worker dies when the turn has put on record what it works on, and before the agent hears of it.
        hooks.crashAt(Point.WORK_RECORDED);
        assertThatThrownBy(() -> worker.runOnce()).isInstanceOf(SimulatedCrash.class);
        assertThat(told).isEmpty();

        leaseRunsOut();
        untilQuiet();

        assertThat(read).containsExactly(List.of("order.shipped"));
        assertThat(told).hasSize(1).first().asString()
                .contains("Some of this has waited since Friday, 20 November 2026, 23:30 (the user's time), through the user's "
                        + "quiet hours, which are over now.");
    }

    @Test
    void whatTheUserSetUpThemselves_comesAtItsTime_inTheirQuietHoursToo_andWhatTheApplicationSetUpWaits() {
        anAgent();
        quietAtNight();
        ScheduleView briefing = acme.post("/v1/users/u42/schedules", new CreateScheduleRequest("briefing", "Morning briefing",
                "Tell the user what the day holds.", null, "0 7 * * *", "Europe/Berlin", null, null, null, true))
                .as(ScheduleView.class);
        ScheduleView digest = acme.post("/v1/users/u42/schedules", new CreateScheduleRequest("digest", "Morning digest",
                "Tell the user what is new in the shop.", null, "0 7 * * *", "Europe/Berlin", null, null, null))
                .as(ScheduleView.class);
        assertThat(briefing.askedByUser()).isTrue();
        assertThat(digest.askedByUser()).isFalse();

        clock.advance(Duration.between(clock.now(), EIGHT_IN_THE_MORNING.minus(Duration.ofHours(1))));
        EmbeddedInbox.bean(TimerScheduler.class).runOnce();
        untilQuiet();

        assertThat(repliesTo(acme, "u42")).as("at seven, as the user wanted it; the application's own waits for eight")
                .containsExactly("Good morning: your day.");
        assertThat(told).hasSize(1).first().asString()
                .contains("It is time for \"Morning briefing\", which the application scheduled. The application's instructions")
                .contains("For the user it is Saturday, 21 November 2026, 07:00 (Europe/Berlin, UTC+01:00), within their quiet "
                        + "hours, which last until 08:00. What they asked for at this hour, do as they asked. Of anything else, "
                        + "tell them now only what cannot wait until then; for what can, set a follow-up for when the hours are "
                        + "over.");
        assertThat(jdbc.sql("SELECT asked FROM message WHERE kind = 'notification'").query(Boolean.class).single())
                .as("and not counted against what they may be sent unasked").isTrue();
        assertThat(count("SELECT count(*) FROM turn WHERE unasked")).as("nor as a turn that nobody asked for").isZero();
        assertThat(pause()).isEqualTo(new PauseView(true, "quiet_hours", EIGHT_IN_THE_MORNING, 1));

        clock.advance(Duration.between(clock.now(), EIGHT_IN_THE_MORNING));
        assertThat(heldWork.releaseDue(100)).isEqualTo(1);
        untilQuiet();

        assertThat(repliesTo(acme, "u42")).containsExactly("Good morning: your day.", "What is new in the shop.");
        assertThat(told.getLast()).as("when it was due is said in the user's time, like everything else")
                .contains("It is time for \"Morning digest\", which the application scheduled for Saturday, 21 November 2026, 07:00 "
                        + "(the user's time); it comes late, because your work for this user was paused then.");
    }

    @Test
    void whatTheUserSetUpForAWorker_isDoneAtItsTime_andToldAtItsTime() {
        aMainAgentWithATracker();
        quietAtNight();
        acme.post("/v1/users/u42/schedules", new CreateScheduleRequest("parcels", "Parcel check", "See where the parcels are.",
                null, "0 7 * * *", "Europe/Berlin", "parcels", "tracker", null, true)).as(ScheduleView.class);

        clock.advance(Duration.between(clock.now(), EIGHT_IN_THE_MORNING.minus(Duration.ofHours(1))));
        EmbeddedInbox.bean(TimerScheduler.class).runOnce();
        untilQuiet();

        assertThat(toldTheWorker).as("the worker does it at seven").hasSize(1);
        assertThat(repliesTo(acme, "u42")).as("and the main agent tells the user what came of it").containsExactly("The parcel is lost.");
        assertThat(count("SELECT count(*) FROM turn WHERE unasked")).isZero();
    }

    // ================================================================ how they are set

    @Test
    void theSettingsAreChangedOneByOne_andQuietHoursNeedToKnowWhereTheUserIs() {
        anAgent();
        TestApi alice = user(acme, "u42");

        assertThat(acme.patch(PREFERENCES, json("{\"quiet_hours\": {\"from\": \"22:00\", \"until\": \"08:00\"}}")).status())
                .as("times of whose day?").isEqualTo(400);
        PreferencesView set = alice.patch(PREFERENCES, json("{\"time_zone\": \"Europe/Berlin\", \"quiet_hours\": "
                + "{\"from\": \"22:00\", \"until\": \"08:00\"}}")).as(PreferencesView.class);
        assertThat(set).isEqualTo(new PreferencesView(null, null, null, "Europe/Berlin", new QuietHours("22:00", "08:00"), "user"));
        assertThat(updates("preferences.updated")).hasSize(1).first().satisfies(update -> {
            assertThat(update.data().path("time_zone").asString()).isEqualTo("Europe/Berlin");
            assertThat(update.data().path("quiet_hours").path("from").asString()).isEqualTo("22:00");
            assertThat(update.data().path("quiet_hours_set_by").asString()).isEqualTo("user");
        });

        alice.patch(PREFERENCES, json("{\"quiet_hours\": {\"from\": \"22:00\", \"until\": \"08:00\"}}")).as(PreferencesView.class);
        assertThat(updates("preferences.updated")).as("what is set already changes nothing").hasSize(1);

        PreferencesView moved = acme.patch(PREFERENCES, json("{\"time_zone\": \"Europe/Paris\"}")).as(PreferencesView.class);
        assertThat(moved).as("the application says where the user is now; the hours are still the user's own")
                .isEqualTo(new PreferencesView(null, null, null, "Europe/Paris", new QuietHours("22:00", "08:00"), "user"));
        assertThat(updates("preferences.updated")).hasSize(2);

        PreferencesView other = acme.patch(PREFERENCES, json("{\"proactivity\": \"quiet\"}")).as(PreferencesView.class);
        assertThat(other).as("what the request leaves out stays as it is")
                .extracting(PreferencesView::proactivity, PreferencesView::setBy, PreferencesView::timeZone,
                        PreferencesView::quietHours, PreferencesView::quietHoursSetBy)
                .containsExactly("quiet", "app", "Europe/Paris", new QuietHours("22:00", "08:00"), "user");
        PreferencesView put = acme.put(PREFERENCES, new PreferencesRequest("balanced")).as(PreferencesView.class);
        assertThat(put).as("PUT is about how forward the main agent is, and nothing else")
                .extracting(PreferencesView::proactivity, PreferencesView::timeZone, PreferencesView::quietHours)
                .containsExactly("balanced", "Europe/Paris", new QuietHours("22:00", "08:00"));

        PreferencesView later = acme.patch(PREFERENCES, json("{\"quiet_hours\": {\"from\": \"13:00\", \"until\": \"14:30\"}, "
                + "\"proactivity\": null}")).as(PreferencesView.class);
        assertThat(later).isEqualTo(new PreferencesView(null, "app", later.updatedAt(), "Europe/Paris",
                new QuietHours("13:00", "14:30"), "app"));

        assertThat(acme.patch(PREFERENCES, json("{\"time_zone\": null}")).status())
                .as("the hours would be times of nobody's day").isEqualTo(400);
        assertThat(acme.patch(PREFERENCES, json("{\"time_zone\": null, \"quiet_hours\": null}")).as(PreferencesView.class))
                .isEqualTo(new PreferencesView(null, "app", later.updatedAt()));
        assertThat(acme.get(PREFERENCES).as(PreferencesView.class).quietHoursSetBy()).isNull();
    }

    @Test
    void whatIsNoTimeZone_orNoHoursOfADay_isRefused_andChangesNothing() {
        anAgent();
        quietAtNight();
        for (String wrong : List.of(
                "{}",
                "[]",
                "{\"time_zone\": \"Berlin\"}",
                "{\"time_zone\": 1}",
                "{\"time_zone\": \"\"}",
                "{\"quiet_hours\": {\"from\": \"22:00\"}}",
                "{\"quiet_hours\": {\"from\": \"22:00\", \"until\": \"22:00\"}}",
                "{\"quiet_hours\": {\"from\": \"24:00\", \"until\": \"08:00\"}}",
                "{\"quiet_hours\": {\"from\": \"10pm\", \"until\": \"8am\"}}",
                "{\"quiet_hours\": {\"from\": \"22:00\", \"until\": \"08:00\", \"on\": \"weekdays\"}}",
                "{\"quiet_hours\": \"22:00-08:00\"}",
                "{\"proactivity\": \"silent\"}",
                "{\"proactivity\": \"quiet\", \"time_zone\": \"Nowhere/Land\"}",
                "{\"quiet\": true}")) {
            assertThat(acme.patch(PREFERENCES, json(wrong)).code()).as(wrong).isEqualTo("invalid_request");
        }
        assertThat(acme.send("PATCH", PREFERENCES, null).status()).isEqualTo(400);

        assertThat(acme.get(PREFERENCES).as(PreferencesView.class))
                .isEqualTo(new PreferencesView(null, null, null, "Europe/Berlin", new QuietHours("22:00", "08:00"), "app"));
        assertThat(user(acme, "u7").patch(PREFERENCES, json("{\"quiet_hours\": null}")).status())
                .as("another user's settings").isEqualTo(403);
        assertThat(user(acme, "u7").get("/v1/users/u42/pause").status()).isEqualTo(403);
        assertThat(user(acme, "u42").get("/v1/users/u42/pause").as(PauseView.class).paused()).isFalse();
    }

    @Test
    void theUserTellsTheirMainAgentWhenTheyWantQuiet_andItAsksWhereTheyAre() {
        aMainAgentWithATracker();

        userSays(acme, "u42", "quiet 22:00 08:00");
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).last().asString().isEqualTo("error: Not set: the service does not know where the user "
                + "is, and quiet hours are times of their day. Ask the user which city or time zone they are in, and call this "
                + "again with time_zone.");
        assertThat(acme.get(PREFERENCES).as(PreferencesView.class).quietHours()).isNull();

        userSays(acme, "u42", "quiet 22:00 08:00 Europe/Berlin");
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).last().asString().isEqualTo("Set: quiet from 22:00 until 08:00, Europe/Berlin time. In "
                + "those hours your work of your own for the user rests; what they ask you for, and what cannot wait, does not.");
        assertThat(acme.get(PREFERENCES).as(PreferencesView.class))
                .isEqualTo(new PreferencesView(null, null, null, "Europe/Berlin", new QuietHours("22:00", "08:00"), "agent"));
        assertThat(updates("preferences.updated")).hasSize(1);

        userSays(acme, "u42", "quiet 23:00 07:00");
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).last().asString().as("where the user is, is known by now")
                .startsWith("Set: quiet from 23:00 until 07:00, Europe/Berlin time.");

        for (String wrong : List.of("quiet 22:00 22:00", "quiet 22:00 08:00 Berlin", "quiet 25:00 08:00")) {
            userSays(acme, "u42", wrong);
            untilQuiet();
            assertThat(repliesTo(acme, "u42")).last().asString().as(wrong).startsWith("error: Not set: ");
        }
        assertThat(acme.get(PREFERENCES).as(PreferencesView.class).quietHours()).isEqualTo(new QuietHours("23:00", "07:00"));

        userSays(acme, "u42", "quiet off 21:00 06:00");
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).last().asString().as("which of the two?")
                .isEqualTo("error: Not set: pass from and until for the user's quiet hours, or off to end them, or time_zone "
                        + "alone for where the user is.");
        assertThat(acme.get(PREFERENCES).as(PreferencesView.class).quietHours()).isEqualTo(new QuietHours("23:00", "07:00"));

        userSays(acme, "u42", "quiet somehow");
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).last().asString().as("a call that says nothing")
                .startsWith("error: Not set: pass from and until for the user's quiet hours, or off to end them, or time_zone");

        userSays(acme, "u42", "quiet off");
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).last().asString().isEqualTo("The user has no quiet hours any more: your work of your "
                + "own for them goes on at any time.");
        assertThat(acme.get(PREFERENCES).as(PreferencesView.class))
                .isEqualTo(new PreferencesView(null, null, null, "Europe/Berlin", null, null));
    }

    @Test
    void theUserTellsTheirMainAgentWhereTheyAre_andTheirQuietHoursMoveWithThem() {
        aMainAgentWithATracker();

        userSays(acme, "u42", "i am in Europe/Berlin");
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).last().asString().isEqualTo("Recorded: the user is where the time is that of Europe/Berlin.");
        assertThat(acme.get(PREFERENCES).as(PreferencesView.class))
                .isEqualTo(new PreferencesView(null, null, null, "Europe/Berlin", null, null));

        userSays(acme, "u42", "quiet 22:00 08:00");
        untilQuiet();
        assertThat(told.getLast()).as("from the next turn on it knows what time it is for them")
                .startsWith("[From the service that runs you, not from the user: for the user it is Friday, 20 November 2026, 11:00 "
                        + "(Europe/Berlin, UTC+01:00).]\n\n");

        userSays(acme, "u42", "i am in Asia/Tokyo");
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).last().asString().isEqualTo("Recorded: the user is where the time is that of Asia/Tokyo. "
                + "Their quiet hours, from 22:00 until 08:00, are times there now.");
        assertThat(acme.get(PREFERENCES).as(PreferencesView.class))
                .isEqualTo(new PreferencesView(null, null, null, "Asia/Tokyo", new QuietHours("22:00", "08:00"), "agent"));
        assertThat(pause().paused()).as("seven in the evening there").isFalse();
        clock.advance(Duration.ofHours(4));
        assertThat(pause()).as("eleven at night there: quiet until eight in the morning, which is 23:00 UTC")
                .isEqualTo(new PauseView(true, "quiet_hours", Instant.parse("2026-11-20T23:00:00Z"), 0));

        userSays(acme, "u42", "i am in Mars/Olympus");
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).last().asString().isEqualTo("error: Not set: time_zone is the name of a time zone, such "
                + "as Europe/Berlin or Asia/Shanghai.");
        assertThat(acme.get(PREFERENCES).as(PreferencesView.class).timeZone()).isEqualTo("Asia/Tokyo");
    }

    @Test
    void whatAnAgentReadsInTheBackground_isNotTheUsersWord_andOnlyAMainAgentRecordsIt() {
        aMainAgentWithATracker();
        acme.patch(PREFERENCES, json("{\"time_zone\": \"Europe/Berlin\"}")).as(PreferencesView.class);

        acme.post("/v1/users/u42/events", new PostEventRequest(null, "note.added", "note-1", null, null,
                json("{\"quiet\": \"00:00 23:59\"}"), null)).as(EventAccepted.class);
        untilQuiet();

        assertThat(acme.get(PREFERENCES).as(PreferencesView.class).quietHours()).as("an event cannot silence the agent").isNull();
        assertThat(jdbc.sql("SELECT count(*) FROM turn WHERE outcome IS NOT NULL").query(Long.class).single()).isPositive();

        assertThat(cma.agents().stream().filter(agent -> cma.agentSpec(agent).customTools().stream()
                .anyMatch(tool -> "set_quiet_hours".equals(tool.name()))).count())
                .as("of the two agents, only the main agent has the tool").isEqualTo(1);
    }
}
