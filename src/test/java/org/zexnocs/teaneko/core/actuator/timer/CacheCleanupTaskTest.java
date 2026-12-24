package org.zexnocs.teaneko.core.actuator.timer;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.zexnocs.teaneko.core.actuator.task.TaskStageScanner;
import org.zexnocs.teaneko.core.actuator.task.TaskTestContext;
import org.zexnocs.teaneko.core.actuator.task.api.ITaskStage;
import org.zexnocs.teaneko.core.actuator.task.api.TaskStage;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskService;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.timer.interfaces.ITimer;
import org.zexnocs.teaneko.core.actuator.timer.interfaces.ITimerService;
import org.zexnocs.teaneko.core.actuator.timer.interfaces.ITimerTaskConfig;
import org.zexnocs.teaneko.core.cache.CacheService;
import org.zexnocs.teaneko.core.cache.interfaces.ICacheContainer;
import org.zexnocs.teaneko.core.framework.function.MethodCallable;
import org.zexnocs.teaneko.core.framework.lifecycle.ILivable;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.core.reload.ReloadService;
import org.zexnocs.teaneko.core.scanner.BeanScanner;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 使用 Spring 的创建和销毁流程验证定时清理、手动清理与关闭后已排队回调的边界。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.0.0
 * @version MC-1.8.0
 */
