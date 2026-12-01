package com.example.grokbot.task.queue;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.ReactiveStreamOperations;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Redis Streams adapter used for multi pod coordination
 * ({@code grokbot.coordination.mode=redis}).
 *
 * <p>Tasks are published as {@code taskId} entries in a consumer group; every worker polls its own
 * consumer and acknowledges after receiving, so a worker crash leaves the entry pending for the
 * recovery service (which re-enqueues {@code QUEUED} tasks).
 */
@Component
@ConditionalOnProperty(prefix = "grokbot.coordination", name = "mode", havingValue = "redis")
public class RedisTaskQueue implements TaskQueue {

    private static final String FIELD_TASK_ID = "taskId";

    private final ReactiveStringRedisTemplate template;
    private final String streamKey;
    private final String group;
    private final String consumerName;

    public RedisTaskQueue(ReactiveStringRedisTemplate template,
            @Value("${grokbot.task.stream-key:grokbot:task:queue}") String streamKey,
            @Value("${grokbot.task.consumer-group:grokbot-workers}") String group,
            @Value("${grokbot.task.consumer-name:${spring.application.name:grokbot}-worker}")
            String consumerName) {
        this.template = template;
        this.streamKey = streamKey;
        this.group = group;
        this.consumerName = consumerName;
    }

    @Override
    public Mono<Void> enqueue(String taskId) {
        if (taskId == null || taskId.isBlank()) {
            return Mono.empty();
        }
        ReactiveStreamOperations<String, String, String> stream = template.opsForStream();
        return stream.add(MapRecord.create(streamKey, java.util.Map.of(FIELD_TASK_ID, taskId)))
                .then();
    }

    @Override
    public Mono<String> dequeue() {
        ReactiveStreamOperations<String, String, String> stream = template.opsForStream();
        return ensureGroup(stream)
                .thenMany(stream.read(
                        Consumer.from(group, consumerName),
                        StreamReadOptions.empty().count(1),
                        StreamOffset.create(streamKey, ReadOffset.lastConsumed())))
                .next()
                .flatMap(record -> {
                    String taskId = record.getValue().get(FIELD_TASK_ID);
                    return acknowledge(stream, record.getId()).thenReturn(taskId);
                });
    }

    @Override
    public Mono<Long> size() {
        return template.opsForStream().size(streamKey).defaultIfEmpty(0L);
    }

    @Override
    public String name() {
        return "redis-streams";
    }

    private Mono<Void> ensureGroup(ReactiveStreamOperations<String, String, String> stream) {
        return stream.createGroup(streamKey, ReadOffset.from("0"), group)
                .then()
                .onErrorResume(error -> isBusyGroup(error) ? Mono.empty() : Mono.error(error));
    }

    private Mono<Void> acknowledge(ReactiveStreamOperations<String, String, String> stream,
            RecordId recordId) {
        return stream.acknowledge(streamKey, group, recordId).then();
    }

    private static boolean isBusyGroup(Throwable error) {
        Throwable current = error;
        while (current != null) {
            String message = current.getMessage();
            if (message != null && message.contains("BUSYGROUP")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}