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
import dev.agentflow.agent.api.EventAccepted;
import dev.agentflow.agent.api.McpServerConfig;
import dev.agentflow.agent.api.PostEventRequest;
import dev.agentflow.agent.api.UpdateAppRequest;
import dev.agentflow.agent.api.UserSpendingView;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/**
 * An application says how pressing an event is. An urgent one is handled at once, whatever holds the
 * agents' own work for the user back, and what the user is told of it is not counted against what
 * they may be sent unasked. One that can wait comes with the user's next batch, in one turn with the
 * others.
 */
class EventPriorityIT extends AgentTestBase {

    @Autowired
    private AgentProperties properties;

    @Autowired
    private HeldWork heldWork;

    private TestApi acme;
    /** What read_events gave an agent in the background, turn by turn: the types of the events. */
    private final List<List<String>> read = new ArrayList<>();
    /** What notify_user answered, call by call. */
    private final List<String> notified = new ArrayList<>();
    private int notificationsPerDay;

    @BeforeEach
    void anApplicationWhoseRequestsToTheModelCostTenCentsEach() {
        acme = app(ACME);
        read.clear();
        notified.clear();
        notificationsPerDay = properties.getNotify().getPerUserPerDay();
        cma.costPerRequest(10);
        cma.brain(context -> context.sessionMetadata().get("line").startsWith("work:") ? tracker(context) : agent(context));
    }

    @AfterEach
    void restoreTheLimits() {
        properties.getNotify().setPerUserPerDay(notificationsPerDay);
    }

    /**
     * In the background the agent reads what happened. Of a payment that failed it tells the user, and
     * sends a mail as well; of a report of its worker it tells the user; anything else it notes.
     */
    private ModelStep agent(ModelContext context) {
        if (context.step() == 0) {
            return context.userMessage().contains("Call read_events") ? ModelStep.of(custom("read_events", "{}"))
                    : say("You said: " + context.userMessage());
        }
        ToolOutcome result = context.toolResults().getFirst();
        if (!"read_events".equals(result.tool())) {
            if ("notify_user".equals(result.tool())) {
                notified.add((result.error() ? "error: " : "") + result.text());
            }
            return say("Done.");
        }
        JsonNode waiting = AgentJson.mapper().readTree(result.text());
        List<String> types = new ArrayList<>();
        waiting.path("events").forEach(event -> types.add(event.path("type").asString()));
        read.add(types);
        if (types.contains("payment.failed")) {
            return ModelStep.of(custom("notify_user", "{\"text\": \"Your payment failed.\"}"),
                    mcp("mail", "send_email", "{\"to\": \"billing@example.com\"}"));
        }
        if (types.contains("order.delayed")) {
            return ModelStep.of(custom("notify_user", "{\"text\": \"Your order is delayed.\"}"));
        }
        for (JsonNode report : waiting.path("reports")) {
            if ("report".equals(report.path("kind").asString())) {
                return ModelStep.of(custom("notify_user", "{\"text\": \"" + report.path("text").asString() + "\"}"));
            }
        }
        return say("Noted.");
    }

    /** The worker that tracks parcels: it reads what it was handed, and reports. */
    private ModelStep tracker(ModelContext context) {
        return context.step() == 0 ? ModelStep.of(custom("read_events", "{}")) : say("The parcel is lost.");
    }

