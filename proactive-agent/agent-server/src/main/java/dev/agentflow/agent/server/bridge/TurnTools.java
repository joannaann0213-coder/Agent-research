package dev.agentflow.agent.server.bridge;

import dev.agentflow.agent.api.CoordinatorConfig;
import dev.agentflow.agent.api.McpServerConfig;
import dev.agentflow.agent.api.MessageView;
import dev.agentflow.agent.api.PreferencesView;
import dev.agentflow.agent.api.Proactivity;
import dev.agentflow.agent.api.WorkerConfig;
import dev.agentflow.agent.cma.CmaEvent;
import dev.agentflow.agent.server.actions.Actions;
import dev.agentflow.agent.server.app.Preferences;
import dev.agentflow.agent.server.app.Users;
import dev.agentflow.agent.server.bridge.Turns.Turn;
import dev.agentflow.agent.server.chat.Messages;
import dev.agentflow.agent.server.chat.Threads;
import dev.agentflow.agent.server.config.AgentProperties;
import dev.agentflow.agent.server.core.Json;
import dev.agentflow.agent.server.api.AgentException;
import dev.agentflow.agent.server.events.AppEvents;
import dev.agentflow.agent.server.events.AppEvents.AppEvent;
import dev.agentflow.agent.server.profile.AgentProfiles;
import dev.agentflow.agent.server.profile.CallRoles;
import dev.agentflow.agent.server.schedules.Schedules;
import dev.agentflow.agent.server.tasks.Tasks;
import dev.agentflow.agent.server.time.AgentClock;
import dev.agentflow.agent.server.tools.PlatformTools;
import dev.agentflow.inbox.api.ClaimedRun;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Answers the agent's calls of the tools that this service gives it: the ones every agent has, and
 * the ones a main agent hands work to its workers with. A call can come twice, when a run is
 * delivered again or its session is replaced; what a tool does to the outside is therefore keyed by
 * the run and the call's place in it, and happens once.
 */
@Component
class TurnTools {

    /** How much one answer of read_events holds, in characters; what is left over comes with the next call. */
    private static final int RESULT_BUDGET = 48_000;

    static final int MAX_NOTIFICATIONS_READ = 20;
    /** How far back a main agent is told what was said in its other conversations with the user. */
    static final Duration OTHERS_WINDOW = Duration.ofDays(7);
    /** How much of what was said in the other conversations read_events gives at most: the latest of it. */
    static final int OTHERS_READ = 30;

    static final Duration QUOTA_WINDOW = Duration.ofHours(24);

    /** How many turns in the background, and how many closed tasks, a new session is told of. */
    private static final int PAST_TURNS = 10;
    private static final int PAST_TASKS = 5;
    /** How much of an event's data, and of what the user was told, a new session is shown of each. */
    private static final int PAST_EXCERPT = 400;

    /**
     * @param error whether the agent is told that the call failed
     * @param syncedTo for a conversation: the position of the last notification the answer told the session about
     */
    record Answer(String text, boolean error, Long syncedTo) {

        static Answer ok(String text) {
            return new Answer(text, false, null);
        }

        static Answer failed(String text) {
            return new Answer(text, true, null);
        }
    }

    private final Messages messages;
    private final Threads threads;
    private final Users users;
    private final Turns turns;
    private final TransactionTemplate tx;
    private final AgentClock clock;
    private final AgentProperties.Notify limits;
    private final AgentProperties.Followups followupLimits;
    private final AgentProperties.Tasks taskLimits;
    private final Schedules schedules;
    private final Tasks tasks;
    private final Actions actions;
    private final AgentProfiles profiles;
    private final Preferences preferences;
    private final AppEvents appEvents;

    TurnTools(Messages messages, Threads threads, Users users, Turns turns, Schedules schedules, Tasks tasks, Actions actions,
            AgentProfiles profiles, Preferences preferences, AppEvents appEvents, TransactionTemplate tx, AgentClock clock,
            AgentProperties properties) {
        this.messages = messages;
        this.threads = threads;
        this.users = users;
        this.turns = turns;
        this.tx = tx;
        this.clock = clock;
        this.limits = properties.getNotify();
        this.followupLimits = properties.getFollowups();
        this.taskLimits = properties.getTasks();
        this.schedules = schedules;
        this.tasks = tasks;
        this.actions = actions;
        this.profiles = profiles;
        this.preferences = preferences;
        this.appEvents = appEvents;
    }

    /** @param ordinal the call's place among the turn's calls of the same tool, from 1 */
    Answer call(ClaimedRun run, Turn turn, Threads.Thread line, Work work, CmaEvent.CustomToolUse call, int ordinal) {
        return switch (call.name()) {
            case PlatformTools.READ_EVENTS -> readEvents(line, work, call.input());
            case PlatformTools.NOTIFY_USER -> notifyUser(run, turn, line, work, call.input(), ordinal);
            case PlatformTools.SCHEDULE_FOLLOWUP -> scheduleFollowup(run, turn, line, work, call.input(), ordinal);
            case PlatformTools.DELEGATE_TASK -> delegateTask(run, turn, line, work, call.input(), ordinal);
            case PlatformTools.START_TASK -> startTask(turn, line, work, call.input());
            case PlatformTools.MESSAGE_WORKER -> messageWorker(run, turn, line, work, call.input(), ordinal);
            case PlatformTools.LIST_TASKS -> listTasks(line);
            case PlatformTools.CLOSE_TASK -> closeTask(turn, line, call.input());
            case PlatformTools.SET_PROACTIVITY -> setProactivity(turn, line, work, call.input());
            case PlatformTools.SET_QUIET_HOURS -> setQuietHours(turn, line, work, call.input());
            case PlatformTools.SET_QUIET_UNTIL -> setQuietUntil(turn, line, work, call.input());
            default -> Answer.failed("This tool is not available.");
        };
    }

    // ================================================================ read_events

    private Answer readEvents(Threads.Thread line, Work work, JsonNode input) {
        return switch (work) {
            case Work.Task task -> waitingEvents(line, task, input);
            case Work.Chat chat -> unreadNotifications(line, chat);
            case Work.Job job -> handedOver(line, job);
        };
    }

    // ================================================================ what a new session is told

    /**
     * Whether the line's session replaced another one and has not been given what the service has on
     * record of the line's work before it. A worker's line is not meant: a worker's new session is
     * given the task's notes with its work.
     */
    static boolean unbriefed(Threads.Thread line) {
        return !line.work() && line.generation() > 1 && line.briefedGeneration() < line.generation();
    }

