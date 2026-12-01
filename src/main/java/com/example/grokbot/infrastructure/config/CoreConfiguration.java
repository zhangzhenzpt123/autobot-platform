package com.example.grokbot.infrastructure.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

/** Cross cutting infrastructure beans: clock, blocking-work scheduler, bounded concurrency. */
@Configuration
public class CoreConfiguration {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    /** Dedicated scheduler for sandbox/process/blocking IO work (never the event loop). */
    @Bean(destroyMethod = "dispose")
    public Scheduler blockingTaskScheduler(AutoBotProperties properties) {
        return Schedulers.newBoundedElastic(
                Math.max(4, properties.getAgent().getMaxConcurrentRuns()),
                100_000,
                "grokbot-blocking");
    }
}
