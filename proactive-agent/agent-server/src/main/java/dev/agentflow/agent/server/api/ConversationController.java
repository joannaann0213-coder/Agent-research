package dev.agentflow.agent.server.api;

import dev.agentflow.agent.api.ConversationPage;
import dev.agentflow.agent.api.ConversationView;
import dev.agentflow.agent.api.StopResult;
import dev.agentflow.agent.server.auth.Caller;
import dev.agentflow.agent.server.chat.Conversations;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** A user's conversations as a whole: how each stands, and stopping a reply. */
@RestController
@RequestMapping("/v1/users/{userId}/conversations")
public class ConversationController {

    private final Conversations conversations;

    public ConversationController(Conversations conversations) {
        this.conversations = conversations;
    }

    /** The user's conversations, the one whose state changed last first. */
    @GetMapping
    public ConversationPage list(Caller caller, @PathVariable String userId,
            @RequestParam(name = "limit", defaultValue = "50") int limit) {
        return new ConversationPage(conversations.list(caller.requireAppOrUser(userId), userId, Math.max(1, Math.min(limit, 200))));
    }

    /** How the conversation stands, as its last {@code conversation.updated} update said. */
    @GetMapping("/{conversationId}")
    public ConversationView get(Caller caller, @PathVariable String userId, @PathVariable String conversationId) {
        return conversations.find(caller.requireAppOrUser(userId), userId, conversationId)
                .orElseThrow(() -> AgentException.notFound("the user has no conversation " + conversationId));
    }

    /** 202: the stop is on record; the turn under way, if any, stops a moment later. */
    @PostMapping("/{conversationId}/stop")
    public ResponseEntity<StopResult> stop(Caller caller, @PathVariable String userId, @PathVariable String conversationId) {
        return ResponseEntity.accepted().body(conversations.stop(caller.requireAppOrUser(userId), userId, conversationId));
    }
}
