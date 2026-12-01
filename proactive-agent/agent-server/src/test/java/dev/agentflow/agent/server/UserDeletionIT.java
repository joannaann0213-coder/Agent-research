package dev.agentflow.agent.server;

import static org.assertj.core.api.Assertions.assertThat;

import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.AgentProfileView;
import dev.agentflow.agent.api.CoordinatorConfig;
import dev.agentflow.agent.api.CreateScheduleRequest;
import dev.agentflow.agent.api.McpCredentialRequest;
import dev.agentflow.agent.api.MemoryRequest;
import dev.agentflow.agent.api.MemoryView;
import dev.agentflow.agent.api.PostEventRequest;
import dev.agentflow.agent.api.PostMessageRequest;
import dev.agentflow.agent.api.PreferencesRequest;
import dev.agentflow.agent.api.SandboxConfig;
import dev.agentflow.agent.api.UserView;
import dev.agentflow.agent.api.WorkerConfig;
import dev.agentflow.agent.cma.CmaException;
import dev.agentflow.agent.cma.Outgoing;
import dev.agentflow.agent.cma.fake.FakeManagedAgents.Operation;
import dev.agentflow.agent.server.app.UserErasure;
import dev.agentflow.agent.server.bridge.TurnHooks.Point;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.TestApi;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Deleting everything about a user, when the application asks: what this service has on record,
 * and what the agent platform keeps for them. Nothing is written for the user while it happens, and
 * once it is done the id is free for a new user.
 */
class UserDeletionIT extends AgentTestBase {

    private static final SandboxConfig SANDBOX = new SandboxConfig(true, false, false, "none", null);
    /** Every table that holds rows of a user. */
    private static final List<String> TABLES = List.of("app_user", "task_note", "delegated_task", "task_grant", "action",
            "schedule", "app_event", "message", "turn", "thread", "memory_change", "memory_store", "mcp_credential", "vault",
            "webhook_delivery", "outbound_event", "inbox_relay", "stream_ticket");

    @Autowired
    private UserErasure erasure;

    private TestApi acme;
    private TestApi alice;

