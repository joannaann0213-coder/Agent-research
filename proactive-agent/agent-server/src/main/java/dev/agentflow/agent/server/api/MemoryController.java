package dev.agentflow.agent.server.api;

import dev.agentflow.agent.api.MemoryPage;
import dev.agentflow.agent.api.MemoryRequest;
import dev.agentflow.agent.api.MemoryView;
import dev.agentflow.agent.server.auth.Caller;
import dev.agentflow.agent.server.memory.UserMemory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * What the user's agents remember about them, note by note. The user's own client can show it and
 * let the user correct it; the application's back end can do the same for them.
 */
@RestController
@RequestMapping("/v1/users/{userId}/memories")
public class MemoryController {

    private final UserMemory memory;

    public MemoryController(UserMemory memory) {
        this.memory = memory;
    }

    @GetMapping
    public MemoryPage list(Caller caller, @PathVariable String userId, @RequestParam(required = false) String agent) {
        return memory.list(caller.requireAppOrUser(userId), userId, agent);
    }

    @PostMapping
    public ResponseEntity<MemoryView> add(Caller caller, @PathVariable String userId,
            @RequestBody(required = false) MemoryRequest request) {
        String appId = caller.requireAppOrUser(userId);
        if (request == null) {
            throw AgentException.invalid("a request body is required");
        }
        MemoryView added = memory.add(appId, userId, request, by(caller));
        return ResponseEntity.status(HttpStatus.CREATED).eTag(added.sha256()).body(added);
    }

    @GetMapping("/{memoryId}")
    public ResponseEntity<MemoryView> get(Caller caller, @PathVariable String userId, @PathVariable String memoryId) {
        MemoryView found = memory.get(caller.requireAppOrUser(userId), userId, memoryId);
        return ResponseEntity.ok().eTag(found.sha256()).body(found);
    }

    /** With {@code If-Match}, the note is changed only while it still holds what was read. */
    @PutMapping("/{memoryId}")
    public ResponseEntity<MemoryView> change(Caller caller, @PathVariable String userId, @PathVariable String memoryId,
            @RequestHeader(name = "If-Match", required = false) String ifMatch, @RequestBody(required = false) MemoryRequest request) {
        String appId = caller.requireAppOrUser(userId);
        if (request == null) {
            throw AgentException.invalid("a request body is required");
        }
        MemoryView changed = memory.change(appId, userId, memoryId, request, sha256Of(ifMatch), by(caller));
        return ResponseEntity.ok().eTag(changed.sha256()).body(changed);
    }

    @DeleteMapping("/{memoryId}")
    public ResponseEntity<Void> forget(Caller caller, @PathVariable String userId, @PathVariable String memoryId) {
        memory.forget(caller.requireAppOrUser(userId), userId, memoryId, by(caller));
        return ResponseEntity.noContent().build();
    }

    private static String by(Caller caller) {
        return caller.kind() == Caller.Kind.USER ? UserMemory.BY_USER : UserMemory.BY_APP;
    }

    /** The content hash from an {@code If-Match} header: the note's {@code ETag}, quoted or not. */
    static String sha256Of(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            return null;
        }
        String tag = ifMatch.trim();
        if (tag.startsWith("W/")) {
            throw AgentException.invalid("If-Match takes the note's ETag as it was given, not a weak one");
        }
        if (tag.length() >= 2 && tag.startsWith("\"") && tag.endsWith("\"")) {
            tag = tag.substring(1, tag.length() - 1);
        }
        if (!tag.matches("[0-9a-f]{64}")) {
            throw AgentException.invalid("If-Match takes the note's ETag, which is the sha256 of its content");
        }
        return tag;
    }
}
