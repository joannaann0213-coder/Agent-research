package dev.agentflow.agent.server.bridge;

import dev.agentflow.agent.api.MessageView;
import dev.agentflow.agent.server.events.AppEvents.AppEvent;
import dev.agentflow.agent.server.schedules.Schedules.Schedule;
import dev.agentflow.agent.server.tasks.Tasks;
import java.time.Instant;
import java.util.List;

/** What a run asks of the agent. A run carries one kind, never two. */
sealed interface Work {

    /**
     * The user said something and waits for an answer. What the agent writes last is that answer.
     *
     * @param messages what the user has written and this turn answers: what its run announces, and
     *     whatever else waited in the conversation when the turn took its messages
     * @param news for a main agent: what its tasks have for it that no turn of it has been given yet.
     *     It answers the user knowing how everything stands; empty on any other line
     * @param through the position of the user's latest message when the turn took its messages. What
     *     they write after it, the turn does not know; 0 before the turn has taken anything
     */
    record Chat(List<MessageView> messages, List<Tasks.Report> news, long through) implements Work {
    }

    /**
     * Work in the background: something happened in the application's systems, a schedule or a
     * follow-up is due, for a main agent a worker has reported on a task, or the user asks to have
     * undone what a notification of the line reported. The user sees nothing of the turn; they hear
     * of it only if the agent notifies them.
     *
     * @param reports what the tasks of a main agent have for it: what workers report, and what tells
     *     it how its tasks stand. Everything that no turn of it has been given yet, not only what woke
     *     this one; empty on any other line
     * @param undos what the user asked, with the undo button of a notification, to have undone
     * @param waited since when, and why, some of it was put aside; {@code null} when none of it waited
     */
    record Task(List<AppEvent> events, List<Due> due, List<Tasks.Report> reports, List<Undo> undos, Waited waited)
            implements Work {

        Task(List<AppEvent> events, List<Due> due, List<Tasks.Report> reports) {
            this(events, due, reports, List.of(), null);
        }

        Task(List<AppEvent> events, List<Due> due, List<Tasks.Report> reports, List<Undo> undos) {
            this(events, due, reports, undos, null);
        }

        /**
         * Where the user is told, if they are: the conversation in which they asked to have something
         * undone, which they wait for; else that of the latest event, of what is due, or of the task
         * reported on.
         */
        String conversationId() {
            return !undos.isEmpty() ? undos.getLast().request().conversationId()
                    : !events.isEmpty() ? events.getLast().conversationId()
                    : !due.isEmpty() ? due.getLast().schedule().conversationId()
                    : reports.getLast().task().conversationId();
        }

        /** Whether nothing is left of it. */
        boolean isEmpty() {
            return events.isEmpty() && due.isEmpty() && reports.isEmpty() && undos.isEmpty();
        }

        /** How many follow-ups in a row led to this turn; 0 when it is not a follow-up's. */
        int chain() {
            return Work.chain(due);
        }

        List<Due> followups() {
            return due.stream().filter(item -> item.schedule().followup()).toList();
        }

        List<Due> scheduled() {
            return due.stream().filter(item -> !item.schedule().followup()).toList();
        }
    }

    /**
     * A worker's turn on a task that a main agent delegated: the main agent sent something, or a
     * follow-up that the worker set for itself on the task is due. Nobody but the main agent hears
     * of the turn: what the worker writes last is its report to it.
     *
     * @param notes what the main agent sent and this turn is given; empty when only a follow-up is due
     * @param due the worker's own follow-ups that are due
     * @param waited since when, and why, some of it was put aside; {@code null} when none of it waited
     */
    record Job(Tasks.Task task, List<Tasks.Note> notes, List<Due> due, Waited waited) implements Work {

        Job(Tasks.Task task, List<Tasks.Note> notes, List<Due> due) {
            this(task, notes, due, null);
        }

        /** How many follow-ups in a row led to this turn; 0 when the main agent started it. */
        int chain() {
            return Work.chain(due);
        }
    }

    /**
     * That work was put aside for a while, because the agent's own work for the user rested.
     *
     * @param since when the oldest of it was put aside
     * @param throughQuietHours whether it rested for the user's quiet hours, which are over now,
     *     rather than for anything else
     */
    record Waited(Instant since, boolean throughQuietHours) {
    }

    /**
     * The user's request to have undone what a notification reported.
     *
     * @param request the request, as it shows in the conversation
     * @param notification what the agent told the user then
     */
    record Undo(MessageView request, MessageView notification) {
    }

    /**
     * A schedule that is due.
     *
     * @param dueAt when it was due
     * @param late whether it comes late
     * @param waited whether it comes late because the user's day had cost what it may, rather than
     *     because the service was not running when it was due
     */
    record Due(Schedule schedule, Instant dueAt, boolean late, boolean waited) {

        Due(Schedule schedule, Instant dueAt, boolean late) {
            this(schedule, dueAt, late, false);
        }
    }

    private static int chain(List<Due> due) {
        return due.stream().filter(item -> item.schedule().followup()).mapToInt(item -> item.schedule().chain()).max().orElse(0);
    }
}
