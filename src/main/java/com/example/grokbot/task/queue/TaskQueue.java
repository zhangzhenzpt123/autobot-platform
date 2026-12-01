package com.example.grokbot.task.queue;

import reactor.core.publisher.Mono;

/**
 * Durable-ish queue of task ids waiting to be dispatched. The in-memory adapter is the single pod
 * default; the Redis Streams adapter takes over when {@code grokbot.coordination.mode=redis}.
 *
 * <p>The queue only carries task ids: task state is the source of truth, so duplicate deliveries
 * are harmless (the dispatcher claims through a CAS) and a lost delivery is recovered by the
 * recovery service scanning {@code QUEUED} tasks.
 */
public interface TaskQueue {

    /** Appends a task id; duplicates may be ignored. */
    Mono<Void> enqueue(String taskId);

    /** @return the next task id or an empty mono when the queue is empty. */
    Mono<String> dequeue();

    /** Approximate queue length (used by metrics/health checks). */
    Mono<Long> size();

    /** Stable adapter name for logs and diagnostics. */
    String name();
}
