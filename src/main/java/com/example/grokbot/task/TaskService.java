package com.example.grokbot.task;

import com.example.grokbot.agent.domain.AgentTask;
import com.example.grokbot.common.enums.TaskStatus;
import com.example.grokbot.task.domain.SubmitTaskCommand;
import com.example.grokbot.task.domain.TaskQuery;
import java.util.List;
import reactor.core.publisher.Mono;

/** Application service of the task runtime: create, query, cancel, retry. */
public interface TaskService {

    Mono<AgentTask> submit(SubmitTaskCommand command);

    Mono<AgentTask> get(String taskId);

    Mono<AgentTask> get(String userId, String taskId);

    Mono<List<AgentTask>> list(TaskQuery query);

    Mono<AgentTask> cancel(String taskId);

    Mono<AgentTask> pause(String taskId);

    Mono<AgentTask> resume(String taskId);

    Mono<AgentTask> retry(String taskId);

    Mono<List<AgentTask>> children(String taskId);

    /**
     * All tasks (root, group-chat participants and brain children) that belong to one conversation.
     * The default keeps lightweight test fakes source-compatible.
     */
    default Mono<List<AgentTask>> listByConversation(String userId, String conversationId) {
        return Mono.just(List.of());
    }

    Mono<Integer> activeChildren(String parentTaskId);

    Mono<Void> onChildCompleted(String parentTaskId);

    Mono<Long> count(String userId, TaskStatus status);
}