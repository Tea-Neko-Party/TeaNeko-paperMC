package org.zexnocs.teaneko.core.actuator.task;

import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.zexnocs.teaneko.core._app_config.ThreadPoolConfig;
import org.zexnocs.teaneko.core.cache.CacheService;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.core.scanner.BeanScanner;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.function.Supplier;

import static org.mockito.Mockito.mock;

/**
 * 任务及事件测试共用的最小 Spring 装配，线程池随测试上下文关闭。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class TaskTestContext {
    private TaskTestContext() {
    }

    /** @return 尚未刷新的测试上下文，调用方可添加监听器并负责关闭 */
    public static AnnotationConfigApplicationContext create() {
        return create(Executors::newVirtualThreadPerTaskExecutor);
    }

    /**
     * @param executor 创建由上下文管理的执行器，需要确定顺序时可使用单线程执行器
     * @return 由调用方刷新和关闭的测试上下文
     */
    public static AnnotationConfigApplicationContext create(Supplier<ExecutorService> executor) {
        var context = new AnnotationConfigApplicationContext();
        context.getDefaultListableBeanFactory().setAllowCircularReferences(false);
        context.registerBean(ILogger.class, () -> mock(ILogger.class));
        context.registerBean("virtualExecutor", ExecutorService.class, executor, bean -> bean.setPrimary(true));
        context.registerBean("taskExecutor", ScheduledThreadPoolExecutor.class, new ThreadPoolConfig()::taskExecutor,
                bean -> bean.setDestroyMethodName("shutdown"));
        context.register(BeanScanner.class, CacheService.class, TaskStageScanner.class,
                TaskService.class, TaskExecuteService.class, TaskRetryService.class);
        return context;
    }
}