    /**
     * What the service has on record of a line's work, for a session that replaces another one and
     * knows none of it: for a main agent its tasks, open and lately closed, and a question it asked
     * that still waits; for every agent what its latest turns in the background were about, what it
     * told the user in them, and what it wrote at their end. What the user and the agent said to each
     * other is not in it: that is given with the turn's input.
     *
     * <p>It goes to the agent as the result of a tool, like everything that did not come from the
     * user: it holds what other systems and other agents said.
     *
     * @return {@code null} when there is nothing on record
     */
    ObjectNode onRecord(Threads.Thread line) {
        ObjectNode record = Json.STORED.createObjectNode();
        record.put("about", "This session is new. This is what the service has on record of your work on this line before it.");
        boolean any = false;
        if (notAMainAgent(line) == null) {
            ArrayNode open = openTasks(line);
            if (!open.isEmpty()) {
                record.set("tasks", open);
                any = true;
            }
            List<Tasks.Task> closed = tasks.closedLately(line, PAST_TASKS);
            if (!closed.isEmpty()) {
                ArrayNode lately = record.putArray("closed_lately");
                for (Tasks.Task task : closed.reversed()) {
                    ObjectNode one = lately.addObject();
                    one.put("task_id", task.taskId()).put("role", task.role()).put("title", task.title())
                            .put("started_by", task.ofApplication() ? "the application" : "you")
                            .put("closed_at", task.closedAt().toString()).put("closed_by", whoClosed(task.closedBy()));
                    if (task.closedReason() != null) {
                        one.put("closed_because", Tasks.excerpt(task.closedReason()));
                    }
                    tasks.lastReport(task).ifPresent(note -> one.putObject("last_report").put("text", Tasks.excerpt(note.text()))
                            .put("sent_at", note.createdAt().toString()));
                }
                any = true;
            }
            Optional<Actions.Action> asked = actions.latestPendingQuestion(line.appId(), line.userId(), line.conversationId())
                    .filter(Actions.Action::inPassing);
            if (asked.isPresent()) {
                record.putObject("question_waiting").put("question", asked.get().question())
                        .put("asked_at", asked.get().createdAt().toString());
                any = true;
            }
        }
        List<Turns.Past> past = turns.latestInBackground(line.appId(), line.userId(), line.mergeKey(), PAST_TURNS);
        if (!past.isEmpty()) {
            ArrayNode background = record.putArray("in_the_background");
            for (Turns.Past turn : past) {
                ObjectNode one = background.addObject();
                one.put("at", turn.at().toString());
                ArrayNode about = one.putArray("about");
                for (JsonNode eventId : turn.work().path("events")) {
                    appEvents.find(line.appId(), line.userId(), eventId.asString()).ifPresent(event -> about.addObject()
                            .put("event", event.type()).put("subject", event.subject()).put("data", excerpt(event.data().toString())));
                }
                for (JsonNode due : turn.work().path("due")) {
                    schedules.find(line.appId(), line.userId(), due.path("schedule_id").asString()).ifPresent(schedule ->
                            about.addObject().put(schedule.followup() ? "your_follow_up" : "scheduled_by_the_application",
                                    schedule.followup() ? excerpt(schedule.note()) : schedule.name()));
                }
                int reports = turn.work().path("reports").size();
                if (reports > 0) {
                    about.addObject().put("news_of_your_tasks", reports);
                }
                ArrayNode told = one.putArray("told_the_user");
                messages.saidBy(line.appId(), line.userId(), turn.runId()).forEach(message -> told.add(excerpt(message.text())));
                if (turn.note() != null) {
                    one.put("your_last_words", turn.note());
                }
            }
            any = true;
        }
        if (!any) {
            return null;
        }
        if (notAMainAgent(line) == null) {
            record.put("the_user_wants_you", preferences.proactivity(line.appId(), line.userId(), line.agentKey()));
        }
        return record;
    }

    private static String excerpt(String text) {
        return text.length() <= PAST_EXCERPT ? text : text.substring(0, PAST_EXCERPT) + "…";
    }

    private static String whoClosed(String closedBy) {
        return switch (closedBy == null ? "" : closedBy) {
            case "agent" -> "you";
            case "user" -> "the user";
            case "app" -> "the application";
            default -> "the service";
        };
    }

    /**
     * The events of the run and, for a main agent, what its workers have for it, as many as fit, from
     * where the previous answer stopped: the events first, then the workers' reports.
     */
    private Answer waitingEvents(Threads.Thread line, Work.Task task, JsonNode input) {
        List<AppEvent> all = task.events();
        List<Tasks.Report> reports = task.reports();
        int total = all.size() + reports.size();
        int from = 0;
        String after = input == null ? null : input.path("after").asString(null);
        if (after != null) {
            try {
                from = Integer.parseInt(after);
            } catch (NumberFormatException e) {
                from = -1;
            }
            if (from < 0 || from > total) {
                return Answer.failed("after must be the value of next in the previous result.");
            }
        }
        ObjectNode result = Json.STORED.createObjectNode();
        ArrayNode events = result.putArray("events");
        ArrayNode reported = reports.isEmpty() ? null : result.putArray("reports");
        int size = 0;
        int next = from;
        for (; next < total; next++) {
            ObjectNode one = Json.STORED.createObjectNode();
            if (next < all.size()) {
                AppEvent event = all.get(next);
                one.put("event_id", event.eventId()).put("type", event.type()).put("subject", event.subject())
                        .put("received_at", event.createdAt().toString());
                one.set("data", event.data());
            } else {
                reported(one, reports.get(next - all.size()));
            }
            int length = one.toString().length();
            if (next > from && size + length > RESULT_BUDGET) {
                break;
            }
            if (next < all.size()) {
                events.add(one);
            } else {
                reported.add(one);
            }
            size += length;
        }
        if (next < total) {
            result.put("next", Integer.toString(next));
        }
        if (from == 0 && !task.followups().isEmpty()) {
            ArrayNode followups = result.putArray("followups");
            for (Work.Due item : task.followups()) {
                followups.addObject().put("note", item.schedule().note()).put("set_at", item.schedule().createdAt().toString())
                        .put("due_at", item.dueAt().toString());
            }
        }
        if (from == 0) {
            beforeThisSession(result, line);
        }
        return Answer.ok(result.toString());
    }

    /** For a session that replaced another one and was not told yet: what the service has on record from before it. */
    private void beforeThisSession(ObjectNode result, Threads.Thread line) {
        if (unbriefed(line)) {
            ObjectNode record = onRecord(line);
            if (record != null) {
                result.set("before_this_session", record);
            }
        }
    }

    /** A note of a task for the main agent, with the task it is about. */
    private static void reported(ObjectNode one, Tasks.Report report) {
        one.put("task_id", report.task().taskId()).put("role", report.task().role())
                .put("title", report.task().title()).put("from", fromWhom(report.note()))
                .put("kind", report.note().kind()).put("text", report.note().text())
                .put("sent_at", report.note().createdAt().toString());
    }

