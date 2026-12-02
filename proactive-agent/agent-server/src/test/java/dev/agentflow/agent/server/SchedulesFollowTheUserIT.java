package dev.agentflow.agent.server;

import static dev.agentflow.agent.cma.fake.ModelStep.custom;
import static dev.agentflow.agent.cma.fake.ModelStep.say;
import static org.assertj.core.api.Assertions.assertThat;

import dev.agentflow.agent.api.AgentJson;
import dev.agentflow.agent.api.CreateScheduleRequest;
import dev.agentflow.agent.api.PreferencesView;
import dev.agentflow.agent.api.ScheduleView;
import dev.agentflow.agent.cma.fake.ModelContext;
import dev.agentflow.agent.cma.fake.ModelStep;
import dev.agentflow.agent.server.schedules.Schedules;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.EmbeddedInbox;
import dev.agentflow.agent.server.support.TestApi;
import dev.agentflow.inbox.api.CreateTimerRequest;
import dev.agentflow.inbox.api.InboxJson;
import dev.agentflow.inbox.api.Lane;
import dev.agentflow.inbox.client.InboxClient;
import dev.agentflow.inbox.server.timer.TimerScheduler;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * A schedule that repeats and names no time zone follows its user: "every morning at seven" is the
 * user's seven, where they are, and still is when they have moved. A schedule that names a zone
 * stays where it is.
 *
 * <p>The tests begin on Friday, 20 November 2026, at 10:00 UTC: 11:00 in Berlin, 18:00 in Shanghai,
 * 19:00 in Tokyo.
 */
class SchedulesFollowTheUserIT extends AgentTestBase {

    private static final String PREFERENCES = "/v1/users/u42/preferences";
    private static final String AT_SEVEN = "0 7 * * *";

    @Autowired
    private Schedules schedules;

    @Autowired
    private InboxClient inbox;

    private TestApi acme;

    @BeforeEach
    void anAgentThatDoesWhatIsScheduled() {
        acme = app(ACME);
        defaultAgent(acme);
        cma.brain(this::assistant);
    }

    private ModelStep assistant(ModelContext context) {
        if (context.step() > 0) {
            return say("Done.");
        }
        String told = context.userMessage();
        int name = told.indexOf("It is time for \"");
        return name < 0 ? say("You said: " + told)
                : ModelStep.of(custom("notify_user", "{\"text\": \"" + told.substring(name + 16, told.indexOf('"', name + 16)) + "\"}"));
    }

    private void theUserIsIn(String zone) {
        acme.patch(PREFERENCES, AgentJson.mapper().readTree("{\"time_zone\": \"" + zone + "\"}")).as(PreferencesView.class);
    }

    private ScheduleView schedule(String id, String zone) {
        return acme.post("/v1/users/u42/schedules", new CreateScheduleRequest(id, id, "Tell the user what the day holds.",
                null, AT_SEVEN, zone, null, null, null)).as(ScheduleView.class);
    }

    private ScheduleView listed(String id) {
        return acme.get("/v1/users/u42/schedules").body().path("schedules").valueStream()
                .map(one -> AgentJson.mapper().treeToValue(one, ScheduleView.class))
                .filter(one -> one.scheduleId().equals(id)).findFirst().orElseThrow();
    }

    /** When the timers that the Inbox holds for a schedule fire next, as "zone at instant", one for each. */
    private List<String> timers(String id) {
        return EmbeddedInbox.jdbc().sql("""
                SELECT time_zone || ' at ' || to_char(fire_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI"Z"') FROM timer
                 WHERE state = 'scheduled' AND (timer_key = :id OR timer_key LIKE :id || '@%') ORDER BY fire_at
                """)
                .param("id", id).query(String.class).list();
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
    void aRuleThatNamesNoTimeZone_isReadWhereTheUserIs_andOneThatNamesOneThere() {
        theUserIsIn("Europe/Berlin");

        ScheduleView theirs = schedule("briefing", null);
        ScheduleView fixed = schedule("market", "Asia/Shanghai");

        assertThat(theirs.timeZone()).isEqualTo("Europe/Berlin");
        assertThat(fixed.timeZone()).isEqualTo("Asia/Shanghai");
        assertThat(timers("briefing")).as("seven in Berlin tomorrow").containsExactly("Europe/Berlin at 2026-11-21T06:00Z");
        assertThat(timers("market")).as("seven in Shanghai is tonight").containsExactly("Asia/Shanghai at 2026-11-20T23:00Z");
    }

    @Test
    void whenTheUserMoves_whatFollowsThemMovesToo_andWhatNamesAZoneStays() {
        ScheduleView theirs = schedule("briefing", null);
        schedule("market", "UTC");
        assertThat(theirs.timeZone()).as("nobody said where the user is").isEqualTo("UTC");
        assertThat(timers("briefing")).containsExactly("UTC at 2026-11-21T07:00Z");
        assertThat(schedules.retimeDue(100)).as("nothing has changed").isZero();

        theUserIsIn("Asia/Shanghai");
        assertThat(listed("briefing").timeZone()).as("not yet: the timers are replaced by the next look").isEqualTo("UTC");
        assertThat(schedules.retimeDue(100)).isEqualTo(1);

        assertThat(listed("briefing").timeZone()).isEqualTo("Asia/Shanghai");
        assertThat(listed("market").timeZone()).isEqualTo("UTC");
        assertThat(timers("briefing")).as("one timer, and seven is the user's seven now").containsExactly("Asia/Shanghai at 2026-11-20T23:00Z");
        assertThat(timers("market")).containsExactly("UTC at 2026-11-21T07:00Z");
        assertThat(schedules.retimeDue(100)).isZero();

        clock.advance(Duration.between(clock.now(), Instant.parse("2026-11-20T23:00:00Z")));
        EmbeddedInbox.bean(TimerScheduler.class).runOnce();
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).as("at seven in Shanghai").containsExactly("briefing");

        clock.advance(Duration.between(clock.now(), Instant.parse("2026-11-21T07:00:00Z")));
        EmbeddedInbox.bean(TimerScheduler.class).runOnce();
        untilQuiet();
        assertThat(repliesTo(acme, "u42")).as("at seven in UTC only what stayed there: the old timer is gone")
                .containsExactly("briefing", "market");
    }

