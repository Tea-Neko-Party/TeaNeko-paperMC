package org.zexnocs.teaneko.mc.core.execution;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ProxiedCommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.TaskScope;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.core.world.FoliaLocationSnapshot;

import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Level;

/**
 * 统一管理 Folia 全局、异步、区域和实体执行域，并跟踪插件拥有的任务。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.10.0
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
     * 在全局区域按固定周期执行，首轮也等待一个周期。关闭服务时统一撤销未释放的任务。
     *
     * @param ticks 间隔刻数，必须为正
     * @param action 仅在回调内借用服务端
     * @return 调用方负责关闭的调度句柄
     * @throws IllegalArgumentException 间隔刻数不为正
     * @throws IllegalStateException 服务尚未启动或正在关闭
     */
    public AutoCloseable repeatGlobal(long ticks, Consumer<Server> action) {
        var current = requireRunning();
        var callback = TaskScope.capture(() -> action.accept(current.plugin.getServer()));
        var task = current.plugin.getServer().getGlobalRegionScheduler().runAtFixedRate(current.plugin, scheduled -> {
            if (current.accepting.get() && current.scheduledTasks.contains(scheduled)) {
                callback.run();
            }
        }, ticks, ticks);
        current.scheduledTasks.add(task);
        if (!current.accepting.get()) {
            cancel(current, task);
            throw new IllegalStateException("周期任务所属的执行域已经关闭。");
        }
        return () -> cancel(current, task);
    }

    /**
     * 在全局区域执行任务。
     *
     * @param action 待执行操作
     * @param <T> 结果类型
     * @return 任务完成阶段
     */
    public <T> CompletionStage<T> supplyGlobal(Supplier<T> action) {
        return scheduleGlobal(requireRunning(), future -> future.complete(action.get()));
    }

    /**
     * 绑定本次启动的全局调度器。回调可直接结束阶段，也可以把同一阶段交给后续区域任务。
     */
    private <T> CompletionStage<T> scheduleGlobal(RuntimeState current, Consumer<CompletableFuture<T>> action) {
        CompletableFuture<T> future = newTrackedFuture(current);
        if (future.isDone()) {
            return ScopedStage.from(future);
        }
        try {
            var task = current.plugin.getServer().getGlobalRegionScheduler().run(
                    current.plugin, scheduledAction(current, future, () -> action.accept(future))
            );
            track(current, task, future);
        } catch (RuntimeException exception) {
            future.completeExceptionally(exception);
        }
        return ScopedStage.from(future);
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
            return ScopedStage.from(future);
        }
        try {
            ScheduledTask task = currentPlugin.getServer().getAsyncScheduler().runNow(
                    currentPlugin,
                    scheduledAction(current, future, () -> future.complete(action.get()))
            );
            track(current, task, future);
        } catch (RuntimeException exception) {
            future.completeExceptionally(exception);
        }
        return ScopedStage.from(future);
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
        CompletableFuture<T> future = newTrackedFuture(current);
        schedulePlayer(current, playerRef, future, 1L, player -> future.complete(action.apply(player)));
        return ScopedStage.from(future);
    }

    /**
     * 在实体所属区域登记已经入世的非玩家实体。所有者在实体退役时必须交还票据。
     *
     * @param entity 当前区域借用的实体
     * @return 仅本次登记有效的调度凭据
     * @throws IllegalArgumentException 实体不在场、不是当前域所有或属于玩家目录
     */
    public FoliaEntityRef registerEntity(Entity entity) {
        var current = requireRunning();
        if (entity instanceof Player || !current.plugin.getServer().isOwnedByCurrentRegion(entity)
                || !entity.isValid()) {
            throw new IllegalArgumentException("只能在所属执行域登记有效的非玩家实体。");
        }
        var ref = new FoliaEntityRef(entity.getUniqueId(), UUID.randomUUID());
        current.entities.put(ref, entity);
        if (!current.accepting.get()) {
            current.entities.remove(ref);
            throw new CancellationException("实体登记所属的执行域已关闭。");
        }
        return ref;
    }

    /**
     * 释放票据。已调度但尚未进入业务回调的操作会在实体域再次检查登记。
     *
     * @param ref 已离场实体的原登记
     */
    public void releaseEntity(FoliaEntityRef ref) {
        var current = runtime;
        if (current != null) {
            current.entities.remove(ref);
        }
    }

    /**
     * 跟随已登记实体切换区域。仅在原票据仍指向同一活体时借用，退休回调不读世界。
     *
     * @param ref 实体登记
     * @param delayTicks 至少一个游戏刻
     * @param action 本次实体操作，不得向外返回活对象
     * @param <T> 不可变结果类型
     * @return 操作完成阶段，退休或票据无效时取消
     */
    public <T> CompletionStage<T> supplyForEntity(FoliaEntityRef ref, long delayTicks, Function<Entity, T> action) {
        if (delayTicks < 1) {
            throw new IllegalArgumentException("实体调度延迟必须至少为一个游戏刻。");
        }
        var current = requireRunning();
        var entity = current.entities.get(ref);
        if (entity == null) {
            return CompletableFuture.failedStage(new CancellationException("实体登记已经失效。"));
        }
        CompletableFuture<T> future = newTrackedFuture(current);
        if (!future.isDone()) {
            scheduleEntity(current, entity, future, delayTicks, () -> {
                if (current.entities.get(ref) != entity || !entity.isValid()) {
                    throw new CancellationException("实体已经离场。");
                }
                future.complete(action.apply(entity));
            });
        }
        return ScopedStage.from(future);
    }

    /**
     * 仅在调用方同时拥有实体时同步核验并借用，适用于同域交互的最后一次检查。
     *
     * @param ref 原登记
     * @param check 不得持有或泄漏实体的检查
     * @return 原实体仍在当前域且检查通过
     */
    public boolean checkOwnedEntity(FoliaEntityRef ref, Predicate<Entity> check) {
        var current = requireRunning();
        var entity = current.entities.get(ref);
        return entity != null && current.plugin.getServer().isOwnedByCurrentRegion(entity)
                && entity.isValid() && check.test(entity);
    }

    /**
     * 在玩家发起的区域事件中同步借用玩家，以便本次交互同时提交方块和手中物品的变更。
     * 不切换执行域，不可将玩家对象交给后续任务。
     *
     * @param playerRef 触发事件的玩家快照
     * @param action 在实体所属区域执行的操作，首个参数绑定当前连接
     * @return 玩家仍在线且当前线程拥有该实体时执行并返回 true
     * @throws IllegalStateException 执行域服务尚未启动或已关闭
     */
    public boolean visitOwnedPlayer(FoliaOnlinePlayerRef playerRef, BiConsumer<FoliaOnlinePlayerRef, Player> action) {
        var current = requireRunning();
        var handle = playerDirectory.onlineHandle(playerRef.uuid()).orElse(null);
        if (handle == null || !playerRef.accepts(handle.reference())
                || !current.plugin.getServer().isOwnedByCurrentRegion(handle.player())) {
            return false;
        }
        action.accept(handle.reference(), handle.player());
        return true;
    }

    /** 在请求所属的生命周期中取得在线句柄，玩家离线或服务已关闭时结束阶段。 */
    private void schedulePlayer(RuntimeState current, FoliaOnlinePlayerRef playerRef,
                                CompletableFuture<?> future, long delayTicks, Consumer<Player> action) {
        if (!canExecute(current, future)) {
            return;
        }
        var handle = playerDirectory.onlineHandle(playerRef.uuid()).orElse(null);
        if (handle == null || !playerRef.accepts(handle.reference())) {
            future.completeExceptionally(new CancellationException("玩家已经离线。"));
            return;
        }
        scheduleEntity(current, handle.player(), future, delayTicks, () -> {
            if (playerRef.connectionId() != null && !playerDirectory.isOnline(playerRef)) {
                throw new CancellationException("玩家连接已经失效。");
            }
            action.accept(handle.player());
        });
    }

    /**
     * 为一次非玩家指令借用发送者。调用者只持有回复句柄，发送者和调度所需的活对象留在本次生命周期内。
     *
     * @param sender 当前指令回调中的发送者
     * @return 指令和反馈完成后必须关闭的句柄
     */
    public FoliaSenderReply openSenderReply(CommandSender sender) {
        RuntimeState current = requireRunning();
        var reply = new FoliaSenderReply(current.replies);
        CommandSender owner = sender instanceof ProxiedCommandSender proxy ? proxy.getCaller() : sender;
        Function<String, CompletionStage<Void>> delivery;
        if (owner instanceof BlockCommandSender source) {
            var position = FoliaBlockPosition.capture(source.getBlock());
            delivery = message -> scheduleAtBlock(current, position, ignored -> sender.sendMessage(message));
        } else if (owner instanceof Entity entity) {
            delivery = message -> {
                CompletableFuture<Void> future = newTrackedFuture(current);
                if (!future.isDone()) {
                    scheduleEntity(current, entity, future, 1L, () -> {
                        sender.sendMessage(message);
                        future.complete(null);
                    });
                }
                return ScopedStage.from(future);
            };
        } else {
            delivery = message -> scheduleGlobal(current, future -> {
                sender.sendMessage(message);
                future.complete(null);
            });
        }
        current.replies.put(reply, delivery);
        if (!current.accepting.get()) {
            current.replies.remove(reply);
            throw new CancellationException("指令反馈所属的执行域已经关闭。");
        }
        return reply;
    }

    /**
     * 保留一次性调度句柄，撤销玩家操作或发送者反馈时可以取消排队中的实体任务。
     */
    private void scheduleEntity(RuntimeState current, Entity entity, CompletableFuture<?> future, long delayTicks,
                                Runnable action) {
        try {
            var task = entity.getScheduler().runDelayed(
                    current.plugin,
                    scheduledAction(current, future, () -> {
                        if (!current.plugin.getServer().isOwnedByCurrentRegion(entity)) {
                            throw new IllegalStateException("实体操作未运行在所属 Folia 实体执行域。");
                        }
                        action.run();
                    }),
                    TaskScope.capture(() -> future.completeExceptionally(new CancellationException("实体已经退休。"))),
                    delayTicks
            );
            if (task == null) {
                future.completeExceptionally(new CancellationException("实体不再可调度。"));
            } else {
                track(current, task, future);
            }
        } catch (RuntimeException exception) {
            future.completeExceptionally(exception);
        }
    }

    /**
     * 在玩家实体所属区域执行无返回值任务。
     *
     * @param playerRef 安全玩家引用
     * @param action 玩家实体操作
     * @return 任务完成阶段
     */
    public CompletionStage<Void> runForPlayer(FoliaOnlinePlayerRef playerRef,
                                               Consumer<Player> action) {
        return supplyForPlayer(playerRef, player -> {
            action.accept(player);
            return null;
        });
    }

    /**
     * 在原玩家连接上预约一次实体任务，取消返回阶段时同时撤回排队中的调度。
     *
     * @param playerRef 玩家连接身份
     * @param delayTicks 延迟的游戏刻
     * @param action 到期时在实体域借用玩家执行的操作
     * @return 执行完成阶段，离线、退休或关闭时取消
     * @throws IllegalArgumentException 延迟不足一个游戏刻
     */
    public CompletionStage<Void> runForPlayerLater(FoliaOnlinePlayerRef playerRef, long delayTicks,
                                                   Consumer<Player> action) {
        if (delayTicks < 1) {
            throw new IllegalArgumentException("玩家调度延迟必须至少为一个游戏刻。");
        }
        var current = requireRunning();
        CompletableFuture<Void> future = newTrackedFuture(current);
        schedulePlayer(current, playerRef, future, delayTicks, player -> {
            action.accept(player);
            future.complete(null);
        });
        return ScopedStage.from(future);
    }

    /**
     * 在原连接的实体域撤下状态条。整服关闭时连接会自行释放界面，不再提交任务。
     * 单独停用插件时，Folia 在进入 onDisable 前已禁止插件调度，只有这次撤回交由实体自身收尾。
     *
     * @param ref 显示状态条时的连接快照
     * @param currentBar 在实体域取得最后显示的实例，兼顾关闭时仍在投递的首帧
     * @return 撤回完成或原实体退休时结束的阶段
     * @throws IllegalStateException 执行域服务尚未启动或已关闭
     */
    public CompletionStage<Void> retireBossBar(FoliaOnlinePlayerRef ref, Supplier<@Nullable BossBar> currentBar) {
        return retirePlayerView(ref, player -> {
            var bar = currentBar.get();
            if (bar != null) {
                player.hideBossBar(bar);
            }
        });
    }

    /**
     * 仅供关闭时一次性撤回已发送的玩家视图。整服停止由连接关闭清理，单独停用插件时由原实体收尾。
     *
     * @param ref 收到视图的原登录代次
     * @param hide 只使用已截取的视图和本次借用的玩家，不再提交任务或访问已关闭的服务
     * @return 视图撤回或实体退休时结束的阶段，撤回异常时以失败结束
     * @throws IllegalStateException 执行域服务尚未启动或已关闭
     */
    public CompletionStage<Void> retirePlayerView(FoliaOnlinePlayerRef ref, Consumer<Player> hide) {
        var plugin = requireRunning().plugin;
        var server = plugin.getServer();
        if (server.isStopping()) {
            return CompletableFuture.completedFuture(null);
        }
        if (plugin.isEnabled()) {
            return runForPlayer(ref, hide);
        }
        var handle = playerDirectory.onlineHandle(ref.uuid()).orElse(null);
        if (handle == null || !ref.equals(handle.reference())) {
            return CompletableFuture.completedFuture(null);
        }
        return retireDisabled(server, handle.player(), hide);
    }

    /**
     * 停用时在原实体域清退已登记的非持久实体，原生调度器退役视为已离场。
     * 整服退出时不再提交任务，由世界销毁非持久实体。
     *
     * @param ref 本次登记
     * @param remove 自给自足的清退动作，必须再次核对归属
     * @return 清退或退休的完成阶段
     */
    public CompletionStage<Void> retireEntity(FoliaEntityRef ref, Consumer<Entity> remove) {
        var current = requireRunning();
        var entity = current.entities.get(ref);
        var server = current.plugin.getServer();
        if (entity == null || server.isStopping()) {
            current.entities.remove(ref);
            return CompletableFuture.completedFuture(null);
        }
        CompletionStage<Void> completion = current.plugin.isEnabled()
                ? supplyForEntity(ref, 1, borrowed -> {
                    remove.accept(borrowed);
                    return null;
                })
                : retireDisabled(server, entity, remove);
        return completion.whenComplete((ignored, failure) -> current.entities.remove(ref));
    }

    /** 插件调度已停，仅把本次借用交还原生实体调度器，不跨实体查找或进入新一轮服务。 */
    private <E extends Entity> CompletionStage<Void> retireDisabled(Server server, E entity, Consumer<E> cleanup) {
        var result = new CompletableFuture<Void>();
        Consumer<Object> remove = ignored -> {
            try {
                if (!server.isOwnedByCurrentRegion(entity)) {
                    throw new IllegalStateException("清退未运行在所属的 Folia 实体执行域。");
                }
                cleanup.accept(entity);
                result.complete(null);
            } catch (Throwable failure) {
                result.completeExceptionally(failure);
            }
        };
        Consumer<Object> retired = ignored -> result.complete(null);
        try {
            // Folia 26.3 的原生实体调度器只在服务端实现中公开，常规运行路径只使用插件 API。
            var field = entity.getClass().getField("taskScheduler");
            var schedule = field.getType().getMethod("schedule", Consumer.class, Consumer.class, long.class);
            if (Boolean.FALSE.equals(schedule.invoke(field.get(entity), remove, retired, 1L))) {
                result.complete(null);
            }
        } catch (ReflectiveOperationException | RuntimeException failure) {
            result.completeExceptionally(new IllegalStateException("无法向 Folia 移交实体清退操作。", failure));
        }
        return result;
    }

    /**
     * 在全局执行域解析世界，再在玩家实体线程发起 Folia 异步传送。
     * 关闭时取消本插件的等待，已经提交给服务端的传送仍由服务端负责。
     *
     * @param playerRef 目标玩家安全引用
     * @param destination 目标位置快照
     * @return 传送结果阶段
     */
    public CompletionStage<Boolean> teleportPlayer(
            FoliaOnlinePlayerRef playerRef,
            FoliaLocationSnapshot destination) {
        return teleportPlayer(playerRef, destination, player -> true);
    }

    /**
     * 在实际发起传送的实体回调内复核条件，避免排队期间目的玩家离线或来源世界变化。
     *
     * @param playerRef 被传送的玩家
     * @param destination 目标位置快照
     * @param allowed 仅在被传送玩家的实体执行域中调用的条件
     * @return 条件不再满足或服务端拒绝传送时返回假
     */
    public CompletionStage<Boolean> teleportPlayer(
            FoliaOnlinePlayerRef playerRef,
            FoliaLocationSnapshot destination,
            Predicate<Player> allowed) {
        RuntimeState current = requireRunning();
        return scheduleGlobal(current, future -> {
            Location target = resolveLocation(current, destination);
            schedulePlayer(current, playerRef, future, 1L, player -> {
                if (!allowed.test(player)) {
                    future.complete(false);
                    return;
                }
                observeServerResult(current, future, player.teleportAsync(target), future::complete);
            });
        });
    }

    /** 传送和区块加载归服务端所有。撤回观察时释放回调，外部回执只在原请求仍有效时继续。 */
    private <T> void observeServerResult(RuntimeState current, CompletableFuture<?> future,
                                         CompletionStage<T> operation, Consumer<T> action) {
        var scope = TaskScope.current();
        var observer = ScopedStage.observe(operation);
        future.whenComplete((ignored, failure) -> {
            if (!observer.isDone()) {
                observer.cancel(false);
            }
        });
        observer.whenComplete((result, failure) -> scope.run(() -> executeTracked(current, future, () -> {
            if (failure == null) {
                action.accept(result);
            } else {
                future.completeExceptionally(TaskFuture.unwrapException(failure));
            }
        })));
    }

    /** 只在全局执行域解析世界，位置仅供紧随其后的实体或区域调度使用。 */
    private Location resolveLocation(RuntimeState current, FoliaLocationSnapshot snapshot) {
        World world = current.plugin.getServer().getWorld(snapshot.worldName());
        if (world == null) {
            throw new IllegalStateException("世界未加载：" + snapshot.worldName());
        }
        return new Location(world, snapshot.x(), snapshot.y(), snapshot.z(), snapshot.yaw(), snapshot.pitch());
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
        return scheduleGlobal(current, future -> scheduleRegion(current, future, resolveLocation(current, snapshot),
                location -> future.complete(action.apply(location))));
    }

    /**
     * 在目标区域筛选位置，按需异步加载或生成区块。回执可能来自其他线程，访问方块前重新调度并复核。
     *
     * @param snapshot 目标位置
     * @param eligible 加载前和实际访问前的条件，不得读取未加载区块内的方块
     * @param action 仅在区域拥有且区块已加载时执行的查询
     * @param <T> 可跨执行域返回的快照类型
     * @return 条件不满足、区块已卸载或查询没有结果时为空
     */
    public <T> CompletionStage<Optional<T>> supplyAtChunk(
            FoliaLocationSnapshot snapshot, Predicate<Location> eligible, Function<Location, Optional<T>> action) {
        RuntimeState current = requireRunning();
        return scheduleGlobal(current, future -> scheduleRegion(current, future, resolveLocation(current, snapshot),
                location -> {
                    if (!eligible.test(location)) {
                        future.complete(Optional.empty());
                        return;
                    }
                    var world = location.getWorld();
                    int x = location.getBlockX() >> 4;
                    int z = location.getBlockZ() >> 4;
                    if (world.isChunkLoaded(x, z)) {
                        future.complete(action.apply(location));
                        return;
                    }
                    observeServerResult(current, future, world.getChunkAtAsync(x, z, true), chunk -> {
                        if (chunk == null) {
                            future.complete(Optional.empty());
                            return;
                        }
                        scheduleRegion(current, future, location, target -> {
                            if (world.isChunkLoaded(x, z) && eligible.test(target)) {
                                future.complete(action.apply(target));
                            } else {
                                future.complete(Optional.empty());
                            }
                        });
                    });
                }));
    }

    /** 将区域任务登记到同一个请求，确保关闭或取消也覆盖异步加载后的第二次调度。 */
    private void scheduleRegion(RuntimeState current, CompletableFuture<?> future,
                                Location location, Consumer<Location> action) {
        var task = current.plugin.getServer().getRegionScheduler().run(
                current.plugin, location, scheduledAction(current, future, () -> {
                    if (!current.plugin.getServer().isOwnedByCurrentRegion(location)) {
                        throw new IllegalStateException("世界操作未运行在所属 Folia 区域执行域。");
                    }
                    action.accept(location);
                })
        );
        track(current, task, future);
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
        RuntimeState current = requireRunning();
        Objects.requireNonNull(action, "方块操作不能为空。");
        if (!world.getUID().equals(position.worldId())) {
            throw new IllegalArgumentException("方块位置与当前世界不一致。");
        }
        int chunkX = position.chunkX();
        int chunkZ = position.chunkZ();
        assertChunkOwned(current, world, chunkX, chunkZ);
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
        return scheduleAtBlock(requireRunning(), position, action);
    }

    /** 方块操作和命令方块反馈都先在所属生命周期内解析世界，再进入目标区域。 */
    private CompletionStage<Void> scheduleAtBlock(RuntimeState current, FoliaBlockPosition position,
                                                   Consumer<Block> action) {
        return scheduleGlobal(current, future -> {
            World world = current.plugin.getServer().getWorld(position.worldId());
            if (world == null) {
                throw new CancellationException("方块所属世界已经卸载。");
            }
            scheduleBlock(current, world, position, 1L, action, future);
        });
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
        return ScopedStage.from(future);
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
        return scheduleGlobal(current, future -> {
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
                return;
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
                        current.plugin, world, position.x(), position.z(),
                        scheduledAction(current, future, () -> {
                            assertChunkOwned(current, world, position.x(), position.z());
                            if (world.isChunkLoaded(position.x(), position.z())) {
                                action.accept(world.getChunkAt(position.x(), position.z()));
                            }
                            if (remaining.decrementAndGet() == 0) {
                                future.complete(null);
                            }
                        })
                );
                track(current, regionTask, future);
            }
        });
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
                current.replies.clear();
                current.entities.clear();
                for (ScheduledTask task : current.scheduledTasks) {
                    cancel(current, task);
                }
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
                    scheduledAction(current, future, () -> {
                        assertChunkOwned(current, world, position.chunkX(), position.chunkZ());
                        if (position.y() < world.getMinHeight() || position.y() >= world.getMaxHeight()) {
                            throw new IllegalArgumentException("方块 Y 坐标超出世界高度：" + position.y());
                        }
                        if (!world.isChunkLoaded(position.chunkX(), position.chunkZ())) {
                            throw new CancellationException("方块所属区块已经卸载。");
                        }
                        action.accept(world.getBlockAt(position.x(), position.y(), position.z()));
                        future.complete(null);
                    }),
                    delayTicks
            );
            track(current, task, future);
        } catch (RuntimeException exception) {
            future.completeExceptionally(exception);
        }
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
            if (exception == null) {
                current.scheduledTasks.remove(task);
            } else {
                cancel(current, task);
            }
        });
        if (!current.accepting.get()) {
            future.completeExceptionally(new CancellationException("TeaNeko MC 正在关闭。"));
        }
    }

    /** 完成回调和关闭清理只由一方撤销句柄。单个调度器失败不应中断整轮关闭。 */
    private void cancel(RuntimeState current, ScheduledTask task) {
        if (!current.scheduledTasks.remove(task)) {
            return;
        }
        try {
            task.cancel();
        } catch (RuntimeException failure) {
            current.plugin.getLogger().log(Level.WARNING, "撤销 Folia 调度任务失败。", failure);
        }
    }

    /**
     * 在交给 Folia 前保存提交分支，使业务回调和同步触发的后续阶段共用原事件路径。
     */
    private Consumer<ScheduledTask> scheduledAction(
            RuntimeState current, CompletableFuture<?> future, Runnable action) {
        var callback = TaskScope.capture(() -> executeTracked(current, future, action));
        return ignored -> callback.run();
    }

    /**
     * 只执行尚未结束的阶段，并将回调错误传入同一个可观察结果。
     */
    private void executeTracked(RuntimeState current, CompletableFuture<?> future, Runnable action) {
        if (!canExecute(current, future)) {
            return;
        }
        try {
            action.run();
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
     * 在读取区块加载状态前检查 Region 归属。
     */
    private void assertChunkOwned(RuntimeState current, World world, int chunkX, int chunkZ) {
        if (!current.plugin.getServer().isOwnedByCurrentRegion(world, chunkX, chunkZ)) {
            throw new IllegalStateException("当前线程未持有方块所属的 Folia 区域。");
        }
    }

    /**
     * 一条指令的反馈身份。仅借用创建时的回复表，关闭后旧句柄无法访问下一轮的发送者。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    public static final class FoliaSenderReply implements AutoCloseable {
        private final ConcurrentMap<FoliaSenderReply, Function<String, CompletionStage<Void>>> replies;

        private FoliaSenderReply(ConcurrentMap<FoliaSenderReply, Function<String, CompletionStage<Void>>> replies) {
            this.replies = replies;
        }

        /**
         * @param message 要发送的文字
         * @return 对应执行域的反馈结果，指令已结束或插件已关闭时取消
         */
        public CompletionStage<Void> sendMessage(String message) {
            var delivery = replies.get(this);
            if (delivery == null) {
                return CompletableFuture.failedFuture(new CancellationException("指令反馈已经结束。"));
            }
            return delivery.apply(message);
        }

        /** 结束这次借用，已提交的消息仍由执行域服务负责完成或取消。 */
        @Override
        public void close() {
            replies.remove(this);
        }
    }

    /**
     * 一次初始化独占的任务与回复集合，旧回调不能进入再次初始化后的集合。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.0.0
     * @version MC-1.10.0
     */
    private static final class RuntimeState {
        private final JavaPlugin plugin;
        private final ConcurrentMap<FoliaEntityRef, Entity> entities = new ConcurrentHashMap<>();
        private final AtomicBoolean accepting = new AtomicBoolean(true);
        private final Set<ScheduledTask> scheduledTasks = ConcurrentHashMap.newKeySet();
        private final Set<CompletableFuture<?>> pendingStages = ConcurrentHashMap.newKeySet();
        private final ConcurrentMap<FoliaSenderReply, Function<String, CompletionStage<Void>>> replies =
                new ConcurrentHashMap<>();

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