    /**
     * What other lines of work exchanged with the user in this conversation since this one's session
     * last looked: notifications and questions of work in the background, and the user's answers.
     * A main agent is also given what its tasks have for it that it has not seen yet.
     */
    private Answer unreadNotifications(Threads.Thread line, Work.Chat chat) {
        long synced = threads.find(line.appId(), line.userId(), line.mergeKey()).map(Threads.Thread::syncedSeq)
                .orElse(line.syncedSeq());
        List<MessageView> unread = messages.outsideAfter(line.appId(), line.userId(), line.conversationId(), line.mergeKey(),
                synced, MAX_NOTIFICATIONS_READ);
        ObjectNode result = Json.STORED.createObjectNode();
        ArrayNode exchanged = result.putArray("messages");
        for (MessageView message : unread) {
            exchanged.addObject().put("sent_at", message.createdAt().toString())
                    .put("from", message.role().equals("user") ? "the user" : "you, in the background")
                    .put("kind", !message.role().equals("user") ? message.kind()
                            : "undo".equals(message.kind()) ? "request_to_undo" : "answer")
                    .put("text", message.text());
        }
        if (!chat.news().isEmpty()) {
            ArrayNode reports = result.putArray("reports");
            chat.news().forEach(report -> reported(reports.addObject(), report));
        }
        if (isMainAgent(line)) {
            List<MessageView> elsewhere = messages.inOtherConversations(line.appId(), line.userId(), line.agentKey(),
                    line.conversationId(), threads.othersSeenSeq(line), clock.now().minus(OTHERS_WINDOW), OTHERS_READ);
            if (!elsewhere.isEmpty()) {
                ArrayNode others = result.putArray("in_other_conversations");
                for (MessageView message : elsewhere) {
                    others.addObject().put("conversation_id", message.conversationId()).put("sent_at", message.createdAt().toString())
                            .put("from", message.role().equals("user") ? "the user" : "you")
                            .put("kind", message.role().equals("user") ? "message" : message.kind())
                            .put("text", message.text());
                }
            }
        }
        beforeThisSession(result, line);
        return new Answer(result.toString(), false, unread.isEmpty() ? null : unread.getLast().seq());
    }

    /**
     * What a worker's turn is given: what the main agent sent, and the worker's own notes for the
     * follow-ups that are due. A session that replaces another one knows nothing of the task so far,
     * so it is also given what was said about the task before, the latest of it when it is long.
     */
    private Answer handedOver(Threads.Thread line, Work.Job job) {
        ObjectNode result = Json.STORED.createObjectNode();
        result.putObject("task").put("task_id", job.task().taskId()).put("title", job.task().title())
                .put("role", job.task().role());
        if (line.generation() > 1 && line.lastEventId() == null) {
            int first = job.notes().isEmpty() ? Integer.MAX_VALUE : job.notes().getFirst().seq();
            List<Tasks.Note> before = tasks.notes(job.task()).stream().filter(note -> note.seq() < first).toList();
            List<Tasks.Note> kept = new ArrayList<>();
            int size = 0;
            for (int i = before.size() - 1; i >= 0 && size + before.get(i).text().length() <= RESULT_BUDGET / 2; i--) {
                kept.addFirst(before.get(i));
                size += before.get(i).text().length();
            }
            if (!before.isEmpty() && (kept.isEmpty() || kept.getFirst().seq() != before.getFirst().seq())) {
                // What the task is, in the main agent's first words, is kept whatever else had to go.
                Tasks.Note assignment = before.getFirst();
                kept.addFirst(new Tasks.Note(assignment.taskId(), assignment.seq(), assignment.direction(), assignment.kind(),
                        Tasks.excerpt(assignment.text()), assignment.runId(), assignment.createdAt(), assignment.readAt()));
            }
            ArrayNode earlier = result.putArray("earlier");
            kept.forEach(note -> said(earlier.addObject(), note));
        }
        ArrayNode handed = result.putArray("messages");
        job.notes().forEach(note -> said(handed.addObject(), note));
        if (!job.due().isEmpty()) {
            ArrayNode followups = result.putArray("followups");
            for (Work.Due item : job.due()) {
                followups.addObject().put("note", item.schedule().note()).put("set_at", item.schedule().createdAt().toString())
                        .put("due_at", item.dueAt().toString());
            }
        }
        return Answer.ok(result.toString());
    }

    private static void said(ObjectNode one, Tasks.Note note) {
        one.put("from", fromWhom(note)).put("kind", note.kind());
        if (Tasks.EVENT.equals(note.kind())) {
            // An event of the application's systems, as it is: information, like any event.
            one.set("event", Json.STORED.readTree(note.text()));
        } else if (Tasks.SCHEDULE.equals(note.kind())) {
            // What the application scheduled, with its instructions: the notice of the turn gave them too.
            one.set("schedule", Json.STORED.readTree(note.text()));
        } else {
            one.put("text", note.text());
        }
        one.put("sent_at", note.createdAt().toString());
    }

    /** Who a note of a task is from, in words for an agent. */
    private static String fromWhom(Tasks.Note note) {
        return switch (note.from()) {
            case "main" -> "the main agent";
            case "worker" -> "the worker";
            case "app" -> "the application";
            default -> "the service";
        };
    }

    // ================================================================ a main agent's tasks

    /** The main agent's line, if {@code line} is one: a conversation whose agent has workers. Otherwise why the tools do not work here. */
    /** Whether the line is a conversation of a main agent: one with a coordinator block. */
    boolean isMainAgent(Threads.Thread line) {
        return line.chat() && profiles.configIfThere(line.appId(), line.agentKey()).map(config -> config.coordinator() != null)
                .orElse(false);
    }

    /**
     * What the user and the main agent have said in the agent's other conversations since the line's
     * session last knew, in a few words that start the turn; {@code null} when nothing was said, or
     * the line is not a main agent's conversation. What was said is not in the words: the agent
     * reads it with read_events, if it bears on what the user asks here.
     */
    Others othersSince(Threads.Thread line) {
        if (!isMainAgent(line)) {
            return null;
        }
        List<MessageView> elsewhere = messages.inOtherConversations(line.appId(), line.userId(), line.agentKey(),
                line.conversationId(), threads.othersSeenSeq(line), clock.now().minus(OTHERS_WINDOW), OTHERS_READ);
        if (elsewhere.isEmpty()) {
            return null;
        }
        java.util.Map<String, Integer> byConversation = new java.util.LinkedHashMap<>();
        elsewhere.reversed().forEach(message -> byConversation.merge(message.conversationId(), 1, Integer::sum));
        List<String> named = new ArrayList<>();
        byConversation.forEach((conversation, count) -> named.add("\"" + conversation + "\" (" + count
                + (count == 1 ? " message" : " messages") + ")"));
        String text = "[From the service that runs you, not from the user: since this session last looked, the user and you "
                + "have also talked in your other conversations with them: " + String.join(", ", named) + ". You are the same "
                + "agent there. If it bears on what they ask here, call read_events: it has what was said there.]\n\n";
        return new Others(text, elsewhere.getLast().seq());
    }

