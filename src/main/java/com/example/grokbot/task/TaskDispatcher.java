package com.example.grokbot.task;

import reactor.core.publisher.Mono;

/** Dispatches queued tasks to agent runtimes. */
public interface TaskDispatcher {

    Mono<Void> dispatch(String taskId);

    Mono<Void> retry(String taskId);

    Mono<Void> cancel(String taskId);

    Mono<Void> pause(String taskId);
}