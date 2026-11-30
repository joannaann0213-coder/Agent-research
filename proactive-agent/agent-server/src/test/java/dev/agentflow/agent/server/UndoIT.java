package dev.agentflow.agent.server;

import static dev.agentflow.agent.cma.fake.ModelStep.custom;
import static dev.agentflow.agent.cma.fake.ModelStep.mcp;
import static dev.agentflow.agent.cma.fake.ModelStep.say;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.agentflow.agent.api.AgentJson;
import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.AgentProfileView;
import dev.agentflow.agent.api.ConversationView;
import dev.agentflow.agent.api.CoordinatorConfig;
import dev.agentflow.agent.api.McpServerConfig;
import dev.agentflow.agent.api.MessageView;
import dev.agentflow.agent.api.PostEventRequest;
import dev.agentflow.agent.api.StopResult;
import dev.agentflow.agent.api.WorkerConfig;
import dev.agentflow.agent.cma.fake.FakeManagedAgents;
import dev.agentflow.agent.cma.fake.ModelContext;
import dev.agentflow.agent.cma.fake.ModelStep;
import dev.agentflow.agent.cma.fake.ToolOutcome;
import dev.agentflow.agent.server.bridge.TurnHooks.Point;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.EmbeddedInbox;
import dev.agentflow.agent.server.support.SimulatedCrash;
import dev.agentflow.agent.server.support.TestApi;
import dev.agentflow.inbox.server.sweep.SuspendSweeper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The undo button. What an agent did on its own initiative and can be undone, it reports with a
 * notification that the user can have undone with one press: the session that did the work undoes
 * it, as work the user asked for, and tells them how it went.
 */
class UndoIT extends AgentTestBase {

    private static final String MAIL = "https://mcp.mail.example/mcp";
    /** A mail server whose calls run without asking; archiving can be undone, nothing else. */
    private static final McpServerConfig MAILBOX = new McpServerConfig("mail", MAIL, "always_allow", "user", List.of("archive_email"));
    private static final String ARCHIVED = "I archived the newsletter from Shop.";
    private static final String MOVED_BACK = "I moved the newsletter back to your inbox.";

    private TestApi acme;
    /** What read_events gave the agent, call by call. */
    private final List<JsonNode> read = new ArrayList<>();
    /** What notify_user answered, call by call. */
    private final List<String> notified = new ArrayList<>();

    @BeforeEach
    void anApplication() {
        acme = app(ACME);
        read.clear();
        notified.clear();
        cma.brain(this::play);
    }

    /**
     * In the background the event says what to do: "archive" archives an email and reports it as
     * something that can be undone, "tell" only tells the user something, "tell oddly" does so with
     * an undoable that is no boolean. Asked to undo, the agent moves the email back, which is a tool
     * that cannot be undone itself, and tells the user. In a conversation it reads what it is told
     * to read, and repeats what the user said.
     */
    private ModelStep play(ModelContext context) {
        String input = context.userMessage();
        if (context.step() == 0) {
            if (input.contains("With the undo button")) {
                return ModelStep.of(mcp("mail", "unarchive_email", "{\"id\": \"m-1\"}"));
            }
            if (input.contains("Call read_events")) {
                return ModelStep.of(custom("read_events", "{}"));
            }
            return say("You said: " + input.lines().reduce((first, second) -> second).orElse(""));
        }
        ToolOutcome result = context.toolResults().getFirst();
        return switch (result.tool()) {
            case "read_events" -> {
                JsonNode events = AgentJson.mapper().readTree(result.text());
                read.add(events);
                yield switch (events.path("events").path(0).path("data").path("do").asString("")) {
                    case "archive" -> ModelStep.of(mcp("mail", "archive_email", "{\"id\": \"m-1\"}"));
                    case "tell" -> ModelStep.of(custom("notify_user", "{\"text\": \"Your parcel has shipped.\"}"));
                    case "tell oddly" -> ModelStep.of(custom("notify_user",
                            "{\"text\": \"Your parcel has shipped.\", \"undoable\": \"yes\"}"));
                    default -> say("Seen.");
                };
            }
            case "archive_email" -> ModelStep.of(custom("notify_user", "{\"text\": \"" + ARCHIVED + "\", \"undoable\": true}"));
            case "unarchive_email" -> ModelStep.of(custom("notify_user", "{\"text\": \"" + MOVED_BACK + "\"}"));
            default -> {
                notified.add((result.error() ? "error: " : "") + result.text());
                yield say("Done.");
            }
        };
    }