    /** The words that tell a turn of the other conversations, and the last message they cover. */
    record Others(String text, long through) {
    }

    private String notAMainAgent(Threads.Thread line) {
        if (!line.chat()) {
            return "you can only hand work to workers from the conversation you serve as the user's main agent.";
        }
        return workersOf(line).isEmpty() ? "this agent has no workers." : null;
    }

    /** The roles a main agent delegates to: its workers, and its servers whose calls wait for an approval. */
    private List<WorkerConfig> workersOf(Threads.Thread line) {
        CoordinatorConfig roster = CallRoles.roster(line.agentKey(), profiles.config(line.appId(), line.agentKey()));
        return PlatformTools.delegates(roster) ? roster.workers() : List.of();
    }

    private Answer delegateTask(ClaimedRun run, Turn turn, Threads.Thread line, Work work, JsonNode input, int ordinal) {
        String refusal = notAMainAgent(line);
        if (refusal != null) {
            return Answer.failed("Not delegated: " + refusal);
        }
        CoordinatorConfig coordinator = profiles.config(line.appId(), line.agentKey()).coordinator();
        List<WorkerConfig> roster = workersOf(line);
        String role = input == null ? null : input.path("role").asString(null);
        Optional<WorkerConfig> worker = roster.stream().filter(candidate -> candidate.role().equals(role)).findFirst();
        if (worker.isEmpty()) {
            return Answer.failed("Not delegated: role is required, one of "
                    + roster.stream().map(WorkerConfig::role).toList() + ".");
        }
        String title = input.path("title").asString(null);
        if (title == null || title.isBlank() || title.length() > Tasks.MAX_TITLE) {
            return Answer.failed("Not delegated: title is required, at most " + Tasks.MAX_TITLE + " characters: a short name for the task.");
        }
        String instructions = input.path("instructions").asString(null);
        if (instructions == null || instructions.isBlank() || instructions.length() > taskLimits.getMaxInstructions()) {
            return Answer.failed("Not delegated: instructions are required, at most " + taskLimits.getMaxInstructions()
                    + " characters: what the worker is to do, and everything it needs to know to do it.");
        }
        if (profiles.configIfThere(line.appId(), worker.get().agent()).filter(config -> config.coordinator() == null).isEmpty()) {
            return Answer.failed("Not delegated: the agent behind the role " + role + " is not available as a worker any more.");
        }
        JsonNode given = input.path("summary");
        String summary = given.isMissingNode() || given.isNull() ? null : given.asString("").strip();
        if (summary != null && (summary.isEmpty() || summary.length() > Tasks.MAX_SUMMARY)) {
            return Answer.failed("Not delegated: summary has at most " + Tasks.MAX_SUMMARY + " characters: what you want to do and "
                    + "why, written for the user.");
        }
        boolean askFirst = input.path("ask_first").asBoolean(false);
        // A turn that the user began is the user's word; anything else is the main agent's own initiative.
        boolean userTurn = usersWord(work);
        // What comes of work the user asked for is still theirs: a call it leads to is not put before them unasked.
        boolean forTheUser = userTurn || work instanceof Work.Task background && askedFor(background);
        int maxActive = coordinator.maxActiveTasks() == null ? Tasks.DEFAULT_MAX_ACTIVE : coordinator.maxActiveTasks();
        // The same call of the same run always names the same task, in whatever session and at whatever attempt it is made.
        Tasks.Delegated done = tx.execute(status -> {
            users.lock(line.appId(), line.userId());
            turns.stillHeld(turn);
            return tasks.delegate(line, run.runId(), ordinal, worker.get(), title.strip(), instructions, summary, userTurn,
                    forTheUser, askFirst, maxActive);
        });
        if (done.refused() != null) {
            return Answer.failed(done.refused());
        }
        ObjectNode result = Json.STORED.createObjectNode();
        result.put("task_id", done.task().taskId()).put("role", done.task().role()).put("status", done.task().status());
        if (!done.created() && (!done.task().role().equals(role) || !done.task().title().equals(title.strip()))) {
            // The call made a task in an earlier attempt of this turn, and the agent asks for another one now: that one stands.
            result.put("next", again("Not delegated again", "you had delegated \"" + done.task().title() + "\" to "
                    + done.task().role() + ": this task, " + done.task().status() + " now. It stands",
                    "If you meant other work, delegate it in another call."));
            return Answer.ok(result.toString());
        }
        Optional<McpServerConfig> held = CallRoles.isCallAgent(worker.get().agent())
                ? CallRoles.server(profiles.config(line.appId(), line.agentKey()), role) : Optional.empty();
        if (held.isPresent()) {
            boolean users = Actions.BY_USER.equals(held.get().approver());
            boolean always = !"auto".equals(held.get().approval());
            result.put("next", "Handed over. The call " + (always ? "waits" : "may wait") + " for "
                    + (users ? "the user's" : "the application's") + " approval in a session of its own: "
                    + (users ? "it is put before the user in the application, so do not ask them for it yourself"
                            : "the application decides it, and the user has nothing to do")
                    + ". You are free meanwhile, and you hear what came of the call when it is decided and made."
                    + (userTurn ? " Tell the user in your reply what you have asked for." : ""));
            return Answer.ok(result.toString());
        }
        if (done.task().proposed()) {
            boolean oneByOne = WorkerConfig.ALWAYS_ASK.equals(worker.get().startRule());
            if (done.held() != null) {
                result.put("held", done.held());
            }
            result.put("next", "Not started: the user has to confirm it first. Your summary of it has been put before them as a "
                    + "message in the conversation, so do not send it again. You are told if they decline. "
                    + (oneByOne ? "Tasks of this role are confirmed in the application, one by one. "
                            : "If they tell you in the conversation to go ahead, start it with start_task. ")
                    + "Once it has started, the worker's report wakes you. There is nothing to wait for in this turn.");
        } else {
            if (Tasks.BY_GRANT.equals(done.task().authorizedBy())) {
                result.put("started", "The user has allowed you to start tasks of this role without asking.");
            }
            result.put("next", "The worker's report wakes you. Until then there is nothing to wait for in this turn.");
        }
        return Answer.ok(result.toString());
    }