class CacheCleanupTaskTest {
    @Test
    void managesOneTimerAndReleasesCachesWhenTheContextCloses() throws Exception {
        ITimerService timers = mock();
        ITimerTaskConfig<Void> config = mock();
        ArgumentCaptor<MethodCallable<ITaskResult<Void>>> job = ArgumentCaptor.captor();
        ArgumentCaptor<ILivable> lifecycle = ArgumentCaptor.captor();

        ICacheContainer first = mock();
        ICacheContainer second = mock();
        CacheService caches;
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(
                    new MapPropertySource("测试周期", Map.of("tea-neko.cache.general-clean-rate-ms", 345)));
            context.registerBean(ITimerService.class, () -> timers);
            context.registerBean(ILogger.class, () -> mock(ILogger.class));
            context.register(CacheService.class, CacheCleanupTask.class, BeanScanner.class, TaskStageScanner.class,
                    ReloadService.class);
            // 在单例全部创建、刷新事件尚未发布的确定时点，定时器不能拿到清理任务。
            context.registerBean(SmartInitializingSingleton.class, () -> () -> verifyNoInteractions(timers));
            when(timers.registerBySmartRate(anyString(), anyString(), any(), any(), eq(Void.class)))
                    .thenAnswer(call -> {
                        var stages = context.getBean(TaskStageScanner.class);
                        assertTrue(stages.getTaskStages(call.getArgument(1, String.class)).isEmpty());
                        return config;
                    });
            context.refresh();
            caches = context.getBean(CacheService.class);
            caches.addCache(first);
            caches.addCache(second);
            caches.addCache(first);
            verify(timers).registerBySmartRate(anyString(), eq("one-bot-cache-service-clean-cache-task"),
                    job.capture(), eq(Duration.ofMillis(345)), eq(Void.class));
            verify(config).setLivable(lifecycle.capture());
            assertTrue(lifecycle.getValue().isAlive());
            assertTrue(job.getValue().call().isSuccess());
            ArgumentCaptor<Instant> time = ArgumentCaptor.captor();
            verify(first).autoClean(time.capture());
            verify(second).autoClean(time.getValue());
            caches.manualCleanAll();
            verify(first).manualClean();
            verify(second).manualClean();
        }
        assertFalse(lifecycle.getValue().isAlive());
        assertThrows(IllegalStateException.class, () -> caches.addCache(first));
        caches.close();
        caches.manualCleanAll();
        assertTrue(job.getValue().call().isSuccess());
        verifyNoMoreInteractions(first, second);
    }

    @Test
    void timerTickBeforeRefreshIsSafeAndTheFirstReadyTickRunsThroughTheRealTaskChain() throws Exception {
        var cleaned = new CountDownLatch(1);
        var container = mock(ICacheContainer.class);
        doAnswer(call -> {
            cleaned.countDown();
            return null;
        }).when(container).autoClean(any());
        try (var context = TaskTestContext.create()) {
            context.getEnvironment().getPropertySources().addFirst(
                    new MapPropertySource("立即到期", Map.of("tea-neko.cache.general-clean-rate-ms", 0)));
            context.register(TimerService.class, CacheCleanupTask.class, ReloadService.class);
            context.registerBean(SmartInitializingSingleton.class, () -> () -> {
                context.getBean(CacheService.class).addCache(container);
                context.getBean(TimerService.class).timerLoop();
            });
            context.refresh();
            context.getBean(TimerService.class).timerLoop();
            assertTrue(cleaned.await(5, TimeUnit.SECONDS));
        }
        verify(container).autoClean(any());
    }

    @Test
    void firstScanFailureIsReportedAndOnlyExplicitRecoveryRegistersOneTimer() {
        ITimerService timers = mock();
        ITimerTaskConfig<Void> config = mock();
        var logger = mock(ILogger.class);
        var failure = new IllegalStateException("任务阶段声明无效");
        when(timers.registerBySmartRate(anyString(), anyString(), any(), any(), eq(Void.class))).thenReturn(config);
        try (var context = new AnnotationConfigApplicationContext()) {
            var beans = spy(new BeanScanner(context));
            doThrow(failure).doCallRealMethod().when(beans)
                    .getBeansWithAnnotationAndInterface(TaskStage.class, ITaskStage.class);
            context.registerBean(BeanScanner.class, () -> beans);
            context.registerBean(ITimerService.class, () -> timers);
            context.registerBean(ILogger.class, () -> logger);
            context.register(CacheService.class, CacheCleanupTask.class, TaskStageScanner.class, ReloadService.class);
            context.refresh();
            verify(logger).errorWithReport(anyString(), contains("TaskStageScanner"), same(failure));
            verifyNoInteractions(timers);
            var stages = context.getBean(TaskStageScanner.class);
            assertThrows(IllegalStateException.class, () -> stages.getTaskStages("未就绪"));
            verify(beans).getBeansWithAnnotationAndInterface(TaskStage.class, ITaskStage.class);

            var reload = context.getBean(ReloadService.class);
            reload.reloadAll();
            assertTrue(stages.getTaskStages("已恢复").isEmpty());
            reload.reloadAll();
            verify(timers).registerBySmartRate(anyString(), anyString(), any(), any(), eq(Void.class));
            verify(config).setLivable(any());
        }
    }

    @Test
    void timerCannotDispatchItselfOrRunAfterShutdown() {
        var tasks = mock(ITaskService.class);
        ITimer<Void> timer = mock();
        ITimerTaskConfig<Void> config = mock();
        when(timer.getTimerTaskConfig()).thenReturn(config);
        when(timer.isTime(any())).thenReturn(true);
        var calls = new AtomicInteger();
        TimerService timers;
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(ITaskService.class, () -> tasks);
            context.register(TimerService.class);
            context.refresh();
            timers = context.getBean(TimerService.class);
            doAnswer(invocation -> {
                if (calls.incrementAndGet() == 1) {
                    assertThrows(IllegalStateException.class, timers::timerLoop);
                }
                return null;
            }).when(timer).execute(tasks);
            timers.register(timer);
            timers.register(timer);
            timers.timerLoop();
            timers.timerLoop();
        }
        timers.timerLoop();
        assertEquals(2, calls.get());
        assertThrows(IllegalStateException.class, () -> timers.register(timer));
    }

    @Test
    void cleaningRejectsRecursiveBatchesAndDefersAddedContainersUntilNextPass() {
        try (var caches = new CacheService()) {
            ICacheContainer first = mock();
            ICacheContainer later = mock();
            var now = Instant.now();
            doAnswer(invocation -> {
                caches.addCache(later);
                assertThrows(IllegalStateException.class, caches::manualCleanAll);
                return null;
            }).when(first).autoClean(now);
            caches.addCache(first);
            caches.autoCleanAll(now);
            verifyNoInteractions(later);
            caches.manualCleanAll();
            verify(first).manualClean();
            verify(later).manualClean();
        }
    }
}
