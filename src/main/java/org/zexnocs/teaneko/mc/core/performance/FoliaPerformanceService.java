package org.zexnocs.teaneko.mc.core.performance;

import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.framework.lifecycle.CallbackRegistry;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * 统一记录 Folia 全局区域的性能。两个指标来自同一轮采样，所有读取方共享该轮不可变快照。
 * Folia 的指标取决于调用线程所属区域，因此只在全局区域采样。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
@TeaNekoInitializer(dependsOn = FoliaExecutionService.class)
public final class FoliaPerformanceService implements ITeaNekoInitializer {
    private final FoliaExecutionService execution;
    private final ILogger logger;
    private @Nullable AutoCloseable task;
    private @Nullable CallbackRegistry<Consumer<Sample>> listeners;
    private volatile @Nullable Sample latest;

    /**
     * @param execution 全局区域调度服务
     * @param logger 记录订阅者的回调错误
     */
    public FoliaPerformanceService(FoliaExecutionService execution, ILogger logger) {
        this.execution = execution;
        this.logger = logger;
    }

    /**
     * 每 20 个全局刻采样一次。先发布快照，再逐个通知订阅者，单个订阅者失败不影响其他订阅。
     *
     * @throws IllegalStateException 已经启动或执行域服务不可用
     */
    @Override
    public void initialize(JavaPlugin plugin) {
        if (task != null) {
            throw new IllegalStateException("性能采样服务已经启动。");
        }
        var current = new CallbackRegistry<Consumer<Sample>>();
        task = execution.repeatGlobal(20, server -> {
            if (listeners != current) {
                return;
            }
            var sample = new Sample(server.getAverageTickTime(), server.getTPS()[0]);
            latest = sample;
            current.dispatch(listener -> {
                try {
                    listener.accept(sample);
                } catch (RuntimeException failure) {
                    logger.warn("性能监控", "处理全局区域性能快照失败。", failure);
                }
            });
        });
        listeners = current;
    }

    /** @return 任意执行域可读取的最近一次快照，首次采样前和关闭后为空 */
    public Optional<Sample> latest() {
        return Optional.ofNullable(latest);
    }

    /**
     * 在全局区域订阅后续样本，回调同样运行在全局区域，不得阻塞或直接操作玩家。
     *
     * @param listener 性能快照消费者
     * @return 仅注销本次订阅的幂等句柄
     * @throws IllegalStateException 尚未启动、已经关闭或同一实例已订阅
     */
    public AutoCloseable onSample(Consumer<Sample> listener) {
        if (listeners == null) {
            throw new IllegalStateException("性能采样服务尚未启动或已经关闭。");
        }
        return listeners.register(listener)
                .orElseThrow(() -> new IllegalStateException("性能快照监听器已注册。"));
    }

    /** 全局区域撤销采样任务、订阅和本轮快照。 */
    @Override
    public void close() throws Exception {
        var scheduled = task;
        task = null;
        if (listeners != null) {
            listeners.close();
            listeners = null;
        }
        latest = null;
        if (scheduled != null) {
            scheduled.close();
        }
    }

    /**
     * Folia 26.3 全局区域的原始读数，显示精度由消费者决定。
     *
     * @param mspt 近五秒平均每刻用时，单位为毫秒
     * @param tps 近一分钟平均每秒刻数
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    public record Sample(double mspt, double tps) {
    }
}
