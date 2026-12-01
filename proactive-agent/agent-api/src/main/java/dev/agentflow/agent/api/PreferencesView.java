package dev.agentflow.agent.api;

import java.time.Instant;

/**
 * What a user wants of their agents.
 *
 * @param proactivity the user's own setting for how much they hear from their main agent without
 *     having asked, see {@link Proactivity}; absent when they have none, and the agent's default
 *     applies
 * @param setBy who set it last: {@code user}, {@code app}, or {@code agent} when the user told the
 *     main agent in the conversation; absent when it was never set
 * @param updatedAt when it was set last; absent when it was never set
 * @param timeZone where the user is, as the name of a time zone; absent when nobody said
 * @param quietHours the hours of the user's day in which they do not want to hear from their agents
 *     unasked; absent when they have none. What an agent would do unasked in those hours waits until
 *     they are over, unless the application calls it urgent
 * @param quietHoursSetBy who set the quiet hours last: {@code user}, {@code app}, or {@code agent}
 *     when the user told the main agent in the conversation; absent when there are none
 */
public record PreferencesView(String proactivity, String setBy, Instant updatedAt, String timeZone, QuietHours quietHours,
        String quietHoursSetBy) {

    public PreferencesView(String proactivity, String setBy, Instant updatedAt) {
        this(proactivity, setBy, updatedAt, null, null, null);
    }
}
