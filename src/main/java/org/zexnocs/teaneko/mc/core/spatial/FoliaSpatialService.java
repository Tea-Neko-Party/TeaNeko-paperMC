package org.zexnocs.teaneko.mc.core.spatial;

import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 统一管理 Spring 声明的空间索引。所有索引共享一组生命周期监听器和一次启动区块枚举。
 * 依赖索引的初始化器应声明依赖本服务，并直接注入所属的类型化索引。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
@TeaNekoInitializer(dependsOn = FoliaExecutionService.class)
public final class FoliaSpatialService implements ITeaNekoInitializer {
    private final FoliaExecutionService execution;
    private final List<FoliaSpatialIndex<?>> indexes;
    private final ILogger logger;
    private final RegistrationSlot<Binding> registrations = new RegistrationSlot<>("空间索引", Binding::close);

    /**
     * @param execution 统一的区块恢复与异步维护调度入口
     * @param indexes 各扩展声明的索引
     * @param logger 恢复与维护异常的日志入口
     */
    public FoliaSpatialService(FoliaExecutionService execution, List<FoliaSpatialIndex<?>> indexes, ILogger logger) {
        this.execution = execution;
        this.indexes = List.copyOf(indexes);
        this.logger = logger;
    }

    /**
     * 在全局区域先注册事件再恢复已加载区块。未声明索引时不注册监听或扫描世界。
     *
     * @param plugin 当前插件
     * @throws IllegalArgumentException 重复的索引标识
     */
    @Override
    public void initialize(JavaPlugin plugin) {
        registrations.register(() -> new Binding(logger), binding -> {
            for (var index : indexes) {
                if (binding.sessions.containsKey(index.key())) {
                    throw new IllegalArgumentException("重复的空间索引标识：" + index.key());
                }
                binding.sessions.put(index.key(), index.open(execution, logger));
            }
            if (binding.sessions.isEmpty()) {
                binding.recovered.complete(null);
                return;
            }
            plugin.getServer().getPluginManager().registerEvents(binding, plugin);
            registrations.checkPending();
            var firstFailure = new AtomicReference<RuntimeException>();
            var scan = execution.forEachLoadedChunk(chunk -> {
                var failure = binding.restore(chunk);
                if (failure != null) {
                    firstFailure.compareAndSet(null, failure);
                }
            }).toCompletableFuture();
            binding.scan = scan;
            scan.whenComplete((ignored, failure) -> {
                if (binding.closed) {
                    return;
                }
                if (failure != null) {
                    logger.error("空间索引", "枚举启动时已加载的区块失败。", failure);
                    binding.recovered.completeExceptionally(failure);
                } else if (firstFailure.get() != null) {
                    binding.recovered.completeExceptionally(firstFailure.get());
                } else {
                    binding.recovered.complete(null);
                }
            });
        });
    }

    /**
     * @return 启动枚举和各区块读取的只读完成阶段，任一读取失败则异常结束，取消观察不影响其他消费者
     * @throws IllegalStateException 尚未启动或已经关闭
     */
    public CompletionStage<Void> recovery() {
        return registrations.requireReady().recovered.minimalCompletionStage();
    }

    /** 在全局区域停止接收事件，撤销恢复和本轮索引。 */
    @Override
    public void close() {
        registrations.close();
    }

    /**
     * 各轮启用独占的事件与会话。任何单个区块的读取失败都不能阻断其余索引或后续区块。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private static final class Binding implements Listener, AutoCloseable {
        private final Map<NamespacedKey, FoliaSpatialIndex.Session<?>> sessions = new LinkedHashMap<>();
        private final CompletableFuture<Void> recovered = new CompletableFuture<>();
        private @Nullable CompletableFuture<Void> scan;
        private final ILogger logger;
        private volatile boolean closed;

        private Binding(ILogger logger) {
            this.logger = logger;
        }

        /** 事件回调与启动枚举复用同一恢复流程。 */
        @EventHandler(priority = EventPriority.MONITOR)
        public void loaded(ChunkLoadEvent event) {
            restore(event.getChunk());
        }

        /** 逐个索引恢复，保留第一个失败原因供启动阶段的观察者读取。 */
        private @Nullable RuntimeException restore(Chunk chunk) {
            RuntimeException first = null;
            for (var entry : sessions.entrySet()) {
                if (closed) {
                    break;
                }
                try {
                    entry.getValue().restore(chunk);
                } catch (RuntimeException failure) {
                    if (closed) {
                        break;
                    }
                    if (first == null) {
                        first = failure;
                    }
                    logger.error("空间索引", "恢复索引 " + entry.getKey() + " 失败，世界 "
                            + chunk.getWorld().getUID() + "，区块 " + chunk.getX() + "，" + chunk.getZ(), failure);
                }
            }
            return first;
        }

        /** 在区块所属 Region 撤回该区块的全部运行期条目，保留原始存档。 */
        @EventHandler(priority = EventPriority.MONITOR)
        public void unloaded(ChunkUnloadEvent event) {
            if (closed) {
                return;
            }
            var chunk = event.getChunk();
            var world = chunk.getWorld().getUID();
            long id = Chunk.getChunkKey(chunk.getX(), chunk.getZ());
            for (var session : sessions.values()) {
                session.unload(world, id);
            }
        }

        /** 世界卸载成功时一并释放可能没有收到逐区块事件的运行期状态。 */
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void worldUnloaded(WorldUnloadEvent event) {
            if (closed) {
                return;
            }
            var id = event.getWorld().getUID();
            for (var session : sessions.values()) {
                session.unload(id);
            }
        }

        /** 注册部分失败也按相同顺序清理，关闭期间不等待区域任务。 */
        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            try {
                if (!sessions.isEmpty()) {
                    HandlerList.unregisterAll(this);
                }
            } finally {
                if (scan != null) {
                    scan.cancel(false);
                }
                recovered.cancel(false);
                for (var session : sessions.values()) {
                    session.close();
                }
            }
        }
    }
}
