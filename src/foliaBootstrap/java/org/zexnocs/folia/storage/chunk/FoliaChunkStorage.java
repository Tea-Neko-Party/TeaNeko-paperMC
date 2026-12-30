package org.zexnocs.folia.storage.chunk;

import ca.spottedleaf.moonrise.common.PlatformHooks;
import ca.spottedleaf.moonrise.common.util.TickThread;
import ca.spottedleaf.moonrise.patches.chunk_system.io.ChunkSystemRegionFileStorage;
import ca.spottedleaf.moonrise.patches.chunk_system.io.MoonriseRegionFileIO.RegionDataController.WriteData;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.NewChunkHolder;
import ca.spottedleaf.moonrise.patches.chunk_system.ticket.ChunkSystemTicketType;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import org.jspecify.annotations.Nullable;
import org.zexnocs.folia.storage.FoliaNativeProof;
import org.zexnocs.folia.storage.FoliaStorageFiles;
import org.zexnocs.folia.storage.FoliaStorageRuntime;
import org.zexnocs.folia.storage.region.FoliaRegionJournal;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaChunkCheckpoint;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static ca.spottedleaf.moonrise.patches.chunk_system.io.MoonriseRegionFileIO.RegionDataController.WriteData.WriteResult.WRITE;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/**
 * 由拥有域在 #31 的实际 holder 上发起保存。认领时短暂保留已加载区块，发布时仍使用 Moonrise
 * 原有的物理区域队列及文件缓存。普通保存可以合并，交付前后像和物理检查点各自独占一轮原生写入。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
public final class FoliaChunkStorage {
    private static final String GENERATION = "teaneko:chunk_generation";
    private static final ConcurrentHashMap<FoliaChunkFile, Unit> UNITS = new ConcurrentHashMap<>();
    private static final ThreadLocal<WriteData> AUTHORIZED = new ThreadLocal<>();

    private FoliaChunkStorage() {
    }

    /**
     * 延迟加载，离线证据读取不初始化游戏注册表。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private static final class Pin {
        static final TicketType<?> TYPE = ChunkSystemTicketType.create("teaneko:chunk_save", UUID::compareTo);
    }

    /**
     * 同一加载位置的长期状态只保留纯数据。捕获序号、占用票和请求由 Region 修改，
     * 已发布序号与证明由该位置的 Moonrise 文件队列修改。游戏线程不持有 I/O 锁。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.8.0
     * @version MC-1.12.0
     */
    private static final class Unit {
        volatile long captured;
        volatile long published;
        volatile @Nullable FoliaStorageFact fact;
        volatile @Nullable Pending ticket;
        volatile @Nullable Pending pending;
        final AtomicBoolean failed = new AtomicBoolean();
        // 只互斥原生取像与移块，不与持有本单元监视器的文件写者争锁。
        final AtomicBoolean exclusive = new AtomicBoolean();
        volatile @Nullable UUID removal;
        long position;

        /** 故障单元永久拒绝新写者。交付失败还须保留库存占用，直到故障停服。 */
        void fail(Throwable error) {
            if (failed.compareAndSet(false, true)) {
                var request = pending;
                if (request != null) {
                    request.result.completeExceptionally(error);
                }
                FoliaStorageFiles.fail(error);
            }
        }
    }

    /**
     * 仅当前 holder 首次进入 saveChunk 时消耗准入。旧任务完成不能解除本票。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.8.0
     * @version MC-1.14.0
     */
    private static final class Pending {
        final String unit;
        final UUID token;
        final @Nullable FoliaStorageFact fact;
        final @Nullable FoliaChunkCheckpoint checkpoint;
        final CompletableFuture<Void> result = new CompletableFuture<>();
        long generation;
        boolean requested = true;
        boolean scheduled;

        Pending(FoliaStorageFact fact) {
            this.unit = fact.unit();
            this.token = fact.token();
            this.fact = fact;
            this.checkpoint = null;
        }

        Pending(String unit, FoliaChunkCheckpoint checkpoint) {
            this.unit = unit;
            this.token = checkpoint.token();
            this.checkpoint = checkpoint;
            this.fact = null;
        }

        /** 物理检查点只继承交付原文。后续合法的槽位变化不能被历史槽表覆盖或否决。 */
        void verify(CompoundTag root, @Nullable FoliaStorageFact previous) throws IOException {
            if (fact != null) {
                FoliaNativeProof.verify(root, fact);
                return;
            }
            FoliaNativeProof.verifyInherited(root, previous);
            var expected = Objects.requireNonNull(checkpoint);
            if (!(root.get("ChunkBukkitValues") instanceof CompoundTag fields)) {
                throw new IOException("区块检查点缺少持久数据：" + unit);
            }
            verifyColumn(root, fields, expected.x(), expected.y(), expected.z(), expected.carrier(), expected.pair());
            var second = expected.second();
            if (second != null) {
                verifyColumn(root, fields, second.x(), second.y(), second.z(), second.carrier(), second.pair());
            }
            for (var field : expected.fields().entrySet()) {
                if (!StringTag.valueOf(field.getValue()).equals(fields.get(field.getKey()))) {
                    throw new IOException("区块检查点的字符串字段不符：" + field.getKey());
                }
            }
            for (var key : expected.absent()) {
                if (fields.contains(key)) {
                    throw new IOException("区块检查点仍含应移除的字段：" + key);
                }
            }
        }

        /** 写前和正式回读各取同一根区块数据，联合检查点的两处载体与状态都须匹配。 */
        private void verifyColumn(CompoundTag root, CompoundTag fields, int x, int y, int z, String carrier,
                                  FoliaChunkCheckpoint.@Nullable Pair pair) throws IOException {
            if (!carrier.isEmpty() && !matchesBlock(root, x, y, z, carrier)) {
                throw new IOException("区块检查点的承载方块不匹配：" + unit);
            }
            if (pair == null) {
                return;
            }
            if (!matchesBlock(root, x, y + 1, z, pair.upperCarrier())) {
                throw new IOException("区块检查点的上格承载方块不匹配：" + unit);
            }
            if (!(fields.get(pair.stateKey()) instanceof ByteArrayTag bytes)
                    || !pair.state().equals(ByteBuffer.wrap(bytes.getAsByteArray()))) {
                throw new IOException("区块检查点的实例字节字段不符：" + pair.stateKey());
            }
        }
    }

    /**
     * @param level 原生世界
     * @param chunkX 区块 X
     * @param chunkZ 区块 Z
     * @return 原生控制器选中的维度目录及区域文件绝对路径
     */
    public static Path file(ServerLevel level, int chunkX, int chunkZ) {
        return key(level.moonrise$getChunkDataController().getCache(), chunkX, chunkZ).path();
    }

    private static FoliaChunkFile key(ChunkSystemRegionFileStorage storage, int x, int z) {
        return new FoliaChunkFile(((IFoliaChunkFolder) storage).teaneko$folder(), x, z);
    }

    /**
     * 在实际移块之前锁住该区块的取像入口。只有已经发布过检查点的实物才能拆除。
     * 卸载阶段不检查 saveChunk 的返回值，必须在仍完整加载时先保留区块。
     *
     * @param level 本次原生动作的世界
     * @param pos 原格
     * @return 已持票且当前没有其他取像或移块时为真，调用方随后必须交回结果
     */
    public static boolean beginRemoval(ServerLevel level, BlockPos pos) {
        if (!TickThread.isTickThreadFor(level, pos) || level.noSave()) {
            return false;
        }
        int x = pos.getX() >> 4;
        int z = pos.getZ() >> 4;
        var chunk = level.getChunkIfLoaded(x, z);
        if (chunk == null || PlatformHooks.get().forceNoSave(chunk)) {
            return false;
        }
        var holder = chunk.moonrise$getChunkHolder();
        if (holder == null || holder.getCurrentChunk() != chunk || !holder.isFullChunkReady()
                || holder.getTicketLevel() > ChunkLevel.FULL_CHUNK_LEVEL) {
            return false;
        }
        var unit = UNITS.get(key(level.moonrise$getChunkDataController().getCache(), x, z));
        if (unit == null || unit.published == 0 || unit.failed.get() || unit.ticket != null || unit.pending != null
                || !FoliaStorageRuntime.permitsRemoval(level, pos)) {
            return false;
        }
        var token = UUID.randomUUID();
        if (!unit.exclusive.compareAndSet(false, true)) {
            return false;
        }
        unit.position = pos.asLong();
        unit.removal = token;
        try {
            var manager = holder.scheduler.chunkHolderManager;
            if (!manager.addTicketAtLevel(Pin.TYPE, x, z, ChunkLevel.FULL_CHUNK_LEVEL, token)) {
                unit.removal = null;
                unit.exclusive.set(false);
                return false;
            }
            return true;
        } catch (RuntimeException | Error failure) {
            unit.fail(failure);
            throw failure;
        }
    }

    /**
     * 同一 Region 在原格、身份和标记已一致，或已确认未移块时同步归票。
     * 结果不明时保留占用和区块票，连最终保存也不得捕获半成品。
     *
     * @param level 取得保护的原世界
     * @param pos 原格
     * @param uncertain 无法确认结果时的原始故障
     * @throws IllegalStateException 原调用位置不符或保留票已丢失
     */
    public static void endRemoval(ServerLevel level, BlockPos pos, @Nullable Throwable uncertain) {
        int x = pos.getX() >> 4;
        int z = pos.getZ() >> 4;
        TickThread.ensureTickThread(level, x, z, "必须在原区域交回移块结果。");
        var unit = UNITS.get(key(level.moonrise$getChunkDataController().getCache(), x, z));
        var token = unit == null ? null : unit.removal;
        if (token == null || unit.position != pos.asLong()) {
            var failure = new IllegalStateException("移块保护与原格不符：" + pos, uncertain);
            FoliaStorageFiles.fail(failure);
            throw failure;
        }
        if (uncertain != null) {
            unit.fail(uncertain);
            return;
        }
        try {
            var chunk = level.getChunkIfLoaded(x, z);
            if (chunk == null || unit.failed.get()) {
                throw new IllegalStateException("受保护的区块已卸载或发生故障：" + pos);
            }
            chunk.markUnsaved();
            if (!level.moonrise$getChunkTaskScheduler().chunkHolderManager
                    .removeTicketAtLevel(Pin.TYPE, x, z, ChunkLevel.FULL_CHUNK_LEVEL, token)) {
                throw new IllegalStateException("移块保护的区块票已丢失：" + pos);
            }
            unit.removal = null;
            unit.exclusive.set(false);
        } catch (RuntimeException | Error failure) {
            unit.fail(failure);
            throw failure;
        }
    }

    /**
     * @param level 箱桶所在世界
     * @param x 区块 X
     * @param z 区块 Z
     * @return 原生箱桶尚未取得占用时，应避开正在移块或取像的区块
     */
    public static boolean busy(ServerLevel level, int x, int z) {
        var unit = UNITS.get(key(level.moonrise$getChunkDataController().getCache(), x, z));
        return unit != null && unit.exclusive.get();
    }

    /** @return 停服批准前是否仍有尚未交回结果的移块 */
    public static boolean removing() {
        return UNITS.values().stream().anyMatch(unit -> unit.removal != null);
    }

    /**
     * 仅在该区块的 Region 调用。取票前检查完整加载和可保存性，不请求生成或加载区块。
     *
     * @param level 所属世界
     * @param chunkX 区块 X
     * @param chunkZ 区块 Z
     * @param fact 本轮前像或已授权的后像
     * @return 实际写者完成正式文件核验的阶段
     * @throws IllegalStateException 区块不能保存、占用票冲突或原版未受理请求
     */
    public static CompletionStage<Void> save(ServerLevel level, int chunkX, int chunkZ, FoliaStorageFact fact) {
        return save(level, chunkX, chunkZ, new Pending(fact));
    }

    /**
     * 在目标 Region 捕获方块及区块持久数据，与箱桶交付共用同一原生保存队列。
     *
     * @param level 所属世界
     * @param unit 按区块实际路径解析的单元
     * @param checkpoint 本次物理检查点约束
     * @return 正式路径复读成功后的代次凭据
     * @throws IllegalStateException 未能接管已加载的目标区块
     */
    public static CompletionStage<FoliaChunkCheckpoint.Published> checkpoint(ServerLevel level, String unit,
                                                                           FoliaChunkCheckpoint checkpoint) {
        var request = new Pending(unit, checkpoint);
        return save(level, checkpoint.x() >> 4, checkpoint.z() >> 4, request).thenApply(ignored ->
                new FoliaChunkCheckpoint.Published(checkpoint.run(), checkpoint.token(), unit, request.generation));
    }

    /** 只在已加载的区块上取票。进入 holder 后的失败永久阻止该单元的后续发布。 */
    private static CompletionStage<Void> save(ServerLevel level, int chunkX, int chunkZ, Pending request) {
        TickThread.ensureTickThread(level, chunkX, chunkZ, "必须在目标所属区域发起区块保存。");
        var chunk = level.getChunkIfLoaded(chunkX, chunkZ);
        if (chunk == null || level.noSave()) {
            throw new IllegalStateException("区块未加载或世界禁止保存。");
        }
        var holder = chunk.moonrise$getChunkHolder();
        if (holder == null || holder.getCurrentChunk() != chunk || !holder.isFullChunkReady()
                || holder.getTicketLevel() > ChunkLevel.FULL_CHUNK_LEVEL) {
            throw new IllegalStateException("区块持有者已退休或正在卸载。");
        }
        var file = key(level.moonrise$getChunkDataController().getCache(), chunkX, chunkZ);
        var existing = UNITS.get(file);
        var unit = existing == null ? new Unit() : existing;
        var fact = request.fact;
        var previous = unit.fact;
        boolean applied = fact != null && fact.applied();
        if (unit.failed.get() || unit.exclusive.get() || unit.pending != null || applied != (unit.ticket != null)
                || previous != null && !previous.unit().equals(request.unit)) {
            throw new IllegalStateException("区块有其他在途保存、故障或存档身份不符。");
        }
        if (fact != null && (previous != null && (!previous.archive().equals(fact.archive())
                || previous.watermark() != fact.previous())
                || previous == null && fact.previous() != 0
                || !applied && previous != null && fact.sequence() <= previous.sequence())) {
            throw new IllegalStateException("区块档案水位与交付请求不符。");
        }
        request.generation = Math.incrementExact(unit.captured);
        if (fact != null && fact.applied()) {
            if (unit.ticket == null || unit.ticket.checkpoint != null || !fact.token().equals(unit.ticket.token)
                    || previous == null || previous.applied()
                    || !previous.token().equals(fact.token()) || !previous.opId().equals(fact.opId())
                    || !previous.run().equals(fact.run()) || previous.sequence() != fact.sequence()
                    || previous.generation() >= fact.generation() || !previous.before().equals(fact.before())
                    || !previous.after().equals(fact.after()) || !previous.identity().equals(fact.identity())
                    || !previous.endpoint().equals(fact.endpoint())
                    || !previous.beforeReceipt().equals(fact.beforeReceipt())
                    || !previous.afterReceipt().equals(fact.afterReceipt())) {
                throw new IllegalStateException("区块后像与已保存的前像不是同一票。");
            }
        } else {
            if (!holder.scheduler.chunkHolderManager.addTicketAtLevel(Pin.TYPE, chunkX, chunkZ,
                    ChunkLevel.FULL_CHUNK_LEVEL, request.token)) {
                throw new IllegalStateException("无法保留已加载区块。");
            }
            unit.ticket = request;
            var occupied = UNITS.putIfAbsent(file, unit);
            if (occupied != null && occupied != unit) {
                holder.scheduler.chunkHolderManager.removeTicketAtLevel(Pin.TYPE, chunkX, chunkZ,
                        ChunkLevel.FULL_CHUNK_LEVEL, request.token);
                throw new IllegalStateException("其他世界正在写入相同的区块文件。");
            }
        }
        unit.captured = request.generation;
        unit.pending = request;
        try {
            chunk.markUnsaved();
            var stat = holder.save(false);
            if (stat == null || !stat.savedChunk() || !request.scheduled) {
                throw new IllegalStateException("区块保存被跳过或未交给 Moonrise。");
            }
        } catch (RuntimeException | Error error) {
            unit.fail(error);
            if (request.checkpoint != null) {
                unit.pending = null;
                try {
                    release(level, chunkX, chunkZ, request.token);
                } catch (RuntimeException | Error cleanup) {
                    error.addSuppressed(cleanup);
                }
            }
            throw error;
        }
        // #31 取消或折叠任务时可能没有失败回调。超时进入故障停服，不能当作未发生改动。
        return request.result.orTimeout(30, TimeUnit.SECONDS).whenComplete((ignored, failure) -> {
            if (failure != null) {
                unit.fail(failure);
            }
            if (failure == null || request.checkpoint != null) {
                unit.pending = null;
            }
        }).minimalCompletionStage();
    }

    /**
     * 交付结案或检查点结束后由所属 Region 移除原票。失败的交付仍有在途保护，不能释放。
     *
     * @param level 已保留区块所在的原生世界
     * @param chunkX 区块 X
     * @param chunkZ 区块 Z
     * @param token 当前独占票
     * @throws IllegalStateException 原生保存未结束或无法归还原票
     */
    public static void release(ServerLevel level, int chunkX, int chunkZ, UUID token) {
        TickThread.ensureTickThread(level, chunkX, chunkZ, "必须在目标所属区域释放区块保存票。");
        var unit = UNITS.get(key(level.moonrise$getChunkDataController().getCache(), chunkX, chunkZ));
        var ticket = unit == null ? null : unit.ticket;
        if (ticket == null || !token.equals(ticket.token)) {
            return;
        }
        if (unit.failed.get() && ticket.checkpoint == null || unit.pending != null
                || !level.moonrise$getChunkTaskScheduler().chunkHolderManager
                .removeTicketAtLevel(Pin.TYPE, chunkX, chunkZ, ChunkLevel.FULL_CHUNK_LEVEL, token)) {
            throw new IllegalStateException("区块仍在写入或持有票丢失。");
        }
        unit.ticket = null;
    }

    /**
     * @param holder 正在进入原生保存的区块持有者
     * @return 应保留脏位并延后普通保存时为真
     */
    public static boolean defer(NewChunkHolder holder) {
        if (UNITS.isEmpty()) {
            return false;
        }
        var unit = UNITS.get(key(holder.world.moonrise$getChunkDataController().getCache(), holder.chunkX, holder.chunkZ));
        if (unit == null) {
            return false;
        }
        if (unit.exclusive.get() || unit.failed.get()) {
            return true;
        }
        if (unit.ticket == null) {
            return false;
        }
        var pending = unit.pending;
        if (pending != null && pending.requested) {
            pending.requested = false;
            return false;
        }
        return true;
    }

    /**
     * 受保护单元的编码任务拒绝入队时，中止后续 scheduleSave，避免排空一直等候未完成的快照。
     *
     * @param holder 原版保存任务的持有者
     * @throws IllegalStateException 受保护区块的保存未能排队
     */
    public static void cancelled(NewChunkHolder holder) {
        if (!UNITS.isEmpty()) {
            var file = key(holder.world.moonrise$getChunkDataController().getCache(), holder.chunkX, holder.chunkZ);
            var unit = UNITS.get(file);
            if (unit != null) {
                var failure = new IllegalStateException("区块保存任务未能入队：" + file);
                unit.fail(failure);
                throw failure;
            }
        }
    }

    /**
     * #31 允许卸载中的区块直接从 Moonrise 尚未发布的最新快照重载。已持久化的单元不能在读盘或
     * 解码失败后生成空白区块，也不能从旧快照继续运行。这里只核对异步加载任务持有的数据。
     *
     * @param storage 区块数据控制器使用的缓存
     * @param x 区块 X
     * @param z 区块 Z
     * @param root Moonrise 返回的原始区块，或即将生成空区块时的空值
     * @param failure 原生读盘异常
     * @return 应沿原生加载任务传给等待者的异常，允许继续加载时为空
     */
    public static @Nullable IOException loadFailure(ChunkSystemRegionFileStorage storage, int x, int z,
                                                    @Nullable CompoundTag root, @Nullable Throwable failure) {
        if (UNITS.isEmpty()) {
            return null;
        }
        var file = key(storage, x, z);
        var unit = UNITS.get(file);
        if (unit == null || unit.published == 0) {
            return null;
        }
        try {
            if (failure != null || root == null || unit.failed.get() || generation(root) != unit.captured
                    || !IntTag.valueOf(x).equals(root.get("xPos")) || !IntTag.valueOf(z).equals(root.get("zPos"))) {
                throw new IOException("受保护区块加载失败或快照代次、坐标不符：" + file, failure);
            }
            FoliaNativeProof.verifyInherited(root, unit.fact);
            return null;
        } catch (IOException error) {
            unit.fail(error);
            return error;
        }
    }

    /**
     * 仅在原版完成排队后记录，避免把 holder 内捕获异常后返回的 true 当作排队成功。
     *
     * @param holder 实际调用 Moonrise 的区块持有者
     */
    public static void scheduled(NewChunkHolder holder) {
        if (!UNITS.isEmpty()) {
            var unit = UNITS.get(key(holder.world.moonrise$getChunkDataController().getCache(), holder.chunkX, holder.chunkZ));
            var pending = unit == null ? null : unit.pending;
            if (pending != null) {
                pending.scheduled = true;
            }
        }
    }

    /**
     * 在 Region 捕获普通和工坊保存共同使用的整块原生快照。只有认领方的快照承载新水位。
     *
     * @param level 区块所属世界
     * @param chunk 当前实际保存的原生区块
     * @return 脱离实际区块、尚未执行异步编码的原版快照
     * @throws IllegalStateException 原生快照缺少方块实体
     */
    public static SerializableChunkData capture(ServerLevel level, ChunkAccess chunk) {
        var pos = chunk.getPos();
        var unit = UNITS.isEmpty() ? null
                : UNITS.get(key(level.moonrise$getChunkDataController().getCache(), pos.x(), pos.z()));
        if (unit == null) {
            return SerializableChunkData.copyOf(level, chunk);
        }
        if (!unit.exclusive.compareAndSet(false, true)) {
            throw new IllegalStateException("移块或取像期间不能再次捕获同一区块：" + pos);
        }
        try {
            var pending = unit.pending;
            var previous = unit.fact;
            var fact = pending == null || pending.fact == null ? previous : pending.fact;
            long generation = pending == null ? Math.incrementExact(unit.captured) : pending.generation;
            unit.captured = generation;
            var snapshot = SerializableChunkData.copyOf(level, chunk);
            if (snapshot.blockEntities().size() != chunk.getBlockEntitiesPos().size()) {
                throw new IllegalStateException("原版区块快照遗漏方块实体。");
            }
            ((IFoliaChunkSnapshot) (Object) snapshot).teaneko$bind(() -> {
                try {
                    var root = snapshot.write();
                    root.putLong(GENERATION, generation);
                    if (fact != null) {
                        FoliaNativeProof.stamp(root, fact);
                    }
                    if (pending != null) {
                        pending.verify(root, previous);
                    }
                    return root;
                } catch (IOException error) {
                    unit.fail(error);
                    throw new UncheckedIOException(error);
                } catch (RuntimeException | Error error) {
                    unit.fail(error);
                    throw error;
                }
            });
            return snapshot;
        } catch (RuntimeException | Error error) {
            unit.fail(error);
            throw error;
        } finally {
            unit.exclusive.set(false);
        }
    }

    /**
     * Moonrise 压缩线程。检查原版确实接受了本份 NBT，拒绝压缩超限后的隐式删除。
     *
     * @param storage 区块数据控制器借用的原生缓存
     * @param x 区块 X
     * @param z 区块 Z
     * @param root 原版内容，显式删除请求为空
     * @return 原版写入句柄
     * @throws IOException 编码失败或原版更改了写入意图
     */
    public static WriteData startWrite(ChunkSystemRegionFileStorage storage, int x, int z, @Nullable CompoundTag root)
            throws IOException {
        var unit = UNITS.isEmpty() ? null : UNITS.get(key(storage, x, z));
        try {
            var data = storage.moonrise$startWrite(x, z, root);
            if (data.input() != root || root != null && data.result() != WRITE) {
                throw new IOException("原版未能完整编码区块，禁止转为删除。");
            }
            return data;
        } catch (IOException | RuntimeException | Error error) {
            if (unit != null) {
                unit.fail(error);
            }
            throw error;
        }
    }

    /**
     * Moonrise 同一物理区域的排他 I/O 队列。早于首次认领的任务可能仍在队列中，
     * 在保护帧排队后不再允许它发布。证明在正式文件复读和逐槽核实后才完成。
     *
     * @param storage 区块数据控制器借用的原生缓存
     * @param x 区块 X
     * @param z 区块 Z
     * @param data 原生压缩结果
     * @throws IOException 删除、代次矛盾、正式路径复读或持久化失败
     */
    public static void finishWrite(ChunkSystemRegionFileStorage storage, int x, int z, WriteData data)
            throws IOException {
        var file = key(storage, x, z);
        var unit = UNITS.get(file);
        if (unit == null) {
            storage.moonrise$finishWrite(x, z, data);
            return;
        }
        try {
            var root = data.input();
            if (unit.failed.get() || data.result() != WRITE || root == null) {
                throw new IOException("禁止删除受保护区块或在失败后继续写入：" + file);
            }
            long generation = generation(root);
            Pending pending;
            synchronized (unit) {
                pending = unit.pending;
                if (generation == 0 || generation <= unit.published
                        || pending != null && generation < pending.generation) {
                    // 仅丢弃已由更新快照接管的旧保存，绝不把旧内容贴上当前票。
                    return;
                }
                if (generation > unit.captured || pending != null && generation != pending.generation
                        || !IntTag.valueOf(x).equals(root.get("xPos")) || !IntTag.valueOf(z).equals(root.get("zPos"))) {
                    throw new IOException("区块捕获与发布次序或坐标不符：" + file);
                }
                if (pending == null) {
                    FoliaNativeProof.verifyInherited(root, unit.fact);
                } else {
                    pending.verify(root, unit.fact);
                    if (unit.published == 0) {
                        FoliaStorageFiles.prepare(pending.unit);
                        FoliaRegionJournal.protect(file.path());
                    }
                    if (pending.fact != null) {
                        // 首笔交付也可能发生在已有多个物理代次的区块。登记操作按单元幂等。
                        FoliaStorageFiles.register(pending.unit);
                    }
                }
                AUTHORIZED.set(data);
                try {
                    storage.moonrise$finishWrite(x, z, data);
                } finally {
                    AUTHORIZED.remove();
                }
                var disk = file.read();
                if (!root.equals(disk)) {
                    throw new IOException("正式区块数据与原版快照不符：" + file);
                }
                if (pending != null) {
                    pending.verify(disk, unit.fact);
                }
                if (pending != null && pending.fact != null) {
                    unit.fact = pending.fact;
                } else {
                    unit.fact = FoliaNativeProof.read(disk).orElse(null);
                }
                unit.published = generation;
            }
            if (pending != null) {
                pending.result.complete(null);
            }
        } catch (IOException | RuntimeException | Error error) {
            unit.fail(error);
            throw error;
        }
    }

    /**
     * 在 RegionFileStorage 实际调用 clear 或 write 前核对写者身份。
     *
     * @param folder 原生存储目录
     * @param x 区块 X
     * @param z 区块 Z
     * @param data 原生句柄，直接写入为 null
     * @throws IOException 非空内容转删除，或旁路写者试图覆盖已接管的区块
     */
    public static void checkWrite(Path folder, int x, int z, @Nullable WriteData data) throws IOException {
        if (data != null && data.result() != WRITE && data.input() != null) {
            throw new IOException("非空的原版保存不得转换为删除。");
        }
        if (!UNITS.isEmpty() && UNITS.containsKey(new FoliaChunkFile(folder, x, z))
                && (data == null || data.result() != WRITE || AUTHORIZED.get() != data)) {
            throw new IOException("拒绝直接覆盖或清除受保护的区块。");
        }
    }

    /** 由停服线程在最后一轮 Moonrise 排空后核账。任何丢失的最后一次普通保存也必须报告。 */
    public static void shutdown() {
        UNITS.forEach((file, unit) -> {
            if (unit.exclusive.get() || unit.pending != null || unit.ticket != null || unit.published != unit.captured) {
                unit.fail(new IllegalStateException("停服后区块仍有未完成的占用或保存：" + file));
            }
        });
    }

    /**
     * 仅有位置登记时，已发布检查点必须继续隔离旧写者。未发布时允许保留原版区块，
     * 不能因邻块已经接管区域文件而把本块也认作已发布。
     *
     * @param file 原生区域文件
     * @param chunkX 区块 X
     * @param chunkZ 区块 Z
     * @param online 启动时为已发布的区块恢复写者
     * @throws IOException 丢失交付登记、区域保护或区块数据损坏
     */
    public static void verifyLocation(Path file, int chunkX, int chunkZ, boolean online) throws IOException {
        boolean protectedFile = FoliaRegionJournal.registered(file);
        if (!protectedFile && Files.isRegularFile(file, NOFOLLOW_LINKS) && Files.size(file) == 0) {
            // 首次 CREATE 至写入空头之间断电，只能按未发布处理，冷读不初始化文件。
            return;
        }
        var root = read(file, chunkX, chunkZ).orElse(null);
        if (root == null) {
            return;
        }
        FoliaNativeProof.verifyInherited(root, null);
        if (generation(root) == 0) {
            return;
        }
        if (!protectedFile) {
            throw new IOException("已有区块检查点缺少区域保护：" + file);
        }
        if (online) {
            recover(file, chunkX, chunkZ, false);
        }
    }

    /**
     * 物理层完成恢复和核验后，在世界首读前按正式文件续代。首笔登记至首个前像发布之间
     * 可能断电，此时该单元尚无原生票。
     *
     * @param file 维度实际区域文件
     * @param chunkX 区块 X
     * @param chunkZ 区块 Z
     * @param repair 调用方已经完成相应模式的物理核验，本层不改写任何区块
     * @throws IOException 正式文件、标记或代次损坏
     */
    public static void recover(Path file, int chunkX, int chunkZ, boolean repair) throws IOException {
        var location = location(file, chunkX, chunkZ);
        var root = location.read();
        var unit = new Unit();
        if (root != null) {
            unit.fact = FoliaNativeProof.read(root).orElse(null);
            unit.published = generation(root);
            unit.captured = unit.published;
            if (unit.fact != null && unit.published == 0) {
                throw new IOException("已有区块证明缺少捕获代次：" + file);
            }
        }
        var prior = UNITS.putIfAbsent(location, unit);
        if (prior != null && (prior.ticket != null || prior.failed.get() || prior.published != unit.published
                || prior.captured != prior.published || !Objects.equals(prior.fact, unit.fact))) {
            throw new IOException("不可在有活动写者时重置区块保存代次：" + file);
        }
    }

    /**
     * 读取真实区域入口，在线时与该单元的正式发布互斥。
     *
     * @param file 维度实际区域文件
     * @param chunkX 区块 X
     * @param chunkZ 区块 Z
     * @return 正式区块根，空表示该槽尚未存盘
     * @throws IOException 坐标、目录或文件内容不符
     */
    public static Optional<CompoundTag> read(Path file, int chunkX, int chunkZ) throws IOException {
        var location = location(file, chunkX, chunkZ);
        var unit = UNITS.get(location);
        if (unit == null) {
            var root = location.read();
            if (root != null && generation(root) == 0 && FoliaNativeProof.read(root).isPresent()) {
                throw new IOException("离线区块证明缺少捕获代次：" + location);
            }
            return Optional.ofNullable(root);
        }
        synchronized (unit) {
            var root = location.read();
            if (unit.failed.get() || (root == null ? 0 : generation(root)) != unit.published
                    || !Objects.equals(unit.fact, root == null ? null : FoliaNativeProof.read(root).orElse(null))) {
                throw new IOException("区块保存代次或检查点与正式路径不符：" + location);
            }
            return Optional.ofNullable(root);
        }
    }

    /** 先校验物理文件名，再读取该坐标对应的头槽。 */
    private static FoliaChunkFile location(Path file, int x, int z) throws IOException {
        var location = new FoliaChunkFile(file.toAbsolutePath().getParent(), x, z);
        if (!file.toAbsolutePath().normalize().equals(location.path())) {
            throw new IOException("区块坐标与区域文件名不符：" + file);
        }
        return location;
    }

    /** 只有未被保护的旧快照才允许没有捕获代次。 */
    private static long generation(CompoundTag root) throws IOException {
        var raw = root.get(GENERATION);
        if (raw == null) {
            return 0;
        }
        if (!(raw instanceof LongTag value) || value.longValue() <= 0
                || !IntTag.valueOf(5023).equals(root.get("DataVersion"))
                || !"minecraft:full".equals(root.getStringOr("Status", ""))) {
            throw new IOException("受保护的区块代次、版本或完整状态无效。");
        }
        return value.longValue();
    }

    /**
     * 按 #31 的区段布局解析方块，不能只依赖可能残留的方块实体。每个 long 单独打包，
     * 末尾不足一个索引的位不跨字拼接。
     *
     * @param root 原版完整区块
     * @param x 方块 X
     * @param y 方块 Y
     * @param z 方块 Z
     * @param type 原版方块的完整标识
     * @return 目标格与方块匹配，箱子还须保持单箱形状
     * @throws IOException 区段、调色板或索引损坏
     */
    public static boolean matchesBlock(CompoundTag root, int x, int y, int z, String type) throws IOException {
        if (!IntTag.valueOf(x >> 4).equals(root.get("xPos")) || !IntTag.valueOf(z >> 4).equals(root.get("zPos"))
                || !(root.get("sections") instanceof ListTag sections)) {
            throw new IOException("方块坐标与区块不符或区段列表丢失。");
        }
        CompoundTag states = null;
        for (var entry : sections) {
            if (!(entry instanceof CompoundTag section) || !(section.get("Y") instanceof ByteTag height)) {
                throw new IOException("区段高度格式错误。");
            }
            if (height.intValue() == y >> 4) {
                if (states != null || !(section.get("block_states") instanceof CompoundTag blocks)) {
                    throw new IOException("目标区段重复或缺少方块状态。");
                }
                states = blocks;
            }
        }
        if (states == null || !(states.get("palette") instanceof ListTag palette) || palette.isEmpty()
                || palette.size() > 4096) {
            throw new IOException("目标区段缺失或调色板无效。");
        }
        int index = 0;
        if (palette.size() > 1) {
            int bits = Math.max(4, Integer.SIZE - Integer.numberOfLeadingZeros(palette.size() - 1));
            int perWord = Long.SIZE / bits;
            int slot = ((y & 15) << 8) | ((z & 15) << 4) | (x & 15);
            var data = states.getLongArray("data").orElseThrow(() -> new IOException("缺少区段索引。"));
            if (data.length != Math.ceilDiv(4096, perWord)) {
                throw new IOException("区段索引长度不符。");
            }
            index = (int) (data[slot / perWord] >>> ((slot % perWord) * bits)) & ((1 << bits) - 1);
        }
        // #31 的默认状态编码为标识字符串，单箱即为箱子的默认形状。
        if (index < palette.size() && palette.get(index) instanceof StringTag id) {
            return type.equals(id.value());
        }
        if (index >= palette.size() || !(palette.get(index) instanceof CompoundTag state)
                || state.getString("id").isEmpty()) {
            throw new IOException("区段索引越界或方块标识损坏。");
        }
        if (!type.equals(state.getStringOr("id", ""))) {
            return false;
        }
        if ("minecraft:hopper".equals(type)) {
            return "down".equals(state.getCompoundOrEmpty("properties").getString("facing")
                    .orElseThrow(() -> new IOException("缺少漏斗朝向。")));
        }
        if (!"minecraft:chest".equals(type)) {
            return true;
        }
        var shape = state.getCompoundOrEmpty("properties").getString("type")
                .orElseThrow(() -> new IOException("缺少箱子形状。"));
        return switch (shape) {
            case "single" -> true;
            case "left", "right" -> false;
            default -> throw new IOException("无法识别箱子形状。");
        };
    }
}
