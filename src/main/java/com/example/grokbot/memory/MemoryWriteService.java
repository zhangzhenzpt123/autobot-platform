package com.example.grokbot.memory;

import com.example.grokbot.memory.domain.AgentMemory;
import com.example.grokbot.memory.domain.MemoryWriteCommand;
import reactor.core.publisher.Mono;

/**
 * Write side extension of {@link MemoryService}: the async extraction worker needs the id of the
 * persisted memory to record it on the job, which the shared {@code Mono<Void> remember(...)}
 * contract does not expose. Kept as a separate module-local interface instead of editing the
 * shared contract.
 */
public interface MemoryWriteService extends MemoryService {

    Mono<AgentMemory> rememberAndReturn(MemoryWriteCommand command);
}
