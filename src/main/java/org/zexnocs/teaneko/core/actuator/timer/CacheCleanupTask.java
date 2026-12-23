package org.zexnocs.teaneko.core.actuator.timer;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.actuator.task.result.EmptyTaskResult;
import org.zexnocs.teaneko.core.actuator.timer.interfaces.ITimerService;
import org.zexnocs.teaneko.core.cache.interfaces.ICacheService;

import java.time.Duration;
import java.time.Instant;

/**
 * 通过现有定时器触发缓存清理，让任务服务可以先使用缓存，再由定时器安排维护。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@Component
final class CacheCleanupTask implements AutoCloseable {
    private static final String NAMESPACE = "one-bot-cache-service-clean-cache-task";

    private final ITimerService timers;
    private final ICacheService caches;
    private final Duration interval;
    private volatile boolean closed;

    CacheCleanupTask(ITimerService timers, ICacheService caches,
                     @Value("${tea-neko.cache.general-clean-rate-ms:1000}") long intervalMillis) {
        this.timers = timers;
        this.caches = caches;
        this.interval = Duration.ofMillis(intervalMillis);
    }

    /** 沿用原有阶段链与周期，关闭后定时器停止派发，已排队的回调跳过清理。 */
    @PostConstruct
    void initialize() {
        var config = timers.registerBySmartRate("CacheService-清理缓存任务", NAMESPACE, () -> {
            if (!closed) {
                caches.autoCleanAll(Instant.now());
            }
            return EmptyTaskResult.INSTANCE;
        }, interval, EmptyTaskResult.getResultType());
        config.setLivable(() -> !closed);
    }

    /** 定时器服务拥有调度资源，当前组件只结束自己的任务。 */
    @Override
    public void close() {
        closed = true;
    }
}