    @Test
    void theSameScheduleSentAgainAfterAMove_isStillTheSame() {
        ScheduleView first = schedule("briefing", null);
        theUserIsIn("Asia/Tokyo");
        schedules.retimeDue(100);

        TestApi.Reply again = acme.post("/v1/users/u42/schedules", new CreateScheduleRequest("briefing", "briefing",
                "Tell the user what the day holds.", null, AT_SEVEN, null, null, null, null));

        assertThat(again.status()).isEqualTo(200);
        assertThat(again.as(ScheduleView.class).timeZone()).isEqualTo("Asia/Tokyo");
        assertThat(again.as(ScheduleView.class).createdAt()).isEqualTo(first.createdAt());
        assertThat(timers("briefing")).containsExactly("Asia/Tokyo at 2026-11-20T22:00Z");
    }

    @Test
    void aMoveThatIsTakenBack_changesNothing_andWhatWasCancelledIsLeftAlone() {
        theUserIsIn("Europe/Berlin");
        schedule("briefing", null);
        schedule("gone", null);
        String timer = jdbc.sql("SELECT timer_id FROM schedule WHERE schedule_id = 'briefing'").query(String.class).single();

        theUserIsIn("Asia/Tokyo");
        theUserIsIn("Europe/Berlin");
        acme.delete("/v1/users/u42/schedules/gone");
        theUserIsIn("Asia/Tokyo");
        theUserIsIn("Europe/Berlin");

        assertThat(schedules.retimeDue(100)).isZero();
        assertThat(jdbc.sql("SELECT timer_id FROM schedule WHERE schedule_id = 'briefing'").query(String.class).single())
                .as("the timer it had").isEqualTo(timer);
        assertThat(timers("briefing")).containsExactly("Europe/Berlin at 2026-11-21T06:00Z");
        assertThat(timers("gone")).isEmpty();
        assertThat(count("SELECT count(*) FROM schedule WHERE retime")).isZero();
    }

    @Test
    void aMoveOfTheTimerThatWasCutShort_isFinishedByTheNextLook() {
        theUserIsIn("Europe/Berlin");
        schedule("briefing", null);
        schedule("report", null);
        theUserIsIn("Asia/Tokyo");
        // The service stopped after it had the old timer of one cancelled, and after it had the new timer of the other
        // made: neither had been written down.
        EmbeddedInbox.jdbc().sql("UPDATE timer SET state = 'cancelled' WHERE timer_key = 'briefing@Europe/Berlin'").update();
        String line = jdbc.sql("SELECT merge_key FROM schedule WHERE schedule_id = 'report'").query(String.class).single();
        String made = inbox.createTimer(ACME, "u42", new CreateTimerRequest(CreateTimerRequest.CRON, null, AT_SEVEN, "Asia/Tokyo",
                "report@Asia/Tokyo", line, Lane.BACKGROUND, InboxJson.mapper().readTree("{\"schedule_id\": \"report\"}")))
                .body().timerId();

        assertThat(schedules.retimeDue(100)).isEqualTo(2);

        assertThat(timers("briefing")).containsExactly("Asia/Tokyo at 2026-11-20T22:00Z");
        assertThat(timers("report")).as("the timer that was made is the one, and the old one is gone")
                .containsExactly("Asia/Tokyo at 2026-11-20T22:00Z");
        assertThat(jdbc.sql("SELECT timer_id FROM schedule WHERE schedule_id = 'report'").query(String.class).single()).isEqualTo(made);
        assertThat(schedules.retimeDue(100)).isZero();
    }

    @Test
    void aUserWhoMovesAgainBeforeTheTimerIsReplaced_endsUpWhereTheyAre() {
        schedule("briefing", null);
        theUserIsIn("Europe/Berlin");
        theUserIsIn("Asia/Shanghai");

        assertThat(schedules.retimeDue(100)).isEqualTo(1);

        assertThat(listed("briefing").timeZone()).isEqualTo("Asia/Shanghai");
        assertThat(timers("briefing")).containsExactly("Asia/Shanghai at 2026-11-20T23:00Z");
        acme.patch(PREFERENCES, AgentJson.mapper().readTree("{\"time_zone\": null}")).as(PreferencesView.class);
        assertThat(schedules.retimeDue(100)).as("and when nobody knows where they are any more, the rule is read in UTC again").isEqualTo(1);
        assertThat(timers("briefing")).containsExactly("UTC at 2026-11-21T07:00Z");
    }
}
