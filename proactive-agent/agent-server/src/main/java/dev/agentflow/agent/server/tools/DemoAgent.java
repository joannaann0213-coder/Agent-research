package dev.agentflow.agent.server.tools;

import dev.agentflow.agent.cma.AgentSpec;
import dev.agentflow.agent.cma.CmaEvent;
import dev.agentflow.agent.cma.fake.FakeBrain;
import dev.agentflow.agent.cma.fake.ModelContext;
import dev.agentflow.agent.cma.fake.ModelStep;
import dev.agentflow.agent.cma.fake.ToolOutcome;
import dev.agentflow.agent.server.core.Json;
import dev.agentflow.agent.server.profile.CallRoles;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The agent of demo mode: a script that walks the paths of the service so that they can be tried
 * without a model. It understands nothing.
 *
 * <ul>
 *   <li>In a conversation it repeats what the user said: everything that its turn is given, which is
 *       more than one message when the user wrote several before it got to answer. If the service
 *       says that the user was sent notifications, it reads them first and says so. When the user
 *       writes {@code slow:} and something, it takes a few seconds over its answer, so that writing
 *       again before the answer is there can be tried; its turn is then ended, and the next one
 *       answers all they wrote in one reply. In a session that replaced another one it reads what
 *       the service has on record of its work, and says that it did.
 *   <li>In the background it reads the events and tells the user about each one, in fixed words,
 *       except those whose data has {@code "silent": true}.
 *   <li>As a main agent it hands on whatever the user writes after {@code task:} to the first of its
 *       workers, each such message of its turn as a task of its own, and tells the user what the
 *       workers report. What a turn that was ended had handed on already, it does not hand on
 *       again. An event whose data has a text
 *       {@code "task"} makes it hand that on by itself, in the background: the task then waits for
 *       the user's confirmation, unless the role may start unasked. When the application hands
 *       work to one of its workers itself, an event or what it scheduled, it takes note and says
 *       nothing. When a worker waits for somebody's approval, it tells the user. When the user
 *       writes while there is news of its tasks, it reads the news first and says so. When the user
 *       writes {@code proactivity:} and a level, it records how forward they want it. Whatever the
 *       user writes after {@code call:} it hands to the last role on its list, which is one of its
 *       tool servers when it has servers whose calls wait for an approval: the call is then made in
 *       a session of its own, and the main agent is free for the user meanwhile.
 *   <li>As a worker it reads the task, or what the application handed it, and reports that it is
 *       done. A worker whose agent has a tool server first calls that server's tool {@code demo}
 *       when the task's words contain "needs approval", so that the wait for a person can be tried.
 *       The agent that makes a main agent's calls to one of its servers always calls it.
 * </ul>
 */
public final class DemoAgent implements FakeBrain {

    /** How the service's notice begins when a turn is not the user's. */
    private static final String UNATTENDED = "[From the service that runs you, not from the user. The user is not here";

    /** What the user writes to have a main agent hand the rest of the line to a worker. */
    private static final String HAND_ON = "task:";

    /** What the user writes to have a main agent hand a call over to the last role on its list. */
    private static final String CALL = "call:";

    /** What the user writes to tell a main agent how much they want to hear from it. */
    private static final String HOW_FORWARD = "proactivity:";

    /** What the user writes to have the agent take its time over the answer. */
    private static final String SLOWLY = "slow:";

    /** How long the agent then takes. */
    private static final long SLOW_MILLIS = 4000;

    /** What the service's note says when the turn before was ended because the user wrote again. */
    private static final String WROTE_AGAIN = "the user wrote again before you had answered";

    /** How every note begins that the service puts before what the user wrote. */
    private static final String NOTE = "[From the service that runs you, not from the user";

    /** How the note begins that recalls what was said before, in a session that replaces another one. */
    private static final String RECALLED = NOTE + ": this conversation continues in a new session";

    /** How that note ends: it has the earlier messages in it, each on a line of its own. */
    private static final String END_OF_RECALLED = "[End of the earlier conversation. The user's new message follows.]\n\n";

    /** What a task says to have a worker with a tool server call it first. */
    private static final String NEEDS_APPROVAL = "needs approval";

    /** The tool that a worker of demo mode calls on its agent's tool server. */
    private static final String DEMO_TOOL = "demo";

