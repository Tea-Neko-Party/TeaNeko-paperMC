package org.zexnocs.folia.storage.player;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Inventory;
import org.jspecify.annotations.Nullable;
import org.zexnocs.folia.storage.FoliaNativeProof;
import org.zexnocs.folia.storage.FoliaSlotMutation;
import org.zexnocs.folia.storage.FoliaStorageFiles;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * 单个玩家文件的捕获代次和写入队列。登记只占用内存锁，持久化只消费脱离实体的完整快照。
 * 任何写入失败都会截断后续发布，防止未验证的普通保存覆盖最后已知文件。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
final class FoliaPlayerWriter {
    final Path file;
    private final FoliaPlayerDisk disk;
    final UUID id;
    private final Executor io;
    private CompletableFuture<Void> tail = CompletableFuture.completedFuture(null);
    private long generation;
    private @Nullable FoliaStorageFact last;
    private @Nullable CompletableFuture<Void> baseline;
    int entity;
    volatile @Nullable UUID token;
    boolean capturing;
    boolean mutated;
    boolean offhand;
    boolean hideSelected;
    private boolean attempted;
    @Nullable FoliaSlotMutation mutation;
    @Nullable CompletableFuture<Void> releasing;

    FoliaPlayerWriter(Path file, UUID id, long generation, @Nullable FoliaStorageFact last, Executor io) {
        this.file = file;
        this.disk = new FoliaPlayerDisk(file.getParent(), id);
        this.id = id;
        this.generation = generation;
        this.last = last;
        this.io = io;
    }

    /** 新连接不可继承旧写者的授权，也不能在其正式发布前装入旧存档。 */
    synchronized void checkLogin(Path path) {
        if (!file.equals(path) || entity != 0 || busy()) {
            throw new IllegalStateException("玩家存档仍被占用或保存失败：" + id);
        }
    }

    /** 预留单元和仍在发布中的离服保存都不能被新连接越过。 */
    synchronized boolean busy() {
        return token != null || !tail.isDone() || tail.isCompletedExceptionally();
    }

    /** 首次登记后可能在写出前像之前断电，此时没有需要继承的旧检查点。 */
    synchronized boolean unmarked() {
        return last == null && token == null;
    }

    /** 玩家目录已经完成装档检查，此处仅在短锁内验证读盘期间没有新授权或旧实体写入。 */
    synchronized void checkLoaded(Path path, Optional<CompoundTag> loaded) throws IOException {
        checkLogin(path);
        if (generation != (loaded.isPresent() ? FoliaPlayerStorage.generation(loaded.get()) : 0)) {
            throw new IOException("登录读取的玩家存档已经过期：" + id);
        }
        if (loaded.isPresent()) {
            FoliaNativeProof.verifyInherited(loaded.get(), last);
        }
    }

    /** 锁定玩家及票号，拒绝沿用旧连接或重复登记同一阶段。 */
    synchronized void reserve(int owner, FoliaStorageFact fact) {
        if (entity != owner || tail.isCompletedExceptionally() || capturing || mutation != null) {
            throw new IllegalStateException("玩家实体已经更换或写者不可用：" + id);
        }
        if (fact.applied()) {
            if (!fact.token().equals(token) || !mutated || last == null || last.applied()
                    || !last.opId().equals(fact.opId()) || !last.archive().equals(fact.archive())
                    || !last.run().equals(fact.run()) || !last.unit().equals(fact.unit())
                    || last.sequence() != fact.sequence() || last.previous() != fact.previous()
                    || !last.before().equals(fact.before()) || !last.after().equals(fact.after())
                    || !last.identity().equals(fact.identity()) || !last.endpoint().equals(fact.endpoint())
                    || !last.beforeReceipt().equals(fact.beforeReceipt())
                    || !last.afterReceipt().equals(fact.afterReceipt()) || fact.generation() <= last.generation()) {
                throw new IllegalStateException("玩家后像没有匹配的已授权前像：" + id);
            }
        } else {
            if (token != null || last == null && fact.previous() != 0 || last != null
                    && (!last.archive().equals(fact.archive()) || !last.unit().equals(fact.unit())
                    || !last.endpoint().equals(fact.endpoint()) || !last.identity().equals(fact.identity())
                    || last.sequence() >= fact.sequence() || last.watermark() != fact.previous())) {
                throw new IllegalStateException("玩家单元票号、顺序或成交水位不符：" + id);
            }
            hideSelected = false;
            token = fact.token();
            attempted = false;
            baseline = null;
        }
    }

    /** 只有本票前像已经签发时才允许一次同步改槽，失败回滚也不能重新执行。 */
    synchronized void begin(int owner, UUID permit, int[] slots) {
        if (entity != owner || !permit.equals(token) || attempted || capturing || releasing != null
                || baseline == null || !baseline.isDone() || baseline.isCompletedExceptionally()
                || tail.isCompletedExceptionally()) {
            throw new IllegalStateException("玩家改槽票无效或重复进入：" + id);
        }
        if (offhand && (slots.length < 1 || slots.length > 2 || slots[0] != Inventory.SLOT_OFFHAND
                || slots.length == 2 && (slots[1] < 0 || slots[1] >= Inventory.SELECTION_SIZE))) {
            throw new IllegalArgumentException("副手改槽窗口只能保护副手及可选的主手快捷槽。");
        }
        mutation = new FoliaSlotMutation(slots, offhand ? Inventory.SLOT_OFFHAND + 1 : Inventory.INVENTORY_SIZE);
        attempted = true;
    }

    /** 仅在拥有域捕获完成后调用。普通保存继承捕获时的票据，不能在磁盘线程补贴新票。 */
    synchronized CompletableFuture<Void> enqueue(CompoundTag snapshot, @Nullable FoliaStorageFact proof) {
        var fact = proof == null ? last : proof;
        if (fact == null || tail.isCompletedExceptionally()) {
            throw new IllegalStateException("玩家原生写者缺少有效保存依据：" + id);
        }
        var checkpoint = last;
        long previous = generation;
        generation = Math.incrementExact(previous);
        snapshot.putLong(FoliaPlayerStorage.GENERATION, generation);
        boolean exact = token != null;
        last = fact;
        tail = tail.thenRunAsync(() -> {
            try {
                FoliaNativeProof.stamp(snapshot, fact);
                if (exact) {
                    FoliaNativeProof.verify(snapshot, fact);
                }
                if (previous == 0) {
                    FoliaStorageFiles.register(fact.unit());
                }
                var actual = disk.publish(snapshot, previous, checkpoint);
                if (exact) {
                    FoliaNativeProof.verify(actual, fact);
                }
            } catch (IOException e) {
                throw new UncheckedIOException("玩家存档持久写入失败：" + id, e);
            }
        }, io);
        if (proof != null && !proof.applied()) {
            baseline = tail;
        }
        tail.whenComplete((ignored, failure) -> {
            if (failure != null) {
                FoliaStorageFiles.fail(failure);
            }
        });
        return tail.copy();
    }

    /** 取当前已经捕获的队尾，供原票释放和最后一次原版停服保存收尾。 */
    synchronized CompletableFuture<Void> completion() {
        return tail;
    }
}
