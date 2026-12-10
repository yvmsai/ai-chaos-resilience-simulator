package com.chaos.simulator.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Bounded worker pool for chaos runs. Each run itself fans out onto its own load-runner
 * pool, so this only limits how many runs execute at once.
 */
@Configuration
public class AsyncConfig {

    @Bean(name = "chaosRunExecutor")
    public ThreadPoolTaskExecutor chaosRunExecutor(@Value("${simulator.runs.workers:2}") int workers,
                                                   @Value("${simulator.runs.queue-capacity:20}") int queueCapacity) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(workers);
        executor.setMaxPoolSize(workers);
        // Bounded queue: when full, submit() throws TaskRejectedException, which the API turns
        // into 429 instead of letting unlimited attack runs pile up.
        executor.setQueueCapacity(queueCapacity);
        executor.setThreadNamePrefix("chaos-run-");
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.initialize();
        return executor;
    }
}
