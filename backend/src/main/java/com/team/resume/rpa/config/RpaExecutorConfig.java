package com.team.resume.rpa.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * RPA 执行线程池：全局最多 2 个并发执行任务（与浏览器会话上限一致）。
 * EnableScheduling 用于 BrowserSessionManager 的闲置会话看门狗。
 */
@Configuration
@EnableScheduling
public class RpaExecutorConfig {

    public static final String RPA_EXECUTOR = "rpaExecutor";

    @Bean(RPA_EXECUTOR)
    public ThreadPoolTaskExecutor rpaExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(10);
        executor.setThreadNamePrefix("rpa-exec-");
        executor.initialize();
        return executor;
    }
}
