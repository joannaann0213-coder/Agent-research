package dev.agentflow.agent.server.bridge;

import dev.agentflow.agent.server.config.AgentProperties;
import dev.agentflow.inbox.api.ClaimRequest;
import dev.agentflow.inbox.api.ClaimedRun;
import dev.agentflow.inbox.api.Lane;
import dev.agentflow.inbox.api.NackRequest;
import dev.agentflow.inbox.client.ApiResult;
import dev.agentflow.inbox.client.InboxClient;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Claims runs from the Event Inbox and hands each to the {@link TurnRunner}. It claims without
 * steering: messages that arrive while a turn runs are not pushed into it; the Inbox gathers them
 * into the line's next run.
 *
 * <p>An instance works on so many turns at once, and a turn holds its place until it ends. A
 * worker's turn on a task may take many minutes. So that such turns can never hold every place, a
 * few of the places take only what users wait for: the Inbox's interactive lane.
 */
@Component
public class TurnWorker {

    private static final Logger log = LoggerFactory.getLogger(TurnWorker.class);

    private final InboxClient inbox;
    private final TurnRunner runner;
    private final dev.agentflow.agent.cma.ManagedAgents cma;
    private final AgentProperties properties;
    private final String workerId;
    private final List<Thread> loops = new ArrayList<>();
    private volatile boolean running;
    private volatile boolean stopping;

    /** A run that this instance works on right now, with the thread that does. */
    private record UnderWay(ClaimedRun run, Thread thread) {
    }

    private final Map<String, UnderWay> underWay = new ConcurrentHashMap<>();

    /** Why a run goes back to the Inbox from an instance that stops, as the Inbox records it. */
    private static final String STOPPING = "the agent service is stopping";

    public TurnWorker(InboxClient inbox, TurnRunner runner, dev.agentflow.agent.cma.ManagedAgents cma, AgentProperties properties) {
        this.inbox = inbox;
        this.runner = runner;
        this.cma = cma;
        this.properties = properties;
        String configured = properties.getWorker().getId();
        this.workerId = configured != null ? configured : "agent-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * Claims one run, if one can be claimed right now, and works on it to its end.
     *
     * @return whether there was a run
     */
    public boolean runOnce() {
        return runOnce(0, false);
    }

    /**
     * The same, as one of the places that are kept for what users wait for: a run of work in the
     * background, a worker's among it, is not taken.
     */
    public boolean runOnceForUsers() {
        return runOnce(0, true);
    }

    private boolean runOnce(long waitMillis, boolean forUsers) {
        ApiResult<ClaimedRun> claimed = inbox.claim(new ClaimRequest(workerId, null, null,
                forUsers ? List.of(Lane.INTERACTIVE) : null, false, waitMillis > 0 ? waitMillis : null));
        if (!claimed.ok()) {
            throw new IllegalStateException("the Inbox refused the claim: " + claimed.status() + " " + claimed.code());
        }
        if (claimed.body() == null) {
            return false;
        }
        ClaimedRun run = claimed.body();
        if (stopping) {
            // This instance is stopping: the run goes back at once, to another instance or the next start. It
            // goes back deferred, which costs it no attempt: the claims of this instance that still wait at the
            // Inbox may each be handed the same run in turn, and that must not use up what is there for failures.
            inbox.nack(run.runId(), NackRequest.deferred(run.epoch(), STOPPING, 0L));
            return true;
        }
        underWay.put(run.runId(), new UnderWay(run, Thread.currentThread()));
        try {
            runner.run(run);
        } finally {
            underWay.remove(run.runId());
        }
        return true;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (!properties.getScheduling().isEnabled()) {
            return;
        }
        running = true;
        int places = properties.getWorker().getConcurrency();
        // Never all of them: work in the background has to find a place too.
        int forUsers = Math.max(0, Math.min(properties.getWorker().getKeptForUsers(), places - 1));
        if (forUsers != properties.getWorker().getKeptForUsers()) {
            log.warn("agent.worker.kept-for-users is {} with agent.worker.concurrency {}; {} is used",
                    properties.getWorker().getKeptForUsers(), places, forUsers);
        }
        for (int i = 0; i < places; i++) {
            boolean kept = i < forUsers;
            loops.add(Thread.ofVirtual().name("turn-worker-" + i).start(() -> loop(kept)));
        }
        log.info("{} turn workers claim from the Inbox as {}, {} of them only what users wait for", loops.size(), workerId,
                forUsers);
    }

    private void loop(boolean forUsers) {
        while (running) {
            if (cma instanceof dev.agentflow.agent.cma.ThrottledManagedAgents throttled && throttled.saturated()) {
                // The platform's limits are reached for now. Taking on more work would only make it wait.
                try {
                    Thread.sleep(500);
                } catch (InterruptedException stop) {
                    return;
                }
                continue;
            }
            try {
                runOnce(properties.getWorker().getClaimWait().toMillis(), forUsers);
            } catch (RuntimeException e) {
                log.warn("claiming from the Inbox failed, trying again shortly: {}", e.toString());
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException stop) {
                    return;
                }
            }
        }
    }

    /**
     * Stops claiming, and leaves nothing behind that would have to wait for a lease to run out.
     *
     * <p>A claim that is under way is let finish rather than cut off: the Inbox would still hand a run
     * to the waiting claim of an instance that is gone. What such a claim brings goes back at once.
     *
     * <p>A turn that is under way is given a moment to end. If it has not by then, its run goes back to
     * the Inbox as well, and the turn is cut short here: another instance, or this one when it has
     * started again, is handed the run at once and goes on with the turn where its session stands. The
     * session went on working in the meantime, so the user's answer is not even late for it. Nothing
     * is done twice by that: it is what a run that is delivered again does anyway.
     */
    @PreDestroy
    void stop() {
        running = false;
        stopping = true;
        long began = System.nanoTime();
        long turnsUntil = began + properties.getWorker().getStopWait().toNanos();
        try {
            while (!underWay.isEmpty() && System.nanoTime() < turnsUntil) {
                Thread.sleep(20);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        handBack();
        long claimsUntil = began + properties.getWorker().getClaimWait().plusSeconds(2).toNanos();
        for (Thread loop : loops) {
            try {
                long left = claimsUntil - System.nanoTime();
                if (left > 0) {
                    loop.join(java.time.Duration.ofNanos(left));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        loops.forEach(Thread::interrupt);
    }

    /** Gives the runs whose turns are under way here back to the Inbox, and cuts those turns short. */
    private void handBack() {
        for (UnderWay turn : List.copyOf(underWay.values())) {
            String runId = turn.run().runId();
            try {
                // Deferred, like everything an instance gives back because it stops: it is not the run that failed.
                ApiResult<?> back = inbox.nack(runId, NackRequest.deferred(turn.run().epoch(), STOPPING, 0L));
                if (back.ok()) {
                    runner.handedBack(runId);
                    log.info("run {}: handed back to the Inbox with its turn under way, because this instance stops; the "
                            + "instance that is handed it goes on with the turn", runId);
                } else {
                    // Its turn ended in this very moment, or its lease is another's by now.
                    log.info("run {}: not handed back, the Inbox answered {} {}", runId, back.status(), back.code());
                }
            } catch (RuntimeException e) {
                log.warn("run {}: could not be handed back to the Inbox, it comes back when its lease runs out: {}", runId,
                        e.toString());
            }
            turn.thread().interrupt();
        }
    }

    /** For tests: what {@link #stop()} does to the claims that follow, without stopping anything. */
    void stopClaiming() {
        stopping = true;
    }
}
