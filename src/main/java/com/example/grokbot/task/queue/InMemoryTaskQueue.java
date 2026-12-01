package com.example.grokbot.task.queue;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Single pod queue adapter (default). The dedupe set keeps a task id from being enqueued twice
 * while it is waiting; the set entry is dropped on dequeue.
 */
@Component
@ConditionalOnProperty(prefix = "grokbot.coordination", name = "mode",
        havingValue = "memory", matchIfMissing = true)
public class InMemoryTaskQueue implements TaskQueue {

    private final ConcurrentLinkedQueue<String> queue = new ConcurrentLinkedQueue<>();
    private final ConcurrentHashMap<String, Boolean> pending = new ConcurrentHashMap<>();

    @Override
    public Mono<Void> enqueue(String taskId) {
        if (taskId == null || taskId.isBlank()) {
            return Mono.empty();
        }
        if (pending.putIfAbsent(taskId, Boolean.TRUE) == null) {
            queue.offer(taskId);
        }
        return Mono.empty();
    }

    @Override
    public Mono<String> dequeue() {
        String taskId = queue.poll();
        if (taskId == null) {
            return Mono.empty();
        }
        pending.remove(taskId);
        return Mono.just(taskId);
    }

    @Override
    public Mono<Long> size() {
        return Mono.fromSupplier(queue::size).map(Integer::longValue);
    }

    @Override
    public String name() {
        return "memory";
    }

    /** Test/diagnostic helper: number of task ids waiting. */
    public int pendingCount() {
        return queue.size();
    }
}
