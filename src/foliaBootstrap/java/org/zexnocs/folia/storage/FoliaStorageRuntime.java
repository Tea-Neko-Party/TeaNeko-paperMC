package org.zexnocs.folia.storage;

import ca.spottedleaf.moonrise.common.util.TickThread;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import org.bukkit.craftbukkit.CraftWorld;
import org.spigotmc.SpigotConfig;
import org.zexnocs.folia.storage.FoliaStorageAddress.Point;
import org.zexnocs.folia.storage.chunk.FoliaChunkStorage;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaChunkCheckpoint;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageRequest;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageBridge;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 由服务端加载器持有的单轮原版保护桥。每张票只能按前像、认领、后像、终态释放的顺序使用。
 * 玩家和世界只在当前回调内重新取得，跨域保留位置、原文和实际写者的完成凭据。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
public final class FoliaStorageRuntime implements IFoliaStorageBridge {
    private static final UUID RUN = UUID.randomUUID();
    private static final ConcurrentHashMap<String, Hold> ACTIVE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, FoliaChunkCheckpoint> CHECKPOINTS = new ConcurrentHashMap<>();
    private static final Semaphore CAPACITY = new Semaphore(64);
    private static final FoliaStopGate STOP = new FoliaStopGate(
            () -> MinecraftServer.getServer() != null && MinecraftServer.getServer().isRunning(),
            () -> ACTIVE.isEmpty() && CHECKPOINTS.isEmpty() && !FoliaChunkStorage.removing(),
            () -> MinecraftServer.getServer().halt(false), Duration.ofSeconds(60));
    private static volatile boolean installed;

    /**
     * 原版保存处于执行中时，释放不能越过实际写者。只有一个回调能从 READY 认领。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private enum Stage {
        CAPTURING, READY, APPLYING, FINISHED, RELEASING
    }

    /**
     * 杜绝旧票解锁新单元。超时仍保留占用以及原生快照，交给受控退出。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private static final class Hold {
        final Point point;
        final FoliaStorageFact before;
        final int[] slots;
        final AtomicReference<Stage> stage = new AtomicReference<>(Stage.CAPTURING);
        final CompletableFuture<Void> released = new CompletableFuture<>();
        ScheduledFuture<?> deadline;
        FoliaContainerGuard guard;

        Hold(Point point, FoliaStorageFact before, int[] slots) {
            this.point = point;
            this.before = before;
            this.slots = slots;
        }

        /** 终态释放和超时以同一张活动票为准。 */
        void remove() {
            if (ACTIVE.remove(before.unit(), this)) {
                if (deadline != null) {
                    deadline.cancel(false);
                }
                CAPACITY.release();
            }
        }

