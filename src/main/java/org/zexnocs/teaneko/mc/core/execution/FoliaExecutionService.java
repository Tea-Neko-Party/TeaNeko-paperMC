package org.zexnocs.teaneko.mc.core.execution;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.core.world.FoliaLocationSnapshot;

import java.util.ArrayList;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 统一管理 Folia 全局、异步、区域和实体执行域，并跟踪插件拥有的任务。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@TeaNekoInitializer(required = true, priority = 900, dependsOn = FoliaPlayerDirectory.class)
public final class FoliaExecutionService implements ITeaNekoInitializer {
    private final FoliaPlayerDirectory playerDirectory;
    private volatile @Nullable RuntimeState runtime;

    /**
     * 创建统一执行域服务。
     *
     * @param playerDirectory 玩家安全引用目录
     */
    public FoliaExecutionService(FoliaPlayerDirectory playerDirectory) {
        this.playerDirectory = playerDirectory;
    }

    /**
     * 绑定当前插件并开放任务提交。
     *
     * @param plugin 当前 Folia 插件
     */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (runtime != null) {
            throw new IllegalStateException("Folia 执行域服务已经初始化。");
        }
        runtime = new RuntimeState(plugin);
    }

    /**
     * 在全局区域执行任务。
     *
     * @param action 待执行操作
     * @param <T> 结果类型
     * @return 任务完成阶段
     */
    public <T> CompletionStage<T> supplyGlobal(Supplier<T> action) {
        RuntimeState current = requireRunning();
        JavaPlugin currentPlugin = current.plugin;
        CompletableFuture<T> future = newTrackedFuture(current);
        if (future.isDone()) {
            return future;
        }
        try {
            ScheduledTask task = currentPlugin.getServer().getGlobalRegionScheduler().run(
                    currentPlugin,
                    scheduledTask -> complete(current, future, action)
            );
            track(current, task, future);
        } catch (RuntimeException exception) {
            future.completeExceptionally(exception);
        }
        return future;
    }

    /**
     * 在全局区域执行无返回值任务。
     *
     * @param action 待执行操作
     * @return 任务完成阶段
     */
    public CompletionStage<Void> runGlobal(Runnable action) {
        return supplyGlobal(() -> {
            action.run();
            return null;
        });
    }

    /**
     * 在 Folia 异步调度器中执行不接触世界和实体状态的任务。
     *
     * @param action 待执行操作
     * @param <T> 结果类型
     * @return 任务完成阶段
     */
    public <T> CompletionStage<T> supplyAsync(Supplier<T> action) {
        RuntimeState current = requireRunning();
        JavaPlugin currentPlugin = current.plugin;
        CompletableFuture<T> future = newTrackedFuture(current);
        if (future.isDone()) {
            return future;
        }
        try {
            ScheduledTask task = currentPlugin.getServer().getAsyncScheduler().runNow(
                    currentPlugin,
                    scheduledTask -> complete(current, future, action)
            );
            track(current, task, future);
        } catch (RuntimeException exception) {
            future.completeExceptionally(exception);
        }
        return future;
    }

    /**
     * 在异步调度器执行无返回值任务。
     *
     * @param action 待执行操作
     * @return 任务完成阶段
     */
    public CompletionStage<Void> runAsync(Runnable action) {
        return supplyAsync(() -> {
            action.run();
            return null;
        });
    }

    /**
     * 在玩家实体所属区域执行任务；玩家离线时以取消状态结束。
     *
     * @param playerRef 安全玩家引用
     * @param action 只允许在回调期间访问玩家的操作
     * @param <T> 结果类型
     * @return 任务完成阶段
     */
    public <T> CompletionStage<T> supplyForPlayer(
            FoliaOnlinePlayerRef playerRef,
            Function<Player, T> action) {
        RuntimeState current = requireRunning();
        JavaPlugin currentPlugin = current.plugin;
        CompletableFuture<T> future = newTrackedFuture(current);
        if (future.isDone()) {
            return future;
        }
        FoliaPlayerDirectory.PlayerHandle handle = playerDirectory
                .onlineHandle(playerRef.uuid())
                .orElse(null);
        if (handle == null) {
            future.completeExceptionally(new CancellationException("玩家已经离线。"));
            return future;
        }
        try {
            boolean accepted = handle.player().getScheduler().execute(
                    currentPlugin,
                    () -> complete(current, future, () -> {
                        assertPlayerOwned(handle.player());
                        return action.apply(handle.player());
                    }),
                    () -> future.completeExceptionally(
                            new CancellationException("玩家实体已经退休。")
                    ),
                    1L
            );
            if (!accepted) {
                future.completeExceptionally(new CancellationException("玩家实体不再可调度。"));
            }
        } catch (RuntimeException exception) {
            future.completeExceptionally(exception);
        }
        return future;
    }

    /**
     * 在玩家实体所属区域执行无返回值任务。
     *
     * @param playerRef 安全玩家引用
     * @param action 玩家实体操作
     * @return 任务完成阶段
     */
    public CompletionStage<Void> runForPlayer(FoliaOnlinePlayerRef playerRef,
                                               java.util.function.Consumer<Player> action) {
        return supplyForPlayer(playerRef, player -> {
            action.accept(player);
            return null;
        });
    }

    /**
     * 在全局执行域解析世界，再在玩家实体线程发起 Folia 异步传送。
     *
     * @param playerRef 目标玩家安全引用
     * @param destination 目标位置快照
     * @return 传送结果阶段
     */
    public CompletionStage<Boolean> teleportPlayer(
            FoliaOnlinePlayerRef playerRef,
            FoliaLocationSnapshot destination) {
        JavaPlugin currentPlugin = requireRunning().plugin;
        return supplyGlobal(() -> currentPlugin.getServer().getWorld(destination.worldName()))
                .thenCompose(world -> {
                    if (world == null) {
                        return CompletableFuture.failedFuture(
                                new IllegalStateException("世界未加载：" + destination.worldName())
                        );
                    }
                    return supplyForPlayer(playerRef, player -> player.teleportAsync(
                            new Location(
                                    world,
                                    destination.x(), destination.y(), destination.z(),
                                    destination.yaw(), destination.pitch()
                            )
                    )).thenCompose(stage -> stage);
                });
    }

    /**
     * 在指定位置所属区域执行操作，世界未加载时以失败状态结束。
     *
     * @param snapshot 不可变位置快照
     * @param action 区域线程中的位置操作
     * @param <T> 结果类型
     * @return 任务完成阶段
     */
    public <T> CompletionStage<T> supplyAtRegion(
            FoliaLocationSnapshot snapshot,
            Function<Location, T> action) {
        RuntimeState current = requireRunning();
        JavaPlugin currentPlugin = current.plugin;
        return supplyGlobal(() -> currentPlugin.getServer().getWorld(snapshot.worldName()))
                .thenCompose(world -> scheduleAtRegion(current, world, snapshot, action));
    }

    /**
     * 在指定位置所属区域执行无返回值操作。
     *
     * @param snapshot 不可变位置快照
     * @param action 区域线程中的位置操作
     * @return 任务完成阶段
     */
    public CompletionStage<Void> runAtRegion(
            FoliaLocationSnapshot snapshot,
            Consumer<Location> action) {
        return supplyAtRegion(snapshot, location -> {
            action.accept(location);
            return null;
        });
    }

    /**
     * 在调用方已持有的区域线程中同步访问一个方块。归属检查先于区块状态读取；
     * 没有活动区域的目标也视为未持有。方法不提交任务，回调仅在目标区块已加载时执行。
     *
     * @param world 当前回调借用的世界
     * @param position 目标位置
     * @param action 同步操作，仅可在回调内使用或修改方块
     * @return 回调已执行时为 true；当前区域内的目标区块未加载时为 false
     * @throws IllegalArgumentException 位置属于其他世界，或 Y 坐标超出世界高度
     * @throws IllegalStateException 执行域服务未运行，或当前线程未持有目标区域
     */
    public boolean visitLoadedBlock(World world, FoliaBlockPosition position, Consumer<Block> action) {
        JavaPlugin currentPlugin = requireRunning().plugin;
        Objects.requireNonNull(action, "方块操作不能为空。");
        if (!world.getUID().equals(position.worldId())) {
            throw new IllegalArgumentException("方块位置与当前世界不一致。");
        }
        int chunkX = position.chunkX();
        int chunkZ = position.chunkZ();
        if (!currentPlugin.getServer().isOwnedByCurrentRegion(world, chunkX, chunkZ)) {
            throw new IllegalStateException("当前线程未持有方块所属的 Folia 区域。");
        }
        if (position.y() < world.getMinHeight() || position.y() >= world.getMaxHeight()) {
            throw new IllegalArgumentException("方块 Y 坐标超出世界高度：" + position.y());
        }
        if (!world.isChunkLoaded(chunkX, chunkZ)) {
            return false;
        }
        action.accept(world.getBlockAt(position.x(), position.y(), position.z()));
        return true;
    }

    /**
     * 从任意执行域提交方块访问，在 Global 解析世界，再进入目标 Region。
     * 回调前重新核对区块加载状态，不通过方块访问加载区块。
     *
     * @param position 不可变方块位置
     * @param action 仅可在 Region 回调期间使用方块的操作
     * @return 完成阶段；世界或区块不可用时取消，非法高度或回调异常时失败；取消阶段会取消调度任务
     */
    public CompletionStage<Void> runAtBlock(FoliaBlockPosition position, Consumer<Block> action) {
        Objects.requireNonNull(position, "方块位置不能为空。");
        Objects.requireNonNull(action, "方块操作不能为空。");
        RuntimeState current = requireRunning();
        CompletableFuture<Void> future = newTrackedFuture(current);
        if (future.isDone()) {
            return future;
        }
        try {
            ScheduledTask task = current.plugin.getServer().getGlobalRegionScheduler().run(
                    current.plugin, ignored -> {
                        if (!canExecute(current, future)) {
                            return;
                        }
                        try {
                            World world = current.plugin.getServer().getWorld(position.worldId());
                            if (world == null) {
                                throw new CancellationException("方块所属世界已经卸载。");
                            }
                            scheduleBlock(current, world, position, 1L, action, future);
                        } catch (Throwable throwable) {
                            future.completeExceptionally(throwable);
                        }
                    }
            );
            track(current, task, future);
        } catch (RuntimeException exception) {
            future.completeExceptionally(exception);
        }
        return future;
    }

    /**
     * 在当前方块所属 Region 提交一次延时访问。只捕获位置，方块实例在到期时重新读取。
     *
     * @param block 当前 Region 借用的方块
     * @param delayTicks 至少一个 tick 的延迟
     * @param action 到期后执行的 Region 操作
     * @return 完成阶段；区块卸载或插件关闭时取消，非法高度或回调异常时失败
     * @throws IllegalArgumentException 延迟不是正数
     * @throws IllegalStateException 当前线程未持有目标区域
     */
    public CompletionStage<Void> runAtBlockLater(Block block, long delayTicks, Consumer<Block> action) {
        Objects.requireNonNull(action, "方块操作不能为空。");
        if (delayTicks <= 0) {
            throw new IllegalArgumentException("方块调度延迟必须至少为一个 tick。");
        }
        RuntimeState current = requireRunning();
        World world = block.getWorld();
        FoliaBlockPosition position = FoliaBlockPosition.capture(block);
        assertChunkOwned(current, world, position.chunkX(), position.chunkZ());
        CompletableFuture<Void> future = newTrackedFuture(current);
        scheduleBlock(current, world, position, delayTicks, action, future);
        return future;
    }

    /**
     * 枚举当前已加载区块的坐标快照，并在各区块所属 Region 执行恢复操作。
     * Global 中只读取 Folia 已加载区块索引；实际回调前再次检查，已卸载的区块跳过。
     *
     * @param action 只允许在 Region 回调期间借用区块的操作
     * @return 所有回调结束的阶段；任一回调失败则阶段失败，关闭或取消结束剩余任务
     */
    public CompletionStage<Void> forEachLoadedChunk(Consumer<Chunk> action) {
        Objects.requireNonNull(action, "区块操作不能为空。");
        RuntimeState current = requireRunning();
        CompletableFuture<Void> future = newTrackedFuture(current);
        if (future.isDone()) {
            return future;
        }
        try {
            ScheduledTask task = current.plugin.getServer().getGlobalRegionScheduler().run(
                    current.plugin, ignored -> {
                        if (!canExecute(current, future)) {
                            return;
                        }
                        try {
                            var positions = new ArrayList<ChunkPosition>();
                            for (World world : current.plugin.getServer().getWorlds()) {
                                UUID worldId = world.getUID();
                                for (Chunk chunk : world.getLoadedChunks()) {
                                    positions.add(new ChunkPosition(worldId, chunk.getX(), chunk.getZ()));
                                }
                            }
                            var remaining = new AtomicInteger(positions.size());
                            if (positions.isEmpty()) {
                                future.complete(null);
                            }
                            for (ChunkPosition position : positions) {
                                if (!canExecute(current, future)) {
                                    return;
                                }
                                World world = current.plugin.getServer().getWorld(position.worldId());
                                if (world == null) {
                                    if (remaining.decrementAndGet() == 0) {
                                        future.complete(null);
                                    }
                                    continue;
                                }
                                ScheduledTask regionTask = current.plugin.getServer().getRegionScheduler().run(
                                        current.plugin, world, position.x(), position.z(), regionIgnored -> {
                                            if (!canExecute(current, future)) {
                                                return;
                                            }
                                            try {
                                                assertChunkOwned(current, world, position.x(), position.z());
                                                if (world.isChunkLoaded(position.x(), position.z())) {
                                                    action.accept(world.getChunkAt(position.x(), position.z()));
                                                }
                                                if (remaining.decrementAndGet() == 0) {
                                                    future.complete(null);
                                                }
                                            } catch (Throwable throwable) {
                                                future.completeExceptionally(throwable);
                                            }
                                        }
                                );
                                track(current, regionTask, future);
                            }
                        } catch (Throwable throwable) {
                            future.completeExceptionally(throwable);
                        }
                    }
            );
            track(current, task, future);
        } catch (RuntimeException exception) {
            future.completeExceptionally(exception);
        }
        return future;
    }

    /**
     * 在正确执行域发送消息，不向异步业务代码泄露 Bukkit 发送者。
     *
     * @param actor 指令发送者
     * @param message 消息
     * @return 消息发送完成阶段
     */
    public CompletionStage<Void> sendMessage(FoliaCommandActor actor, String message) {
        return actor.player()
                .<CompletionStage<Void>>map(player -> runForPlayer(
                        player, bukkitPlayer -> bukkitPlayer.sendMessage(message)
                ))
                .orElseGet(() -> CompletableFuture.failedFuture(
                        new IllegalStateException("非玩家消息必须使用创建发送者时绑定的全局消息函数。")
                ));
    }

    /**
     * 停止接收任务、取消调度并结束所有尚未完成的阶段。
     * 不等待或中断已进入业务逻辑的回调；阶段取消不代表其副作用已回滚。
     * 回调借用的资源仍由所属模块管理，各模块必须先停止提交并协调自身资源释放。
     * 阶段完成通知在服务锁外触发，清理完成前拒绝重新初始化。
     */
    @Override
    public void close() {
        RuntimeState current;
        synchronized (this) {
            current = runtime;
            if (current == null || !current.accepting.getAndSet(false)) {
                return;
            }
        }
        try {
            JavaPlugin currentPlugin = current.plugin;
            try {
                currentPlugin.getServer().getGlobalRegionScheduler().cancelTasks(currentPlugin);
            } finally {
                currentPlugin.getServer().getAsyncScheduler().cancelTasks(currentPlugin);
            }
        } finally {
            try {
                CancellationException exception = new CancellationException("TeaNeko MC 正在关闭。");
                for (CompletableFuture<?> future : current.pendingStages) {
                    future.completeExceptionally(exception);
                }
                current.pendingStages.clear();
                for (ScheduledTask task : current.scheduledTasks) {
                    task.cancel();
                }
                current.scheduledTasks.clear();
            } finally {
                synchronized (this) {
                    runtime = null;
                }
            }
        }
    }

    /**
     * 将已解析的世界短暂保留在执行域内部，并在到期区域重新获取方块。
     */
    private void scheduleBlock(
            RuntimeState current,
            World world,
            FoliaBlockPosition position,
            long delayTicks,
            Consumer<Block> action,
            CompletableFuture<Void> future) {
        if (future.isDone()) {
            return;
        }
        try {
            ScheduledTask task = current.plugin.getServer().getRegionScheduler().runDelayed(
                    current.plugin, world, position.chunkX(), position.chunkZ(),
                    ignored -> complete(current, future, () -> {
                        assertChunkOwned(current, world, position.chunkX(), position.chunkZ());
                        if (position.y() < world.getMinHeight() || position.y() >= world.getMaxHeight()) {
                            throw new IllegalArgumentException("方块 Y 坐标超出世界高度：" + position.y());
                        }
                        if (!world.isChunkLoaded(position.chunkX(), position.chunkZ())) {
                            throw new CancellationException("方块所属区块已经卸载。");
                        }
                        action.accept(world.getBlockAt(position.x(), position.y(), position.z()));
                        return null;
                    }),
                    delayTicks
            );
            track(current, task, future);
        } catch (RuntimeException exception) {
            future.completeExceptionally(exception);
        }
    }

    /**
     * 在同一次初始化的执行域中提交位置回调，避免重启后复用旧任务。
     */
    private <T> CompletionStage<T> scheduleAtRegion(
            RuntimeState current,
            @Nullable World world,
            FoliaLocationSnapshot snapshot,
            Function<Location, T> action) {
        if (world == null) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("世界未加载：" + snapshot.worldName())
            );
        }
        JavaPlugin currentPlugin = current.plugin;
        CompletableFuture<T> future = newTrackedFuture(current);
        if (future.isDone()) {
            return future;
        }
        Location location = new Location(
                world, snapshot.x(), snapshot.y(), snapshot.z(), snapshot.yaw(), snapshot.pitch()
        );
        try {
            ScheduledTask task = currentPlugin.getServer().getRegionScheduler().run(
                    currentPlugin,
                    location,
                    scheduledTask -> complete(current, future, () -> {
                        assertLocationOwned(location);
                        return action.apply(location);
                    })
            );
            track(current, task, future);
        } catch (RuntimeException exception) {
            future.completeExceptionally(exception);
        }
        return future;
    }

    private RuntimeState requireRunning() {
        RuntimeState current = runtime;
        if (current == null || !current.accepting.get()) {
            throw new IllegalStateException("Folia 执行域服务尚未启动或正在关闭。");
        }
        return current;
    }

    /**
     * 注册完成阶段后复核关闭标记，使关闭与提交交错时也能明确结束阶段。
     */
    private <T> CompletableFuture<T> newTrackedFuture(RuntimeState current) {
        CompletableFuture<T> future = new CompletableFuture<>();
        current.pendingStages.add(future);
        future.whenComplete((ignored, exception) -> current.pendingStages.remove(future));
        if (!current.accepting.get()) {
            future.completeExceptionally(new CancellationException("TeaNeko MC 正在关闭。"));
        }
        return future;
    }

    /**
     * 将任务句柄绑定到所属阶段；先结束后返回的句柄同样立即取消，不能逃逸关闭流程。
     */
    private void track(RuntimeState current, ScheduledTask task, CompletableFuture<?> future) {
        current.scheduledTasks.add(task);
        future.whenComplete((ignored, exception) -> {
            current.scheduledTasks.remove(task);
            if (exception != null) {
                task.cancel();
            }
        });
        if (!current.accepting.get()) {
            future.completeExceptionally(new CancellationException("TeaNeko MC 正在关闭。"));
        }
    }

    /**
     * 只执行尚未结束的阶段，并将回调错误传入同一个可观察结果。
     */
    private <T> void complete(RuntimeState current, CompletableFuture<T> future, Supplier<T> action) {
        if (!canExecute(current, future)) {
            return;
        }
        try {
            future.complete(action.get());
        } catch (Throwable throwable) {
            future.completeExceptionally(throwable);
        }
    }

    /**
     * 调度回调进入业务逻辑前复核运行状态；关闭过程中尚未遍历到的阶段也立即取消。
     */
    private boolean canExecute(RuntimeState current, CompletableFuture<?> future) {
        if (!current.accepting.get()) {
            future.completeExceptionally(new CancellationException("TeaNeko MC 正在关闭。"));
        }
        return !future.isDone();
    }

    /**
     * 检查玩家回调是否位于正确实体执行域。
     *
     * @param player 当前玩家
     */
    private void assertPlayerOwned(Player player) {
        if (!org.bukkit.Bukkit.isOwnedByCurrentRegion(player)) {
            throw new IllegalStateException("玩家操作未运行在所属 Folia 实体执行域。");
        }
    }

    /**
     * 检查区域回调是否位于目标位置执行域。
     *
     * @param location 目标位置
     */
    private void assertLocationOwned(Location location) {
        if (!org.bukkit.Bukkit.isOwnedByCurrentRegion(location)) {
            throw new IllegalStateException("世界操作未运行在所属 Folia 区域执行域。");
        }
    }

    /**
     * 在读取区块加载状态前检查 Region 归属。
     */
    private void assertChunkOwned(RuntimeState current, World world, int chunkX, int chunkZ) {
        if (!current.plugin.getServer().isOwnedByCurrentRegion(world, chunkX, chunkZ)) {
            throw new IllegalStateException("当前线程未持有方块所属的 Folia 区域。");
        }
    }

    /**
     * 一次初始化独占的任务集合；旧回调不能进入再次初始化后的任务集合。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class RuntimeState {
        private final JavaPlugin plugin;
        private final AtomicBoolean accepting = new AtomicBoolean(true);
        private final Set<ScheduledTask> scheduledTasks = ConcurrentHashMap.newKeySet();
        private final Set<CompletableFuture<?>> pendingStages = ConcurrentHashMap.newKeySet();

        private RuntimeState(JavaPlugin plugin) {
            this.plugin = plugin;
        }
    }

    /**
     * 已加载区块枚举结果中的不可变地址，不持有 Bukkit 世界或区块对象。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record ChunkPosition(UUID worldId, int x, int z) {
    }
}