    private void anAgentWithAMailbox() {
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", null,
                List.of(new McpServerConfig("mail", "https://mcp.mail.example/mcp", "always_allow", "user", List.of()))))
                .as(AgentProfileView.class);
    }

    private void aMainAgentWithATracker() {
        acme.put("/v1/agents/tracker", new AgentProfileRequest("Tracker", null, null, "You track parcels.", null, null))
                .as(AgentProfileView.class);
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You look after the user.", null, null,
                null, null, new CoordinatorConfig(List.of(new WorkerConfig("tracker", "tracker", "Tracks parcels.")), null)))
                .as(AgentProfileView.class);
    }

    private EventAccepted event(String user, String type, String subject, String priority) {
        return acme.post("/v1/users/" + user + "/events", new PostEventRequest(null, type, subject, null, null,
                AgentJson.mapper().readTree("{}"), null, priority)).as(EventAccepted.class);
    }

    /** From here on the user's day has cost what it may: whatever the agents would do unasked waits. */
    private void theDayHasCostWhatItMay(String user) {
        admin.patch("/v1/admin/apps/acme", new UpdateAppRequest(null, null, null, null, new BigDecimal("0.10"))).as(AppView.class);
        assertThat(acme.get("/v1/users/" + user + "/spending").as(UserSpendingView.class).paused()).isTrue();
    }

    private long waiting(String user) {
        return acme.get("/v1/users/" + user + "/spending").as(UserSpendingView.class).waiting();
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
    void anUrgentEvent_isHandledAtOnce_whateverHoldsTheAgentsOwnWorkBack_butWhatCannotBeUndoneStillWaits() {
        anAgentWithAMailbox();
        event("u42", "order.shipped", "order-1", null);
        untilQuiet();
        theDayHasCostWhatItMay("u42");

        event("u42", "order.shipped", "order-2", "normal");
        EventAccepted urgent = event("u42", "payment.failed", "payment-9", "urgent");
        untilQuiet();

        assertThat(urgent.priority()).isEqualTo("urgent");
        assertThat(urgent.deliverAt()).isNull();
        assertThat(read).as("the payment is looked at; the parcel waits").containsExactly(List.of("order.shipped"), List.of("payment.failed"));
        assertThat(waiting("u42")).isEqualTo(1);
        assertThat(repliesTo(acme, "u42")).containsExactly("Your payment failed.");
        assertThat(cma.executions()).as("nobody asked for the mail, and the user is not there").isEmpty();
        assertThat(count("SELECT count(*) FROM action WHERE status = 'pending'")).isEqualTo(1);
    }

    @Test
    void whatTheUserIsToldOfAnUrgentEvent_isNotCountedAgainstWhatTheyMayBeSentUnasked() {
        anAgentWithAMailbox();
        properties.getNotify().setPerUserPerDay(1);
        event("u42", "order.delayed", "order-1", null);
        untilQuiet();
        event("u42", "order.delayed", "order-2", null);
        untilQuiet();
        assertThat(notified).last().asString().startsWith("error: Not sent: this user has been sent 1 notifications");

        event("u42", "payment.failed", "payment-9", "urgent");
        untilQuiet();

        assertThat(repliesTo(acme, "u42")).containsExactly("Your order is delayed.", "Your payment failed.");
        assertThat(jdbc.sql("SELECT asked FROM message WHERE text = 'Your payment failed.'").query(Boolean.class).single()).isTrue();
    }

    @Test
    void eventsThatCanWait_comeWithTheUsersNextBatch_allInOneTurn() {
        aMainAgentWithATracker();
        Instant start = clock.now();

        EventAccepted first = event("u42", "newsletter.arrived", "news-1", "low");
        clock.advance(Duration.ofMinutes(1));
        EventAccepted second = event("u42", "offer.arrived", "offer-7", "low");
        EventAccepted other = event("u7", "newsletter.arrived", "news-1", "low");

        assertThat(first.priority()).isEqualTo("low");
        assertThat(first.deliverAt()).as("within the hour").isAfter(start).isBeforeOrEqualTo(start.plus(Duration.ofHours(1)));
        assertThat(second.deliverAt()).as("the same batch").isEqualTo(first.deliverAt());
        assertThat(other.deliverAt()).as("the batches of different users are spread over the hour").isNotEqualTo(first.deliverAt());
        EmbeddedInbox.bean(TimerScheduler.class).runOnce();
        untilQuiet();
        assertThat(read).as("not yet").isEmpty();

        clock.advance(Duration.between(clock.now(), first.deliverAt()));
        EmbeddedInbox.bean(TimerScheduler.class).runOnce();
        untilQuiet();

        assertThat(read).as("one turn of the main agent for both").containsExactly(List.of("newsletter.arrived", "offer.arrived"));
        clock.advance(Duration.ofSeconds(1));
        assertThat(event("u42", "offer.arrived", "offer-8", "low").deliverAt()).as("the next one is an hour on")
                .isEqualTo(first.deliverAt().plus(Duration.ofHours(1)));
    }

    @Test
    void anEventThatCanWait_andIsNotDueBeforeATimeOfItsOwn_comesWithTheFirstBatchAfterThat() {
        aMainAgentWithATracker();
        Instant inThreeHours = clock.now().plus(Duration.ofHours(3));

        EventAccepted accepted = acme.post("/v1/users/u42/events", new PostEventRequest(null, "offer.arrived", "offer-7", null, null,
                null, inThreeHours, "low")).as(EventAccepted.class);

        assertThat(accepted.deliverAt()).isAfter(inThreeHours).isBeforeOrEqualTo(inThreeHours.plus(Duration.ofHours(1)));
    }

    @Test
    void anUrgentEventForAWorker_isUrgentForTheWorker_andSoIsWhatItReports() {
        aMainAgentWithATracker();
        acme.post("/v1/users/u42/events", new PostEventRequest(null, "parcel.moved", "parcel-1", "tracker", null,
                AgentJson.mapper().readTree("{}"), null)).as(EventAccepted.class);
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).containsExactly("The parcel is lost.");
        theDayHasCostWhatItMay("u42");

        acme.post("/v1/users/u42/events", new PostEventRequest(null, "parcel.moved", "parcel-2", "tracker", null,
                AgentJson.mapper().readTree("{}"), null)).as(EventAccepted.class);
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).as("the worker's turn on an event like any other waits").hasSize(1);
        assertThat(waiting("u42")).isPositive();

        EventAccepted urgent = acme.post("/v1/users/u42/events", new PostEventRequest(null, "parcel.lost", "parcel-3", "tracker", null,
                AgentJson.mapper().readTree("{}"), null, "urgent")).as(EventAccepted.class);
        untilQuiet();

        assertThat(urgent.taskId()).isNotNull();
        assertThat(repliesTo(acme, "u42")).as("the worker looks at once, and the main agent tells the user at once").hasSize(2);
        assertThat(jdbc.sql("SELECT kind || ' ' || urgent FROM task_note WHERE task_id = :task AND kind IN ('event', 'report') ORDER BY seq")
                .param("task", urgent.taskId()).query(String.class).list()).containsExactly("event true", "report true");

        // What the main agent was only told for its information had been put aside; it has read it since, with the report.
        admin.patch("/v1/admin/apps/acme", new UpdateAppRequest(null, null, null, null, BigDecimal.ZERO)).as(AppView.class);
        int runsBefore = runs().size();
        heldWork.releaseDue(100);
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).as("the event that waited is handled now, and told once").hasSize(3);
        assertThat(runs().size() - runsBefore).as("the worker's turn and the main agent's on its report: nothing for what was read")
                .isEqualTo(2);
    }

    @Test
    void howPressingAnEventIs_isOneOfThree_andPartOfWhatTheEventIs() {
        anAgentWithAMailbox();
        assertThat(acme.post("/v1/users/u42/events", new PostEventRequest("e-1", "order.shipped", "order-1", null, null, null, null,
                "soon")).status()).isEqualTo(400);

        EventAccepted first = acme.post("/v1/users/u42/events", new PostEventRequest("e-1", "order.shipped", "order-1", null, null,
                null, null, "urgent")).as(EventAccepted.class);
        EventAccepted again = acme.post("/v1/users/u42/events", new PostEventRequest("e-1", "order.shipped", "order-1", null, null,
                null, null, "urgent")).as(EventAccepted.class);

        assertThat(again.deduped()).isTrue();
        assertThat(again.priority()).isEqualTo("urgent");
        assertThat(first.deduped()).isFalse();
        assertThat(acme.post("/v1/users/u42/events", new PostEventRequest("e-1", "order.shipped", "order-1", null, null, null, null,
                null)).status()).as("the same id for an event that is not as pressing").isEqualTo(409);
        assertThat(event("u42", "order.shipped", "order-2", null).priority()).as("like any other, unless it says").isEqualTo("normal");
    }
}