    /**
     * Starts a task that waits for the user's confirmation, because the user told the main agent to go
     * ahead. That is the user's word only in a turn that the user began, and not for a role whose
     * tasks the application wants confirmed one by one.
     */
    private Answer startTask(Turn turn, Threads.Thread line, Work work, JsonNode input) {
        String refusal = notAMainAgent(line);
        if (refusal != null) {
            return Answer.failed("Not started: " + refusal);
        }
        String taskId = input == null ? null : input.path("task_id").asString(null);
        if (taskId == null || taskId.isBlank()) {
            return Answer.failed("Not started: task_id is required, as delegate_task or list_tasks named the task.");
        }
        if (!(work instanceof Work.Chat)) {
            return Answer.failed("Not started: only the user can confirm a task, in the application or by telling you in the "
                    + "conversation to go ahead. The user did not begin this turn.");
        }
        List<WorkerConfig> workers = workersOf(line);
        return tx.execute(status -> {
            users.lock(line.appId(), line.userId());
            turns.stillHeld(turn);
            Optional<Tasks.Task> task = ownTask(line, taskId);
            if (task.isEmpty()) {
                return Answer.failed("Not started: you have no task " + taskId + ". list_tasks shows the open ones.");
            }
            boolean oneByOne = workers.stream().filter(worker -> worker.role().equals(task.get().role()))
                    .anyMatch(worker -> WorkerConfig.ALWAYS_ASK.equals(worker.startRule()));
            if (oneByOne && task.get().proposed()) {
                return Answer.failed("Not started: tasks of the role " + task.get().role() + " are confirmed by the user in the "
                        + "application, one by one. Tell them that it waits for them there.");
            }
            return switch (tasks.startIn(task.get(), Tasks.BY_CONVERSATION)) {
                case STARTED -> Answer.ok("Started. The worker's report wakes you.");
                case RUNNING -> Answer.ok("It had started already. The worker's report wakes you.");
                case CLOSED -> Answer.failed("Not started: the task is closed. Delegate it anew if it is still wanted.");
                case EXPIRED -> Answer.failed("Not started: the task waited too long for a confirmation and was closed. "
                        + "Delegate it anew if it is still wanted.");
            };
        });
    }

    private Answer messageWorker(ClaimedRun run, Turn turn, Threads.Thread line, Work work, JsonNode input, int ordinal) {
        String refusal = notAMainAgent(line);
        if (refusal != null) {
            return Answer.failed("Not sent: " + refusal);
        }
        String taskId = input == null ? null : input.path("task_id").asString(null);
        String text = input == null ? null : input.path("text").asString(null);
        if (taskId == null || taskId.isBlank()) {
            return Answer.failed("Not sent: task_id is required, as delegate_task or list_tasks named the task.");
        }
        if (text == null || text.isBlank() || text.length() > taskLimits.getMaxInstructions()) {
            return Answer.failed("Not sent: text is required, at most " + taskLimits.getMaxInstructions() + " characters.");
        }
        return tx.execute(status -> {
            users.lock(line.appId(), line.userId());
            turns.stillHeld(turn);
            Optional<Tasks.Task> task = ownTask(line, taskId);
            if (task.isEmpty()) {
                return Answer.failed("Not sent: you have no task " + taskId + ". list_tasks shows the open ones.");
            }
            if (task.get().closed()) {
                return Answer.failed("Not sent: the task is closed. Delegate a new task for what is left to do.");
            }
            if (task.get().proposed()) {
                // What the user confirms is what was proposed to them: it is not changed behind the proposal.
                return Answer.failed("Not sent: the task has not started, because the user has not confirmed it yet. If it "
                        + "should be different, close it and delegate it anew.");
            }
            // In a turn of the user's the main agent passes on the user's word, whoever began the worker's task.
            String sentBefore = tasks.message(task.get(), run.runId(), ordinal, text, usersWord(work));
            if (sentBefore != null && !sentBefore.equals(text)) {
                return Answer.ok(again("Not sent again", "you had sent the worker this already: \"" + excerptOf(sentBefore) + "\"",
                        "Send what is new in another message."));
            }
            return Answer.ok("Sent. The worker's next report wakes you.");
        });
    }

    /**
     * Records how forward the user wants their main agent. Only in a turn that the user started: it is
     * the user's to say, and what the agent reads in the background is not the user's word.
     */
    private Answer setProactivity(Turn turn, Threads.Thread line, Work work, JsonNode input) {
        if (!line.chat() || profiles.config(line.appId(), line.agentKey()).coordinator() == null) {
            return Answer.failed("Not set: this is a tool of a main agent, in the conversation it serves.");
        }
        if (!(work instanceof Work.Chat)) {
            return Answer.failed("Not set: how much the user hears from you is theirs to say. Set it when they tell you "
                    + "so in the conversation, not on what you read in the background.");
        }
        String level = input == null ? null : input.path("level").asString(null);
        if (level == null || !Proactivity.LEVELS.contains(level)) {
            return Answer.failed("Not set: level is one of " + String.join(", ", Proactivity.LEVELS) + ".");
        }
        return tx.execute(status -> {
            users.lock(line.appId(), line.userId());
            turns.stillHeld(turn);
            preferences.setIn(line.appId(), line.userId(), level, Preferences.BY_AGENT);
            return Answer.ok("Set to " + level + ". " + Wording.howForward(level));
        });
    }

    /**
     * Records the hours in which the user wants quiet, or ends them, or only where the user is. Only
     * in a turn that the user started, like how forward they want their agent: it is the user's to
     * say.
     */
    private Answer setQuietHours(Turn turn, Threads.Thread line, Work work, JsonNode input) {
        if (!line.chat() || profiles.config(line.appId(), line.agentKey()).coordinator() == null) {
            return Answer.failed("Not set: this is a tool of a main agent, in the conversation it serves.");
        }
        if (!(work instanceof Work.Chat)) {
            return Answer.failed("Not set: when the user wants quiet, and where they are, is theirs to say. Set it when "
                    + "they tell you so in the conversation, not on what you read in the background.");
        }
        boolean off = input != null && input.path("off").asBoolean(false);
        String from = input == null ? null : input.path("from").asString(null);
        String until = input == null ? null : input.path("until").asString(null);
        String zoneGiven = input == null ? null : input.path("time_zone").asString(null);
        boolean hoursGiven = from != null || until != null;
        if (off && hoursGiven || !off && !hoursGiven && zoneGiven == null) {
            return Answer.failed("Not set: pass from and until for the user's quiet hours, or off to end them, or "
                    + "time_zone alone for where the user is.");
        }
        Preferences.Hours given;
        java.time.ZoneId zone;
        try {
            given = hoursGiven ? Preferences.hoursOf(from, until) : null;
            zone = zoneGiven == null ? null : Preferences.zoneOf(zoneGiven);
        } catch (AgentException e) {
            return Answer.failed("Not set: " + e.getMessage() + ".");
        }
        return tx.execute(status -> {
            users.lock(line.appId(), line.userId());
            turns.stillHeld(turn);
            PreferencesView before = preferences.get(line.appId(), line.userId());
            String timeZone = zone != null ? zone.getId() : before.timeZone();
            // Where only the place is given, the hours stay: they are times of the user's day, and move with the user.
            dev.agentflow.agent.api.QuietHours hours = off ? null : hoursGiven ? given.view() : before.quietHours();
            if (hours != null && timeZone == null) {
                return Answer.failed("Not set: the service does not know where the user is, and quiet hours are times of "
                        + "their day. Ask the user which city or time zone they are in, and call this again with time_zone.");
            }
            preferences.quietIn(line.appId(), line.userId(), timeZone, hours, Preferences.BY_AGENT);
            if (off) {
                return Answer.ok("The user has no quiet hours any more: your work of your own for them goes on at any time.");
            }
            if (!hoursGiven) {
                return Answer.ok("Recorded: the user is where the time is that of " + timeZone + "." + (hours == null ? ""
                        : " Their quiet hours, from " + hours.from() + " until " + hours.until() + ", are times there now."));
            }
            return Answer.ok("Set: quiet from " + hours.from() + " until " + hours.until() + ", " + timeZone + " time. In those "
                    + "hours your work of your own for the user rests; what they ask you for, and what cannot wait, does not.");
        });
    }

