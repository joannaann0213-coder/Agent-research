package dev.agentflow.agent.api;

/**
 * The hours of the user's day in which they do not want to hear from their agents unasked. They are
 * times in the user's time zone, on a 24-hour clock, such as {@code 22:00} and {@code 08:00}; hours
 * that begin in the evening end on the next morning.
 *
 * @param from when they begin, inclusive
 * @param until when they end, exclusive
 */
public record QuietHours(String from, String until) {
}