    @Override
    public ModelStep next(ModelContext context) {
        String line = context.sessionMetadata().getOrDefault("line", "");
        if (line.startsWith("work:")) {
            return worker(context);
        }
        // A subject's line is always in the background; a conversation's is when the service says so.
        if (!line.startsWith("task:") && !context.userMessage().contains(UNATTENDED)) {
            return inConversation(context);
        }
        ToolOutcome read = context.resultOf(PlatformTools.READ_EVENTS);
        if (context.step() == 0) {
            return ModelStep.of(ModelStep.custom(PlatformTools.READ_EVENTS, "{}"));
        }
        if (read == null) {
            ToolOutcome sent = context.resultOf(PlatformTools.NOTIFY_USER);
            ToolOutcome begun = context.resultOf(PlatformTools.DELEGATE_TASK);
            if (sent == null && begun != null) {
                return ModelStep.say(begun.error() ? "Could not hand that on. " + begun.text()
                        : "Handed on by myself: " + Json.STORED.readTree(begun.text()).path("status").asString() + ".");
            }
            return ModelStep.say(sent == null ? "Nothing to do." : "Notification: " + sent.text());
        }
        JsonNode waiting = Json.STORED.readTree(read.text());
        String ownRole = firstRole(context.agent());
        List<String> worthTelling = new ArrayList<>();
        String toDo = null;
        for (JsonNode event : waiting.path("events")) {
            String task = event.path("data").path("task").asString(null);
            if (ownRole != null && task != null && !task.isBlank()) {
                // Work that the main agent takes up by itself: the first such event of the turn.
                toDo = toDo == null ? task.strip() : toDo;
            } else if (!event.path("data").path("silent").asBoolean(false)) {
                worthTelling.add(event.path("type").asString() + " (" + event.path("subject").asString() + ")");
            }
        }
        List<String> tell = new ArrayList<>();
        if (!worthTelling.isEmpty()) {
            tell.add("[demo] Something happened that you should know about: " + String.join(", ", worthTelling) + ".");
        }
        // A wait that is over by the time the main agent hears of it is nothing to tell the user.
        List<String> movedOn = new ArrayList<>();
        for (JsonNode report : waiting.path("reports")) {
            if (!"waiting".equals(report.path("kind").asString()) && !"assigned".equals(report.path("kind").asString())) {
                movedOn.add(report.path("task_id").asString());
            }
        }
        for (JsonNode report : waiting.path("reports")) {
            String kind = report.path("kind").asString();
            if ("assigned".equals(kind) || "decided".equals(kind)) {
                // The application handed a worker work itself, or somebody decided what a worker waited for. The main
                // agent knows now; the worker's report will follow.
                continue;
            }
            if ("waiting".equals(kind)) {
                if (!movedOn.contains(report.path("task_id").asString())) {
                    tell.add("[demo] Your " + report.path("role").asString() + " worker waits for an approval before it can "
                            + "go on with \"" + report.path("title").asString() + "\".");
                }
                continue;
            }
            tell.add("[demo] Your task \"" + report.path("title").asString() + "\" is back from the "
                    + report.path("role").asString() + ": " + report.path("text").asString());
        }
        List<ModelStep.Block> calls = new ArrayList<>();
        if (!tell.isEmpty()) {
            ObjectNode input = Json.STORED.createObjectNode();
            input.put("text", String.join(" ", tell));
            calls.add(ModelStep.custom(PlatformTools.NOTIFY_USER, input.toString()));
        }
        if (toDo != null) {
            ObjectNode input = Json.STORED.createObjectNode();
            input.put("role", ownRole).put("title", toDo.length() <= 60 ? toDo : toDo.substring(0, 60)).put("instructions", toDo)
                    .put("summary", "[demo] I can do this for you: " + (toDo.length() <= 400 ? toDo : toDo.substring(0, 400)));
            calls.add(ModelStep.custom(PlatformTools.DELEGATE_TASK, input.toString()));
        }
        if (calls.isEmpty()) {
            return ModelStep.say("Nothing the user needs to hear about.");
        }
        return ModelStep.of(calls.toArray(ModelStep.Block[]::new));
    }