    /**
     * Has the user's agents rest until a time, once, or ends that. Only in a turn that the user
     * started, like their quiet hours: it is the user's to say.
     */
    private Answer setQuietUntil(Turn turn, Threads.Thread line, Work work, JsonNode input) {
        if (!line.chat() || profiles.config(line.appId(), line.agentKey()).coordinator() == null) {
            return Answer.failed("Not set: this is a tool of a main agent, in the conversation it serves.");
        }
        if (!(work instanceof Work.Chat)) {
            return Answer.failed("Not set: when the user wants quiet is theirs to say. Set it when they tell you so in the "
                    + "conversation, not on what you read in the background.");
        }
        boolean off = input != null && input.path("off").asBoolean(false);
        JsonNode minutes = input == null ? null : input.get("for_minutes");
        String until = input == null ? null : input.path("until").asString(null);
        boolean byMinutes = minutes != null && !minutes.isNull();
        if ((off ? 1 : 0) + (byMinutes ? 1 : 0) + (until != null ? 1 : 0) != 1) {
            return Answer.failed("Not set: give for_minutes, or until, or off to end it; exactly one of them.");
        }
        Instant now = clock.now();
        Instant end;
        if (off) {
            end = null;
        } else if (byMinutes) {
            if (!minutes.canConvertToLong() || minutes.asLong() < 1) {
                return Answer.failed("Not set: for_minutes is a whole number of minutes, at least 1.");
            }
            end = now.plus(Duration.ofMinutes(Math.min(minutes.asLong(), Preferences.MAX_QUIET_AHEAD.toMinutes() + 1)));
        } else {
            try {
                end = Preferences.momentOf(until);
            } catch (AgentException e) {
                return Answer.failed("Not set: until is a moment in ISO-8601 with a time zone offset, for example "
                        + "2026-11-23T15:00:00+01:00.");
            }
        }
        if (end != null && (!end.isAfter(now) || end.isAfter(now.plus(Preferences.MAX_QUIET_AHEAD)))) {
            return Answer.failed("Not set: the time is in the future, at most " + Preferences.MAX_QUIET_AHEAD.toDays()
                    + " days from now (it is " + now + "). For hours that repeat every day, use set_quiet_hours.");
        }
        return tx.execute(status -> {
            users.lock(line.appId(), line.userId());
            turns.stillHeld(turn);
            preferences.quietOnceIn(line.appId(), line.userId(), end, Preferences.BY_AGENT);
            if (end == null) {
                return Answer.ok("Ended: the user wants to hear from you again. Any quiet hours of theirs stay as they are.");
            }
            Optional<java.time.ZoneId> zone = preferences.zone(line.appId(), line.userId());
            return Answer.ok("Set: quiet until " + zone.map(where -> QUIET_END.format(end.atZone(where)) + ", the user's time")
                    .orElse(QUIET_END.format(end.atZone(java.time.ZoneOffset.UTC)) + " UTC") + ". Until then your work of your "
                    + "own for the user rests; what they ask you for, and what cannot wait, does not.");
        });
    }

    private static final java.time.format.DateTimeFormatter QUIET_END =
            java.time.format.DateTimeFormatter.ofPattern("EEEE, d MMMM uuuu, HH:mm", java.util.Locale.ENGLISH);

    /**
     * What a call is told when the same call of an earlier attempt of this turn did something else:
     * a turn that starts over may write something else at the same place, and what was done stands.
     */
    private static String again(String outcome, String before, String next) {
        return outcome + ": in an earlier attempt of this turn " + before + ". " + next;
    }

    private static String excerptOf(String text) {
        return text.length() <= 300 ? text : text.substring(0, 300) + "…";
    }

    /** Whether the turn brings what came of work that the user asked for, or confirmed, themselves. */
    /** Whether a turn in the background follows what the user asked for: it brings the report of a task they asked for. */
    static boolean askedFor(Work.Task task) {
        // What the user asked to have undone, they asked for.
        return !task.undos().isEmpty() || task.reports().stream().anyMatch(report ->
                (Tasks.REPORT.equals(report.note().kind()) || Tasks.FAILURE.equals(report.note().kind()))
                        && (Tasks.BY_CONVERSATION.equals(report.task().authorizedBy())
                                || Tasks.BY_USER.equals(report.task().authorizedBy())
                                // or the worker answers what the main agent passed on to it at the user's word
                                || report.note().asked()));
    }

    /**
     * Whether the turn is the user's own word: they wrote, or they asked with the undo button to have
     * something undone. What the main agent hands to a worker in such a turn, it hands on at the
     * user's word.
     */
    static boolean usersWord(Work work) {
        return work instanceof Work.Chat || work instanceof Work.Task task && !task.undos().isEmpty();
    }

    /**
     * Whether the user waits for what a turn in the background brings: it follows what they asked
     * for, or a follow-up is due that a turn of theirs set. Such a turn is not put off for what the
     * day has cost, and what it tells the user is not counted against what they may be sent unasked.
     * A tool whose effect cannot be undone is another matter: the user is not there when a follow-up
     * is due, so for that only {@link #askedFor} counts.
     */
    static boolean awaited(Work.Task task) {
        return askedFor(task) || task.due().stream().anyMatch(item -> item.schedule().asked());
    }

    /** The same for a worker's turn: its task, or what it is told now, is the user's word, or such a follow-up is due. */
    static boolean awaited(Work.Job job) {
        return askedFor(job) || job.due().stream().anyMatch(item -> item.schedule().asked());
    }

