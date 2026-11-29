package dev.agentflow.agent.server.bridge;

import dev.agentflow.agent.api.Update;
import dev.agentflow.agent.server.actions.Actions;
import dev.agentflow.agent.server.app.Users;
import dev.agentflow.agent.server.chat.Conversations;
import dev.agentflow.agent.server.chat.Messages;
import dev.agentflow.agent.server.delivery.Outbound;
import dev.agentflow.agent.server.bridge.Turns.Turn;
import dev.agentflow.agent.server.config.AgentProperties;
import dev.agentflow.agent.server.tasks.Tasks;
import dev.agentflow.agent.server.time.AgentClock;
import dev.agentflow.inbox.api.RunStatus;
import dev.agentflow.inbox.api.RunView;
import dev.agentflow.inbox.client.ApiResult;
import dev.agentflow.inbox.client.InboxClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Closes the turns of runs that ended in the Event Inbox without this service ending them: runs
 * that used up their attempts, or that an operator took out.
 *
 * <p>A turn normally ends together with its run, because the worker that ends the one tells the
 * Inbox to end the other. When every worker of a run died, or kept failing, the Inbox ends the run
 * on its own, and its turn would stay open for ever. The session that such a turn leaves behind
 * needs no cleaning up here: the line's next turn brings it to rest before it uses it.
 */
@Component
public class TurnSweeper {

    private static final Logger log = LoggerFactory.getLogger(TurnSweeper.class);

    private static final int BATCH = 100;

    private final Turns turns;
    private final Actions actions;
    private final Users users;
    private final Outbound outbound;
    private final Tasks tasks;
    private final Conversations conversations;
    private final Messages messages;
    private final TransactionTemplate tx;
    private final InboxClient inbox;
    private final AgentClock clock;
    private final AgentProperties.Sweep config;

    public TurnSweeper(Turns turns, Actions actions, Users users, Outbound outbound, Tasks tasks, Conversations conversations,
            Messages messages, TransactionTemplate tx, InboxClient inbox, AgentClock clock, AgentProperties properties) {
        this.turns = turns;
        this.conversations = conversations;
        this.messages = messages;
        this.actions = actions;
        this.users = users;
        this.outbound = outbound;
        this.tasks = tasks;
        this.tx = tx;
        this.inbox = inbox;
        this.clock = clock;
        this.config = properties.getSweep();
    }

    /**
     * One pass over the open turns that nobody has touched for a while.
     *
     * @return how many turns were closed
     */
    public int runOnce() {
        int closed = 0;
        for (Turn turn : turns.openAndUntouchedSince(clock.now().minus(config.getGrace()), BATCH)) {
            ApiResult<RunView> run = inbox.getRun(turn.runId());
            String ended = run.ok() ? endOf(run.body())
                    : run.status() == 404 ? "the Inbox does not know the run" : null;
            if (ended == null) {
                // The run is still open, or the Inbox could not say. Look again after another while.
                turns.touch(turn.runId());
            } else if (Boolean.TRUE.equals(tx.execute(status -> {
                users.lock(turn.appId(), turn.userId());
                if (!turns.abandon(turn.runId(), ended)) {
                    return false;
                }
                actions.withdrawOfRun(turn.runId(), "the turn that waited for this ended");
                outbound.record(turn.appId(), turn.userId(), Update.RUN_FAILED, Outbound.failure(turn.runId(), turn.mergeKey(), ended));
                // A worker's turn that ended like this reports nothing: its main agent is told instead.
                tasks.turnFailed(turn.appId(), turn.userId(), turn.mergeKey(), turn.runId(), ended);
                // What the user had written for that turn has no answer: it is answered with what they write next.
                messages.failedWith(turn.appId(), turn.userId(), turn.runId());
                conversations.changedOn(turn.appId(), turn.userId(), turn.mergeKey());
                return true;
            }))) {
                log.warn("turn of run {} closed: {}", turn.runId(), ended);
                closed++;
            }
        }
        return closed;
    }

    /** Why the run is over, or {@code null} when it is not. */
    private static String endOf(RunView run) {
        RunStatus status = RunStatus.fromWire(run.status());
        if (status.isOpen()) {
            return null;
        }
        String reason = "the run ended in the Inbox as " + run.status();
        if (run.endReason() != null) {
            reason += " (" + run.endReason() + ")";
        }
        return run.lastError() == null ? reason : reason + ": " + run.lastError();
    }
}
