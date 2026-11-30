package dev.agentflow.agent.server;

import static dev.agentflow.agent.cma.fake.ModelStep.custom;
import static dev.agentflow.agent.cma.fake.ModelStep.say;
import static org.assertj.core.api.Assertions.assertThat;

import dev.agentflow.agent.api.AgentJson;
import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.AgentProfileView;
import dev.agentflow.agent.api.CoordinatorConfig;
import dev.agentflow.agent.api.PostMessageRequest;
import dev.agentflow.agent.api.TaskView;
import dev.agentflow.agent.api.WorkerConfig;
import dev.agentflow.agent.cma.fake.ModelContext;
import dev.agentflow.agent.cma.fake.ModelStep;
import dev.agentflow.agent.cma.fake.ToolOutcome;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.TestApi;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * A main agent is one agent in all its conversations with a user. Each conversation keeps its own
 * session, and its replies to itself; what was said in the others, and the tasks begun there, the
 * main agent knows in each.
 */
class MainAgentConversationsIT extends AgentTestBase {

    private static final String NOTICE = "[From the service that runs you, not from the user: since this session last looked, "
            + "the user and you have also talked in your other conversations with them: ";

    private TestApi acme;
    /** What read_events gave the main agent, call by call. */
    private final List<JsonNode> read = new ArrayList<>();
    /** What the other tools answered it, call by call. */
    private final List<String> answers = new ArrayList<>();
    private String lastTask;