    /**
     * Whether a turn in the background is not to be put off, whatever holds the agent's own work for
     * the user back: the user waits for what it brings, or the application says that an event of it
     * cannot wait, or a worker has something to say of such an event. What it tells the user is not
     * counted against what they may be sent unasked.
     */
    static boolean pressing(Work.Task task) {
        return awaited(task) || task.events().stream().anyMatch(AppEvent::urgent)
                || task.reports().stream().anyMatch(report -> report.note().urgent());
    }

    /** The same for a worker's turn: among what it is told now is an event that cannot wait. */
    static boolean pressing(Work.Job job) {
        return awaited(job) || job.notes().stream().anyMatch(Tasks.Note::urgent);
    }

    /** Whether a worker's turn is what the user asked for: they asked for its task, or confirmed it, or what it is told now is their word. */
    static boolean askedFor(Work.Job job) {
        return Tasks.BY_CONVERSATION.equals(job.task().authorizedBy()) || Tasks.BY_USER.equals(job.task().authorizedBy())
                || job.notes().stream().anyMatch(Tasks.Note::asked);
    }

    private Answer listTasks(Threads.Thread line) {
        String refusal = notAMainAgent(line);
        if (refusal != null) {
            return Answer.failed("Not listed: " + refusal);
        }
        ObjectNode result = Json.STORED.createObjectNode();
        result.set("tasks", openTasks(line));
        // What is still to come for the workers without the main agent's doing: the application's schedules for them.
        List<Schedules.Schedule> standing = schedules.forWorkers(line.appId(), line.userId(), line.mergeKey());
        if (!standing.isEmpty()) {
            ArrayNode scheduled = result.putArray("scheduled_by_the_application");
            for (Schedules.Schedule schedule : standing) {
                ObjectNode one = scheduled.addObject();
                one.put("name", schedule.name()).put("role", tasks.roleOf(line, schedule.agentKey())).put("subject", schedule.subject());
                if (schedule.cron() == null) {
                    one.put("at", schedule.fireAt().toString());
                } else {
                    one.put("cron", schedule.cron()).put("time_zone", schedule.timeZone());
                }
                if (schedule.lastFiredAt() != null) {
                    one.put("last_due_at", schedule.lastFiredAt().toString());
                }
                one.put("instructions", Tasks.excerpt(schedule.instructions()));
            }
        }
        return Answer.ok(result.toString());
    }

    /**
     * The open tasks of a main agent, in every conversation it has with the user, with how each
     * stands and the latest that was said about it to the main agent.
     */
    private ArrayNode openTasks(Threads.Thread line) {
        ArrayNode open = Json.STORED.createArrayNode();
        for (Tasks.Task task : tasks.openOfAgent(line)) {
            ObjectNode one = open.addObject();
            one.put("task_id", task.taskId()).put("role", task.role()).put("title", task.title()).put("status", task.status())
                    .put("started_by", task.ofApplication() ? "the application" : "you")
                    .put("delegated_at", task.createdAt().toString());
            if (!task.hubKey().equals(line.mergeKey())) {
                // The user may ask about it here: it belongs to another conversation, where its reports go.
                one.put("conversation_id", task.conversationId()).put("in_this_conversation", false);
            }
            if (task.subject() != null) {
                one.put("subject", task.subject());
            }
            // What the worker waits for people to decide: the main agent is who the user asks about it.
            List<Actions.Action> waiting = actions.pendingOfLine(task.appId(), task.userId(), task.line());
            if (!waiting.isEmpty()) {
                ArrayNode waitsFor = one.putArray("waits_for");
                waiting.forEach(action -> waitsFor.add((Actions.BY_USER.equals(action.approver()) ? "the user's" : "the application's")
                        + " approval of " + action.toolServer() + "." + action.toolName()));
            }
            tasks.lastForMain(task).ifPresent(note -> one.putObject("latest").put("from", fromWhom(note))
                    .put("kind", note.kind()).put("text", Tasks.excerpt(note.text())).put("sent_at", note.createdAt().toString()));
        }
        return open;
    }

    private Answer closeTask(Turn turn, Threads.Thread line, JsonNode input) {
        String refusal = notAMainAgent(line);
        if (refusal != null) {
            return Answer.failed("Not closed: " + refusal);
        }
        String taskId = input == null ? null : input.path("task_id").asString(null);
        String reason = input == null ? null : input.path("reason").asString(null);
        if (taskId == null || taskId.isBlank()) {
            return Answer.failed("Not closed: task_id is required, as delegate_task or list_tasks named the task.");
        }
        if (reason != null && (reason.isBlank() || reason.length() > Tasks.MAX_REASON)) {
            return Answer.failed("Not closed: reason has at most " + Tasks.MAX_REASON + " characters.");
        }
        Optional<Tasks.Task> closed = tx.execute(status -> {
            users.lock(line.appId(), line.userId());
            turns.stillHeld(turn);
            Optional<Tasks.Task> task = ownTask(line, taskId);
            if (task.isPresent()) {
                tasks.closeIn(task.get(), Tasks.BY_AGENT, reason);
            }
            return task;
        });
        if (closed.isEmpty()) {
            return Answer.failed("Not closed: you have no task " + taskId + ". list_tasks shows the open ones.");
        }
        tasks.afterClose(closed.get());
        return Answer.ok("Closed.");
    }

    /** The task {@code taskId}, if this main agent's line delegated it. */
    /** A task of the main agent of the line, whichever of its conversations with the user it belongs to. */
    private Optional<Tasks.Task> ownTask(Threads.Thread line, String taskId) {
        return tasks.find(line.appId(), line.userId(), taskId).filter(task -> task.hubKey().equals(line.mergeKey())
                || threads.find(line.appId(), line.userId(), task.hubKey())
                        .filter(hub -> hub.chat() && hub.agentKey().equals(line.agentKey())).isPresent());
    }

    // ================================================================ schedule_followup

