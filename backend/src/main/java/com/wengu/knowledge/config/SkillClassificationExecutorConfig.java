package com.wengu.knowledge.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 给知识点分技能的线程池（#140，决策 057）。不和抽取共用：抽取一批要 1～3 分钟，分技能一组十几秒，
 * 共用的话分技能会排在长任务后面。
 */
@Configuration(proxyBeanMethods = false)
public class SkillClassificationExecutorConfig {

    /** 同时分技能的用户数。模型服务商有限流 */
    private static final int THREADS = 2;

    /** 每个用户同时最多排一个任务，所以队列长度就是最多能等着的用户数，超出时这次直接失败，用户稍后重试 */
    private static final int QUEUE_CAPACITY = 50;

    @Bean
    TaskExecutor skillClassificationExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(THREADS);
        executor.setMaxPoolSize(THREADS);
        executor.setQueueCapacity(QUEUE_CAPACITY);
        executor.setThreadNamePrefix("skill-classification-");
        return executor;
    }
}