        /** 保存失败绝不走业务拒绝分支，也不撤销保护。 */
        CompletionStage<Optional<FoliaStorageFact>> saving(CompletionStage<Void> write, FoliaStorageFact fact) {
            var result = new CompletableFuture<Optional<FoliaStorageFact>>();
            write.whenComplete((ignored, failure) -> {
                if (failure != null) {
                    fail(failure);
                    result.completeExceptionally(failure);
                } else {
                    stage.set(fact.applied() ? Stage.FINISHED : Stage.READY);
                    result.complete(Optional.of(fact));
                }
            });
            return result.minimalCompletionStage();
        }
    }

    /** @throws IOException 开世界前不能确认物理目录和全部正式输入 */
    public static void start() throws IOException {
        FoliaStorageFiles.start(Path.of("."));
        installed = true;
    }

    /** @param server 仅来自正常停服调用点，原版权限和异常停服路径保持不变 */
    public static void request(MinecraftServer server) {
        if (server != MinecraftServer.getServer()) {
            throw new IllegalStateException("停服请求不属于当前服务端。");
        }
        STOP.request();
    }

    static void fail(Throwable failure) {
        STOP.fail(failure);
    }

    /** 原生关服线程已结束最后一次玩家捕获和区域 I/O，再核对各自写者并结束计时。 */
    public static void shutdown() {
        installed = false;
        try {
            FoliaPlayerStorage.shutdown();
        } catch (Throwable failure) {
            fail(failure);
        }
        try {
            FoliaChunkStorage.shutdown();
            if (!ACTIVE.isEmpty() || !CHECKPOINTS.isEmpty()) {
                throw new IllegalStateException("停服时仍有未解除的原生存储占用：" + (ACTIVE.size() + CHECKPOINTS.size()));
            }
        } catch (Throwable failure) {
            fail(failure);
        } finally {
            STOP.close();
        }
    }

    @Override
    public Set<Capability> capabilities() {
        if (!installed || SpigotConfig.disablePlayerDataSaving) {
            return Set.of();
        }
        return Set.of(Capability.STOP, Capability.PLAYER, Capability.CHUNK, Capability.REGION_FILE,
                Capability.INVENTORY, Capability.PLAYER_EXCHANGE, Capability.HAND_DEBIT,
                Capability.COUNTED_EXCHANGE, Capability.HOPPER_INPUT);
    }

    @Override
    public UUID archive() {
        return FoliaStorageFiles.running().archive();
    }

    @Override
    public UUID run() {
        return RUN;
    }

    @Override
    public Set<String> units() {
        return FoliaStorageFiles.running().units();
    }

    @Override
    public Optional<FoliaStorageFact> inspect(String unit) throws IOException {
        return FoliaStorageFiles.running().inspect(unit);
    }

    /** {@inheritDoc} */
    @Override
    public void publishOnce(Path target, byte[] content) throws IOException {
        FoliaStorageFiles.credential(FoliaStorageFiles.running().root, target, content);
    }

    @Override
    public boolean held(UUID world, int x, int y, int z) {
        return FoliaContainerGuard.held(world, new BlockPos(x, y, z));
    }

    /** {@inheritDoc} 与原生背包写槽、交互及存盘保护共用同一个玩家写者。 */
    @Override
    public boolean held(UUID player) {
        return FoliaPlayerStorage.held(owner(player));
    }

    /** {@inheritDoc} */
    @Override
    public void register(Supplier<? extends CompletionStage<Void>> drain, Runnable approved,
                         Function<Runnable, CompletionStage<Void>> global) {
        if (!installed) {
            throw new IllegalStateException("原版存储保护尚未接管。");
        }
        STOP.register(drain, approved, global);
    }

    @Override
    public void disconnect() {
        STOP.disconnect();
    }

    /** {@inheritDoc} */
    @Override
    public FoliaStorageRequest.Target player(UUID player, String receiptKey) {
        var current = owner(player);
        var file = relative(FoliaPlayerStorage.file(current));
        var address = new FoliaStorageAddress(player, "", 0, 0, file);
        return new Point(address, 0, 0, 0, "", "", "", receiptKey).target();
    }

    /** {@inheritDoc} */
    @Override
    public FoliaStorageRequest.Target container(UUID world, int x, int y, int z, String type,
                                                String sealKey, String seal, String receiptKey) {
        var level = level(world, x, y, z);
        return new Point(address(level, world, x, z), x, y, z, type, sealKey, seal, receiptKey).target();
    }

    /** 物理检查点和箱桶交付必须解析为同一存档单元。 */
    private static FoliaStorageAddress address(ServerLevel level, UUID world, int x, int z) {
        var file = relative(FoliaChunkStorage.file(level, x >> 4, z >> 4));
        return new FoliaStorageAddress(world, level.dimension().identifier().toString(), x >> 4, z >> 4, file);
    }

    /**
     * 原生移块与箱桶交付、检查点都由目标 Region 同步认领，停服开始后不再接纳新移块。
     *
     * @param level 当前世界
     * @param pos 原格
     * @return 原生保护已接管，仍为同一个世界且没有在途保存时为真
     */
    public static boolean permitsRemoval(ServerLevel level, BlockPos pos) {
        if (!installed || !STOP.accepting() || SpigotConfig.disablePlayerDataSaving) {
            return false;
        }
        var world = level.getWorld();
        if (MinecraftServer.getServer().server.getWorld(world.getUID()) != world) {
            return false;
        }
        var unit = address(level, world.getUID(), pos.getX(), pos.getZ()).unit();
        return !ACTIVE.containsKey(unit) && !CHECKPOINTS.containsKey(unit);
    }

    /** {@inheritDoc} 同一单元的两种请求均在所属 Region 认领，已受理的业务可在排空时完成保存。 */
    @Override
    public CompletionStage<FoliaChunkCheckpoint.Published> checkpoint(FoliaChunkCheckpoint request) {
        if (!RUN.equals(request.run()) || !STOP.healthy()) {
            throw new IllegalStateException("区块检查点不属于当前可保存的运行轮次。");
        }
        var level = level(request.world(), request.x(), request.y(), request.z());
        var unit = address(level, request.world(), request.x(), request.z()).unit();
        if (ACTIVE.containsKey(unit) || CHECKPOINTS.putIfAbsent(unit, request) != null) {
            throw new IllegalStateException("区块仍有其他原生保存占用。");
        }
        try {
            return FoliaChunkStorage.checkpoint(level, unit, request);
        } catch (RuntimeException | Error failure) {
            CHECKPOINTS.remove(unit, request);
            throw failure;
        }
    }

    /** {@inheritDoc} 只接受同一轮次、同一单元的原请求，不能用检查点归还库存交付票。 */
    @Override
    public void releaseCheckpoint(FoliaChunkCheckpoint request) {
        var level = level(request.world(), request.x(), request.y(), request.z());
        var address = address(level, request.world(), request.x(), request.z());
        var unit = address.unit();
        if (request.equals(CHECKPOINTS.get(unit))) {
            FoliaChunkStorage.release(level, address.chunkX(), address.chunkZ(), request.token());
            CHECKPOINTS.remove(unit, request);
        }
    }

    /** {@inheritDoc} 稳定水位在回填受阻后可能不再自行排刻，由原生调度器去重并在执行时复核流体类型。 */
    @Override
    public void resumeFluids(UUID world, int x, int y, int z) {
        var level = level(world, x, y, z);
        var origin = new BlockPos(x, y, z);
        var state = level.getBlockStateIfLoaded(origin);
        if (state == null || !state.is(Blocks.AIR)) {
            return;
        }
        for (var direction : Direction.values()) {
            if (direction == Direction.DOWN) {
                continue;
            }
            var neighbor = origin.relative(direction);
            if (!TickThread.isTickThreadFor(level, neighbor)) {
                continue;
            }
            var fluid = level.getFluidIfLoaded(neighbor);
            if (fluid != null && !fluid.isEmpty()) {
                var type = fluid.getType();
                level.scheduleTick(neighbor, type, type.getTickDelay(level));
            }
        }
    }

    /** 将真实路径转换为可在同一套备份中搬迁的服务器根相对位置，不在游戏线程访问文件系统。 */
    private static String relative(Path file) {
        var root = FoliaStorageFiles.running().root;
        var absolute = file.toAbsolutePath().normalize();
        if (!absolute.startsWith(root)) {
            throw new IllegalStateException("原生存档不在已接管的服务器根中。");
        }
        return FoliaStorageAddress.portable(root.relativize(absolute));
    }

    private static ServerPlayer owner(UUID id) {
        var player = MinecraftServer.getServer().getPlayerList().getPlayer(id);
        if (player == null) {
            throw new IllegalStateException("原玩家已离开服务器。");
        }
        TickThread.ensureTickThread(player, "原生背包必须由本次登录的实体域访问。");
        return player;
    }

    private static ServerLevel level(UUID id, int x, int y, int z) {
        var world = MinecraftServer.getServer().server.getWorld(id);
        if (!(world instanceof CraftWorld craft)) {
            throw new IllegalStateException("原生容器所在世界已经卸载。");
        }
        var level = craft.getHandle();
        TickThread.ensureTickThread(level, new BlockPos(x, y, z), "原生容器必须由目标所属区域访问。");
        return level;
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<Optional<FoliaStorageFact>> capture(FoliaStorageRequest request) {
        if (!STOP.accepting() || !request.archive().equals(archive()) || !request.run().equals(RUN)) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        var target = request.target();
        Point point;
        FoliaStorageFact before;
        try {
            point = Point.parse(target.unit(), target.identity());
            before = FoliaNativeProof.before(request);
        } catch (IOException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        var address = point.address();
        var slots = request.slots().stream().mapToInt(FoliaStorageRequest.Slot::index).toArray();
        var player = address.player() ? owner(address.id()) : null;
        var level = address.player() ? null : level(address.id(), point.x(), point.y(), point.z());
        if (address.player()) {
            if (!FoliaPlayerStorage.ready(player, slots)
                    || !relative(FoliaPlayerStorage.file(player)).equals(address.relative())) {
                return CompletableFuture.completedFuture(Optional.empty());
            }
        } else if (level.noSave() || FoliaChunkStorage.busy(level, address.chunkX(), address.chunkZ())
                || !level.dimension().identifier().toString().equals(address.dimension())
                || !relative(FoliaChunkStorage.file(level, address.chunkX(), address.chunkZ())).equals(address.relative())
                || !point.accepts(request)) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        var hold = new Hold(point, before, slots);
        if (!CAPACITY.tryAcquire()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        if (CHECKPOINTS.containsKey(target.unit()) || ACTIVE.putIfAbsent(target.unit(), hold) != null) {
            CAPACITY.release();
            return CompletableFuture.completedFuture(Optional.empty());
        }
        try {
            if (!STOP.accepting()) {
                hold.remove();
                return CompletableFuture.completedFuture(Optional.empty());
            }
            hold.deadline = STOP.watch(() -> {
                if (ACTIVE.get(target.unit()) == hold) {
                    fail(new TimeoutException("原生存储占用超过时限，操作号 " + before.opId()));
                }
            });
            if (address.player()) {
                return hold.saving(FoliaPlayerStorage.save(player, before, slots), before);
            }
            hold.guard = FoliaContainerGuard.acquire(level, point, request.token());
            if (hold.guard == null) {
                hold.remove();
                return CompletableFuture.completedFuture(Optional.empty());
            }
            return hold.saving(FoliaChunkStorage.save(level, address.chunkX(), address.chunkZ(), before), before);
        } catch (Throwable failure) {
            fail(failure);
            return CompletableFuture.failedFuture(failure);
        }
    }

    /** {@inheritDoc} 持久前像和 SQL 授权不互相替代，授权由现场动作在第一槽写入前领取。 */
    @Override
    public CompletionStage<Optional<FoliaStorageFact>> apply(FoliaStorageFact before, BooleanSupplier action) {
        var hold = ACTIVE.get(before.unit());
        if (hold == null || !hold.before.equals(before) || !hold.stage.compareAndSet(Stage.READY, Stage.APPLYING)) {
            return CompletableFuture.failedFuture(new IllegalStateException("原生存储前像不属于当前可认领票。"));
        }
        var point = hold.point;
        var address = point.address();
        try {
            var after = FoliaNativeProof.after(before);
            if (STOP.accepting()) {
                if (address.player()) {
                    var current = owner(address.id());
                    if (FoliaPlayerStorage.mutate(current, before.token(), hold.slots, action)) {
                        return hold.saving(FoliaPlayerStorage.save(current, after, hold.slots), after);
                    }
                } else {
                    var level = level(address.id(), point.x(), point.y(), point.z());
                    if (hold.guard.mutate(level, before.token(), hold.slots, action)) {
                        return hold.saving(FoliaChunkStorage.save(level, address.chunkX(), address.chunkZ(), after), after);
                    }
                }
            }
            hold.stage.set(Stage.FINISHED);
            return CompletableFuture.completedFuture(Optional.empty());
        } catch (Throwable failure) {
            fail(failure);
            return CompletableFuture.failedFuture(failure);
        }
    }

    /** {@inheritDoc} 在必要续行真正完成后才移除占用并归还容量。 */
    @Override
    public CompletionStage<Void> release(String unit, UUID token) {
        var hold = ACTIVE.get(unit);
        if (hold == null || !hold.before.token().equals(token)) {
            return CompletableFuture.completedFuture(null);
        }
        if (!hold.stage.compareAndSet(Stage.FINISHED, Stage.RELEASING)
                && !hold.stage.compareAndSet(Stage.READY, Stage.RELEASING)) {
            if (hold.stage.get() == Stage.RELEASING) {
                return hold.released.minimalCompletionStage();
            }
            return CompletableFuture.failedFuture(new IllegalStateException("原生写者仍在执行，不得解除保护。"));
        }
        var point = hold.point;
        var address = point.address();
        try {
            CompletionStage<Void> release;
            if (address.player()) {
                release = FoliaPlayerStorage.release(address.id(), token);
            } else {
                var level = level(address.id(), point.x(), point.y(), point.z());
                hold.guard.release(level, token);
                FoliaChunkStorage.release(level, address.chunkX(), address.chunkZ(), token);
                release = CompletableFuture.completedFuture(null);
            }
            release.whenComplete((ignored, error) -> {
                if (error == null) {
                    hold.remove();
                    hold.released.complete(null);
                } else {
                    fail(error);
                    hold.released.completeExceptionally(error);
                }
            });
        } catch (Throwable failure) {
            fail(failure);
            hold.released.completeExceptionally(failure);
        }
        return hold.released.minimalCompletionStage();
    }
}
