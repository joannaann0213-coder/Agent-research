package dev.agentflow.agent.server;

import static dev.agentflow.agent.cma.fake.ModelStep.custom;
import static dev.agentflow.agent.cma.fake.ModelStep.say;
import static org.assertj.core.api.Assertions.assertThat;

import dev.agentflow.agent.api.AgentJson;
import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.AgentProfileView;
import dev.agentflow.agent.api.AppView;
import dev.agentflow.agent.api.CoordinatorConfig;
import dev.agentflow.agent.api.CreateScheduleRequest;
import dev.agentflow.agent.api.EventAccepted;
import dev.agentflow.agent.api.PostEventRequest;
import dev.agentflow.agent.api.PreferencesView;
import dev.agentflow.agent.api.ScheduleView;
import dev.agentflow.agent.api.UpdateAppRequest;
import dev.agentflow.agent.api.WorkerConfig;
import dev.agentflow.agent.cma.fake.ModelContext;
import dev.agentflow.agent.cma.fake.ModelStep;
import dev.agentflow.agent.cma.fake.ToolOutcome;
import dev.agentflow.agent.server.app.HeldWork;
import dev.agentflow.agent.server.config.AgentProperties;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.EmbeddedInbox;
import dev.agentflow.agent.server.support.TestApi;
import dev.agentflow.inbox.server.timer.TimerScheduler;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * An agent has no clock of its own. The service says what time it is when a turn starts: where the
 * user is, when it knows where that is, and else in UTC, with a word that it does not know. A main
 * agent that the user tells where they are puts it on record, and is told their time from then on.
 *
 * <p>The tests begin on Friday, 20 November 2026, at 10:00 UTC. Other tests run with the notice in
 * UTC turned off, as their configuration has it; these turn it on, as it is unless configured.
 */
class WhatTimeItIsIT extends AgentTestBase {

    private static final String NOT_KNOWN = "It is Friday, 20 November 2026, 10:00 UTC; where the user is, and so what time it "
            + "is for them, the service does not know.";

    @Autowired
    private AgentProperties properties;

    @Autowired
    private HeldWork heldWork;

    private TestApi acme;
    /** What started each turn of the user's own agent, turn by turn. */
    private final List<String> told = new ArrayList<>();
    /** What started each turn of a worker. */
    private final List<String> toldTheWorker = new ArrayList<>();

    @BeforeEach
    void anApplication_andTheNoticeAsItIsUnlessConfigured() {
        acme = app(ACME);
        told.clear();
        toldTheWorker.clear();
        properties.getTurn().setTellUtcTime(new AgentProperties.Turn().isTellUtcTime());
        cma.costPerRequest(10);
        cma.brain(context -> context.sessionMetadata().get("line").startsWith("work:") ? tracker(context) : agent(context));
    }

    @AfterEach
    void theNoticeAsTheOtherTestsHaveIt() {
        properties.getTurn().setTellUtcTime(false);
    }

    /**
     * In a conversation, "i am in X" has the agent record where the user is; anything else is answered
     * in one go. In the background it does what the application scheduled, and tells the user of
     * whatever else it reads.
     */
    private ModelStep agent(ModelContext context) {
        if (context.step() == 0) {
            told.add(context.userMessage());
            if (context.userMessage().contains("It is time for \"")) {
                return ModelStep.of(custom("notify_user", "{\"text\": \"As scheduled.\"}"));
            }
            if (context.userMessage().contains("The user is not here")) {
                return ModelStep.of(custom("read_events", "{}"));
            }
            String said = context.userMessage().lines().reduce((first, second) -> second).orElse("");
            if (said.startsWith("i am in ")) {
                ObjectNode input = AgentJson.mapper().createObjectNode();
                return ModelStep.of(custom("set_quiet_hours", input.put("time_zone", said.substring("i am in ".length())).toString()));
            }
            return say("You said: " + said);
        }
        ToolOutcome result = context.toolResults().getFirst();
        if (!"read_events".equals(result.tool())) {
            return say("set_quiet_hours".equals(result.tool()) ? result.text() : "Done.");
        }
        JsonNode waiting = AgentJson.mapper().readTree(result.text());
        List<String> types = new ArrayList<>();
        waiting.path("events").forEach(event -> types.add(event.path("type").asString()));
        for (JsonNode report : waiting.path("reports")) {
            if ("report".equals(report.path("kind").asString())) {
                return ModelStep.of(custom("notify_user", "{\"text\": \"" + report.path("text").asString() + "\"}"));
            }
        }
        return types.isEmpty() ? say("Noted.")
                : ModelStep.of(custom("notify_user", "{\"text\": \"News: " + String.join(", ", types) + "\"}"));
    }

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

