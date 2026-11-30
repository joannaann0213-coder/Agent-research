package dev.agentflow.agent.server.api;

import dev.agentflow.agent.api.UserView;
import dev.agentflow.agent.server.app.UserErasure;
import dev.agentflow.agent.server.auth.Caller;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** An end user of the application: whether the service knows them, and deleting everything about them. */
@RestController
@RequestMapping("/v1/users/{userId}")
public class UserController {

    private final UserErasure erasure;

    public UserController(UserErasure erasure) {
        this.erasure = erasure;
    }

    @GetMapping
    public UserView get(Caller caller, @PathVariable String userId) {
        return erasure.get(caller.requireAppOrUser(userId), userId);
    }

    /** Only the application's back end deletes a user: it is not to be undone. */
    @DeleteMapping
    public ResponseEntity<UserView> delete(Caller caller, @PathVariable String userId) {
        return ResponseEntity.accepted().body(erasure.delete(caller.requireApp(), userId));
    }
}
