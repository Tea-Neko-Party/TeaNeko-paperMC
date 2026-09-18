package org.zexnocs.teaneko.mc.core;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;

import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 统一管理 Folia 全局、异步、区域和实体执行域，并跟踪插件拥有的任务。
 *
 * @author zExNocs
 * @date 2026/09/13
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@TeaNekoInitializer(required = true, priority = 900)
public final class FoliaExecutionService implements ITeaNekoInitializer {
    private final FoliaPlayerDirectory playerDirectory;
    private final Set<ScheduledTask> scheduledTasks = ConcurrentHashMap.newKeySet();
    private final Set<CompletableFuture<?>> pendingStages = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean accepting = new AtomicBoolean();
    private volatile JavaPlugin plugin;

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
        if (this.plugin != null) {
            throw new IllegalStateException("Folia 执行域服务已经初始化。");
        }
        this.plugin = plugin;
        accepting.set(true);
    }

    /**
     * 在全局区域执行任务。
     *
     * @param action 待执行操作
     * @param <T> 结果类型
     * @return 任务完成阶段
     */
    public <T> CompletionStage<T> supplyGlobal(Supplier<T> action) {
        JavaPlugin currentPlugin = requireRunning();
        CompletableFuture<T> future = newTrackedFuture();
        try {
            ScheduledTask task = currentPlugin.getServer().getGlobalRegionScheduler().run(
                    currentPlugin,
                    scheduledTask -> complete(future, action)
            );
            track(task, future);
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
        JavaPlugin currentPlugin = requireRunning();
        CompletableFuture<T> future = newTrackedFuture();
        try {
            ScheduledTask task = currentPlugin.getServer().getAsyncScheduler().runNow(
                    currentPlugin,
                    scheduledTask -> complete(future, action)
            );
            track(task, future);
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
        JavaPlugin currentPlugin = requireRunning();
        CompletableFuture<T> future = newTrackedFuture();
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
                    () -> complete(future, () -> {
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
        JavaPlugin currentPlugin = requireRunning();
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
        JavaPlugin currentPlugin = requireRunning();
        return supplyGlobal(() -> currentPlugin.getServer().getWorld(snapshot.worldName()))
                .thenCompose(world -> scheduleAtRegion(world, snapshot, action));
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
     */
    @Override
    public synchronized void close() {
        accepting.set(false);
        JavaPlugin currentPlugin = plugin;
        plugin = null;
        if (currentPlugin != null) {
            currentPlugin.getServer().getGlobalRegionScheduler().cancelTasks(currentPlugin);
            currentPlugin.getServer().getAsyncScheduler().cancelTasks(currentPlugin);
        }
        for (ScheduledTask task : scheduledTasks) {
            task.cancel();
        }
        scheduledTasks.clear();
        CancellationException exception = new CancellationException("TeaNeko MC 正在关闭。");
        for (CompletableFuture<?> future : pendingStages) {
            future.completeExceptionally(exception);
        }
        pendingStages.clear();
    }

    private <T> CompletionStage<T> scheduleAtRegion(
            World world,
            FoliaLocationSnapshot snapshot,
            Function<Location, T> action) {
        if (world == null) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("世界未加载：" + snapshot.worldName())
            );
        }
        JavaPlugin currentPlugin = requireRunning();
        CompletableFuture<T> future = newTrackedFuture();
        Location location = new Location(
                world, snapshot.x(), snapshot.y(), snapshot.z(), snapshot.yaw(), snapshot.pitch()
        );
        try {
            ScheduledTask task = currentPlugin.getServer().getRegionScheduler().run(
                    currentPlugin,
                    location,
                    scheduledTask -> complete(future, () -> {
                        assertLocationOwned(location);
                        return action.apply(location);
                    })
            );
            track(task, future);
        } catch (RuntimeException exception) {
            future.completeExceptionally(exception);
        }
        return future;
    }

    private JavaPlugin requireRunning() {
        JavaPlugin currentPlugin = plugin;
        if (!accepting.get() || currentPlugin == null) {
            throw new IllegalStateException("Folia 执行域服务尚未启动或正在关闭。");
        }
        return currentPlugin;
    }

    private <T> CompletableFuture<T> newTrackedFuture() {
        CompletableFuture<T> future = new CompletableFuture<>();
        pendingStages.add(future);
        future.whenComplete((ignored, exception) -> pendingStages.remove(future));
        return future;
    }

    private void track(ScheduledTask task, CompletableFuture<?> future) {
        scheduledTasks.add(task);
        future.whenComplete((ignored, exception) -> scheduledTasks.remove(task));
    }

    private <T> void complete(CompletableFuture<T> future, Supplier<T> action) {
        if (future.isDone()) {
            return;
        }
        try {
            future.complete(action.get());
        } catch (Throwable throwable) {
            future.completeExceptionally(throwable);
        }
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
}
