package dev.agentflow.agent.server.api;

import dev.agentflow.agent.api.AppSpendingView;
import dev.agentflow.agent.api.UpdateSpendingRequest;
import dev.agentflow.agent.api.UserSpendingView;
import dev.agentflow.agent.server.app.Apps;
import dev.agentflow.agent.server.app.Spending;
import dev.agentflow.agent.server.auth.Caller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * What an application's users cost in a day, and what they may cost before their agents stop working
 * on their own initiative. For the application's back end, and for an operator; never for a user's
 * own client.
 */
@RestController
public class SpendingController {

    private final Spending spending;
    private final Apps apps;

    public SpendingController(Spending spending, Apps apps) {
        this.spending = spending;
        this.apps = apps;
    }

    @GetMapping("/v1/spending")
    public AppSpendingView ofApp(Caller caller) {
        return spending.ofApp(caller.requireApp());
    }

    @GetMapping("/v1/users/{userId}/spending")
    public UserSpendingView ofUser(Caller caller, @PathVariable String userId) {
        return spending.ofUser(caller.requireApp(), userId);
    }

    /** Gives the user a limit of their own, or takes it away. */
    @PatchMapping("/v1/users/{userId}/spending")
    public UserSpendingView setUserLimit(Caller caller, @PathVariable String userId, @RequestBody UpdateSpendingRequest request) {
        return spending.setUserLimit(caller.requireApp(), userId, request);
    }

    /** An operator's view of the same. Only an administrator reaches a path under {@code /v1/admin}. */
    @GetMapping("/v1/admin/apps/{appId}/spending")
    public AppSpendingView ofAppForOperator(@PathVariable String appId) {
        return spending.ofApp(apps.get(appId).appId());
    }
}
