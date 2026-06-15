package org.myitcode.antifraud_web.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 异步任务配置类
 */
@Configuration
@EnableAsync
public class AsyncConfig {

    /**
     * 定义 RAG 专用的线程池 Bean
     * 名称 "ragTaskExecutor" 必须与 Service 中 @Qualifier 的值一致
     */
    @Bean("ragTaskExecutor")
    public Executor ragTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();

        // 1. 核心线程数
        executor.setCorePoolSize(5);

        // 2. 最大线程数
        executor.setMaxPoolSize(10);

        // 3. 队列容量
        executor.setQueueCapacity(100);

        // 4. 线程名前缀
        executor.setThreadNamePrefix("rag-async-");

        // 5. 拒绝策略：CallerRunsPolicy 表示由调用线程处理任务，防止任务丢失
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());

        // 6. 优雅关闭
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(60);

        executor.initialize();
        return executor;
    }
}