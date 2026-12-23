package org.zexnocs.teaneko.core.actuator.timer;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskService;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.timer.interfaces.ITimer;
import org.zexnocs.teaneko.core.actuator.timer.interfaces.ITimerService;
import org.zexnocs.teaneko.core.actuator.timer.interfaces.ITimerTaskConfig;
import org.zexnocs.teaneko.core.cache.CacheService;
import org.zexnocs.teaneko.core.cache.interfaces.ICacheContainer;
import org.zexnocs.teaneko.core.framework.function.MethodCallable;
import org.zexnocs.teaneko.core.framework.lifecycle.ILivable;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 使用 Spring 的创建和销毁流程验证定时清理、手动清理与关闭后已排队回调的边界。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class CacheCleanupTaskTest {
    @Test
    void managesOneTimerAndReleasesCachesWhenTheContextCloses() throws Exception {
        ITimerService timers = mock();
        ITimerTaskConfig<Void> config = mock();
        ArgumentCaptor<MethodCallable<ITaskResult<Void>>> job = ArgumentCaptor.captor();
        ArgumentCaptor<ILivable> lifecycle = ArgumentCaptor.captor();
        when(timers.registerBySmartRate(anyString(), anyString(), any(), any(), eq(Void.class))).thenReturn(config);

        ICacheContainer first = mock();
        ICacheContainer second = mock();
        CacheService caches;
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(
                    new MapPropertySource("测试周期", Map.of("tea-neko.cache.general-clean-rate-ms", 345)));
            context.registerBean(ITimerService.class, () -> timers);
            context.register(CacheService.class, CacheCleanupTask.class);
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
