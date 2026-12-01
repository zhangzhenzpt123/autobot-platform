package com.example.grokbot.memory.working;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.scheduler.Schedulers;

/**
 * Proactive L1 cleanup. Without this worker expired working memory only disappears when a recall
 * happens to touch the same conversation, so abandoned conversations would keep stale entries.
 */
@Component
public class WorkingMemoryMaintenanceWorker {

    private static final Logger log = LoggerFactory.getLogger(WorkingMemoryMaintenanceWorker.class);

    private final WorkingMemoryStore store;

    public WorkingMemoryMaintenanceWorker(WorkingMemoryStore store) {
        this.store = store;
    }

    @Scheduled(initialDelayString = "${grokbot.memory.working.prune-interval-ms:600000}",
            fixedDelayString = "${grokbot.memory.working.prune-interval-ms:600000}")
    public void pruneExpired() {
        store.prune()
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe(removed -> {
                    if (removed != null && removed > 0) {
                        log.debug("Pruned {} expired working memory entries", removed);
                    }
                }, error -> log.warn("Working memory prune failed: {}", error.toString()));
    }
}
