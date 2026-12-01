package dev.agentflow.agent.server.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.agentflow.agent.server.api.AgentException;
import dev.agentflow.agent.server.app.Preferences.Quiet;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

/** When a user's quiet hours are, and when they are over: times of the user's day, wherever the service runs. */
class QuietTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final Quiet AT_NIGHT = new Quiet(BERLIN, LocalTime.of(22, 0), LocalTime.of(8, 0));
    private static final Quiet AT_NOON = new Quiet(BERLIN, LocalTime.of(12, 30), LocalTime.of(14, 0));

    private static Instant at(String instant) {
        return Instant.parse(instant);
    }

    @Test
    void hoursThatBeginInTheEvening_endOnTheNextMorning() {
        // In November, Berlin is an hour ahead of UTC.
        assertThat(AT_NIGHT.endsAfter(at("2026-11-20T20:59:59Z"))).as("a second before ten in the evening").isEmpty();
        assertThat(AT_NIGHT.endsAfter(at("2026-11-20T21:00:00Z"))).as("at ten sharp").contains(at("2026-11-21T07:00:00Z"));
        assertThat(AT_NIGHT.endsAfter(at("2026-11-20T22:59:00Z"))).as("a minute before midnight").contains(at("2026-11-21T07:00:00Z"));
        assertThat(AT_NIGHT.endsAfter(at("2026-11-20T23:00:00Z"))).as("at midnight").contains(at("2026-11-21T07:00:00Z"));
        assertThat(AT_NIGHT.endsAfter(at("2026-11-21T06:59:59Z"))).as("a second before eight").contains(at("2026-11-21T07:00:00Z"));
        assertThat(AT_NIGHT.endsAfter(at("2026-11-21T07:00:00Z"))).as("at eight sharp they are over").isEmpty();
        assertThat(AT_NIGHT.endsAfter(at("2026-11-21T12:00:00Z"))).isEmpty();
    }

    @Test
    void hoursWithinADay_endOnThatDay() {
        assertThat(AT_NOON.endsAfter(at("2026-11-20T11:29:59Z"))).isEmpty();
        assertThat(AT_NOON.endsAfter(at("2026-11-20T11:30:00Z"))).contains(at("2026-11-20T13:00:00Z"));
        assertThat(AT_NOON.endsAfter(at("2026-11-20T12:59:59Z"))).contains(at("2026-11-20T13:00:00Z"));
        assertThat(AT_NOON.endsAfter(at("2026-11-20T13:00:00Z"))).isEmpty();
        assertThat(AT_NOON.endsAfter(at("2026-11-20T23:30:00Z"))).as("half past midnight is not half past noon").isEmpty();
    }

    @Test
    void theyAreTimesWhereTheUserIs_whateverTheSeasonThere() {
        // In July, Berlin is two hours ahead of UTC: the same hours of the day are other moments.
        assertThat(AT_NIGHT.endsAfter(at("2026-07-10T19:59:59Z"))).isEmpty();
        assertThat(AT_NIGHT.endsAfter(at("2026-07-10T20:00:00Z"))).contains(at("2026-07-11T06:00:00Z"));
        // The night in which the clocks go back is an hour longer, and the quiet hours with it.
        assertThat(AT_NIGHT.endsAfter(at("2026-10-24T20:00:00Z"))).contains(at("2026-10-25T07:00:00Z"));
        Quiet inShanghai = new Quiet(ZoneId.of("Asia/Shanghai"), LocalTime.of(22, 0), LocalTime.of(8, 0));
        assertThat(inShanghai.endsAfter(at("2026-11-20T21:00:00Z"))).as("five in the morning there").contains(at("2026-11-21T00:00:00Z"));
        assertThat(inShanghai.endsAfter(at("2026-11-20T10:00:00Z"))).as("six in the evening there").isEmpty();
    }

    @Test
    void anEndThatTheClocksSkip_isTheNextMomentThatExists() {
        // On 28 March 2027 the clocks in Berlin go from two to three: there is no half past two.
        Quiet untilHalfPastTwo = new Quiet(BERLIN, LocalTime.of(23, 0), LocalTime.of(2, 30));
        assertThat(untilHalfPastTwo.endsAfter(at("2027-03-27T23:00:00Z"))).contains(at("2027-03-28T01:30:00Z"));
        assertThat(untilHalfPastTwo.endsAfter(at("2027-03-28T01:30:00Z"))).as("which is half past three there").isEmpty();
    }

    @Test
    void hoursAreTwoTimesOfTheDayThatDiffer_andAZoneIsOneThatExists() {
        assertThat(Preferences.hoursOf("22:00", "08:00")).isEqualTo(new Preferences.Hours(LocalTime.of(22, 0), LocalTime.of(8, 0)));
        assertThat(Preferences.hoursOf("00:00", "23:59").from()).isEqualTo(LocalTime.MIDNIGHT);
        for (String[] wrong : new String[][] {{"22:00", "22:00"}, {"24:00", "08:00"}, {"22", "08:00"}, {"10pm", "8am"},
                {"22:00:00", "08:00"}, {"", "08:00"}, {null, "08:00"}, {"22:00", null}, {"9:00", "10:00"}}) {
            assertThatThrownBy(() -> Preferences.hoursOf(wrong[0], wrong[1])).as(wrong[0] + " until " + wrong[1])
                    .isInstanceOf(AgentException.class).hasMessageContaining("two times of the day that differ");
        }
        assertThat(Preferences.zoneOf("Asia/Shanghai")).isEqualTo(ZoneId.of("Asia/Shanghai"));
        assertThat(Preferences.zoneOf("UTC")).isEqualTo(ZoneId.of("UTC"));
        for (String wrong : new String[] {"Berlin", "Mars/Olympus", "", " ", null, "x".repeat(65)}) {
            assertThatThrownBy(() -> Preferences.zoneOf(wrong)).as(String.valueOf(wrong))
                    .isInstanceOf(AgentException.class).hasMessageContaining("time_zone is the name of a time zone");
        }
    }
}
