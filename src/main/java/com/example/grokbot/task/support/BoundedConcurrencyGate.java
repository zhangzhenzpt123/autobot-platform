package com.example.grokbot.task.support;

import java.util.ArrayDeque;
import java.util.Deque;
import reactor.core.publisher.Mono;
import reactor.core.publisher.MonoSink;

/**
 * Non blocking, FIFO concurrency gate used to bound the number of agent runs executed in parallel
 * ({@code grokbot.agent.max-concurrent-runs}). Waiting acquirers are queued as {@link MonoSink}s
 * instead of blocking a thread, so the event loop is never parked.
 *
 * <p>Usage: {@code acquire().then(work)} and always release exactly once via
 * {@link #release()} guarded by a flag (see {@code TaskDispatchServiceImpl#withGate}).
 */
public final class BoundedConcurrencyGate {

    private final int maxConcurrent;
    private final Deque<MonoSink<Void>> waiters = new ArrayDeque<>();
    private int active;

    public BoundedConcurrencyGate(int maxConcurrent) {
        this.maxConcurrent = Math.max(1, maxConcurrent);
    }

    /** Completes when a permit was granted; cancellation removes the waiter again. */
    public Mono<Void> acquire() {
        return Mono.create(sink -> {
            boolean granted;
            synchronized (this) {
                if (active < maxConcurrent) {
                    active++;
                    granted = true;
                } else {
                    waiters.add(sink);
                    granted = false;
                }
            }
            if (granted) {
                sink.success();
            } else {
                sink.onCancel(() -> removeWaiter(sink));
            }
        });
    }

    /** Releases a permit, handing it directly to the oldest waiter when present. */
    public void release() {
        MonoSink<Void> next;
        synchronized (this) {
            next = waiters.poll();
            if (next == null) {
                active = Math.max(0, active - 1);
            }
        }
        if (next != null) {
            next.success();
        }
    }

    public synchronized int activeCount() {
        return active;
    }

    public synchronized int waitingCount() {
        return waiters.size();
    }

    public int maxConcurrent() {
        return maxConcurrent;
    }

    private synchronized void removeWaiter(MonoSink<Void> sink) {
        waiters.remove(sink);
    }
}