package dev.agentflow.agent.server;

import static dev.agentflow.agent.cma.fake.ModelStep.custom;
import static dev.agentflow.agent.cma.fake.ModelStep.mcp;
import static dev.agentflow.agent.cma.fake.ModelStep.say;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

import dev.agentflow.agent.api.AgentJson;
import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.AgentProfileView;
import dev.agentflow.agent.api.AppSpendingView;
import dev.agentflow.agent.api.AppView;
import dev.agentflow.agent.api.CoordinatorConfig;
import dev.agentflow.agent.api.CreateScheduleRequest;
import dev.agentflow.agent.api.McpServerConfig;
import dev.agentflow.agent.api.ScheduleView;
import dev.agentflow.agent.api.PostEventRequest;
import dev.agentflow.agent.api.Update;
import dev.agentflow.agent.api.UpdateAppRequest;
import dev.agentflow.agent.api.UpdatePage;
import dev.agentflow.agent.api.UpdateSpendingRequest;
import dev.agentflow.agent.api.UserSpendingView;
import dev.agentflow.agent.api.WorkerConfig;
import dev.agentflow.agent.cma.fake.ModelContext;
import dev.agentflow.agent.cma.fake.ModelStep;
import dev.agentflow.agent.cma.fake.ToolOutcome;
import dev.agentflow.agent.api.WebhookRequest;
import dev.agentflow.agent.api.WebhookView;
import dev.agentflow.agent.server.actions.Actions;
import dev.agentflow.agent.server.app.HeldWork;
import dev.agentflow.agent.server.app.Pauses;
import dev.agentflow.agent.server.app.Spending;
import dev.agentflow.agent.server.app.UserErasure;
import dev.agentflow.agent.server.bridge.TurnHooks.Point;
import dev.agentflow.agent.server.config.AgentProperties;
import dev.agentflow.agent.server.delivery.WebhookDispatcher;
import dev.agentflow.agent.server.events.AppEvents;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.EmbeddedInbox;
import dev.agentflow.agent.server.support.HookReceiver;
import dev.agentflow.agent.server.support.SimulatedCrash;
import dev.agentflow.agent.server.support.TestApi;
import dev.agentflow.inbox.api.ClaimedEvent;
import dev.agentflow.inbox.api.ClaimedRun;
import dev.agentflow.inbox.api.EventSource;
import dev.agentflow.inbox.api.Lane;
import dev.agentflow.inbox.server.timer.TimerScheduler;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * What an application's users may cost in a day. At a limit, what an agent would do unasked waits
 * until the day has moved on; whatever the user asked for goes on, and so does every conversation.
 * The application is told when a limit is near and when it is reached, once a day each.
 */
class SpendingIT extends AgentTestBase {

    @Autowired
    private Spending spending;

    @Autowired
    private HeldWork heldWork;

    @Autowired
    private org.springframework.transaction.support.TransactionTemplate tx;

    @Autowired
    private UserErasure erasure;

    @Autowired
    private WebhookDispatcher dispatcher;

    @Autowired
    private AgentProperties properties;

    private TestApi acme;
    /** What woke the agent in the background, turn by turn. */
    private final List<String> woken = new ArrayList<>();

    @BeforeEach
    void anApplicationWhoseRequestsToTheModelCostTenCentsEach() {
        acme = app(ACME);
        woken.clear();
        cma.costPerRequest(10);
        cma.brain(this::play);
    }

