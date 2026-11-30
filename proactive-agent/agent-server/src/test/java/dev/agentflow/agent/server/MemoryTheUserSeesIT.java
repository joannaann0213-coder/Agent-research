package dev.agentflow.agent.server;

import static dev.agentflow.agent.cma.fake.ModelStep.say;
import static org.assertj.core.api.Assertions.assertThat;

import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.AgentProfileView;
import dev.agentflow.agent.api.MemoryPage;
import dev.agentflow.agent.api.MemoryRequest;
import dev.agentflow.agent.api.MemoryView;
import dev.agentflow.agent.api.PostMessageRequest;
import dev.agentflow.agent.api.SandboxConfig;
import dev.agentflow.agent.api.Update;
import dev.agentflow.agent.api.UpdatePage;
import dev.agentflow.agent.api.WebhookRequest;
import dev.agentflow.agent.cma.CmaException;
import dev.agentflow.agent.cma.fake.FakeManagedAgents;
import dev.agentflow.agent.cma.fake.FakeManagedAgents.Operation;
import dev.agentflow.agent.cma.fake.ModelContext;
import dev.agentflow.agent.cma.fake.ModelStep;
import dev.agentflow.agent.api.AgentJson;
import dev.agentflow.agent.api.WebhookView;
import dev.agentflow.agent.server.config.AgentProperties;
import dev.agentflow.agent.server.delivery.WebhookDispatcher;
import dev.agentflow.agent.server.support.AgentTestBase;
import dev.agentflow.agent.server.support.HookReceiver;
import dev.agentflow.agent.server.support.TestApi;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/**
 * What the user sees of what their agent remembers about them, and changes: the notes the agent
 * wrote, which the user can read, correct, add to and have forgotten. The agent learns of every
 * change at its next turn, and the user's clients are sent every change as it happens, the agent's
 * own included.
 */
class MemoryTheUserSeesIT extends AgentTestBase {

    private static final SandboxConfig SANDBOX = new SandboxConfig(true, false, false, "none", null);
    private static final String NOTICE = "[From the service that runs you, not from the user's message: what you remember "
            + "about the user has changed since this session last looked at it.";

    @Autowired
    private WebhookDispatcher dispatcher;

    @Autowired
    private AgentProperties properties;

    private TestApi acme;
    private TestApi alice;

