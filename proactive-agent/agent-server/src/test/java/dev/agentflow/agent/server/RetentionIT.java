package dev.agentflow.agent.server;

import static org.assertj.core.api.Assertions.assertThat;

import dev.agentflow.agent.api.AppView;
import dev.agentflow.agent.api.CreateScheduleRequest;
import dev.agentflow.agent.api.MemoryRequest;
import dev.agentflow.agent.api.MemoryView;
import dev.agentflow.agent.api.PostEventRequest;
import dev.agentflow.agent.api.UpdateAppRequest;
import dev.agentflow.agent.server.app.Retention;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.TestApi;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * An application that keeps its records of its users for a limited time: what is older goes, here
 * and on the agent platform, and the conversation goes on in a new session. What still matters,
 * and what the agent remembers, stays.
 */
class RetentionIT extends AgentTestBase {

    @Autowired
    private Retention retention;

    private TestApi acme;
    private TestApi alice;

    @BeforeEach
    void anAgent_andAUser() {
        acme = app(ACME);
        defaultAgent(acme);
        alice = user(acme, "u42");
    }

    @Test
    void anApplicationThatKeepsThirtyDays_losesWhatIsOlder_andTheConversationGoesOnInANewSession() {
        keepDays(30);
        userSays(alice, "u42", "an old message");
        settle();
        String oldSession = cma.sessionIds().getFirst();
        clock.advance(Duration.ofDays(31));
        userSays(acme, "u43", "a recent message");
        settle();

        assertThat(retention.runOnce()).isPositive();

        assertThat(cma.deletedSessions()).as("the session that holds what was said").containsExactly(oldSession);
        for (String table : List.of("message", "turn", "outbound_event", "inbox_relay")) {
            assertThat(count("SELECT count(*) FROM " + table + " WHERE user_id = 'u42'")).as(table).isZero();
        }
        assertThat(count("SELECT count(*) FROM message WHERE user_id = 'u43'")).as("what is recent stays").isEqualTo(2);
        assertThat(count("SELECT count(*) FROM thread WHERE user_id = 'u42' AND cma_session_id IS NULL"))
                .as("the line stays, without its session").isEqualTo(1);

        // A month on, the user's client has a new token; the application's key does the same.
        userSays(acme, "u42", "hello again");
        settle();

        assertThat(repliesTo(acme, "u42")).containsExactly("You said: hello again");
        assertThat(givenToTheAgent().getLast()).as("a new session, told nothing of what is gone").isEqualTo("hello again");
        assertThat(retention.runOnce()).as("nothing more is old").isZero();
    }

    @Test
    void whatStillMatters_staysWhateverItsAge_andSoDoesWhatTheAgentRemembers() {
        keepDays(1);
        acme.put("/v1/agents/default", new dev.agentflow.agent.api.AgentProfileRequest("Assistant", null, null, "You help.",
                new dev.agentflow.agent.api.SandboxConfig(true, false, false, "none", null), List.of(), null, "per_user"))
                .as(Object.class);
        acme.post("/v1/users/u42/memories", new MemoryRequest(null, "/name.md", "Jo.")).as(MemoryView.class);
        Instant inTenDays = clock.now().plus(Duration.ofDays(10));
        acme.post("/v1/users/u42/schedules", new CreateScheduleRequest("brief", "Brief", "Brief the user.", inTenDays, null, null,
                null, null, null)).as(Object.class);
        acme.post("/v1/users/u42/events", new PostEventRequest(null, "invoice.due", "invoice-9", null, null, null, inTenDays))
                .as(Object.class);
        clock.advance(Duration.ofDays(3));

        retention.runOnce();

        assertThat(count("SELECT count(*) FROM schedule WHERE user_id = 'u42'")).as("a schedule that will fire").isEqualTo(1);
        assertThat(count("SELECT count(*) FROM app_event WHERE user_id = 'u42'")).as("an event still to come").isEqualTo(1);
        assertThat(acme.get("/v1/users/u42/memories").as(dev.agentflow.agent.api.MemoryPage.class).memories())
                .as("what the agent remembers").hasSize(1);
        assertThat(count("SELECT count(*) FROM app_user WHERE user_id = 'u42'")).isEqualTo(1);
    }

    @Test
    void anApplicationWithoutALimit_keepsEverything_butTicketsThatHaveExpired() {
        userSays(alice, "u42", "an old message");
        settle();
        alice.post("/v1/users/u42/stream-tickets", null).as(Object.class);
        clock.advance(Duration.ofDays(400));

        assertThat(retention.runOnce()).as("the ticket").isEqualTo(1);

        assertThat(count("SELECT count(*) FROM message WHERE user_id = 'u42'")).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM stream_ticket")).isZero();
        assertThat(cma.deletedSessions()).isEmpty();
    }

    @Test
    void theOperatorSetsTheLimit_andZeroKeepsEverythingAgain() {
        assertThat(keepDays(30).retentionDays()).isEqualTo(30);
        assertThat(admin.get("/v1/admin/apps/acme").as(AppView.class).retentionDays()).isEqualTo(30);
        assertThat(admin.patch("/v1/admin/apps/acme", new UpdateAppRequest(null, null, 3651)).status()).isEqualTo(400);
        assertThat(admin.patch("/v1/admin/apps/acme", new UpdateAppRequest(null, null, -1)).status()).isEqualTo(400);
        assertThat(keepDays(0).retentionDays()).isNull();
        assertThat(acme.patch("/v1/admin/apps/acme", new UpdateAppRequest(null, null, 30)).status())
                .as("not the application itself").isEqualTo(403);
    }

    private AppView keepDays(int days) {
        return admin.patch("/v1/admin/apps/acme", new UpdateAppRequest(null, null, days)).as(AppView.class);
    }
}