    /**
     * In the background the agent reads what happened and says nothing, in two requests; told of a
     * worker's report, it tells the user; when a follow-up of its own is due, it tells the user and
     * sends a mail. What the application scheduled, it only notes. In a conversation, "research X"
     * hands X to the researcher, "remind me" sets a follow-up, and anything else is answered in one
     * request. A worker reports what it found.
     */
    private ModelStep play(ModelContext context) {
        if (context.sessionMetadata().get("line").startsWith("work:")) {
            return context.step() == 0 ? ModelStep.of(custom("read_events", "{}")) : say("Found three.");
        }
        String input = context.userMessage();
        if (input.contains("The user is not here")) {
            if (context.step() == 0) {
                woken.add(input);
                if (input.contains("It is time for \"Weekly report\"")) {
                    // What the user set up, it does: it tells them, and sends the mail that goes with it.
                    return ModelStep.of(custom("notify_user", "{\"text\": \"Your weekly report.\"}"),
                            mcp("mail", "send_email", "{\"to\": \"boss@example.com\"}"));
                }
                return input.contains("Call read_events") ? ModelStep.of(custom("read_events", "{}")) : say("Noted.");
            }
            ToolOutcome read = context.resultOf("read_events");
            if (read != null) {
                JsonNode waiting = AgentJson.mapper().readTree(read.text());
                for (JsonNode report : waiting.path("reports")) {
                    if ("report".equals(report.path("kind").asString())) {
                        return ModelStep.of(custom("notify_user", "{\"text\": \"" + report.path("text").asString() + "\"}"));
                    }
                }
                if (waiting.path("events").path(0).path("data").path("later").asBoolean(false)) {
                    // Nothing to do yet: it will look again in an hour, of its own accord.
                    return ModelStep.of(custom("schedule_followup", "{\"in_minutes\": 60, \"note\": \"look again\"}"));
                }
                if (waiting.path("followups").size() > 0) {
                    // What it promised, it does: it tells the user, and sends the mail that was to go out then.
                    return ModelStep.of(custom("notify_user", "{\"text\": \"As promised: "
                            + waiting.path("followups").path(0).path("note").asString() + "\"}"),
                            mcp("mail", "send_email", "{\"to\": \"bob@example.com\"}"));
                }
            }
            return say("Noted.");
        }
        String said = input.lines().reduce((first, second) -> second).orElse("");
        if (said.contains("remind me")) {
            return context.step() == 0 ? ModelStep.of(custom("schedule_followup", "{\"in_minutes\": 60, \"note\": \"stretch\"}"))
                    : say("I will.");
        }
        if (context.step() == 0 && said.startsWith("research ")) {
            return ModelStep.of(custom("delegate_task", "{\"role\": \"researcher\", \"title\": \"" + said.substring(9)
                    + "\", \"instructions\": \"Research it.\"}"));
        }
        return say(context.resultOf("delegate_task") != null ? "On it." : "You said: " + said);
    }

    private void anAgent() {
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", null, null))
                .as(AgentProfileView.class);
    }

