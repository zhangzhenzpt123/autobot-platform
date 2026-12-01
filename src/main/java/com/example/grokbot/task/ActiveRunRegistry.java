package com.example.grokbot.task;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;
import org.reactivestreams.Subscription;

/**
 * In-memory registry of the runs currently executing in this JVM: the cancellation handle, the
 * owning task and the framework adapter. It is used by the dispatcher (cancel), the heartbeat
 * (lease loss) and recovery.
 *
 * <p>Cross pod cancellation is best effort by design: a lease is the source of truth in a multi
 * pod deployment and recovery compensates when a pod disappears.
 */
@Component
public class ActiveRunRegistry {

    /** One active run with its runtime subscription (attached once the stream is subscribed). */
    public static final class ActiveRun {

        private final String taskId;
        private final String runId;
        private final String framework;
        private final Instant startedAt;
        private final AtomicReference<Subscription> subscription = new AtomicReference<>();

        ActiveRun(String taskId, String runId, String framework, Instant startedAt) {
            this.taskId = taskId;
            this.runId = runId;
            this.framework = framework;
            this.startedAt = startedAt;
        }

        public String taskId() {
            return taskId;
        }

        public String runId() {
            return runId;
        }

        public String framework() {
            return framework;
        }

        public Instant startedAt() {
            return startedAt;
        }

        void attach(Subscription newSubscription) {
            Subscription previous = subscription.getAndSet(newSubscription);
            if (previous != null && previous != newSubscription) {
                previous.cancel();
            }
        }

        /** Cancels the local reactive chain, if it was already subscribed. */
        public boolean cancel() {
            Subscription current = subscription.getAndSet(null);
            if (current == null) {
                return false;
            }
            current.cancel();
            return true;
        }
    }

    private final ConcurrentHashMap<String, ActiveRun> runs = new ConcurrentHashMap<>();

    public void register(String taskId, String runId, String framework, Instant startedAt) {
        runs.put(runId, new ActiveRun(taskId, runId, framework, startedAt));
    }

    public void attach(String runId, Subscription subscription) {
        ActiveRun run = runs.get(runId);
        if (run != null) {
            run.attach(subscription);
        }
    }

    public Optional<ActiveRun> find(String runId) {
        return Optional.ofNullable(runs.get(runId));
    }

    public List<ActiveRun> findByTask(String taskId) {
        return runs.values().stream().filter(run -> run.taskId().equals(taskId)).toList();
    }

    public List<ActiveRun> all() {
        return List.copyOf(runs.values());
    }

    public boolean cancelLocal(String runId) {
        ActiveRun run = runs.get(runId);
        return run != null && run.cancel();
    }

    public void remove(String runId) {
        runs.remove(runId);
    }

    public int size() {
        return runs.size();
    }
}