    private EventAccepted event(String type, String subject) {
        return acme.post("/v1/users/u42/events", new PostEventRequest(null, type, subject, null, null,
                AgentJson.mapper().readTree("{}"), null)).as(EventAccepted.class);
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
    void whileNobodySaidWhereTheUserIs_aTurnIsToldTheTimeInUtc_andThatItIsNotTheUsers() {
        anAgent();

        userSays(acme, "u42", "hello");
        untilQuiet();
        event("order.shipped", "order-1");
        untilQuiet();

        assertThat(told.getFirst()).as("a conversation").isEqualTo("[From the service that runs you, not from the user: it is "
                + "Friday, 20 November 2026, 10:00 UTC; where the user is, and so what time it is for them, the service does "
                + "not know.]\n\nhello");
        assertThat(told.getLast()).as("and a turn in the background").contains("\n" + NOT_KNOWN + "\n");
        assertThat(repliesTo(acme, "u42")).containsExactly("You said: hello", "News: order.shipped");
        assertThat(cma.agentSpec(cma.agents().getFirst()).system()).contains("You have no clock of your own");
    }

    @Test
    void whereTheUserIsKnown_aTurnIsToldTheirTime_andNothingOfUtc() {
        anAgent();
        acme.patch("/v1/users/u42/preferences", AgentJson.mapper().readTree("{\"time_zone\": \"Asia/Shanghai\"}"))
                .as(PreferencesView.class);

        userSays(acme, "u42", "hello");
        untilQuiet();

        assertThat(told.getFirst()).isEqualTo("[From the service that runs you, not from the user: for the user it is Friday, "
                + "20 November 2026, 18:00 (Asia/Shanghai, UTC+08:00).]\n\nhello");
    }

    @Test
    void aMainAgentThatTheUserTellsWhereTheyAre_recordsIt_andIsToldTheirTimeFromThenOn() {
        aMainAgentWithATracker();

        userSays(acme, "u42", "i am in Europe/Berlin");
        untilQuiet();
        userSays(acme, "u42", "what time is it?");
        untilQuiet();

        assertThat(told.getFirst()).contains("it is Friday, 20 November 2026, 10:00 UTC; where the user is");
        assertThat(repliesTo(acme, "u42").getFirst()).isEqualTo("Recorded: the user is where the time is that of Europe/Berlin.");
        assertThat(told.getLast()).startsWith("[From the service that runs you, not from the user: for the user it is Friday, "
                + "20 November 2026, 11:00 (Europe/Berlin, UTC+01:00).]\n\n");
        assertThat(cma.agentSpec(cma.sessionSpec(cma.sessionIds().getLast()).agent()).system())
                .as("it asks where the user is when that matters, and not otherwise")
                .contains("ask them when a time of their day matters for what they want of you");
    }

    @Test
    void whatWaited_andWhatComesLate_isSaidTheSameWay() {
        anAgent();
        event("order.created", "order-0");
        untilQuiet();
        admin.patch("/v1/admin/apps/acme", new UpdateAppRequest(null, null, null, null, new BigDecimal("0.10"))).as(AppView.class);
        acme.post("/v1/users/u42/schedules", new CreateScheduleRequest("digest", "Digest", "Say what is new.",
                clock.now().plus(Duration.ofHours(1)), null, null, null, null, null)).as(ScheduleView.class);
        event("order.shipped", "order-1");
        untilQuiet();
        clock.advance(Duration.ofHours(1));
        EmbeddedInbox.bean(TimerScheduler.class).runOnce();
        untilQuiet();
        assertThat(told).as("the day has cost what it may: neither is looked at").hasSize(1);

        admin.patch("/v1/admin/apps/acme", new UpdateAppRequest(null, null, null, null, BigDecimal.ZERO)).as(AppView.class);
        assertThat(heldWork.releaseDue(100)).isEqualTo(2);
        untilQuiet();

        assertThat(told).hasSize(3);
        assertThat(told.get(1)).contains("Some of this has waited since Friday, 20 November 2026, 10:00 UTC: your work on your "
                + "own initiative for this user was paused, and goes on now.");
        assertThat(told.get(2)).contains("It is time for \"Digest\", which the application scheduled for Friday, 20 November "
                + "2026, 11:00 UTC; it comes late, because your work for this user was paused then.");
    }

    @Test
    void aWorkerIsNotToldTheTime_itDoesWhatTheMainAgentHandsIt() {
        aMainAgentWithATracker();

        acme.post("/v1/users/u42/events", new PostEventRequest(null, "parcel.moved", "parcel-1", "tracker", null,
                AgentJson.mapper().readTree("{}"), null)).as(EventAccepted.class);
        untilQuiet();

        assertThat(toldTheWorker).hasSize(1).first().asString().doesNotContain("UTC").doesNotContain("For the user it is");
        assertThat(told).isNotEmpty().allSatisfy(turn -> assertThat(turn).contains(NOT_KNOWN.substring(0, 40)));
    }

    @Test
    void withTheNoticeInUtcTurnedOff_aTurnIsToldNothingOfATimeItCannotPlace() {
        properties.getTurn().setTellUtcTime(false);
        anAgent();

        userSays(acme, "u42", "hello");
        untilQuiet();

        assertThat(told).containsExactly("hello");
    }
}
