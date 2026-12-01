package com.example.grokbot.memory;

import com.example.grokbot.memory.domain.AgentMemory;
import com.example.grokbot.memory.domain.MemoryQuery;
import com.example.grokbot.memory.domain.MemoryScope;
import com.example.grokbot.memory.domain.MemoryWriteCommand;
import java.util.List;
import reactor.core.publisher.Mono;

/** Recall / remember / forget port of the memory engine. */
public interface MemoryService {

    Mono<List<AgentMemory>> recall(MemoryQuery query);

    Mono<Void> remember(MemoryWriteCommand command);

    Mono<Void> forgetByScope(MemoryScope scope);

    /** Render recalled memories into a compact prompt block. */
    Mono<String> renderContext(MemoryQuery query);

    /** Single memory read for management APIs. */
    default Mono<AgentMemory> get(String userId, String memoryId) {
        return Mono.empty();
    }

    /** Paginated management listing (includes expired items for audit). */
    default Mono<List<AgentMemory>> list(String userId, String botId, int limit, int offset) {
        return Mono.just(List.of());
    }

    /** Deletes one memory and its vector/L1 copy. */
    default Mono<Void> forgetById(String userId, String memoryId) {
        return Mono.empty();
    }

    /** Pins or unpins one memory so recall never drops it. */
    default Mono<AgentMemory> setPinned(String userId, String memoryId, boolean pinned) {
        return Mono.empty();
    }
}
