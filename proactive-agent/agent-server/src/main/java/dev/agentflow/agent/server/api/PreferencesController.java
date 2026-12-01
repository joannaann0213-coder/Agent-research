package dev.agentflow.agent.server.api;

import dev.agentflow.agent.api.PauseView;
import dev.agentflow.agent.api.PreferencesRequest;
import dev.agentflow.agent.api.PreferencesView;
import dev.agentflow.agent.server.app.HeldWork;
import dev.agentflow.agent.server.app.Pauses;
import dev.agentflow.agent.server.app.Preferences;
import dev.agentflow.agent.server.core.Names;
import dev.agentflow.agent.server.auth.Caller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * What a user wants of their agents: how much they hear from their main agent without having asked,
 * where they are, and the hours in which they want quiet. The user sets these with their own client;
 * the application's back end can set them for the user. And whether the agents' own work for the user
 * rests now, which follows from it and from what the user may cost.
 */
@RestController
@RequestMapping("/v1/users/{userId}")
public class PreferencesController {

    private final Preferences preferences;
    private final Pauses pauses;
    private final HeldWork heldWork;

    public PreferencesController(Preferences preferences, Pauses pauses, HeldWork heldWork) {
        this.preferences = preferences;
        this.pauses = pauses;
        this.heldWork = heldWork;
    }

    /**
     * Whether the agents' own work for the user rests now, why, and how much waits for it. The user's
     * own client is told why only when it is the user's quiet hours: what a user may cost, and agents
     * that had to be slowed down, are the application's business.
     */
    @GetMapping("/pause")
    public PauseView pause(Caller caller, @PathVariable String userId) {
        String appId = caller.requireAppOrUser(userId);
        Names.userId(userId);
        boolean forTheUser = caller.kind() == Caller.Kind.USER;
        long waiting = heldWork.waiting(appId, userId);
        return pauses.of(appId, userId)
                .map(pause -> new PauseView(true, forTheUser && !Pauses.QUIET.equals(pause.reason()) ? null : pause.reason(),
                        pause.until(), waiting))
                .orElse(new PauseView(false, null, null, waiting));
    }

    @GetMapping("/preferences")
    public PreferencesView get(Caller caller, @PathVariable String userId) {
        return preferences.get(caller.requireAppOrUser(userId), userId);
    }

    /**
     * Changes what the body names: a setting that it names as {@code null} is taken away, and one that it
     * leaves out stays as it is.
     */
    @PatchMapping("/preferences")
    public PreferencesView change(Caller caller, @PathVariable String userId, @RequestBody(required = false) JsonNode body) {
        String appId = caller.requireAppOrUser(userId);
        return preferences.change(appId, userId, body, caller.kind() == Caller.Kind.USER ? Preferences.BY_USER : Preferences.BY_APP);
    }

    /**
     * How forward the user wants their main agent, each time: left out, it goes back to the agent's
     * default. Where the user is and their quiet hours are not touched; PATCH changes those.
     */
    @PutMapping("/preferences")
    public PreferencesView set(Caller caller, @PathVariable String userId, @RequestBody(required = false) PreferencesRequest request) {
        String appId = caller.requireAppOrUser(userId);
        if (request == null) {
            throw AgentException.invalid("a request body is required");
        }
        return preferences.set(appId, userId, request.proactivity(),
                caller.kind() == Caller.Kind.USER ? Preferences.BY_USER : Preferences.BY_APP);
    }
}
