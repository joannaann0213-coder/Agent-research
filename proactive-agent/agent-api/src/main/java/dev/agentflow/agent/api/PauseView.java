package dev.agentflow.agent.api;

import java.time.Instant;

/**
 * Whether the agents' own work for a user rests now. While it does, what an agent would do unasked
 * is put aside: events that are not urgent, schedules and follow-ups that fall due, and what workers
 * report of work that nobody asked for. What the user asks for or waits for goes on, and so does
 * every conversation.
 *
 * @param paused whether it rests now
 * @param reason why: {@code quiet_hours} in the user's quiet hours, or until the time that they
 *     asked for quiet until, {@code daily_limit} while what the
 *     user or the application may cost in a day is reached, {@code activity_limit} while the user's
 *     agents have begun as many turns unasked within the hour as they may; absent when it does not
 *     rest, and for the user's own client unless it is the quiet hours
 * @param until when the service looks again at the earliest: the end of the quiet hours, the next
 *     full hour for what the day may cost, which may hold on then, or the moment the hour has room
 *     for another turn; absent when it does not rest
 * @param waiting how many pieces of work are put aside for the user now: they go on, in one turn for
 *     each agent's line, once nothing holds them back
 */
public record PauseView(boolean paused, String reason, Instant until, long waiting) {
}
