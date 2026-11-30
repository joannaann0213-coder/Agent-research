package dev.agentflow.agent.server;

import static dev.agentflow.agent.cma.fake.ModelStep.custom;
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
import dev.agentflow.agent.server.app.Spending;
import dev.agentflow.agent.server.app.UserErasure;
import dev.agentflow.agent.server.bridge.TurnHooks.Point;
import dev.agentflow.agent.server.config.AgentProperties;
import dev.agentflow.agent.server.delivery.WebhookDispatcher;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.HookReceiver;
import dev.agentflow.agent.server.support.SimulatedCrash;
import dev.agentflow.agent.server.support.TestApi;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/**
 * What an application's users may cost in a day. At a limit, what an agent would do unasked waits
 * until the day has moved on; whatever the user asked for goes on, and so does every conversation.
 * The application is told when a limit is near and when it is reached, once a day each.
 */
class SpendingIT extends AgentTestBase {

    @Autowired
    private Spending spending;

    @Autowired
    private UserErasure erasure;

    @Autowired
    private WebhookDispatcher dispatcher;

    @Autowired
    private AgentProperties properties;

    private TestApi acme;

    @BeforeEach
    void anApplicationWhoseRequestsToTheModelCostTenCentsEach() {
        acme = app(ACME);
        cma.costPerRequest(10);
        cma.brain(this::play);
    }

    /**
     * In the background the agent reads what happened and says nothing, in two requests; told of a
     * worker's report, it tells the user. In a conversation, "research X" hands X to the researcher,
     * and anything else is answered in one request. A worker reports what it found.
     */
    private ModelStep play(ModelContext context) {
        if (context.sessionMetadata().get("line").startsWith("work:")) {
            return context.step() == 0 ? ModelStep.of(custom("read_events", "{}")) : say("Found three.");
        }
        String input = context.userMessage();
        if (input.contains("The user is not here")) {
            if (context.step() == 0) {
                return ModelStep.of(custom("read_events", "{}"));
            }
            ToolOutcome read = context.resultOf("read_events");
            if (read != null) {
                for (JsonNode report : AgentJson.mapper().readTree(read.text()).path("reports")) {
                    if ("report".equals(report.path("kind").asString())) {
                        return ModelStep.of(custom("notify_user", "{\"text\": \"" + report.path("text").asString() + "\"}"));
                    }
                }
            }
            return say("Noted.");
        }
        String said = input.lines().reduce((first, second) -> second).orElse("");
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

        clock.advance(Duration.ofHours(24));
        untilQuiet();

        assertThat(background("u42")).as("a new day").isEqualTo(3);
        assertThat(spendingOf("u42").paused()).isFalse();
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
        event("u42", "order-1");
        untilQuiet();
        assertThat(count("SELECT count(*) FROM user_spend")).isEqualTo(1);

        acme.delete("/v1/users/u42").as(Object.class);
        erasure.runOnce(100);

        assertThat(acme.get("/v1/users/u42").status()).isEqualTo(404);
        assertThat(count("SELECT count(*) FROM user_spend")).isZero();
        assertThat(count("SELECT count(*) FROM app_spend")).as("what the application spent stays").isEqualTo(1);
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