    @BeforeEach
    void anAgentThatRemembers_andAUserWithTheirOwnClient() {
        acme = app(ACME);
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", SANDBOX, List.of(), null,
                "per_user")).as(AgentProfileView.class);
        alice = user(acme, "u42");
        cma.brain(MemoryTheUserSeesIT::keepsNotes);
    }

    /**
     * Writes a note when told "remember /path: what", removes one when told "forget /path", says
     * what it finds in its notes when asked "what do you know?", and answers anything else.
     */
    private static ModelStep keepsNotes(ModelContext context) {
        String said = context.userMessage().lines().reduce((first, second) -> second).orElse("");
        if (context.step() > 0) {
            return say("Noted.");
        }
        if (said.startsWith("remember ")) {
            String[] note = said.substring("remember ".length()).split(": ", 2);
            return ModelStep.of(ModelStep.write(context.memoryDir() + note[0], note[1]));
        }
        if (said.startsWith("forget ")) {
            return ModelStep.of(ModelStep.remove(context.memoryDir() + said.substring("forget ".length())));
        }
        if (said.equals("condense")) {
            return ModelStep.of(ModelStep.compacted(), ModelStep.text("OK: condense"));
        }
        if (said.equals("what do you know?")) {
            return say(context.memory().isEmpty() ? "nothing" : context.memory().getFirst().files().toString());
        }
        return say("OK: " + said);
    }

    // ================================================================ what the agent notes

    @Test
    void whatTheAgentNotesInAConversation_theUserSees_andTheirClientsAreSentAsItHappens() {
        userSays(alice, "u42", "remember /preferences/food.md: Vegetarian.");
        settle();

        MemoryPage page = alice.get("/v1/users/u42/memories").as(MemoryPage.class);
        assertThat(page.memories()).singleElement().satisfies(note -> {
            assertThat(note.agent()).isEqualTo("default");
            assertThat(note.path()).isEqualTo("/preferences/food.md");
            assertThat(note.content()).isEqualTo("Vegetarian.");
            assertThat(note.memoryId()).startsWith("default.mem_");
            assertThat(note.sha256()).hasSize(64);
            assertThat(note.sizeBytes()).isEqualTo(11);
        });
        JsonNode noted = last(Update.MEMORY_CHANGED);
        assertThat(noted.path("change").asString()).isEqualTo("added");
        assertThat(noted.path("by").asString()).isEqualTo("agent");
        assertThat(noted.path("path").asString()).isEqualTo("/preferences/food.md");
        assertThat(noted.path("conversation_id").asString()).isEqualTo("default");
        assertThat(noted.path("memory_id").asString()).isEqualTo(page.memories().getFirst().memoryId());
        assertThat(types()).as("after the reply, which is not held back for it").containsSubsequence(
                Update.MESSAGE_CREATED, Update.MEMORY_CHANGED);

        userSays(alice, "u42", "thanks");
        settle();
        assertThat(cma.count(Operation.LIST_MEMORY_VERSIONS)).as("a turn that does not touch the memory does not ask")
                .isEqualTo(1);
        assertThat(updatesOf(Update.MEMORY_CHANGED)).as("and what was sent is not sent again").hasSize(1);
    }

    @Test
    void aNoteTheAgentRemovesItself_isForgottenLikeOneTheUserHasForgotten() {
        userSays(alice, "u42", "remember /health.md: Allergic to peanuts.");
        settle();
        String store = storeOf("u42");

        userSays(alice, "u42", "forget /health.md");
        settle();

        assertThat(alice.get("/v1/users/u42/memories").as(MemoryPage.class).memories()).isEmpty();
        assertThat(cma.versionsIn(store)).extracting(FakeManagedAgents.StoredVersion::content).as("nothing of what it said")
                .containsOnlyNulls();
        assertThat(updatesOf(Update.MEMORY_CHANGED)).as("each change once, though the second turn read the first one's again")
                .extracting(update -> update.path("change").asString()).containsExactly("added", "forgotten");
        JsonNode forgotten = last(Update.MEMORY_CHANGED);
        assertThat(forgotten.path("change").asString()).isEqualTo("forgotten");
        assertThat(forgotten.path("by").asString()).isEqualTo("agent");
        assertThat(forgotten.has("path")).as("where it was is not sent").isFalse();
        assertThat(count("SELECT count(*) FROM memory_change WHERE path IS NOT NULL"))
                .as("nor kept: no other session has the memory to be told").isZero();
    }

    // ================================================================ what the user changes

    @Test
    void whatTheUserCorrectsAddsAndForgets_theAgentIsToldAtItsNextTurn_once() {
        userSays(alice, "u42", "remember /preferences/food.md: Vegetarian.");
        settle();
        MemoryView food = alice.get("/v1/users/u42/memories").as(MemoryPage.class).memories().getFirst();
        String url = "/v1/users/u42/memories/" + food.memoryId();

        TestApi.Reply read = alice.get(url);
        assertThat(read.headers().firstValue("ETag")).hasValue("\"" + food.sha256() + "\"");
        TestApi.Reply corrected = alice.send("PUT", url, new MemoryRequest(null, null, "Vegan."), Map.of("If-Match",
                read.headers().firstValue("ETag").orElseThrow()));
        assertThat(corrected.status()).isEqualTo(200);
        assertThat(corrected.as(MemoryView.class).content()).isEqualTo("Vegan.");
        TestApi.Reply stale = alice.send("PUT", url, new MemoryRequest(null, null, "Pescatarian."), Map.of("If-Match",
                "\"" + food.sha256() + "\""));
        assertThat(stale.status()).as("what was read has changed since").isEqualTo(412);
        assertThat(stale.code()).isEqualTo("precondition_failed");
        TestApi.Reply added = alice.post("/v1/users/u42/memories", new MemoryRequest(null, "/preferences/language.md",
                "Prefers Chinese."));
        assertThat(added.status()).isEqualTo(201);
        assertThat(added.headers().firstValue("ETag")).hasValue("\"" + added.as(MemoryView.class).sha256() + "\"");
        acme.post("/v1/users/u42/memories", new MemoryRequest("default", "/family.md", "Two children.")).as(MemoryView.class);

        userSays(alice, "u42", "what do you know?");
        settle();

        String told = givenToTheAgent().getLast();
        assertThat(told).startsWith(NOTICE)
                .contains("The user changed /preferences/food.md and added /preferences/language.md.")
                .contains("The application, for the user, added /family.md.")
                .endsWith("what do you know?");
        assertThat(repliesTo(alice, "u42").getLast()).contains("/family.md=Two children.", "/preferences/food.md=Vegan.",
                "/preferences/language.md=Prefers Chinese.");
        assertThat(updatesOf(Update.MEMORY_CHANGED)).extracting(update -> update.path("by").asString() + " "
                + update.path("change").asString()).containsExactly("agent added", "user changed", "user added", "app added");

        userSays(alice, "u42", "and now?");
        settle();
        assertThat(givenToTheAgent().getLast()).as("told once").isEqualTo("and now?");
    }

    @Test
    void aNoteTheUserForgets_isGone_andTheAgentIsToldNotToGoByIt_evenIfItReadItBefore() {
        userSays(alice, "u42", "remember /health.md: Allergic to peanuts.");
        settle();
        String store = storeOf("u42");
        String id = alice.get("/v1/users/u42/memories").as(MemoryPage.class).memories().getFirst().memoryId();

        assertThat(alice.delete("/v1/users/u42/memories/" + id).status()).isEqualTo(204);

        assertThat(alice.get("/v1/users/u42/memories/" + id).status()).isEqualTo(404);
        assertThat(cma.memoriesIn(store)).isEmpty();
        assertThat(cma.versionsIn(store)).extracting(stored -> stored.version().redacted()).containsOnly(true);
        assertThat(cma.versionsIn(store)).extracting(FakeManagedAgents.StoredVersion::content).containsOnlyNulls();
        assertThat(count("SELECT count(*) FROM memory_change WHERE path IS NOT NULL AND change <> 'forgotten'"))
                .as("what is on record of the note keeps no trace of where it was").isZero();
        assertThat(count("SELECT count(*) FROM memory_change WHERE change = 'forgotten' AND path IS NOT NULL"))
                .as("but the session that has the memory is still to be told where it was").isEqualTo(1);
        assertThat(alice.delete("/v1/users/u42/memories/" + id).status()).as("forgetting again finishes, and does no more")
                .isEqualTo(204);
        assertThat(updatesOf(Update.MEMORY_CHANGED)).extracting(update -> update.path("change").asString())
                .containsExactly("added", "forgotten");

        userSays(alice, "u42", "what do you know?");
        settle();

        assertThat(givenToTheAgent().getLast()).startsWith(NOTICE).contains("The user removed /health.md.")
                .contains("do not go by what a removed note said, even if you read it before");
        assertThat(repliesTo(alice, "u42").getLast()).isEqualTo("{}");
        assertThat(count("SELECT count(*) FROM memory_change WHERE path IS NOT NULL"))
                .as("once told, where it was is cleared").isZero();
        assertThat(alice.delete("/v1/users/u42/memories/default.mem_nothing").status()).isEqualTo(404);
    }

    @Test
    void aNoteThatCameAndWentWhileTheSessionWasAway_isNotMentioned_andWhatTheSessionWroteItselfIsNotToldBack() {
        userSays(alice, "u42", "remember /a.md: One.");
        settle();
        MemoryView passing = acme.post("/v1/users/u42/memories", new MemoryRequest(null, "/passing.md", "Soon gone."))
                .as(MemoryView.class);
        acme.delete("/v1/users/u42/memories/" + passing.memoryId());

        userSays(alice, "u42", "hello");
        settle();

        assertThat(givenToTheAgent().getLast()).as("the session never knew the note, nor wrote /a.md for nothing")
                .isEqualTo("hello");
        assertThat(count("SELECT count(*) FROM memory_change WHERE path IS NOT NULL AND change = 'forgotten'")).isZero();
    }

    @Test
    void whatTheAgentNotesInOneConversation_theOtherConversationIsTold() {
        userSays(alice, "u42", "hello", "other");
        settle();

        userSays(alice, "u42", "remember /home.md: Lives in Berlin.");
        settle();
        userSays(alice, "u42", "what do you know?", "other");
        settle();

        assertThat(cma.userMessages(sessionOf("conv:other")).getLast()).startsWith(NOTICE)
                .contains("You, in another conversation, added /home.md.").endsWith("what do you know?");
        assertThat(repliesTo(alice, "u42").getLast()).isEqualTo("{/home.md=Lives in Berlin.}");
        assertThat(cma.userMessages(sessionOf("conv:default"))).as("the conversation that wrote it is not told")
                .noneMatch(given -> given.startsWith(NOTICE));
    }

    @Test
    void aNoteAddedBeforeTheFirstConversation_isThereFromTheStart_andIsNoChangeToTellOf() {
        acme.post("/v1/users/u42/memories", new MemoryRequest(null, "/name.md", "Jo.")).as(MemoryView.class);

        userSays(alice, "u42", "what do you know?");
        settle();

        assertThat(givenToTheAgent().getLast()).isEqualTo("what do you know?");
        assertThat(repliesTo(alice, "u42")).containsExactly("{/name.md=Jo.}");
        assertThat(cma.memoryStores()).hasSize(1);
    }

    // ================================================================ before the platform condenses a session

    private static final String ASK_TO_NOTE = "[From the service that runs you, not from the user's message: this session "
            + "has grown long, and the platform will soon condense what it holds.";

    @Test
    void aLongSession_isAskedOnceToNoteWhatMatters_andAgainOnceThePlatformHasCondensedIt() {
        cma.usagePerRequest(160_000, 20, 0, 0);
        for (String said : List.of("hello", "still there?", "and now?", "condense", "after that")) {
            userSays(alice, "u42", said);
            settle();
        }

        List<String> given = givenToTheAgent();
        assertThat(given.get(0)).as("it does not hold much yet").isEqualTo("hello");
        assertThat(given.get(1)).startsWith(ASK_TO_NOTE).contains("make sure your notes about the user hold what you should "
                + "keep knowing").endsWith("still there?");
        assertThat(given.get(2)).as("asked once").isEqualTo("and now?");
        assertThat(given.get(3)).isEqualTo("condense");
        assertThat(given.get(4)).as("condensed, and long again").startsWith(ASK_TO_NOTE).endsWith("after that");
    }

    @Test
    void whatTheSessionHoldsCountsWhatWasReadFromTheCache() {
        cma.usagePerRequest(10_000, 20, 140_000, 5_000);
        userSays(alice, "u42", "hello");
        settle();
        userSays(alice, "u42", "still there?");
        settle();

        assertThat(givenToTheAgent().getLast()).as("155,000 in all").startsWith(ASK_TO_NOTE);
    }

    @Test
    void aNewSessionHoldsNothingYet_whatEverTheOneItReplacesHeld() {
        cma.usagePerRequest(160_000, 20, 0, 0);
        userSays(alice, "u42", "hello");
        settle();
        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help more.", SANDBOX, List.of(), null,
                "per_user")).as(AgentProfileView.class);

        userSays(alice, "u42", "in a new session");
        settle();

        assertThat(cma.sessionIds()).hasSize(2);
        assertThat(givenToTheAgent().getLast()).doesNotContain(ASK_TO_NOTE);
    }

    @Test
    void aSessionThatHoldsLittle_orHasNoNotesToWrite_isNotAsked() {
        cma.usagePerRequest(140_000, 20, 9_000, 0);
        userSays(alice, "u42", "hello");
        settle();
        userSays(alice, "u42", "still there?");
        settle();
        assertThat(givenToTheAgent().getLast()).as("what was read from the cache counts too: 149,000").isEqualTo("still there?");

        acme.put("/v1/agents/default", new AgentProfileRequest("Assistant", null, null, "You help.", SANDBOX, List.of(), null,
                "none")).as(AgentProfileView.class);
        cma.usagePerRequest(100_000, 20, 60_000, 0);
        for (String said : List.of("one", "two")) {
            userSays(alice, "u42", said);
            settle();
        }
        assertThat(givenToTheAgent()).as("without a memory, there is nowhere to note it").noneMatch(given -> given.startsWith(ASK_TO_NOTE));
    }

    // ================================================================ whose it is, and what is refused

    @Test
    void theNotesAreTheUsersOwn() {
        userSays(alice, "u42", "remember /a.md: One.");
        settle();
        String id = alice.get("/v1/users/u42/memories").as(MemoryPage.class).memories().getFirst().memoryId();
        TestApi bob = user(acme, "u43");

        assertThat(bob.get("/v1/users/u42/memories").status()).isEqualTo(403);
        assertThat(bob.get("/v1/users/u43/memories/" + id).status()).as("not under another user").isEqualTo(404);
        assertThat(bob.delete("/v1/users/u43/memories/" + id).status()).isEqualTo(404);
        assertThat(bob.get("/v1/users/u43/memories").as(MemoryPage.class).memories()).isEmpty();
        assertThat(acme.get("/v1/users/u42/memories?agent=default").as(MemoryPage.class).memories()).hasSize(1);
        assertThat(acme.get("/v1/users/u42/memories?agent=other").as(MemoryPage.class).memories()).isEmpty();
        assertThat(alice.get("/v1/users/u42/memories/" + id).as(MemoryView.class).content()).isEqualTo("One.");
    }

    @Test
    void aNoteNeedsAnAgentThatRemembers_aPathLikeAFile_andSomethingToSay() {
        acme.put("/v1/agents/forgetful", new AgentProfileRequest("Forgetful", null, null, "You help.", SANDBOX, List.of(), null,
                "none")).as(AgentProfileView.class);

        assertThat(acme.post("/v1/users/u42/memories", new MemoryRequest("forgetful", "/a.md", "One.")).status())
                .isEqualTo(409);
        assertThat(acme.post("/v1/users/u42/memories", new MemoryRequest("nobody", "/a.md", "One.")).status()).isEqualTo(404);
        for (String path : List.of("a.md", "/", "/a/", "/../a.md", "//a.md", "/a\nb.md", "/a/b/c/d/e/f/g/h/i.md")) {
            assertThat(acme.post("/v1/users/u42/memories", new MemoryRequest(null, path, "One.")).status()).as(path)
                    .isEqualTo(400);
        }
        assertThat(acme.post("/v1/users/u42/memories", new MemoryRequest(null, "/a.md", " ")).status()).isEqualTo(400);
        assertThat(acme.post("/v1/users/u42/memories", new MemoryRequest(null, "/a.md", "x".repeat(100 * 1024 + 1))).status())
                .isEqualTo(413);
        MemoryView one = acme.post("/v1/users/u42/memories", new MemoryRequest(null, "/a.md", "One.")).as(MemoryView.class);
        TestApi.Reply taken = acme.post("/v1/users/u42/memories", new MemoryRequest(null, "/a.md", "Two."));
        assertThat(taken.status()).isEqualTo(409);
        assertThat(taken.body().path("detail").asString()).contains("another note is at that path");
        String url = "/v1/users/u42/memories/" + one.memoryId();
        assertThat(acme.put(url, new MemoryRequest("forgetful", null, "Two.")).status()).as("a note stays with its agent")
                .isEqualTo(400);
        assertThat(acme.put(url, new MemoryRequest(null, null, null)).status()).isEqualTo(400);
        assertThat(acme.send("PUT", url, new MemoryRequest(null, null, "Two."), Map.of("If-Match", "W/\"" + one.sha256() + "\""))
                .status()).isEqualTo(400);
        MemoryView moved = acme.put(url, new MemoryRequest(null, "/b.md", null)).as(MemoryView.class);
        assertThat(moved.path()).isEqualTo("/b.md");
        assertThat(moved.content()).isEqualTo("One.");
        acme.post("/v1/users/u42/memories", new MemoryRequest(null, "/c.md", "Three.")).as(MemoryView.class);
        assertThat(acme.put(url, new MemoryRequest(null, "/c.md", null)).status()).as("onto another note").isEqualTo(409);
        assertThat(acme.put(url, new MemoryRequest(null, null, "x".repeat(100 * 1024 + 1))).status()).isEqualTo(413);
        assertThat(acme.put("/v1/users/u42/memories/default.mem_nothing", new MemoryRequest(null, null, "Two.")).status())
                .isEqualTo(404);
        assertThat(acme.get("/v1/users/u42/memories/nonsense").status()).isEqualTo(404);
        assertThat(acme.get("/v1/users/u42/memories/default.mem_nothing").status()).isEqualTo(404);
    }

    @Test
    void whileThePlatformIsAway_theNotesCannotBeReadOrChanged_andTheCallerIsToldToTryAgain() {
        MemoryView one = acme.post("/v1/users/u42/memories", new MemoryRequest(null, "/a.md", "One.")).as(MemoryView.class);
        String url = "/v1/users/u42/memories/" + one.memoryId();

        cma.failNext(Operation.LIST_MEMORIES, CmaException.overloaded());
        assertThat(alice.get("/v1/users/u42/memories").status()).isEqualTo(503);
        cma.failNext(Operation.CREATE_MEMORY, CmaException.overloaded());
        assertThat(alice.post("/v1/users/u42/memories", new MemoryRequest(null, "/b.md", "Two.")).status()).isEqualTo(503);
        cma.failNext(Operation.GET_MEMORY, CmaException.overloaded());
        assertThat(alice.get(url).status()).isEqualTo(503);
        cma.failNext(Operation.UPDATE_MEMORY, CmaException.overloaded());
        assertThat(alice.put(url, new MemoryRequest(null, null, "Two.")).status()).isEqualTo(503);
        cma.failNext(Operation.DELETE_MEMORY, CmaException.overloaded());
        assertThat(alice.delete(url).status()).isEqualTo(503);

        assertThat(alice.get("/v1/users/u42/memories").as(MemoryPage.class).memories()).extracting(MemoryView::path, MemoryView::content)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("/a.md", "One."));
        assertThat(updatesOf(Update.MEMORY_CHANGED)).as("nothing that did not happen is told").hasSize(1);
    }

    @Test
    void theApplicationsWebhookCanBeSentTheChanges_andOnlyThem() {
        properties.getWebhooks().setAllowPrivateNetworks(true);
        properties.getWebhooks().setAllowPlainHttp(true);
        try (HookReceiver receiver = new HookReceiver()) {
            acme.put("/v1/webhook", new WebhookRequest(receiver.url("/"), List.of(Update.MEMORY_CHANGED), null, null))
                    .as(WebhookView.class);
            userSays(alice, "u42", "remember /a.md: One.");
            settle();
            dispatcher.runOnce();

            assertThat(receiver.deliveries()).extracting(delivery -> {
                Update update = AgentJson.mapper().readValue(delivery.body(), Update.class);
                return update.type() + " " + update.data().path("change").asString() + " by " + update.data().path("by").asString();
            }).containsExactly("memory.changed added by agent");
        } finally {
            properties.getWebhooks().setAllowPrivateNetworks(false);
            properties.getWebhooks().setAllowPlainHttp(false);
        }
    }

    // ================================================================ helpers

    /** The user writes in another conversation than {@code default}. */
    private void userSays(TestApi caller, String userId, String text, String conversation) {
        caller.post("/v1/users/" + userId + "/messages", new PostMessageRequest(null, conversation, null, text)).as(Object.class);
    }

    /** The newest session of a line. */
    private String sessionOf(String line) {
        return cma.sessionIds().stream().filter(session -> line.equals(cma.sessionSpec(session).metadata().get("line")))
                .reduce((first, second) -> second).orElseThrow();
    }

    private String storeOf(String userId) {
        return jdbc.sql("SELECT cma_memory_store_id FROM memory_store WHERE user_id = :userId").param("userId", userId)
                .query(String.class).single();
    }

    private List<Update> updates() {
        return acme.get("/v1/users/u42/updates?after=0&limit=500").as(UpdatePage.class).updates();
    }

    private List<String> types() {
        return updates().stream().map(Update::type).toList();
    }

    private List<JsonNode> updatesOf(String type) {
        return alice.get("/v1/users/u42/updates?after=0&limit=500").as(UpdatePage.class).updates().stream()
                .filter(update -> update.type().equals(type)).map(Update::data).toList();
    }

    private JsonNode last(String type) {
        return updatesOf(type).getLast();
    }
}