    /** A worker's turn: read what the main agent wants, and report that it is done. */
    private static ModelStep worker(ModelContext context) {
        if (context.step() == 0) {
            return ModelStep.of(ModelStep.custom(PlatformTools.READ_EVENTS, "{}"));
        }
        ToolOutcome read = context.resultOf(PlatformTools.READ_EVENTS);
        if (read == null) {
            ToolOutcome called = context.resultOf(DEMO_TOOL);
            if (called != null) {
                return ModelStep.say(called.error() ? "[demo] Not done. The call of " + called.server() + "." + DEMO_TOOL
                        + " was not made: " + called.text() : "[demo] Done. The call of " + called.server() + "." + DEMO_TOOL
                        + " was approved and made.");
            }
            return ModelStep.say("[demo] Nothing more to report.");
        }
        String asked = "";
        String handled = null;
        for (JsonNode message : Json.STORED.readTree(read.text()).path("messages")) {
            if (message.has("event")) {
                // An event that the application handed to this worker itself.
                handled = "I handled the event " + message.path("event").path("type").asString() + " ("
                        + message.path("event").path("subject").asString() + ").";
            } else if (message.has("schedule")) {
                // Something that the application scheduled for this worker, and that is due.
                handled = "It was time for \"" + message.path("schedule").path("name").asString() + "\".";
            } else {
                asked = message.path("text").asString();
                handled = null;
            }
        }
        // The agent behind a main agent's call is there to make it.
        boolean makesCalls = context.agent().metadata().getOrDefault("agent", "").contains(CallRoles.SEPARATOR);
        if (handled == null && !context.agent().mcpServers().isEmpty()
                && (makesCalls || asked.toLowerCase().contains(NEEDS_APPROVAL))) {
            // A call that waits for a person, if the server's calls need an approval.
            ObjectNode input = Json.STORED.createObjectNode();
            input.put("what", asked.length() <= 200 ? asked : asked.substring(0, 200));
            return ModelStep.of(ModelStep.mcp(context.agent().mcpServers().getFirst().name(), DEMO_TOOL, input.toString()));
        }
        return ModelStep.say(handled != null ? "[demo] Done. " + handled : "[demo] Done. You asked for: " + asked);
    }

    // ================================================================ a conversation

    /** What a turn of a conversation has done so far, kept from one step of the script to the next. */
    private static final class Answering {
        private boolean read;
        private boolean acted;
        private String readSays = "";
        private String setSays;
        private final List<String> handed = new ArrayList<>();
        private final List<String> called = new ArrayList<>();
        private final List<String> calledBefore = new ArrayList<>();
        private final List<String> notHanded = new ArrayList<>();
        private final List<String> handedBefore = new ArrayList<>();
        private final Set<String> onRecord = new HashSet<>();
    }

    private final Map<String, Answering> answering = new ConcurrentHashMap<>();

    /**
     * What the turns of a session have handed on since its last turn that was not the next try of one
     * that was ended: the instructions of each task. It is what a model would know from its session.
     */
    private final Map<String, Set<String>> handedOn = new ConcurrentHashMap<>();

    /**
     * A turn of a conversation, in up to three steps: read what the service points to; hand on every
     * {@code task:} of the user and record how forward they want it, all in one step; and answer
     * everything they wrote in one reply.
     */
    private ModelStep inConversation(ModelContext context) {
        String input = context.userMessage();
        List<String> said = said(input);
        if (context.step() == 0) {
            answering.put(context.sessionId(), new Answering());
            if (!input.contains(WROTE_AGAIN)) {
                // A turn of its own, not the next try of one that was ended: what was handed on before it is over and done.
                handedOn.remove(context.sessionId());
            }
            if (said.getLast().regionMatches(true, 0, SLOWLY, 0, SLOWLY.length())) {
                takeTime();
            }
        }
        Answering turn = answering.computeIfAbsent(context.sessionId(), id -> new Answering());
        takeIn(context, turn);
        if (!turn.read && input.contains("Call " + PlatformTools.READ_EVENTS)) {
            turn.read = true;
            return ModelStep.of(ModelStep.custom(PlatformTools.READ_EVENTS, "{}"));
        }
        if (!turn.acted) {
            turn.acted = true;
            List<ModelStep.Block> calls = toDo(context, said, turn);
            if (!calls.isEmpty()) {
                return ModelStep.of(calls.toArray(ModelStep.Block[]::new));
            }
        }
        answering.remove(context.sessionId());
        return ModelStep.say(reply(said, turn));
    }

