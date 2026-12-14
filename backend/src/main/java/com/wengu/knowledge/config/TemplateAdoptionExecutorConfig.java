package com.wengu.knowledge.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 判断官方题是不是已经有了的线程池（#144，决策 061）。不和抽取、分技能共用：用户正在等结果，不能排在别的长任务后面。
 */
@Configuration(proxyBeanMethods = false)
public class TemplateAdoptionExecutorConfig {

    /** 同时判断的次数。模型服务商有限流 */
    private static final int THREADS = 2;

    /** 排队的上限，超出时这次直接失败，用户稍后重试 */
    private static final int QUEUE_CAPACITY = 50;

    @Bean
    TaskExecutor templateAdoptionExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(THREADS);
        executor.setMaxPoolSize(THREADS);
        executor.setQueueCapacity(QUEUE_CAPACITY);
        executor.setThreadNamePrefix("template-adoption-");
        return executor;
    }
}