    @BeforeEach
    void aMainAgentThatRemembers_andAUser() {
        acme = app(ACME);
        acme.put("/v1/agents/research", new AgentProfileRequest("Researcher", null, null, "You look things up.", null, null))
                .as(AgentProfileView.class);
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", SANDBOX, List.of(), null,
                "per_user", new CoordinatorConfig(List.of(new WorkerConfig("researcher", "research", "Looks things up.", null)),
                        null))).as(AgentProfileView.class);
        alice = user(acme, "u42");
    }

    @Test
    void deletingAUser_takesAwayEverythingOfTheirs_hereAndOnThePlatform_andNothingOfAnybodyElse() {
        userSays(alice, "u42", "hello");
        acme.post("/v1/users/u42/memories", new MemoryRequest(null, "/name.md", "Jo.")).as(MemoryView.class);
        acme.put("/v1/users/u42/credentials/notes", new McpCredentialRequest("https://mcp.notes.example/mcp", "user-token", null))
                .as(Object.class);
        acme.post("/v1/users/u42/schedules", new CreateScheduleRequest("brief", "Morning brief", "Brief the user.",
                clock.now().plus(Duration.ofHours(1)), null, null, null, null, null)).as(Object.class);
        acme.post("/v1/users/u42/events", new PostEventRequest(null, "order.delayed", "order-1", null, null, null, null))
                .as(Object.class);
        userSays(acme, "u43", "hello");
        settle();
        List<String> sessionsOfU42 = sessionsOf("u42");
        String store = jdbc.sql("SELECT cma_memory_store_id FROM memory_store WHERE user_id = 'u42'").query(String.class).single();
        String vault = jdbc.sql("SELECT cma_vault_id FROM vault WHERE user_id = 'u42'").query(String.class).single();
        assertThat(sessionsOfU42).as("the main agent's, where the event went too").hasSize(1);

        TestApi.Reply asked = acme.delete("/v1/users/u42");

        assertThat(asked.status()).isEqualTo(202);
        assertThat(asked.as(UserView.class).status()).isEqualTo(UserErasure.DELETING);
        assertThat(asked.as(UserView.class).deletionRequestedAt()).isEqualTo(clock.now());
        assertThat(alice.get("/v1/users/u42/messages").status()).as("the user's tokens are revoked").isEqualTo(401);
        TestApi.Reply refused = acme.post("/v1/users/u42/messages", new PostMessageRequest(null, null, null, "still there?"));
        assertThat(refused.status()).as("nothing is written for them").isEqualTo(409);
        assertThat(refused.body().path("detail").asString()).contains("is being deleted");
        assertThat(acme.post("/v1/users/u42/tokens", null).status()).isEqualTo(409);
        assertThat(acme.put("/v1/users/u42/preferences", new PreferencesRequest("quiet")).status()).isEqualTo(409);
        assertThat(acme.patch("/v1/users/u42/preferences", dev.agentflow.agent.api.AgentJson.mapper()
                .readTree("{\"time_zone\": \"Europe/Berlin\"}")).status()).isEqualTo(409);
        assertThat(acme.put("/v1/users/u42/credentials/calendar", new McpCredentialRequest("https://mcp.calendar.example/mcp",
                "another-token", null)).status()).isEqualTo(409);
        assertThat(acme.put("/v1/users/u42/grants/default/researcher", null).status()).isEqualTo(409);
        assertThat(acme.delete("/v1/users/u42").status()).as("asking again changes nothing").isEqualTo(202);

        assertThat(erasure.runOnce(10)).isEqualTo(1);

        assertThat(acme.get("/v1/users/u42").status()).isEqualTo(404);
        for (String table : TABLES) {
            assertThat(count("SELECT count(*) FROM " + table + " WHERE app_id = 'acme' AND user_id = 'u42'")).as(table).isZero();
        }
        assertThat(cma.deletedSessions()).containsExactlyInAnyOrderElementsOf(sessionsOfU42);
        assertThat(cma.memoryStores()).doesNotContainKey(store);
        assertThat(cma.vaultIds()).doesNotContain(vault);
        assertThat(count("SELECT count(*) FROM message WHERE user_id = 'u43'")).as("the other user keeps theirs").isEqualTo(2);
        assertThat(sessionsOf("u43")).hasSize(1).doesNotContainAnyElementsOf(cma.deletedSessions());
        assertThat(erasure.runOnce(10)).isZero();
    }

    @Test
    void theIdIsFreeAgain_forANewUser() {
        userSays(alice, "u42", "hello");
        settle();
        acme.delete("/v1/users/u42");
        erasure.runOnce(10);

        userSays(acme, "u42", "hello again");
        settle();

        UserView fresh = acme.get("/v1/users/u42").as(UserView.class);
        assertThat(fresh.status()).isEqualTo(UserErasure.ACTIVE);
        assertThat(fresh.deletionRequestedAt()).isNull();
        assertThat(messagesOf(acme, "u42")).extracting(message -> message.text())
                .containsExactly("hello again", "You said: hello again");
        assertThat(givenToTheAgent().getLast()).as("a new session, told nothing of the deleted conversation")
                .isEqualTo("hello again");
    }

    @Test
    void aRunOfAUserWhoIsBeingDeleted_endsWithoutATurn() {
        userSays(alice, "u42", "hello");
        deliver();
        acme.delete("/v1/users/u42");

        assertThat(worker.runOnce()).isTrue();

        assertThat(runs()).containsExactly("done attempt 1");
        assertThat(cma.sessionIds()).as("no session is made for them").isEmpty();
        assertThat(count("SELECT count(*) FROM turn")).isZero();
    }

    @Test
    void aUserWhoIsDeletedWhileTheirRunGetsUnderWay_getsNoSessionMadeForThem() {
        userSays(alice, "u42", "hello");
        deliver();
        hooks.once(Point.WORK_RECORDED, run -> acme.delete("/v1/users/u42").as(UserView.class));

        assertThat(worker.runOnce()).isTrue();

        assertThat(runs()).containsExactly("done attempt 1");
        assertThat(cma.sessionIds()).isEmpty();
        assertThat(erasure.runOnce(10)).isEqualTo(1);
        assertThat(acme.get("/v1/users/u42").status()).isEqualTo(404);
    }

    @Test
    void whatThePlatformRefusesNow_isDeletedAtTheNextPass_andNothingIsDeletedHereBefore() {
        userSays(alice, "u42", "hello");
        settle();
        acme.delete("/v1/users/u42");
        // The session is deleted, but the answer is lost: the next pass finds it gone, which is as good.
        cma.failNextAfterEffect(Operation.DELETE_SESSION, CmaException.connection("connection reset", null));

        assertThat(erasure.runOnce(10)).isZero();
        assertThat(acme.get("/v1/users/u42").as(UserView.class).status()).isEqualTo(UserErasure.DELETING);
        assertThat(count("SELECT count(*) FROM message WHERE user_id = 'u42'")).isEqualTo(2);

        assertThat(erasure.runOnce(10)).isEqualTo(1);
        assertThat(acme.get("/v1/users/u42").status()).isEqualTo(404);
    }

    @Test
    void aSessionThatStillRuns_isStoppedAndThenDeleted() {
        userSays(alice, "u42", "hello");
        settle();
        String session = sessionsOf("u42").getFirst();
        cma.hold(session);
        cma.send(session, List.of(new Outgoing.UserMessage("anything else?")));
        acme.delete("/v1/users/u42");

        assertThat(erasure.runOnce(10)).isEqualTo(1);

        assertThat(cma.deletedSessions()).containsExactly(session);
        assertThat(interruptsOf(session)).isEqualTo(1);
    }

    @Test
    void onlyTheApplicationDeletesAUser() {
        userSays(alice, "u42", "hello");
        settle();

        assertThat(alice.delete("/v1/users/u42").status()).isEqualTo(403);
        assertThat(alice.get("/v1/users/u42").as(UserView.class).status()).isEqualTo(UserErasure.ACTIVE);
        assertThat(user(acme, "u43").get("/v1/users/u42").status()).isEqualTo(403);
        assertThat(acme.delete("/v1/users/nobody").status()).isEqualTo(404);
        assertThat(acme.get("/v1/users/nobody").status()).isEqualTo(404);
    }

    private List<String> sessionsOf(String userId) {
        return cma.sessionIds().stream().filter(session -> userId.equals(cma.sessionSpec(session).metadata().get("user"))).toList();
    }

    private long interruptsOf(String session) {
        return cma.calls().stream().filter(call -> call.operation() == Operation.SEND && session.equals(call.target()))
                .filter(call -> ((List<?>) call.argument()).stream().anyMatch(Outgoing.Interrupt.class::isInstance)).count();
    }
}