    /** The calls that the user's messages ask for: one for every {@code task:}, and one for how forward they want the agent. */
    private List<ModelStep.Block> toDo(ModelContext context, List<String> said, Answering turn) {
        String role = firstRole(context.agent());
        String lastRole = lastRole(context.agent());
        boolean setsHowForward = context.agent().customTools().stream()
                .anyMatch(tool -> tool.name().equals(PlatformTools.SET_PROACTIVITY));
        boolean endedBefore = context.userMessage().contains(WROTE_AGAIN);
        List<ModelStep.Block> calls = new ArrayList<>();
        boolean set = false;
        for (String message : said) {
            if (role != null && message.regionMatches(true, 0, HAND_ON, 0, HAND_ON.length())) {
                String what = message.substring(HAND_ON.length()).strip();
                String title = what.length() <= 60 ? what : what.substring(0, 60);
                if (endedBefore && (handedOn.getOrDefault(context.sessionId(), Set.of()).contains(what)
                        || turn.onRecord.contains(title))) {
                    // The turn that was ended had handed it on already: what was done then stands.
                    turn.handedBefore.add(title);
                    continue;
                }
                ObjectNode call = Json.STORED.createObjectNode();
                call.put("role", role).put("title", title).put("instructions", what);
                calls.add(ModelStep.custom(PlatformTools.DELEGATE_TASK, call.toString()));
            } else if (lastRole != null && message.regionMatches(true, 0, CALL, 0, CALL.length())) {
                String what = message.substring(CALL.length()).strip();
                String title = what.length() <= 60 ? what : what.substring(0, 60);
                if (endedBefore && (handedOn.getOrDefault(context.sessionId(), Set.of()).contains(what)
                        || turn.onRecord.contains(title))) {
                    // The turn that was ended had handed the call over already: it waits for its approval as it is.
                    turn.calledBefore.add(title);
                    continue;
                }
                ObjectNode call = Json.STORED.createObjectNode();
                call.put("role", lastRole).put("title", title).put("instructions", what);
                calls.add(ModelStep.custom(PlatformTools.DELEGATE_TASK, call.toString()));
            } else if (setsHowForward && !set && message.regionMatches(true, 0, HOW_FORWARD, 0, HOW_FORWARD.length())) {
                set = true;
                ObjectNode call = Json.STORED.createObjectNode();
                call.put("level", message.substring(HOW_FORWARD.length()).strip().toLowerCase());
                calls.add(ModelStep.custom(PlatformTools.SET_PROACTIVITY, call.toString()));
            }
        }
        return calls;
    }

    /** Notes what the calls of the step before came to. */
    private void takeIn(ModelContext context, Answering turn) {
        ToolOutcome read = context.resultOf(PlatformTools.READ_EVENTS);
        if (read != null) {
            JsonNode since = Json.STORED.readTree(read.text());
            List<String> told = new ArrayList<>();
            since.path("messages").forEach(one -> told.add(one.path("text").asString()));
            // What the main agent's tasks had for it that it had not seen: it answers knowing how they stand.
            List<String> news = new ArrayList<>();
            for (JsonNode report : since.path("reports")) {
                String kind = report.path("kind").asString();
                if ("waiting".equals(kind)) {
                    news.add("the " + report.path("role").asString() + " worker waits for an approval on \""
                            + report.path("title").asString() + "\"");
                } else if (!"assigned".equals(kind) && !"decided".equals(kind)) {
                    news.add("\"" + report.path("title").asString() + "\" is back from the " + report.path("role").asString()
                            + ": " + report.path("text").asString());
                }
            }
            // In a session that replaced another one, the tasks on record are how it knows what it had handed on.
            JsonNode record = since.path("before_this_session");
            record.path("tasks").forEach(task -> turn.onRecord.add(task.path("title").asString()));
            record.path("closed_lately").forEach(task -> turn.onRecord.add(task.path("title").asString()));
            turn.readSays = (told.isEmpty() ? "" : " (Since we last spoke you were told: " + String.join(" / ", told) + ")")
                    + (news.isEmpty() ? "" : " (News of your tasks: " + String.join(" / ", news) + ")")
                    + onRecord(record);
        }
        for (ToolOutcome answer : context.toolResults()) {
            if (!PlatformTools.DELEGATE_TASK.equals(answer.tool())) {
                continue;
            }
            JsonNode asked = context.history().stream()
                    .filter(event -> event instanceof CmaEvent.CustomToolUse call && call.id().equals(answer.toolUseId()))
                    .map(event -> ((CmaEvent.CustomToolUse) event).input()).findFirst().orElseThrow();
            if (answer.error()) {
                String title = asked.path("title").asString("");
                turn.notHanded.add("I could not hand " + (title.isBlank() ? "that" : "\"" + title + "\"") + " on. " + answer.text());
            } else if (asked.path("role").asString("").equals(lastRole(context.agent()))
                    && !asked.path("role").asString("").equals(firstRole(context.agent()))) {
                turn.called.add(asked.path("title").asString());
                handedOn.computeIfAbsent(context.sessionId(), id -> ConcurrentHashMap.newKeySet())
                        .add(asked.path("instructions").asString(""));
            } else {
                turn.handed.add(Json.STORED.readTree(answer.text()).path("task_id").asString());
                handedOn.computeIfAbsent(context.sessionId(), id -> ConcurrentHashMap.newKeySet())
                        .add(asked.path("instructions").asString(""));
            }
        }
        ToolOutcome set = context.resultOf(PlatformTools.SET_PROACTIVITY);
        if (set != null) {
            turn.setSays = set.error() ? "I could not set that. " + set.text() : "[demo] " + set.text();
        }
    }

