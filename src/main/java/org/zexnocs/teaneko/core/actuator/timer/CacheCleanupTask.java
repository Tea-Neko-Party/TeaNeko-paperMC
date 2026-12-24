package org.zexnocs.teaneko.core.actuator.timer;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.actuator.task.TaskStageScanner;
import org.zexnocs.teaneko.core.actuator.task.result.EmptyTaskResult;
import org.zexnocs.teaneko.core.actuator.timer.interfaces.ITimerService;
import org.zexnocs.teaneko.core.cache.interfaces.ICacheService;
import org.zexnocs.teaneko.core.reload.api.IReloadable;

import java.time.Duration;
import java.time.Instant;

/**
 * 任务阶段快照发布后再登记缓存清理。定时器可能早于容器刷新启动，创建单例时不能派发任务。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.0.0
 * @version MC-1.8.0
 */
@Component
final class CacheCleanupTask implements IReloadable, AutoCloseable {
    private static final String NAMESPACE = "one-bot-cache-service-clean-cache-task";

    private final ITimerService timers;
    private final ICacheService caches;
    private final TaskStageScanner stages;
    private final Duration interval;
    private boolean registered;
    private volatile boolean closed;

    CacheCleanupTask(ITimerService timers, ICacheService caches, TaskStageScanner stages,
                     @Value("${tea-neko.cache.general-clean-rate-ms:1000}") long intervalMillis) {
        this.timers = timers;
        this.caches = caches;
        this.stages = stages;
        this.interval = Duration.ofMillis(intervalMillis);
    }

    /** 在同一初始化或重载批次中排在任务阶段扫描器之后。 */
    @Override
    public int getPriority() {
        return stages.getPriority() - 1;
    }

    /** 首扫失败由重载服务报告，清理任务等待显式恢复，不从定时器触发扫描。 */
    @Override
    public synchronized void init() {
        if (closed || registered || !stages.ready()) {
            return;
        }
        var config = timers.registerBySmartRate("CacheService-清理缓存任务", NAMESPACE, () -> {
            if (!closed) {
                caches.autoCleanAll(Instant.now());
            }
            return EmptyTaskResult.INSTANCE;
        }, interval, EmptyTaskResult.getResultType());
        config.setLivable(() -> !closed);
        registered = true;
    }

    /** 只补上首扫失败后尚未登记的清理任务，不重置已有周期。 */
    @Override
    public void reload() {
        init();
    }

    /** 定时器服务拥有调度资源，当前组件只结束自己的任务。 */
    @Override
    public synchronized void close() {
        closed = true;
    }
}
