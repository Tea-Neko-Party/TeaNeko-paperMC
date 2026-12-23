package org.zexnocs.teaneko.core._app_config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;

/**
 * 线程池配置类，负责配置应用程序中使用的线程池。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Configuration
public class ThreadPoolConfig {
    /**
     * 负责首次延迟和重试计时。取消时移除排队项，关闭后丢弃尚未触发的计时。
     *
     * @return 由 Spring 管理的调度线程池
     */
    @Bean(destroyMethod = "shutdown")
    public ScheduledThreadPoolExecutor taskExecutor() {
        var executor = new ScheduledThreadPoolExecutor(Runtime.getRuntime().availableProcessors());
        executor.setRemoveOnCancelPolicy(true);
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        executor.setRejectedExecutionHandler((task, pool) -> {
            throw new RejectedExecutionException("任务调度线程池已停止接收任务。");
        });
        return executor;
    }

    /**
     * 用于定时器的单线程 Scheduler。
     *
     * @return 定时器 Scheduler
     */
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolTaskScheduler timerScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("timer-schedule-");
        return scheduler;
    }

    /**
     * 计时结束后，每次尝试在独立的虚拟线程运行。
     *
     * @return 虚拟线程池执行器
     */
    @Bean(destroyMethod = "shutdown")
    public ExecutorService virtualExecutor() {
        // 使用虚拟线程执行器，每个任务都是独立虚拟线程
        return Executors.newThreadPerTaskExecutor(Thread.ofVirtual().factory());
    }

    /**
     * 专门为 api 请求设计的 Scheduler
     *
     * @return {@link Scheduler }
     */
    @Bean(destroyMethod = "dispose")
    public Scheduler apiScheduler() {
        var availableProcessors = Runtime.getRuntime().availableProcessors();
        return Schedulers.newBoundedElastic(
                availableProcessors * 2,
                availableProcessors * 50,
                "api-scheduler"
        );
    }
}