    /** The one reply of the turn: what it did, or else what the user said, and what it read. */
    private static String reply(List<String> said, Answering turn) {
        List<String> parts = new ArrayList<>();
        int acted = turn.handed.size() + turn.called.size() + turn.calledBefore.size() + turn.notHanded.size()
                + turn.handedBefore.size() + (turn.setSays == null ? 0 : 1);
        if (said.size() > acted) {
            parts.add("You said: " + String.join(" / ", said));
        }
        turn.handedBefore.forEach(title -> parts.add("\"" + title + "\" is with a worker already."));
        if (turn.handed.size() == 1) {
            parts.add("I have handed that to a worker (" + turn.handed.getFirst() + "). I will tell you what comes of it.");
        } else if (turn.handed.size() > 1) {
            parts.add("I have handed " + turn.handed.size() + " things to workers (" + String.join(", ", turn.handed)
                    + "). I will tell you what comes of them.");
        }
        turn.calledBefore.forEach(title -> parts.add("I have asked for \"" + title + "\" already: it waits for an approval."));
        turn.called.forEach(title -> parts.add("I have asked for \"" + title + "\": it waits for an approval, and I will "
                + "tell you what comes of it."));
        parts.addAll(turn.notHanded);
        if (turn.setSays != null) {
            parts.add(turn.setSays);
        }
        return String.join(" ", parts) + turn.readSays;
    }

    /**
     * What the user wrote that this turn answers: the paragraphs of the input after the notes of the
     * service, which stand first. One message when the user wrote once; several when they wrote
     * again before the agent got to answer.
     */
    private static List<String> said(String input) {
        int from = 0;
        if (input.startsWith(RECALLED)) {
            int end = input.indexOf(END_OF_RECALLED);
            from = end < 0 ? 0 : end + END_OF_RECALLED.length();
        }
        while (input.startsWith(NOTE, from)) {
            int end = input.indexOf("]\n\n", from);
            if (end < 0) {
                break;
            }
            from = end + 3;
        }
        List<String> said = new ArrayList<>();
        for (String message : input.substring(from).split("\n\n")) {
            if (!message.isBlank()) {
                said.add(message.strip());
            }
        }
        return said.isEmpty() ? List.of(input.strip()) : said;
    }

    /**
     * What a session that replaced another one says about what the service gave it from its records,
     * so that it shows: the session is new, and still knows of its work.
     */
    private static String onRecord(JsonNode record) {
        if (record.isMissingNode()) {
            return "";
        }
        List<String> known = new ArrayList<>();
        int open = record.path("tasks").size();
        int closed = record.path("closed_lately").size();
        int handled = record.path("in_the_background").size();
        if (open > 0) {
            known.add(open == 1 ? "a task that is open" : open + " tasks that are open");
        }
        if (closed > 0) {
            known.add(closed == 1 ? "a task that was closed lately" : closed + " tasks that were closed lately");
        }
        if (handled > 0) {
            known.add(handled == 1 ? "one thing I handled in the background" : handled + " things I handled in the background");
        }
        return " (This is a new session of mine. From the service's records I know of " + String.join(", ", known) + ".)";
    }

    /** Keeps the answer back for a few seconds, as a model does that thinks about it. */
    private static void takeTime() {
        try {
            Thread.sleep(SLOW_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The first role a main agent can delegate to, as its delegation tool names them; {@code null} for an agent without workers. */
    private static String firstRole(AgentSpec agent) {
        List<String> roles = roles(agent);
        return roles.isEmpty() ? null : roles.getFirst();
    }

    /** The last role a main agent can delegate to: one of its servers, when it hands calls over; {@code null} for an agent without workers. */
    private static String lastRole(AgentSpec agent) {
        List<String> roles = roles(agent);
        return roles.isEmpty() ? null : roles.getLast();
    }

    private static List<String> roles(AgentSpec agent) {
        List<String> roles = new ArrayList<>();
        agent.customTools().stream().filter(tool -> tool.name().equals(PlatformTools.DELEGATE_TASK)).findFirst()
                .ifPresent(tool -> tool.inputSchema().path("properties").path("role").path("enum")
                        .forEach(role -> roles.add(role.asString())));
        return roles;
    }
}