    private void anAgentWithAMailbox() {
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", null, List.of(MAILBOX)))
                .as(AgentProfileView.class);
    }

    private void aMainAgentWithAMailbox() {
        acme.put("/v1/agents/research", new AgentProfileRequest("Researcher", null, null, "You look things up.", null, null))
                .as(AgentProfileView.class);
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You look after the user.", null,
                List.of(MAILBOX), null, null, new CoordinatorConfig(List.of(new WorkerConfig("researcher", "research",
                        "Looks things up.")), null))).as(AgentProfileView.class);
    }

    /** Settles until nothing more is under way. */
    private void untilQuiet() {
        for (int settled = settle(); settled > 0; settled = settle()) {
            // again
        }
    }

    private void event(String what, String subject) {
        acme.post("/v1/users/u42/events", new PostEventRequest(null, "mail.due", subject, null, null,
                AgentJson.mapper().readTree("{\"do\": \"" + what + "\"}"), null)).as(Object.class);
    }

    private MessageView notification(String text) {
        return messagesOf(acme, "u42").stream().filter(message -> message.text().equals(text)).findFirst().orElseThrow();
    }

    private MessageView ofKind(String kind) {
        return messagesOf(acme, "u42").stream().filter(message -> message.kind().equals(kind)).findFirst().orElseThrow();
    }

    private static String undo(MessageView message) {
        return "/v1/users/u42/conversations/" + message.conversationId() + "/messages/" + message.messageId() + "/undo";
    }

    private boolean asked(String text) {
        return jdbc.sql("SELECT asked FROM message WHERE text = :text").param("text", text).query(Boolean.class).single();
    }

    @Test
    void whatCanBeUndone_isReportedWithAnUndo_whichTheSessionThatDidItCarriesOut_asWorkTheUserAskedFor() {
        anAgentWithAMailbox();
        event("archive", "inbox-cleanup");
        settle();
        MessageView archived = notification(ARCHIVED);
        assertThat(archived.undo()).isEqualTo("available");

        TestApi.Reply pressed = user(acme, "u42").post(undo(archived), null);

        assertThat(pressed.status()).isEqualTo(202);
        MessageView request = pressed.as(MessageView.class);
        assertThat(request.role()).isEqualTo("user");
        assertThat(request.kind()).isEqualTo("undo");
        assertThat(request.undoes()).isEqualTo(archived.messageId());
        assertThat(request.conversationId()).isEqualTo("default");
        assertThat(request.text()).isEqualTo("Undo: \"" + ARCHIVED + "\"");
        assertThat(notification(ARCHIVED).undo()).isEqualTo("requested");
        assertThat(messagesOf(acme, "u42")).last().isEqualTo(request);

        assertThat(settle()).isEqualTo(1);

        assertThat(cma.executions()).extracting(FakeManagedAgents.Execution::tool).containsExactly("archive_email", "unarchive_email");
        assertThat(cma.sessionIds()).as("the session that archived it moves it back").singleElement()
                .satisfies(session -> assertThat(cma.userMessages(session).getLast())
                        .contains("With the undo button of a notification you sent them, the user asks you to undo what it "
                                + "reported. The notification said: \"" + ARCHIVED + "\""));
        MessageView told = notification(MOVED_BACK);
        assertThat(told.kind()).isEqualTo("notification");
        assertThat(told.undo()).isNull();
        assertThat(asked(MOVED_BACK)).as("what the user asked for").isTrue();
        assertThat(asked(ARCHIVED)).isFalse();
        assertThat(count("SELECT count(*) FROM action")).as("moving it back cannot be undone, and runs for the user").isZero();
    }

    @Test
    void pressingUndoAgain_changesNothing() {
        anAgentWithAMailbox();
        event("archive", "inbox-cleanup");
        settle();
        MessageView archived = notification(ARCHIVED);

        MessageView first = acme.post(undo(archived), null).as(MessageView.class);
        MessageView second = acme.post(undo(archived), null).as(MessageView.class);
        settle();
        MessageView third = acme.post(undo(archived), null).as(MessageView.class);

        assertThat(second).isEqualTo(first);
        assertThat(third).isEqualTo(first);
        assertThat(settle()).isZero();
        assertThat(count("SELECT count(*) FROM message WHERE kind = 'undo'")).isEqualTo(1);
        assertThat(cma.executions()).extracting(FakeManagedAgents.Execution::tool).containsExactly("archive_email", "unarchive_email");
    }

    @Test
    void onlyWhatANotificationOffersToUndo_canBeUndone() {
        anAgentWithAMailbox();
        event("tell", "parcel-1");
        settle();
        userSays(acme, "u42", "hello");
        settle();

        MessageView told = notification("Your parcel has shipped.");
        assertThat(told.undo()).isNull();
        assertThat(acme.post(undo(told), null).status()).isEqualTo(409);
        assertThat(acme.post(undo(ofKind("reply")), null).code()).isEqualTo("conflict");
        assertThat(acme.post(undo(notification("hello")), null).status()).isEqualTo(409);
        assertThat(acme.post("/v1/users/u42/conversations/default/messages/nothing-like-it/undo", null).status()).isEqualTo(404);
        assertThat(acme.post("/v1/users/u42/conversations/elsewhere/messages/" + told.messageId() + "/undo", null).status())
                .isEqualTo(404);
        assertThat(acme.post("/v1/users/nobody/conversations/default/messages/" + told.messageId() + "/undo", null).status())
                .isEqualTo(404);
        assertThat(acme.post("/v1/users/u42/conversations/-default/messages/" + told.messageId() + "/undo", null).status())
                .isEqualTo(400);
        assertThat(user(acme, "u7").post(undo(told), null).status()).as("another user's").isEqualTo(403);
        assertThat(count("SELECT count(*) FROM message WHERE kind = 'undo'")).isZero();

        event("tell oddly", "parcel-2");
        settle();
        assertThat(notified).last().isEqualTo("error: Not sent: undoable is true or false.");
    }

    @Test
    void aMainAgent_undoesInTheSessionItServesTheUserIn_andTheConversationWaitsForNoReply() {
        aMainAgentWithAMailbox();
        event("archive", "inbox-cleanup");
        settle();
        MessageView archived = notification(ARCHIVED);

        acme.post(undo(archived), null).as(MessageView.class);

        assertThat(acme.get("/v1/users/u42/conversations/default").as(ConversationView.class).status()).isEqualTo("idle");
        assertThat(acme.post("/v1/users/u42/conversations/default/stop", null).as(StopResult.class).inProgress())
                .as("no reply is under way, and the undo is work in the background, which a stop leaves alone").isFalse();
        assertThat(settle()).isEqualTo(1);
        assertThat(cma.sessionIds()).singleElement().satisfies(session -> {
            assertThat(cma.sessionSpec(session).metadata().get("line")).isEqualTo("conv:default");
            assertThat(cma.userMessages(session).getLast()).contains("The notification said: \"" + ARCHIVED + "\"");
        });
        assertThat(cma.executions()).extracting(FakeManagedAgents.Execution::tool).containsExactly("archive_email", "unarchive_email");
        assertThat(asked(MOVED_BACK)).isTrue();
        assertThat(acme.get("/v1/users/u42/conversations/default").as(ConversationView.class).status()).isEqualTo("idle");
    }

    @Test
    void anUndoThatGivesWayToTheUsersMessage_isStillCarriedOutWhenItComesBack() {
        aMainAgentWithAMailbox();
        event("archive", "inbox-cleanup");
        settle();
        acme.post(undo(notification(ARCHIVED)), null).as(MessageView.class);
        deliver();
        // The user writes while the main agent is about to move the email back.
        hooks.once(Point.INPUT_RECORDED, run -> userSays(acme, "u42", "hello"));

        assertThat(worker.runOnce()).isTrue();
        assertThat(runs()).last().isEqualTo("suspended attempt 1");
        untilQuiet();
        clock.advance(Duration.ofSeconds(5));
        assertThat(EmbeddedInbox.bean(SuspendSweeper.class).runOnce()).isEqualTo(1);
        untilQuiet();

        assertThat(repliesTo(acme, "u42")).containsExactly(ARCHIVED, "You said: hello", MOVED_BACK);
        assertThat(cma.executions()).extracting(FakeManagedAgents.Execution::tool).containsExactly("archive_email", "unarchive_email");
        assertThat(asked(MOVED_BACK)).isTrue();
    }

    @Test
    void anUndoAndAMessageAtOnce_areBothTakenUp() {
        aMainAgentWithAMailbox();
        event("archive", "inbox-cleanup");
        settle();

        acme.post(undo(notification(ARCHIVED)), null).as(MessageView.class);
        userSays(acme, "u42", "hello");
        untilQuiet();

        assertThat(repliesTo(acme, "u42")).containsExactly(ARCHIVED, "You said: hello", MOVED_BACK);
        assertThat(givenToTheAgent()).as("the reply answers what the user wrote, not their request to undo")
                .contains("hello").noneMatch(input -> input.startsWith("Undo:") || input.contains("\nUndo:"));
        assertThat(cma.executions()).extracting(FakeManagedAgents.Execution::tool).containsExactly("archive_email", "unarchive_email");
    }

    @Test
    void theConversation_learnsWhatTheUserAskedToHaveUndoneInTheBackground() {
        anAgentWithAMailbox();
        event("archive", "inbox-cleanup");
        settle();
        acme.post(undo(notification(ARCHIVED)), null).as(MessageView.class);
        settle();

        userSays(acme, "u42", "anything new?");
        settle();

        assertThat(read).last().satisfies(conversation -> assertThat(conversation.path("messages"))
                .extracting(message -> message.path("from").asString() + " / " + message.path("kind").asString() + " / "
                        + message.path("text").asString())
                .containsExactly("you, in the background / notification / " + ARCHIVED,
                        "the user / request_to_undo / Undo: \"" + ARCHIVED + "\"",
                        "you, in the background / notification / " + MOVED_BACK));
    }

    @Test
    void anUndoThatIsDeliveredAgain_isStillWhatTheUserAskedFor() {
        anAgentWithAMailbox();
        event("archive", "inbox-cleanup");
        settle();
        acme.post(undo(notification(ARCHIVED)), null).as(MessageView.class);
        deliver();
        hooks.crashAt(Point.INPUT_RECORDED);

        assertThatThrownBy(() -> worker.runOnce()).isInstanceOf(SimulatedCrash.class);
        leaseRunsOut();
        assertThat(worker.runOnce()).isTrue();

        assertThat(cma.executions()).extracting(FakeManagedAgents.Execution::tool).containsExactly("archive_email", "unarchive_email");
        assertThat(notification(MOVED_BACK).kind()).isEqualTo("notification");
        assertThat(asked(MOVED_BACK)).isTrue();
        assertThat(count("SELECT count(*) FROM action")).isZero();
    }
}