    private Answer scheduleFollowup(ClaimedRun run, Turn turn, Threads.Thread line, Work work, JsonNode input, int ordinal) {
        String note = input == null ? null : input.path("note").asString(null);
        if (note == null || note.isBlank() || note.length() > PlatformTools.MAX_NOTE) {
            return Answer.failed("Not scheduled: note is required, at most " + PlatformTools.MAX_NOTE
                    + " characters: what you are to do then.");
        }
        JsonNode minutes = input.path("in_minutes");
        JsonNode at = input.path("at");
        boolean byMinutes = !minutes.isMissingNode() && !minutes.isNull();
        boolean byTime = !at.isMissingNode() && !at.isNull();
        if (byMinutes == byTime) {
            return Answer.failed("Not scheduled: give either in_minutes or at, exactly one of them.");
        }
        Instant now = clock.now();
        Instant fireAt;
        if (byMinutes) {
            if (!minutes.canConvertToLong() || minutes.asLong() < 1) {
                return Answer.failed("Not scheduled: in_minutes is a whole number of minutes, at least 1.");
            }
            fireAt = now.plus(Duration.ofMinutes(Math.min(minutes.asLong(), followupLimits.getMaxDelay().toMinutes() + 1)));
        } else {
            try {
                fireAt = java.time.OffsetDateTime.parse(at.asString("")).toInstant();
            } catch (DateTimeParseException e) {
                return Answer.failed("Not scheduled: at is a moment in ISO-8601, for example 2026-11-23T09:00:00Z.");
            }
            if (fireAt.isBefore(now.plus(Duration.ofMinutes(1)))) {
                return Answer.failed("Not scheduled: at is at least a minute from now (it is " + now + ").");
            }
        }
        if (fireAt.isAfter(now.plus(followupLimits.getMaxDelay()))) {
            return Answer.failed("Not scheduled: a follow-up is at most " + followupLimits.getMaxDelay().toDays()
                    + " days ahead.");
        }
        int chain = switch (work) {
            case Work.Task task -> task.chain();
            case Work.Job job -> job.chain();
            case Work.Chat chat -> 0;
        } + 1;
        if (chain > followupLimits.getMaxChain()) {
            return Answer.failed("Not scheduled: this would be follow-up number " + chain + " in a row, and "
                    + followupLimits.getMaxChain() + " is the limit. Tell the user what there is to tell, or end the turn.");
        }
        String conversationId = work instanceof Work.Task task ? task.conversationId() : line.conversationId();
        // The same call of the same run always has this id, in whatever session and at whatever attempt it is made.
        // A follow-up that a turn of the user's sets, or a turn they wait for, is something they wait for in its turn.
        boolean asked = switch (work) {
            case Work.Chat chat -> true;
            case Work.Task task -> awaited(task);
            case Work.Job job -> awaited(job);
        };
        Schedules.Followup followup = new Schedules.Followup("fu-" + run.runId() + "-" + ordinal, line.mergeKey(), line.agentKey(),
                conversationId, fireAt, note, chain, asked);
        Answer instead = tx.execute(status -> {
            users.lock(line.appId(), line.userId());
            turns.stillHeld(turn);
            Optional<Schedules.Schedule> setBefore = schedules.find(line.appId(), line.userId(), followup.scheduleId());
            if (setBefore.isPresent()) {
                // A time "in so many minutes" comes out a little later when the turn starts over: the note says what it is for.
                return java.util.Objects.equals(setBefore.get().note(), note) ? null
                        : Answer.ok(again("Not scheduled again", "you had set a follow-up for " + setBefore.get().fireAt()
                                + ": \"" + excerptOf(String.valueOf(setBefore.get().note())) + "\"", "Set another if you need one."));
            }
            if (schedules.pendingFollowups(line.appId(), line.userId(), line.mergeKey()) >= followupLimits.getMaxPending()) {
                return Answer.failed("Not scheduled: " + followupLimits.getMaxPending() + " follow-ups already wait here, which is "
                        + "the limit.");
            }
            schedules.storeFollowup(line.appId(), line.userId(), followup);
            return null;
        });
        if (instead != null) {
            return instead;
        }
        try {
            Schedules.Schedule stored = schedules.withTimer(schedules.find(line.appId(), line.userId(), followup.scheduleId()).orElseThrow());
            return Answer.ok("Scheduled for " + stored.fireAt() + ".");
        } catch (AgentException e) {
            return Answer.failed("Not scheduled: " + e.getMessage() + ".");
        }
    }

    // ================================================================ notify_user

    private Answer notifyUser(ClaimedRun run, Turn turn, Threads.Thread line, Work work, JsonNode input, int ordinal) {
        if (work instanceof Work.Job) {
            return Answer.failed("Not sent: in a task you report to the main agent, which decides what the user is told. "
                    + "Write what the user should know into your report at the end of this turn.");
        }
        if (!(work instanceof Work.Task task)) {
            return Answer.failed("You are in a conversation with the user: what you write at the end of this turn is your "
                    + "answer to them. notify_user is for work in the background.");
        }
        String text = input == null ? null : input.path("text").asString(null);
        if (text == null || text.isBlank()) {
            return Answer.failed("text is required: the message for the user.");
        }
        JsonNode undoable = input.path("undoable");
        if (!undoable.isMissingNode() && !undoable.isNull() && !undoable.isBoolean()) {
            return Answer.failed("Not sent: undoable is true or false.");
        }
        String undo = undoable.asBoolean(false) ? Messages.UNDO_AVAILABLE : null;
        if (text.length() > limits.getMaxText()) {
            return Answer.failed("Not sent: a notification has at most " + limits.getMaxText() + " characters.");
        }
        if (ordinal > limits.getPerRun()) {
            return Answer.failed("Not sent: one turn in the background can call notify_user " + limits.getPerRun()
                    + " times at most. Do not try again.");
        }
        // The same call of the same run always has this id, in whatever session and at whatever attempt it is made.
        String messageId = "notify:" + run.runId() + ":" + ordinal;
        String conversationId = task.conversationId();
        return tx.execute(status -> {
            users.lock(line.appId(), line.userId());
            turns.stillHeld(turn);
            Optional<MessageView> sentBefore = messages.find(line.appId(), line.userId(), conversationId, messageId);
            if (sentBefore.isPresent()) {
                // The call was made in an earlier attempt of this turn. If the agent writes something else now, the user
                // has the earlier words, and the agent is told what they are rather than that its new ones went out.
                return sentBefore.get().text().equals(text) ? Answer.ok("Sent.") : Answer.ok(again("Not sent again", "you had "
                        + "sent the user this already: \"" + excerptOf(sentBefore.get().text()) + "\"",
                        "If they need to know more than that, send it in another notification."));
            }
            // What a user is sent in a day has a limit, and a lower one for a user who wants it quiet. It is for what
            // the agent sends unasked. What came of work they asked for themselves is what they are waiting for: it
            // is not held back, and does not count towards the limit.
            boolean asked = pressing(task);
            if (!asked) {
                // What a main agent asked the user unasked counts as well: it reaches them the same way.
                Instant since = clock.now().minus(QUOTA_WINDOW);
                long recent = messages.notificationsSince(line.appId(), line.userId(), since)
                        + actions.unaskedSince(line.appId(), line.userId(), since);
                if (recent >= preferences.notificationsPerDay(line.appId(), line.userId(), line.agentKey())) {
                    return Answer.failed("Not sent: this user has been sent " + recent + " notifications in the last 24 hours, "
                            + "which is the limit. Do not try again in this turn.");
                }
            }
            messages.storeFromAgent(line.appId(), line.userId(), conversationId, line.mergeKey(), messageId, "notification", text,
                    run.runId(), null, undo);
            if (asked) {
                messages.asked(line.appId(), line.userId(), conversationId, messageId);
            }
            return Answer.ok("Sent.");
        });
    }
}
