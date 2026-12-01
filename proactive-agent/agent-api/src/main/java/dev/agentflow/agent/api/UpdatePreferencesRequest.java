package dev.agentflow.agent.api;

/**
 * Changes what a user wants of their agents. A field that is absent stays as it is; a field that is
 * {@code null} takes the setting away.
 *
 * @param proactivity how much the user wants to hear from their main agent without having asked, see
 *     {@link Proactivity}; {@code null} goes back to the agent's default
 * @param timeZone where the user is, as the name of a time zone such as {@code Asia/Shanghai}
 * @param quietHours the hours in which the user does not want to hear from their agents unasked.
 *     They need a time zone, set before or with them
 */
public record UpdatePreferencesRequest(String proactivity, String timeZone, QuietHours quietHours) {
}
