package dev.agentflow.agent.server.api;

import dev.agentflow.agent.api.ConversationPage;
import dev.agentflow.agent.api.ConversationView;
import dev.agentflow.agent.api.MessageView;
import dev.agentflow.agent.api.RetryResult;
import dev.agentflow.agent.api.StopResult;
import dev.agentflow.agent.server.auth.Caller;
import dev.agentflow.agent.server.chat.Conversations;
import dev.agentflow.agent.server.chat.Messages;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** A user's conversations as a whole: how each stands, stopping a reply, and having undone what the agent reported. */
@RestController
@RequestMapping("/v1/users/{userId}/conversations")
public class ConversationController {

    private final Conversations conversations;
    private final Messages messages;

    public ConversationController(Conversations conversations, Messages messages) {
        this.conversations = conversations;
        this.messages = messages;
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

    /** 202: what had no answer, because a turn failed on it, waits for one again; a turn takes it up a moment later. */
    @PostMapping("/{conversationId}/retry")
    public ResponseEntity<RetryResult> retry(Caller caller, @PathVariable String userId, @PathVariable String conversationId) {
        return ResponseEntity.accepted().body(messages.retry(caller.requireAppOrUser(userId), userId, conversationId));
    }

    /**
     * 202: the request to undo what a notification reported is on record, and shows in the
     * conversation; the agent that sent the notification takes it up a moment later.
     */
    @PostMapping("/{conversationId}/messages/{messageId}/undo")
    public ResponseEntity<MessageView> undo(Caller caller, @PathVariable String userId, @PathVariable String conversationId,
            @PathVariable String messageId) {
        return ResponseEntity.accepted().body(messages.requestUndo(caller.requireAppOrUser(userId), userId, conversationId,
                messageId));
    }

    /** 202: the stop is on record; the turn under way, if any, stops a moment later. */
    @PostMapping("/{conversationId}/stop")
    public ResponseEntity<StopResult> stop(Caller caller, @PathVariable String userId, @PathVariable String conversationId) {
        return ResponseEntity.accepted().body(conversations.stop(caller.requireAppOrUser(userId), userId, conversationId));
    }
}