    @BeforeEach
    void aMainAgentWithAResearcher() {
        acme = app(ACME);
        acme.put("/v1/agents/research", new AgentProfileRequest("Researcher", null, null, "You look things up.", null, null))
                .as(AgentProfileView.class);
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You look after the user.", null, null,
                null, null, new CoordinatorConfig(List.of(new WorkerConfig("researcher", "research",
                        "Looks things up and reports what it found.")), null))).as(AgentProfileView.class);
        read.clear();
        answers.clear();
        lastTask = null;
        cma.brain(context -> context.sessionMetadata().get("line").startsWith("work:") ? say("Found three.")
                : context.userMessage().contains("The user is not here") ? say("Looked around.") : inConversation(context));
    }

    /**
     * The main agent in a conversation. "research X" hands X to the researcher, "list" lists the open
     * tasks, "close it" closes the last task it delegated; when it is told of its other conversations,
     * it reads what was said there. Anything else it repeats.
     */
    private ModelStep inConversation(ModelContext context) {
        String said = context.userMessage().lines().reduce((first, second) -> second).orElse("");
        if (context.step() == 0) {
            if (said.startsWith("research ")) {
                String what = said.substring("research ".length());
                return ModelStep.of(custom("delegate_task", "{\"role\": \"researcher\", \"title\": \"" + what
                        + "\", \"instructions\": \"Research " + what + "\"}"));
            }
            if (said.equals("list")) {
                return ModelStep.of(custom("list_tasks", "{}"));
            }
            if (said.equals("close it")) {
                return ModelStep.of(custom("close_task", "{\"task_id\": \"" + lastTask + "\", \"reason\": \"not needed\"}"));
            }
            if (context.userMessage().contains("call read_events")) {
                return ModelStep.of(custom("read_events", "{}"));
            }
            return say("You said: " + said);
        }
        ToolOutcome answer = context.toolResults().getFirst();
        if ("read_events".equals(answer.tool())) {
            read.add(AgentJson.mapper().readTree(answer.text()));
            return say("You said: " + said);
        }
        answers.add((answer.error() ? "error: " : "") + answer.text());
        if ("delegate_task".equals(answer.tool()) && !answer.error()) {
            lastTask = AgentJson.mapper().readTree(answer.text()).path("task_id").asString();
            return say("On it.");
        }
        return say(answer.error() ? "That did not work." : "Done.");
    }

    @Test
    void whatWasSaidInAnotherConversation_theMainAgentHearsOfThere_once() {
        says("default", "My flight to Kyoto is on Friday.");
        settle();

        says("trip", "Which hotel then?");
        settle();

        String given = given("trip").getLast();
        assertThat(given).startsWith(NOTICE + "\"default\" (2 messages)").contains("You are the same agent there")
                .endsWith("Which hotel then?");
        assertThat(read).singleElement().satisfies(readThere -> {
            JsonNode said = readThere.path("in_other_conversations");
            assertThat(said).hasSize(2);
            assertThat(said.path(0).path("conversation_id").asString()).isEqualTo("default");
            assertThat(said.path(0).path("from").asString()).isEqualTo("the user");
            assertThat(said.path(0).path("text").asString()).isEqualTo("My flight to Kyoto is on Friday.");
            assertThat(said.path(1).path("from").asString()).isEqualTo("you");
        });

        says("trip", "And the weather?");
        settle();
        assertThat(given("trip").getLast()).as("told once").isEqualTo("And the weather?");

        says("default", "I'll take the early one.");
        settle();
        says("trip", "Anything else?");
        settle();
        assertThat(given("trip").getLast()).startsWith(NOTICE + "\"default\" (2 messages)");
        assertThat(read.getLast().path("in_other_conversations")).as("only what is new").hasSize(2);
        assertThat(given("default")).as("the other way round as well")
                .anyMatch(input -> input.startsWith(NOTICE + "\"trip\" (4 messages)"));
    }

    @Test
    void whatWasSaidLongAgo_isNotBroughtUp() {
        says("default", "My flight to Kyoto is on Friday.");
        settle();
        clock.advance(java.time.Duration.ofDays(8));

        says("trip", "Which hotel then?");
        settle();

        assertThat(given("trip")).containsExactly("Which hotel then?");
    }

    @Test
    void aSessionThatReplacesAnother_hearsOfTheLastWeekAgain() {
        says("default", "My flight to Kyoto is on Friday.");
        settle();
        says("trip", "Which hotel then?");
        settle();
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You look after the user well.", null,
                null, null, null, new CoordinatorConfig(List.of(new WorkerConfig("researcher", "research",
                        "Looks things up and reports what it found.")), null))).as(AgentProfileView.class);

        says("trip", "And the weather?");
        settle();

        assertThat(given("trip").getLast()).as("the new session knows nothing of the other conversation")
                .startsWith(NOTICE + "\"default\" (2 messages)");
    }

    @Test
    void aTaskBegunInOneConversation_isTheMainAgentsInTheOthersToo() {
        says("default", "research hotels in Kyoto");
        settle();
        String task = lastTask;

        says("trip", "list");
        settle();

        JsonNode listed = AgentJson.mapper().readTree(answers.getLast()).path("tasks");
        assertThat(listed).hasSize(1);
        assertThat(listed.path(0).path("task_id").asString()).isEqualTo(task);
        assertThat(listed.path(0).path("conversation_id").asString()).isEqualTo("default");
        assertThat(listed.path(0).path("in_this_conversation").asBoolean(true)).isFalse();

        says("trip", "close it");
        settle();

        assertThat(answers.getLast()).doesNotStartWith("error");
        assertThat(acme.get("/v1/users/u42/tasks/" + task).as(TaskView.class).status()).isEqualTo("closed");
    }

    @Test
    void whatTheUserSaysToAnotherAgent_isNotTheMainAgentsToHearOf() {
        acme.put("/v1/agents/helper", new AgentProfileRequest("Helper", null, null, "You help with orders.", null, null))
                .as(AgentProfileView.class);
        acme.post("/v1/users/u42/messages", new PostMessageRequest(null, "support", "helper", "Where is my parcel?"))
                .as(Object.class);
        settle();

        says("default", "Hello");
        settle();

        assertThat(given("default")).containsExactly("Hello");
    }

    @Test
    void anAgentThatIsNoMainAgent_keepsItsConversationsApart() {
        defaultAgent(acme);
        says("default", "My flight is on Friday.");
        settle();

        says("trip", "Which hotel then?");
        settle();

        assertThat(given("trip")).containsExactly("Which hotel then?");
        assertThat(read).isEmpty();
    }

    private void says(String conversation, String text) {
        acme.post("/v1/users/u42/messages", new PostMessageRequest(null, conversation, null, text)).as(Object.class);
    }

    /** What the sessions of a conversation were given, oldest first. */
    private List<String> given(String conversation) {
        return cma.sessionIds().stream()
                .filter(session -> ("conv:" + conversation).equals(cma.sessionSpec(session).metadata().get("line")))
                .flatMap(session -> cma.userMessages(session).stream()).toList();
    }
}
