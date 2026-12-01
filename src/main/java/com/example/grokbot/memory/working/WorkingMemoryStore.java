package com.example.grokbot.memory.working;

import com.example.grokbot.memory.domain.AgentMemory;
import java.util.List;
import reactor.core.publisher.Mono;

/**
 * L1 working memory port: the short lived context of the current conversation/run. Two adapters are
 * provided: in-memory (default offline) and document backed (shared/persistent across restarts and
 * pods when MongoDB is configured). A Redis adapter can be added behind this same port.
 */
public interface WorkingMemoryStore {

    Mono<Void> put(AgentMemory memory);

    Mono<List<AgentMemory>> recent(String userId, String botId, String conversationId, int limit);

    /** Clears one conversation; a null conversation id clears every conversation of the tenant/bot. */
    Mono<Void> clear(String userId, String botId, String conversationId);

    /** Removes one L1 entry (used when a single memory is forgotten). */
    default Mono<Void> remove(String userId, String botId, String conversationId, String memoryId) {
        return Mono.empty();
    }

    Mono<Long> size();

    /** Removes expired entries proactively (called by the scheduled maintenance worker). */
    default Mono<Long> prune() {
        return Mono.just(0L);
    }
}
