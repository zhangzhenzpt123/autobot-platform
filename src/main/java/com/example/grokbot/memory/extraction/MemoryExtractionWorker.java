package com.example.grokbot.memory.extraction;

import com.example.grokbot.memory.MemoryExtractionService;
import com.example.grokbot.memory.config.MemoryProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.scheduler.Schedulers;

/**
 * Scheduled memory extraction worker. It only kicks the reactive pipeline and never blocks the
 * scheduler thread; the async extraction service does the actual work on the bounded elastic
 * scheduler. Disable with {@code grokbot.memory.extraction.enabled=false}.
 */
@Component
public class MemoryExtractionWorker {

    private static final Logger log = LoggerFactory.getLogger(MemoryExtractionWorker.class);

    private final MemoryExtractionService extractionService;
    private final MemoryProperties properties;

    public MemoryExtractionWorker(MemoryExtractionService extractionService, MemoryProperties properties) {
        this.extractionService = extractionService;
        this.properties = properties;
    }

    @Scheduled(initialDelayString = "${grokbot.memory.extraction.initial-delay-ms:15000}",
            fixedDelayString = "${grokbot.memory.extraction.poll-interval-ms:5000}")
    public void pollPendingJobs() {
        if (!properties.getExtraction().isEnabled()) {
            return;
        }
        extractionService.processPending(properties.getExtraction().getBatchSize())
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe(processed -> {
                    if (processed > 0) {
                        log.debug("Processed {} memory extraction jobs", processed);
                    }
                }, error -> log.warn("Memory extraction worker iteration failed: {}", error.toString()));
    }
}