    private void aMainAgentWithAResearcher() {
        acme.put("/v1/agents/research", new AgentProfileRequest("Researcher", null, null, "You look things up.", null, null))
                .as(AgentProfileView.class);
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You look after the user.", null, null,
                null, null, new CoordinatorConfig(List.of(new WorkerConfig("researcher", "research", "Looks things up.")), null)))
                .as(AgentProfileView.class);
    }

    private AppView limits(String all, String eachUser) {
        return admin.patch("/v1/admin/apps/acme", new UpdateAppRequest(null, null, null, usd(all), usd(eachUser))).as(AppView.class);
    }

    private void event(String user, String subject) {
        acme.post("/v1/users/" + user + "/events", new PostEventRequest(null, "order.delayed", subject, null, null,
                AgentJson.mapper().readTree("{}"), null)).as(Object.class);
    }

    private UserSpendingView spendingOf(String user) {
        return acme.get("/v1/users/" + user + "/spending").as(UserSpendingView.class);
    }

    /** How many turns in the background have run for the user. */
    private long background(String user) {
        return jdbc.sql("SELECT count(*) FROM turn WHERE user_id = :user AND kind = 'background'").param("user", user)
                .query(Long.class).single();
    }

    private void untilQuiet() {
        for (int settled = settle(); settled > 0; settled = settle()) {
            // again
        }
    }

    /** What the service does every minute: what a limit has put aside goes on when the day lets it. */
    private int lookAgain() {
        int released = heldWork.releaseDue(100);
        untilQuiet();
        return released;
    }

    private static BigDecimal usd(String amount) {
        return amount == null ? null : new BigDecimal(amount);
    }

    /** An amount of dollars in cents: what JSON makes of 0.10 is 0.1. */
    private static long inCents(BigDecimal usd) {
        return usd.movePointRight(2).longValueExact();
    }

    @Test
    void atTheUsersLimit_whatTheAgentWouldDoUnaskedWaits_whileTheConversationGoesOn_untilTheDayHasMovedOn() {
        anAgent();
        limits(null, "0.30");
        event("u42", "order-1");
        event("u42", "order-2");
        untilQuiet();
        assertThat(background("u42")).as("the second began below the limit").isEqualTo(2);
        assertThat(inCents(spendingOf("u42").spentUsd())).isEqualTo(40);

        event("u42", "order-3");
        untilQuiet();
        userSays(acme, "u42", "hello");
        untilQuiet();

        assertThat(background("u42")).as("the third waits").isEqualTo(2);
        assertThat(repliesTo(acme, "u42")).as("the user is answered all the same").containsExactly("You said: hello");
        UserSpendingView spent = spendingOf("u42");
        assertThat(inCents(spent.spentUsd())).isEqualTo(50);
        assertThat(inCents(spent.dailyLimitUsd())).isEqualTo(30);
        assertThat(spent.ownLimit()).isFalse();
        assertThat(spent.paused()).isTrue();
        assertThat(spent.waiting()).isEqualTo(1);
        assertThat(runs()).as("its run is done with: nothing waits in the Inbox").allMatch(run -> run.startsWith("done"));
        Instant since = clock.now();
        assertThat(lookAgain()).as("nothing changes before the next hour begins").isZero();
        clock.advance(Duration.ofHours(1));
        assertThat(lookAgain()).as("looked at, and not while the day stands as it does").isZero();
        assertThat(jdbc.sql("SELECT not_before FROM held_work").query(java.sql.Timestamp.class).single().toInstant())
                .as("to be looked at again an hour on").isEqualTo(clock.now().truncatedTo(ChronoUnit.HOURS).plus(Duration.ofHours(1)));

        clock.advance(Duration.ofHours(23));
        assertThat(lookAgain()).isEqualTo(1);

        assertThat(background("u42")).as("a new day").isEqualTo(3);
        assertThat(spendingOf("u42").paused()).isFalse();
        assertThat(spendingOf("u42").waiting()).isZero();
        assertThat(woken).last().asString().as("the agent knows that this is not fresh")
                .contains("Some of this has waited since " + since.truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
                        + ": your work on your own initiative for this user was paused, and goes on now.");
        assertThat(woken.get(0)).doesNotContain("has waited since");
    }

    @Test
    void atTheApplicationsLimit_everyUsersOwnWorkWaits() {
        anAgent();
        limits("0.20", null);
        event("u1", "order-1");
        untilQuiet();

        event("u2", "order-2");
        userSays(acme, "u2", "hello");
        untilQuiet();

        assertThat(background("u2")).as("a user who cost nothing yet waits as well").isZero();
        assertThat(repliesTo(acme, "u2")).containsExactly("You said: hello");
        AppSpendingView application = acme.get("/v1/spending").as(AppSpendingView.class);
        assertThat(inCents(application.spentUsd())).isEqualTo(30);
        assertThat(inCents(application.dailyLimitUsd())).isEqualTo(20);
        assertThat(application.userDailyLimitUsd()).isNull();
        assertThat(application.paused()).isTrue();
        assertThat(application.waiting()).isEqualTo(1);
        clock.advance(Duration.ofHours(1));
        assertThat(lookAgain()).as("u2 is below every limit of their own: it is the application's that holds").isZero();
        assertThat(spendingOf("u2").paused()).as("held back by the application's limit").isTrue();
        assertThat(spendingOf("u2").dailyLimitUsd()).as("the user has none").isNull();
        assertThat(admin.get("/v1/admin/apps/acme/spending").as(AppSpendingView.class)).isEqualTo(application);
    }

    @Test
    void aUserWithALimitOfTheirOwn_goesOnWhereTheOthersWait() {
        anAgent();
        limits(null, "0.20");
        UserSpendingView raised = acme.patch("/v1/users/u2/spending", new UpdateSpendingRequest(usd("1.00")))
                .as(UserSpendingView.class);
        assertThat(raised.ownLimit()).isTrue();
        assertThat(inCents(raised.dailyLimitUsd())).isEqualTo(100);
        event("u1", "order-1");
        event("u2", "order-2");
        untilQuiet();

        event("u1", "order-3");
        event("u2", "order-4");
        untilQuiet();

        assertThat(background("u1")).isEqualTo(1);
        assertThat(background("u2")).isEqualTo(2);
        assertThat(spendingOf("u1").paused()).isTrue();

        UserSpendingView lowered = acme.patch("/v1/users/u2/spending", new UpdateSpendingRequest(BigDecimal.ZERO))
                .as(UserSpendingView.class);
        assertThat(lowered.ownLimit()).as("back to the application's").isFalse();
        assertThat(inCents(lowered.dailyLimitUsd())).isEqualTo(20);
        assertThat(lowered.paused()).isTrue();
    }

    @Test
    void whatTheUserAskedFor_goesOnAtTheLimit() {
        aMainAgentWithAResearcher();
        limits(null, "0.10");
        event("u42", "order-1");
        untilQuiet();
        assertThat(spendingOf("u42").paused()).isTrue();

        userSays(acme, "u42", "research flights");
        untilQuiet();
        event("u42", "order-2");
        untilQuiet();

        assertThat(repliesTo(acme, "u42")).as("the worker's report reaches the user")
                .containsExactly("On it.", "Found three.");
        assertThat(jdbc.sql("SELECT count(*) FROM turn WHERE kind = 'worker'").query(Long.class).single()).isEqualTo(1);
        assertThat(background("u42")).as("the report, but not the second event").isEqualTo(2);
    }

    @Test
    void theApplicationIsTold_onceADay_whenALimitIsNear_andWhenItIsReached_andTheUserIsNot() {
        anAgent();
        limits("0.80", "0.50");
        event("u42", "order-1");
        untilQuiet();
        assertThat(told()).as("20 cents of 50").isEmpty();

        event("u42", "order-2");
        untilQuiet();
        assertThat(told()).as("40 of 50 is near").containsExactly(tuple("user", "near", 50L, 40L));

        event("u42", "order-3");
        untilQuiet();
        userSays(acme, "u42", "hello");
        untilQuiet();
        assertThat(told()).as("60 of 50 is reached; then 70 of 80 is near for the application, told with the user")
                .containsExactly(tuple("user", "near", 50L, 40L), tuple("user", "reached", 50L, 60L),
                        tuple("app", "near", 80L, 70L));
        assertThat(user(acme, "u42").get("/v1/users/u42/updates?after=0&limit=500").as(UpdatePage.class).updates())
                .as("not for the user's own client").noneMatch(update -> Update.SPENDING_LIMIT.equals(update.type()));

        userSays(acme, "u42", "once more");
        untilQuiet();
        assertThat(told()).as("80 of 80, the application's is reached").hasSize(4).last()
                .isEqualTo(tuple("app", "reached", 80L, 80L));
        userSays(acme, "u42", "and more");
        untilQuiet();
        assertThat(told()).as("once a day").hasSize(4);

        clock.advance(Duration.ofHours(24));
        event("u42", "order-4");
        event("u42", "order-5");
        untilQuiet();
        assertThat(told()).as("a new day").hasSize(5).last().isEqualTo(tuple("user", "near", 50L, 40L));
    }

    /** What the application was told of limits, as scope, level, limit and spent in cents. */
    private List<org.assertj.core.groups.Tuple> told() {
        return acme.get("/v1/users/u42/updates?after=0&limit=500").as(UpdatePage.class).updates().stream()
                .filter(update -> Update.SPENDING_LIMIT.equals(update.type()))
                .map(update -> tuple(update.data().path("scope").asString(), update.data().path("level").asString(),
                        inCents(update.data().path("limit_usd").decimalValue()),
                        inCents(update.data().path("spent_usd").decimalValue())))
                .toList();
    }

    @Test
    void limitsAreDollarsAndCents_andOnlyTheApplicationAndTheOperatorSeeThem() {
        AppView set = limits("250", "0.5");
        assertThat(inCents(set.dailyLimitUsd())).isEqualTo(25000);
        assertThat(inCents(set.userDailyLimitUsd())).isEqualTo(50);
        assertThat(admin.get("/v1/admin/apps/acme").as(AppView.class)).isEqualTo(set);
        AppView eachUser = limits(null, "0.75");
        assertThat(inCents(eachUser.dailyLimitUsd())).as("the other stays").isEqualTo(25000);
        assertThat(inCents(eachUser.userDailyLimitUsd())).isEqualTo(75);
        AppView taken = limits("0", null);
        assertThat(taken.dailyLimitUsd()).as("0 takes it away").isNull();
        assertThat(inCents(taken.userDailyLimitUsd())).as("the other stays").isEqualTo(75);

        assertThat(admin.patch("/v1/admin/apps/acme", new UpdateAppRequest(null, null, null, usd("-1"), null)).status())
                .isEqualTo(400);
        assertThat(admin.patch("/v1/admin/apps/acme", new UpdateAppRequest(null, null, null, null, usd("0.005"))).status())
                .as("cents at most").isEqualTo(400);
        assertThat(admin.patch("/v1/admin/apps/acme", new UpdateAppRequest(null, null, null, null, usd("10000.01"))).status())
                .isEqualTo(400);
        assertThat(acme.patch("/v1/users/u42/spending", new UpdateSpendingRequest(null)).status()).isEqualTo(400);
        assertThat(acme.patch("/v1/users/u42/spending", new UpdateSpendingRequest(usd("10001"))).status()).isEqualTo(400);
        assertThat(acme.get("/v1/users/no%20one/spending").status()).isEqualTo(400);
        assertThat(admin.get("/v1/admin/apps/nope/spending").status()).isEqualTo(404);
        assertThat(user(acme, "u42").get("/v1/users/u42/spending").status()).as("not for the user's own client").isEqualTo(403);
        assertThat(user(acme, "u42").get("/v1/spending").status()).isEqualTo(403);
        assertThat(acme.patch("/v1/admin/apps/acme", new UpdateAppRequest(null, null, null, usd("1"), null)).status())
                .as("the operator's").isEqualTo(403);
    }

    @Test
    void aTurnThatHasBegun_goesOnWhenTheLimitIsReachedMeanwhile() {
        anAgent();
        limits(null, "0.20");
        event("u42", "order-1");
        deliver();
        // The worker dies in the middle of the turn; meanwhile the user's conversation costs what the day may.
        hooks.crashAt(Point.INPUT_RECORDED);
        assertThatThrownBy(() -> worker.runOnce()).isInstanceOf(SimulatedCrash.class);
        userSays(acme, "u42", "hello");
        untilQuiet();
        userSays(acme, "u42", "and again");
        untilQuiet();
        assertThat(spendingOf("u42").paused()).isTrue();

        leaseRunsOut();
        assertThat(worker.runOnce()).isTrue();

        assertThat(jdbc.sql("SELECT state FROM turn WHERE kind = 'background'").query(String.class).single()).isEqualTo("done");
    }

    @Test
    void toldThatALimitIsReached_theApplicationIsNotToldThatDayThatItIsNear() {
        anAgent();
        limits(null, "0.50");
        event("u42", "order-1");
        untilQuiet();
        clock.advance(Duration.ofHours(23));
        userSays(acme, "u42", "hello");
        untilQuiet();
        event("u42", "order-2");
        untilQuiet();
        // The hour of the first event leaves the day: 30 of 50, and then 40, which is near.
        clock.advance(Duration.ofHours(1));
        userSays(acme, "u42", "and again");
        untilQuiet();

        assertThat(inCents(spendingOf("u42").spentUsd())).isEqualTo(40);
        assertThat(told()).containsExactly(tuple("user", "reached", 50L, 50L));
    }

    @Test
    void theApplicationsWebhookMayAskForTheLimits_andGetsThem() {
        boolean privateNetworks = properties.getWebhooks().isAllowPrivateNetworks();
        boolean plainHttp = properties.getWebhooks().isAllowPlainHttp();
        properties.getWebhooks().setAllowPrivateNetworks(true);
        properties.getWebhooks().setAllowPlainHttp(true);
        try (HookReceiver receiver = new HookReceiver()) {
            acme.put("/v1/webhook", new WebhookRequest(receiver.url("/"), List.of(Update.SPENDING_LIMIT), null, null))
                    .as(WebhookView.class);
            anAgent();
            limits(null, "0.20");
            event("u42", "order-1");
            untilQuiet();
            dispatcher.runOnce();

            assertThat(receiver.deliveries()).extracting(delivery -> AgentJson.mapper().readValue(delivery.body(), Update.class))
                    .singleElement().satisfies(update -> {
                        assertThat(update.type()).isEqualTo(Update.SPENDING_LIMIT);
                        assertThat(update.data().path("level").asString()).isEqualTo("reached");
                    });
        } finally {
            properties.getWebhooks().setAllowPrivateNetworks(privateNetworks);
            properties.getWebhooks().setAllowPlainHttp(plainHttp);
        }
    }

    @Test
    void aUserWhoIsDeleted_leavesNoSpendingBehind() {
        anAgent();
        limits(null, "0.20");
        event("u42", "order-1");
        untilQuiet();
        event("u42", "order-2");
        untilQuiet();
        assertThat(count("SELECT count(*) FROM user_spend")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM held_work")).isEqualTo(1);

        acme.delete("/v1/users/u42").as(Object.class);
        clock.advance(Duration.ofHours(24));
        assertThat(lookAgain()).as("nothing more is done for a user who is being deleted").isZero();
        erasure.runOnce(100);

        assertThat(acme.get("/v1/users/u42").status()).isEqualTo(404);
        assertThat(count("SELECT count(*) FROM user_spend")).isZero();
        assertThat(count("SELECT count(*) FROM held_work")).isZero();
        assertThat(count("SELECT count(*) FROM app_spend")).as("what the application spent stays").isEqualTo(1);
    }

    @Test
    void whatWaitsAtALimit_isStillThereWhenTheDayHasMovedOn_howeverOftenItWasLookedAt() {
        anAgent();
        limits(null, "0.20");
        event("u42", "order-1");
        untilQuiet();
        event("u42", "order-2");
        untilQuiet();
        assertThat(background("u42")).isEqualTo(1);

        // The service looks again and again, as its loops do, for a whole day.
        for (int quarter = 0; quarter < 24 * 4; quarter++) {
            clock.advance(Duration.ofMinutes(15));
            lookAgain();
        }

        assertThat(background("u42")).as("the second event was not lost on the way").isEqualTo(2);
        assertThat(EmbeddedInbox.jdbc().sql("SELECT count(*) FROM run WHERE status = 'dead'").query(Long.class).single()).isZero();
    }

    @Test
    void whatTheUserAskedFor_isNotHeldUpByWhatWaitsOnTheSameLine() {
        aMainAgentWithAResearcher();
        limits(null, "0.10");
        event("u42", "order-1");
        untilQuiet();
        event("u42", "order-2");
        untilQuiet();
        assertThat(background("u42")).as("the second event waits, on the main agent's line").isEqualTo(1);

        userSays(acme, "u42", "research flights");
        untilQuiet();

        assertThat(repliesTo(acme, "u42")).as("the reply, and the worker's report, without waiting for the limit")
                .containsExactly("On it.", "Found three.");
    }

    @Test
    void whenALimitIsRaised_whatWaitsGoesOn() {
        anAgent();
        limits(null, "0.20");
        event("u42", "order-1");
        untilQuiet();
        event("u42", "order-2");
        event("u7", "order-3");
        untilQuiet();
        assertThat(background("u42")).isEqualTo(1);

        acme.patch("/v1/users/u42/spending", new UpdateSpendingRequest(usd("1.00"))).as(UserSpendingView.class);
        assertThat(lookAgain()).isEqualTo(1);

        assertThat(background("u42")).isEqualTo(2);
        assertThat(background("u7")).as("a user below their limit never waited").isEqualTo(1);
    }

    @Test
    void workThatWasPutAside_isNotDoneTwice_whenItsRunIsDeliveredAgain() {
        anAgent();
        limits(null, "0.20");
        event("u42", "order-1");
        untilQuiet();
        event("u42", "order-2");
        deliver();
        // The worker dies when the work is put aside, before the Inbox hears of it; and the limit is raised meanwhile.
        hooks.crashAt(Point.PUT_ASIDE);
        assertThatThrownBy(() -> worker.runOnce()).isInstanceOf(SimulatedCrash.class);
        acme.patch("/v1/users/u42/spending", new UpdateSpendingRequest(usd("1.00"))).as(UserSpendingView.class);
        assertThat(lookAgain()).as("what waited is announced anew").isEqualTo(1);
        assertThat(background("u42")).as("its line is the dead worker's until the lease runs out").isEqualTo(1);

        leaseRunsOut();
        untilQuiet();

        assertThat(background("u42")).as("done once: the run that comes again has nothing left to do").isEqualTo(2);
        assertThat(runs()).doesNotContain("failed attempt 1").allMatch(run -> run.startsWith("done"));
        assertThat(lookAgain()).isZero();
    }

    @Test
    void aScheduleThatFellDueMoreThanOnceWhileItWaited_comesOnce_andSaysWhyItIsLate() {
        anAgent();
        limits(null, "0.20");
        event("u42", "order-1");
        untilQuiet();
        acme.post("/v1/users/u42/schedules", new CreateScheduleRequest("brief", "Morning brief", "Say what is new.",
                null, "0 * * * *", "UTC", "mornings", null, null)).as(Object.class);
        Instant firstDue = clock.now().truncatedTo(java.time.temporal.ChronoUnit.HOURS).plus(Duration.ofHours(1));
        for (int hour = 0; hour < 3; hour++) {
            clock.advance(Duration.ofHours(1));
            assertThat(EmbeddedInbox.bean(TimerScheduler.class).runOnce()).isEqualTo(1);
            untilQuiet();
        }
        assertThat(runs()).as("each firing is put aside, and its run done with").allMatch(run -> run.equals("done attempt 1"));
        assertThat(spendingOf("u42").waiting()).as("one schedule waits once").isEqualTo(1);
        woken.clear();

        clock.advance(Duration.ofHours(24).minusMinutes(1));
        assertThat(lookAgain()).isEqualTo(1);

        assertThat(woken).singleElement().asString()
                .contains("It is time for \"Morning brief\", which the application scheduled for "
                        + firstDue.plus(Duration.ofHours(2)) + "; it comes late, because your work for this user was paused then.");
    }

    @Test
    void anEventThatTheApplicationsRecordsNoLongerHold_isNotAnnouncedAgain() {
        anAgent();
        limits(null, "0.20");
        event("u42", "order-1");
        untilQuiet();
        event("u42", "order-2");
        event("u42", "order-3");
        untilQuiet();
        // The application keeps its records for a limited time: one of the events that wait is gone by the time the day moves on.
        jdbc.sql("DELETE FROM app_event WHERE subject = 'order-2'").update();

        clock.advance(Duration.ofHours(24));
        assertThat(lookAgain()).isEqualTo(1);

        assertThat(background("u42")).isEqualTo(2);
        assertThat(runs()).as("nothing fails for what is gone").allMatch(run -> run.startsWith("done"));
        assertThat(spendingOf("u42").waiting()).isZero();
    }

    @Test
    void onlyWhatAnnouncesWorkIsKept_notARingThatCameWithIt() {
        anAgent();
        event("u42", "order-1");
        untilQuiet();
        String eventId = jdbc.sql("SELECT event_id FROM app_event").query(String.class).single();
        ObjectNode announced = AgentJson.mapper().createObjectNode().put("event_id", eventId);
        // A run that brings an event of the application's systems, and with it a ring for a turn that has ended.
        ClaimedRun run = new ClaimedRun("run-1", 1, 1, ClaimedRun.KIND_START, null, ACME, "u42", Lane.BACKGROUND, "task:order-1",
                "trace-1", false, clock.now(), clock.now(), List.of(
                        new ClaimedEvent("evt-1", 1, 1, "followup", EventSource.AGENT_SELF, AppEvents.EVENT_TYPE, "evt:1", clock.now(),
                                clock.now(), "task:order-1", null, false, announced, "trace-1"),
                        new ClaimedEvent("evt-2", 2, 2, "followup", EventSource.AGENT_SELF, Actions.DOORBELL, "ring:1", clock.now(),
                                clock.now(), "task:order-1", "run:gone", false, AgentJson.mapper().createObjectNode(), "trace-1")));

        Instant inAnHour = clock.now().plus(Duration.ofHours(1));
        tx.executeWithoutResult(status -> heldWork.hold(run, new Pauses.Pause(Pauses.LIMIT, inAnHour)));

        assertThat(jdbc.sql("SELECT type || ' ' || reason FROM held_work").query(String.class).list())
                .containsExactly(AppEvents.EVENT_TYPE + " daily_limit");
        assertThat(jdbc.sql("SELECT not_before FROM held_work").query(java.sql.Timestamp.class).single().toInstant()).isEqualTo(inAnHour);
        assertThat(heldWork.holds("run-1")).isTrue();
        assertThat(heldWork.holds("run-2")).isFalse();
    }

    @Test
    void whatHasWaitedForDays_isGivenUp() {
        anAgent();
        limits(null, "0.20");
        event("u42", "order-1");
        untilQuiet();
        event("u42", "order-2");
        untilQuiet();
        clock.advance(Duration.ofDays(7).minusHours(1));
        assertThat(heldWork.forgetOld()).isZero();

        clock.advance(Duration.ofHours(2));

        assertThat(heldWork.forgetOld()).isEqualTo(1);
        assertThat(lookAgain()).isZero();
        assertThat(background("u42")).isEqualTo(1);
    }

    @Test
    void aFollowUpThatTheUsersTurnSet_isWhatTheyWaitFor_butWhatCannotBeUndoneStillWaitsForThem() {
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", null,
                List.of(new McpServerConfig("mail", "https://mcp.mail.example/mcp", "always_allow", "user", List.of()))))
                .as(AgentProfileView.class);
        limits(null, "0.20");
        userSays(acme, "u42", "remind me in an hour to stretch");
        untilQuiet();
        assertThat(jdbc.sql("SELECT asked FROM schedule").query(Boolean.class).single()).isTrue();
        assertThat(spendingOf("u42").paused()).as("the reply took two requests of the model").isTrue();

        clock.advance(Duration.ofMinutes(60));
        EmbeddedInbox.bean(TimerScheduler.class).runOnce();
        untilQuiet();

        assertThat(repliesTo(acme, "u42")).as("it is not put off for what the day has cost")
                .containsExactly("I will.", "As promised: stretch");
        assertThat(jdbc.sql("SELECT asked FROM message WHERE kind = 'notification'").query(Boolean.class).single())
                .as("and not counted against what the user may be sent unasked").isTrue();
        assertThat(cma.executions()).as("the user is not there: sending waits for them").isEmpty();
        assertThat(count("SELECT count(*) FROM action WHERE status = 'pending'")).isEqualTo(1);
    }

    @Test
    void aScheduleThatTheUserSetUp_isNotPutOffForWhatTheDayHasCost_butWhatCannotBeUndoneStillWaitsForThem() {
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", null,
                List.of(new McpServerConfig("mail", "https://mcp.mail.example/mcp", "always_allow", "user", List.of()))))
                .as(AgentProfileView.class);
        limits(null, "0.20");
        userSays(acme, "u42", "hello");
        untilQuiet();
        userSays(acme, "u42", "and again");
        untilQuiet();
        assertThat(spendingOf("u42").paused()).isTrue();
        Instant inAnHour = clock.now().plus(Duration.ofHours(1));
        acme.post("/v1/users/u42/schedules", new CreateScheduleRequest("weekly", "Weekly report", "Send the user's weekly report.",
                inAnHour, null, null, null, null, null, true)).as(ScheduleView.class);
        acme.post("/v1/users/u42/schedules", new CreateScheduleRequest("digest", "Weekly digest", "Say what is new.",
                inAnHour, null, null, null, null, null)).as(ScheduleView.class);

        clock.advance(Duration.ofMinutes(60));
        EmbeddedInbox.bean(TimerScheduler.class).runOnce();
        untilQuiet();

        assertThat(repliesTo(acme, "u42")).as("what the user set up is done when it is due").contains("Your weekly report.");
        assertThat(jdbc.sql("SELECT asked FROM message WHERE kind = 'notification'").query(Boolean.class).single())
                .as("and not counted against what the user may be sent unasked").isTrue();
        assertThat(spendingOf("u42").waiting()).as("what the application set up of its own accord waits for the day").isEqualTo(1);
        assertThat(cma.executions()).as("the user is not there: sending waits for them").isEmpty();
        assertThat(count("SELECT count(*) FROM action WHERE status = 'pending'")).isEqualTo(1);
    }

    @Test
    void aFollowUpThatTheAgentSetOfItsOwnAccord_waitsLikeAnyWorkOfItsOwn() {
        anAgent();
        limits(null, "0.30");
        acme.post("/v1/users/u42/events", new PostEventRequest(null, "order.delayed", "order-1", null, null,
                AgentJson.mapper().readTree("{\"later\": true}"), null)).as(Object.class);
        untilQuiet();
        assertThat(jdbc.sql("SELECT asked FROM schedule").query(Boolean.class).single()).as("nobody asked for it").isFalse();
        assertThat(spendingOf("u42").paused()).as("reading, setting the follow-up and ending the turn").isTrue();

        clock.advance(Duration.ofMinutes(60));
        EmbeddedInbox.bean(TimerScheduler.class).runOnce();
        untilQuiet();

        assertThat(background("u42")).as("the follow-up waits for the day").isEqualTo(1);
        assertThat(spendingOf("u42").waiting()).isEqualTo(1);
        assertThat(repliesTo(acme, "u42")).isEmpty();
    }

    @Test
    void theHoursThatNoDayReachesAreForgotten() {
        anAgent();
        event("u42", "order-1");
        untilQuiet();
        clock.advance(Duration.ofHours(47));
        spending.forgetOld();
        assertThat(count("SELECT count(*) FROM user_spend") + count("SELECT count(*) FROM app_spend")).isEqualTo(2);

        clock.advance(Duration.ofHours(2));
        spending.forgetOld();

        assertThat(count("SELECT count(*) FROM user_spend") + count("SELECT count(*) FROM app_spend")).isZero();
    }
}
