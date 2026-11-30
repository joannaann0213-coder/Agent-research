package dev.agentflow.agent.server.bridge;

import dev.agentflow.agent.server.actions.ActionDesk;
import dev.agentflow.agent.server.app.HeldWork;
import dev.agentflow.agent.server.app.Retention;
import dev.agentflow.agent.server.app.Spending;
import dev.agentflow.agent.server.app.UserErasure;
import dev.agentflow.agent.server.tasks.Tasks;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs the sweeps: for turns whose run ended without this service, for tasks that waited too long
 * for the user's confirmation, and for questions asked in passing that nobody answered in time.
 */
@Component
public class SweepLoop {

    private static final int BATCH = 100;

    private final TurnSweeper sweeper;
    private final Tasks tasks;
    private final ActionDesk actions;
    private final UserErasure erasure;
    private final Retention retention;
    private final Spending spending;
    private final HeldWork heldWork;

    public SweepLoop(TurnSweeper sweeper, Tasks tasks, ActionDesk actions, UserErasure erasure, Retention retention,
            Spending spending, HeldWork heldWork) {
        this.sweeper = sweeper;
        this.tasks = tasks;
        this.actions = actions;
        this.erasure = erasure;
        this.retention = retention;
        this.spending = spending;
        this.heldWork = heldWork;
    }

    @Scheduled(fixedDelayString = "${agent.sweep.interval:30s}")
    void tick() {
        sweeper.runOnce();
    }

    @Scheduled(fixedDelayString = "${agent.sweep.interval:30s}")
    void unconfirmedTasks() {
        tasks.closeUnconfirmed(BATCH);
    }

    @Scheduled(fixedDelayString = "${agent.sweep.interval:30s}")
    void unansweredQuestions() {
        actions.expireUnanswered(BATCH);
    }

    @Scheduled(fixedDelayString = "${agent.sweep.interval:30s}")
    void deletedUsers() {
        erasure.runOnce(BATCH);
    }

    @Scheduled(fixedDelayString = "${agent.retention.interval:1h}")
    void oldRecords() {
        retention.runOnce();
        spending.forgetOld();
        heldWork.forgetOld();
    }

    /** What a limit on what users cost has put aside goes on when the day lets it. */
    @Scheduled(fixedDelayString = "${agent.spending.recheck:1m}")
    void workThatWaits() {
        heldWork.releaseDue(BATCH);
    }
}
