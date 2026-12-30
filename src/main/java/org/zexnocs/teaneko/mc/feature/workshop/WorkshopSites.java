package org.zexnocs.teaneko.mc.feature.workshop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver.Change;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopProduction.InvalidStateException;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopSites;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * 工坊实物登记。区块只保存可校对的归属锚点，不复制产物和库存。
 * 先验证正式区块文件再登记或退役，数据库确认后复核现场，实物仍一致才发布在线资格。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
@Service
final class WorkshopSites implements IWorkshopSites, AutoCloseable {
    private final FoliaBlockField<String> anchors = new FoliaBlockField<>(
            new NamespacedKey("teaneko", "workshop/site"), PersistentDataType.STRING);
    private final WorkshopPlots plots = new WorkshopPlots();
    // 平台在同一事件的不同优先级之间转交执行权。只有实际到达的终态回调能取走该票。
    private final Map<UUID, WorkshopWriters.Lease> placements = new ConcurrentHashMap<>();
    private final Map<UUID, BreakPermit> breaks = new ConcurrentHashMap<>();
    // 每次启动首次加载时也接管历史机器。此后同一锚点的卸载、重载不再触发整块写入。
    private final Map<MachineRef, WorkshopAnchor> verified = new ConcurrentHashMap<>();
    // 同一坏修订可能先被补扫隔离，随后才轮到登记的 Region 回调。其他未决仍须按写入失败处理。
    private final Map<MachineRef, Long> invalidInventory = new ConcurrentHashMap<>();
    // 仅跟踪已核对原位、正在等候核限的旧壳。按加载代次合并并发的复查请求。
    private final Set<MachineRef> shells = ConcurrentHashMap.newKeySet();
    private final Map<MachineRef, Activation> activating = new ConcurrentHashMap<>();
    private final WorkshopPermits permits;
    private final WorkshopStore store;
    private final WorkshopEvents events;
    private final WorkshopTransactions transactions;
    private final WorkshopClaims claims;
    private final WorkshopProduction production;
    private final WorkshopPresence presence;
    private final FoliaBlockService blocks;
    private final FoliaBlockPersistence persistence;
    private final FoliaExecutionService execution;
    private final ILogger logger;
    private final FoliaMessages labels;
    private @Nullable List<CompletableFuture<Void>> initial = new ArrayList<>();
    private volatile boolean indexed;
    private volatile boolean closed;

    WorkshopSites(WorkshopStore store, WorkshopEvents events, WorkshopTransactions transactions,
                  WorkshopProduction production, WorkshopPresence presence, FoliaBlockService blocks,
                  FoliaBlockPersistence persistence, FoliaExecutionService execution, ILogger logger, WorkshopClaims claims,
                  @Value("${teaneko.mc.data-directory}") String directory) {
        this.store = store;
        this.events = events;
        this.transactions = transactions;
        this.claims = claims;
        this.production = production;
        this.presence = presence;
        this.blocks = blocks;
        this.persistence = persistence;
        this.execution = execution;
        this.logger = logger;
        this.permits = new WorkshopPermits(store, plots, logger, this::activateShells);
        this.labels = FoliaMessages.load(Path.of(directory), "workshop");
        persistence.protectRemovals(anchors, WorkshopReturn.PREFIX);
    }

    /** 先装入所有离线占位，再向区块事件发布目录。 */
    void restore(WorkshopStore.Recovery recovery) {
        if (closed) {
            return;
        }
        permits.restore(recovery.grants());
        for (var ref : recovery.machines()) {
            if (!plots.restore(ref) || !presence.register(ref) || store.retired(ref.instanceId())) {
                throw new IllegalStateException("工坊目录的实例或位置存在冲突：" + ref);
            }
        }
        indexed = true;
        logger.info("猫猫工坊", "已读取 " + recovery.machines().size() + " 台机器，等待核对已加载区块。");
    }

    /** 本区块的所有锚点都读完后，才可解除旧开放标记。 */
    void scan(Chunk chunk) {
        if (!indexed || closed) {
            return;
        }
        var area = new WorkshopArea(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ());
        var writer = store.writers().enter("区块核对", area.world());
        if (writer == null) {
            return;
        }
        finishEvent(writer, () -> scan(chunk, area, writer));
    }

    /** 同一区块的补录、续办拆除和许可换代都在本次扫描退票前接管各自的任务。 */
    private void scan(Chunk chunk, WorkshopArea area, WorkshopWriters.Lease writer) {
        plots.accounted(area, false);
        var scan = permits.beginScan(area);
        var found = anchors.positions(chunk);
        var removals = new ArrayList<WorkshopAnchor>();
        boolean readable = true;
        for (var position : found) {
            var anchor = readAnchor(chunk, position);
            if (anchor == null) {
                continue;
            }
            var block = chunk.getBlock(position.x() & 15, position.y(), position.z() & 15);
            FoliaBlockInstance instance;
            try {
                instance = blocks.find(block).orElse(null);
            } catch (IllegalArgumentException | IllegalStateException invalid) {
                if (!PlanterTier.isPlanter(anchor.ref().type())) {
                    throw invalid;
                }
                // 仅隔离本格读取失败。没有验明身份，尤其不能据此把拆机标记下的原格当成空格。
                readable = false;
                conflict(position, "栽培盆持久身份无法读取，" + invalid.getMessage());
                continue;
            }
            // 仅已结案的同号退役可在普通方块上复核原文并清标。尚需退役时仍要正式证明旧格为空。
            if (anchor.removalRevision() > 0 && instance == null
                    && (anchor.receipt() == null || anchor.receipt().archive().equals(store.archive())
                    && (block.getType() == Material.AIR || store.retiredBy(anchor.ref().instanceId(), anchor.operation())))) {
                if (resumeRemoval(chunk, anchor, writer)) {
                    removals.add(anchor);
                }
            } else if (anchor.removalRevision() == 0 && instance != null && block.getType() == instance.carrier()) {
                load(block, instance, anchor, writer);
            } else {
                conflict(position, "区块锚点与现场实物不符");
            }
        }
        // 同一区块可能有多份已验空的拆机标记。全部认领后再让第一笔解除成员关系。
        for (var marker : removals) {
            persist(marker, null, writer, null, null);
        }
        for (var ref : presence.registered(area)) {
            if (!found.contains(ref.position()) && !presence.breaking(ref)) {
                conflict(ref.position(), "已登记的机器缺少区块锚点");
            }
        }
        boolean accounted = plantersAccountedFor(chunk, area) && readable;
        plots.accounted(area, accounted);
        if (scan != null) {
            permits.scanned(area, scan, accounted, writer);
        }
        activateShells(area);
    }

    /**
     * 旧许可可能先于首登站点落库。按平台身份反查，才能发现连锚点键都已丢失的盆。
     * 现场预留使用操作号，恢复占位使用实例号，核对归属和登记实例时不能把两者混用。
     */
    private boolean plantersAccountedFor(Chunk chunk, WorkshopArea area) {
        boolean complete = true;
        for (var tier : PlanterTier.values()) {
            Map<FoliaBlockPosition, FoliaBlockInstance> planters;
            try {
                planters = blocks.findAll(chunk, tier.key());
            } catch (IllegalStateException failure) {
                logger.error("猫猫工坊", "无法确认区块内的栽培盆，保留盆位保护：" + area, failure);
                return false;
            }
            for (var entry : planters.entrySet()) {
                var position = entry.getKey();
                var ref = presence.at(position);
                var claim = plots.claim(position);
                var instance = entry.getValue();
                if (ref == null || instance.carrier() != Material.GLASS || !instance.type().equals(ref.type())
                        || !ref.instanceId().equals(instance.instanceId())
                        || claim == null || !instance.type().equals(claim.type())
                        || !claim.owner().equals(ref.ownerId())) {
                    logger.warn("猫猫工坊", "栽培盆尚未计入完整登记，保留盆位保护：" + position);
                    complete = false;
                }
            }
        }
        return complete;
    }

    void warm(WorkshopArea area) {
        if (presence.active() && !closed && !permits.ready(area)) {
            permits.demand(area, true);
        }
    }

    void unloading(WorkshopArea area) {
        permits.demand(area, false);
    }

    @Override
    public void report(Player player, String error) {
        player.sendMessage(Component.text(labels.text("workshop.teaneko.error." + error), NamedTextColor.YELLOW));
    }

    /** 放置前先检查旧凭证。未完成的拆除和待核的孤立锚点都不能被新放置覆盖。 */
    @Override
    public boolean reserve(Block block, Player actor, NamespacedKey type, UUID ticket) {
        var position = FoliaBlockPosition.capture(block);
        var writer = presence.active() && !closed ? store.writers().enter("放置预留", ticket) : null;
        if (writer == null) {
            report(actor, "retry");
            return false;
        }
        boolean accepted = false;
        try {
            if (anchors.read(block.getChunk(), position).isPresent()) {
                report(actor, "occupied");
                return false;
            }
            var claim = new WorkshopPlots.Claim(ticket, actor.getUniqueId(), type);
            var admission = permits.reserve(position, claim, writer);
            if (admission == WorkshopPlots.Admission.ACCEPTED) {
                accepted = hold(placements, ticket, writer);
                return accepted;
            }
            if (admission == WorkshopPlots.Admission.PAUSED) {
                report(actor, "paused");
                return false;
            }
            if (admission == WorkshopPlots.Admission.RETRY && PlanterTier.isPlanter(type)) {
                warm(WorkshopArea.at(position));
            }
            report(actor, admission == WorkshopPlots.Admission.LIMIT ? "limit" : "retry");
            return false;
        } catch (RuntimeException | Error failure) {
            writer.fail(failure);
            throw failure;
        } finally {
            if (!accepted) {
                writer.close();
            }
        }
    }

    /** 与强制停用互斥。正常排空仍保留已受理的事件，直到平台通知撤销或交付实物。 */
    private synchronized <T> boolean hold(Map<UUID, T> waiting, UUID key, T ticket) {
        if (closed) {
            return false;
        }
        if (waiting.putIfAbsent(key, ticket) != null) {
            throw new IllegalStateException("工坊现场事件重复登记：" + key);
        }
        return true;
    }

    /** 只在真实改签处取票，区块回调尚未运行时不能预占改签权。 */
    @Override
    public boolean editSeal(FoliaBlockPosition position, Runnable mutation) {
        if (!presence.active() || closed) {
            return false;
        }
        var writer = store.writers().enter("容器封签/" + position.x() + "/" + position.y() + "/" + position.z(),
                position.worldId());
        if (writer == null) {
            return false;
        }
        finishEvent(writer, mutation);
        return true;
    }

    /** 同步执行本次 Region 事件，在实际回调交接完所有子票后退还原票。 */
    private static void finishEvent(WorkshopWriters.Lease writer, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException | Error failure) {
            writer.fail(failure);
            throw failure;
        }
        writer.close();
    }

    /** 只撤回本次事件的名额。身份写入出错时保留占位和旧许可，禁止按取消结案。 */
    @Override
    public void abort(FoliaBlockPosition position, UUID ticket, boolean uncertain) {
        var claim = plots.claim(position);
        if (claim == null || !ticket.equals(claim.ticket())) {
            return;
        }
        var writer = placements.remove(ticket);
        if (writer == null) {
            if (uncertain) {
                // 实物登记之后，平台仍可能在完成本次放置时报告异常。异步写者由自己的回执退票。
                conflict(position, "放置后平台报告异常，保留预留号 " + ticket);
            }
            return;
        }
        finishEvent(writer, () -> {
            if (uncertain) {
                conflict(position, "放置结果未确认，保留预留号 " + ticket);
                writer.fail(new IllegalStateException("放置结果未确认：" + ticket));
                return;
            }
            plots.release(position, ticket);
            permits.settled(WorkshopArea.at(position), ticket, writer);
            if (PlanterTier.isPlanter(claim.type())) {
                activateShells(WorkshopArea.at(position));
            }
        });
    }

    /** 放置者来自本次事件预留，手中物品不能指定归属或复用旧实例。 */
    @Override
    public void placed(Block block, FoliaBlockInstance instance) {
        var position = FoliaBlockPosition.capture(block);
        var claim = Objects.requireNonNull(plots.claim(position), "工坊放置缺少现场预留。");
        var writer = Objects.requireNonNull(placements.remove(claim.ticket()), "工坊放置事件已经结束。");
        finishEvent(writer, () -> {
            if (!claim.type().equals(instance.type()) || !presence.active() || closed || presence.at(position) != null
                    || anchors.read(block.getChunk(), position).isPresent()) {
                throw new IllegalStateException("工坊放置预留与实际机器不符：" + position);
            }
            var ref = new MachineRef(position, instance.type(), instance.instanceId(), claim.owner());
            var anchor = new WorkshopAnchor(ref, claim.ticket(), 0);
            anchors.write(block.getChunk(), position, anchor.encode());
            if (!presence.register(ref)) {
                conflict(position, "放置时位置或实例已被其他登记占用");
                writer.fail(new IllegalStateException("放置后无法登记机器：" + ref));
                return;
            }
            persist(anchor, instance, writer, null, null);
        });
    }

    /** 原启动流程可能先于目录恢复进入此处，恢复结束还会对已加载区块补扫一次。 */
    @Override
    public void loaded(Block block, FoliaBlockInstance instance) {
        if (!indexed || closed) {
            return;
        }
        var writer = store.writers().enter("实物加载", instance.instanceId());
        if (writer == null) {
            return;
        }
        finishEvent(writer, () -> {
            var position = FoliaBlockPosition.capture(block);
            var anchor = readAnchor(block.getChunk(), position);
            if (anchor != null) {
                load(block, instance, anchor, writer);
            }
        });
    }

    private @Nullable WorkshopAnchor readAnchor(Chunk chunk, FoliaBlockPosition position) {
        try {
            return WorkshopAnchor.decode(position, anchors.read(chunk, position).orElse(""));
        } catch (IllegalArgumentException invalid) {
            conflict(position, "锚点无效或已丢失，" + invalid.getMessage());
            return null;
        }
    }

    /** 平台加载回调和工坊启动补扫共用同一份身份校验。 */
    private void load(Block block, FoliaBlockInstance instance, WorkshopAnchor anchor, WorkshopWriters.Lease writer) {
        var ref = anchor.ref();
        var position = ref.position();
        if (anchor.removalRevision() != 0 || !ref.instanceId().equals(instance.instanceId())
                || !ref.type().equals(instance.type()) || store.retired(instance.instanceId())) {
            conflict(position, "实物身份与锚点不符或实例已回收");
            return;
        }
        var current = store.current(ref);
        if (!anchor.legacyShell() && current != null && store.codec().legacyShell(current)) {
            conflict(position, "新版栽培盆放置凭证与旧空壳记录冲突");
            return;
        }
        if (!presence.matches(block, ref)) {
            conflict(position, "机器载体或位置已更换");
            return;
        }
        var existing = presence.at(position);
        if (existing == null) {
            if (!plots.restore(ref) || !presence.register(ref)) {
                conflict(position, "补录时发现重复占位或实例");
                return;
            }
        } else if (!existing.equals(ref)) {
            conflict(position, "登记与实物的放置者或实例不符");
            return;
        }
        var saved = verified.get(ref);
        if (saved == null) {
            persist(anchor, instance, writer, null, null);
        } else if (!saved.equals(anchor)) {
            conflict(position, "机器已核验的放置凭证发生变化");
        } else {
            open(ref);
        }
    }

    /**
     * 实物和锚点已由当前 Region 核对。业务校验在锁外执行，提交换行时连同旧结论一起丢弃。
     * 只在最终仲裁时与账本发布共用内存锁，再向在线目录取代次，锁内不调用业务或观察者。
     *
     * @param ref 本次核对的登记实例
     */
    private void open(MachineRef ref) {
        while (!closed && presence.canLoad(ref)) {
            var row = store.current(ref);
            if (row == null) {
                return;
            }
            var snapshot = production.snapshot(row);
            InvalidStateException invalid = null;
            if (snapshot != null) {
                try {
                    snapshot.validateLoad();
                } catch (InvalidStateException failure) {
                    invalid = failure;
                }
            }
            synchronized (store) {
                if (store.current(ref) != row) {
                    continue;
                }
                if (closed) {
                    return;
                }
                if (invalid != null) {
                    if (!presence.canLoad(ref)) {
                        return;
                    }
                    invalidInventory.put(ref, row.revision());
                    store.isolate(List.of(ref));
                } else if (!presence.load(ref)) {
                    return;
                }
            }
            if (invalid != null) {
                reportConflict(ref.position(), ref,
                        "生产库存校验失败，修订 " + row.revision() + "，" + invalid.getMessage());
            } else if (store.codec().legacyShell(row)) {
                shells.add(ref);
                activateShell(ref);
            } else {
                events.changed(ref, Change.LOADED);
            }
            return;
        }
    }

    /**
     * 首次补扫完成、邻块加载或盆位释放后，重看受影响的已加载旧壳。
     *
     * @param changed 发生变化的区块，启动完成时检查全部
     */
    void activateShells(@Nullable WorkshopArea changed) {
        if (closed || shells.isEmpty() || !presence.active()) {
            return;
        }
        var areas = changed == null ? null : changed.neighborhood();
        for (var ref : shells) {
            if (areas == null || areas.contains(WorkshopArea.at(ref.position()))) {
                activateShell(ref);
            }
        }
    }

    /**
     * 同一代次的在途核验合并邻区通知。只有本次未启用且期间有新通知时才再查一次。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    private record Activation(long epoch, AtomicBoolean notified) {
    }

    /** 保留原主的扳手入口；同一代次仅有一笔核验，卸载重进后旧回调不能取得新代次。 */
    private void activateShell(MachineRef ref) {
        var epoch = presence.epoch(ref);
        if (closed || epoch < 0 || presence.pending(ref) || !plots.fits(ref)) {
            return;
        }
        var marker = verified.get(ref);
        if (marker == null || !marker.legacyShell()) {
            return;
        }
        var attempt = new Activation(epoch, new AtomicBoolean());
        var active = activating.compute(ref, (ignored, running) -> {
            if (running == null || running.epoch() < epoch) {
                return attempt;
            }
            if (running.epoch() == epoch) {
                running.notified().set(true);
            }
            return running;
        });
        if (active != attempt) {
            return;
        }
        var operation = UUID.randomUUID();
        var writer = store.writers().enter("旧栽培盆启用", operation);
        if (writer == null) {
            activating.remove(ref, attempt);
            return;
        }
        CompletionStage<Boolean> write;
        try {
            write = store.serial(ref.ownerId(), () -> {
                var row = store.current(ref);
                if (row == null || !store.codec().legacyShell(row) || presence.epoch(ref) != epoch) {
                    return CompletableFuture.completedFuture(false);
                }
                return inspectShell(marker, epoch).thenComposeAsync(confirmed -> {
                    if (!confirmed || closed || !store.writers().accepting() || store.current(ref) != row
                            || !marker.equals(verified.get(ref)) || !plots.fits(ref)) {
                        return CompletableFuture.completedFuture(false);
                    }
                    return commitActivation(row, marker, epoch, operation);
                }, store.workers());
            });
        } catch (RuntimeException | Error failure) {
            write = CompletableFuture.failedStage(failure);
        }
        write.whenComplete((activated, failure) -> {
            boolean current = activating.remove(ref, attempt);
            if (failure != null) {
                store.isolate(List.of(ref));
                writer.fail(failure);
                logger.error("猫猫工坊", "旧栽培盆启用失败，保留原位待核：" + ref, failure);
                return;
            }
            try (writer) {
                if (activated) {
                    shells.remove(ref);
                    if (presence.epoch(ref) >= 0) {
                        events.changed(ref, Change.LOADED);
                    }
                } else if (current && attempt.notified().get() && presence.epoch(ref) == epoch) {
                    activateShell(ref);
                }
            }
        });
    }

    /** 同主队列内以原行作条件写。拆机与启用竞争同一在位代次，先认领的一方持有到事务结束。 */
    private CompletionStage<Boolean> commitActivation(MachineRecord row, WorkshopAnchor marker, long epoch,
                                                       UUID operation) {
        var ref = row.ref();
        var id = ref.instanceId();
        var request = WorkshopRequest.of(operation, "activate_planter", marker.operation().toString());
        var identity = new WorkshopJournal.Identity(ref.ownerId(), null, id, true, request);
        var batch = new WorkshopStore.Batch(identity, Map.of(id, row),
                Map.of(id, store.codec().activateShell(row)), null);
        var involved = List.of(ref);
        if (!presence.admit(involved, Map.of(ref, epoch), ref.ownerId(), null)) {
            return CompletableFuture.completedFuture(false);
        }
        var expected = new Transfer(operation, 1, Transfer.Status.COMMITTED);
        try {
            return store.finish(batch, expected).whenComplete((result, error) -> presence.done(involved))
                    .thenApply(result -> {
                        if (!expected.equals(result)) {
                            throw new IllegalStateException("旧栽培盆启用未确认：" + ref);
                        }
                        return true;
                    });
        } catch (RuntimeException | Error failure) {
            presence.done(involved);
            throw failure;
        }
    }

    /**
     * 旧壳没有区块开放标记，邻区块可能还有仅留放置锚、尚未入账的实物。
     * 在各自 Region 反查所有可能相交的区块，任一区块未加载时只保留拆回资格。
     */
    private CompletionStage<Boolean> inspectShell(WorkshopAnchor marker, long epoch) {
        var ref = marker.ref();
        var pos = ref.position();
        var checks = new ArrayList<CompletableFuture<Void>>();
        var complete = new AtomicBoolean(true);
        for (int x = (pos.x() - 15) >> 4; x <= (pos.x() + 15) >> 4; x++) {
            for (int z = (pos.z() - 15) >> 4; z <= (pos.z() + 15) >> 4; z++) {
                var area = new WorkshopArea(pos.worldId(), x, z);
                boolean local = x == pos.chunkX() && z == pos.chunkZ();
                var at = local ? pos : new FoliaBlockPosition(pos.worldId(), x << 4, pos.y(), z << 4);
                checks.add(execution.runAtBlock(at, block -> {
                    if (local && presence.epoch(ref) == epoch && (!presence.matches(block, ref)
                            || anchors.read(block.getChunk(), pos).filter(marker.encode()::equals).isEmpty())) {
                        conflict(pos, "旧栽培盆启用前实物或原锚点已改变");
                        complete.set(false);
                    } else if (!plantersAccountedFor(block.getChunk(), area)) {
                        complete.set(false);
                    }
                }).toCompletableFuture());
            }
        }
        return CompletableFuture.allOf(checks.toArray(CompletableFuture<?>[]::new)).handle((ignored, failure) -> {
            if (failure == null) {
                return complete.get();
            }
            if (failure instanceof CancellationException || failure.getCause() instanceof CancellationException) {
                return false;
            }
            throw new IllegalStateException("旧栽培盆邻域核验失败：" + ref, failure);
        });
    }

    private void conflict(FoliaBlockPosition position, String reason) {
        var ref = presence.at(position);
        if (ref != null) {
            store.isolate(List.of(ref));
        }
        reportConflict(position, ref, reason);
    }

    /** 隔离已落定后才在锁外撤销在线代次、通知观察者并记录现场。 */
    private void reportConflict(FoliaBlockPosition position, @Nullable MachineRef ref, String reason) {
        if (ref != null) {
            shells.remove(ref);
            presence.unload(ref);
            events.changed(ref, Change.UNLOADED);
        }
        logger.error("猫猫工坊", reason + "，暂停该位置并保留记录：" + position);
    }

    /** 排空后仍需撤销实物代次，让尚未认领的在途操作重新验权失败。 */
    @Override
    public void unloaded(FoliaBlockPosition position, FoliaBlockInstance instance) {
        var ref = presence.find(instance.instanceId());
        if (ref == null || !ref.position().equals(position)) {
            return;
        }
        shells.remove(ref);
        var writer = store.writers().enter("实物卸载", instance.instanceId());
        if (writer == null) {
            presence.unload(ref);
            return;
        }
        finishEvent(writer, () -> {
            if (presence.unload(ref)) {
                events.changed(ref, Change.UNLOADED);
            }
        });
    }

    @Override
    public @Nullable FoliaOnlinePlayerRef actor(MachineRef ref, FoliaOnlinePlayerRef input) {
        var result = new AtomicReference<FoliaOnlinePlayerRef>();
        execution.visitOwnedPlayer(input, (connection, player) -> {
            if (!presence.authorized(player, ref)) {
                report(player, ref.ownerId().equals(connection.uuid()) ? "busy" : "denied");
                return;
            }
            var row = store.current(ref);
            if (row != null && store.codec().legacyShell(row)) {
                activateShell(ref);
                report(player, "legacy_planter");
                return;
            }
            result.set(connection);
        });
        return result.get();
    }

    /**
     * 只保留本次事件的不可变依据、连接代次和受管写者。不能把玩家、手持物或世界带入异步阶段。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.12.0
     * @version MC-1.12.0
     */
    private record BreakPermit(WorkshopWriters.Lease writer, FoliaOnlinePlayerRef actor,
                               WorkshopReturn receipt, long epoch, AtomicBoolean verified) {
    }

    /** 只接受当前持区上的真实玩家对象，旧连接不能借新登录的目录记录发起拆机。 */
    private @Nullable FoliaOnlinePlayerRef connection(Player actor) {
        var result = new AtomicReference<FoliaOnlinePlayerRef>();
        var input = new FoliaOnlinePlayerRef(actor.getUniqueId(), actor.getName());
        execution.visitOwnedPlayer(input, (reference, current) -> {
            if (current == actor && reference.connectionId() != null) {
                result.set(reference);
            }
        });
        return result.get();
    }

    /** 真实右键裁定后先试装，不在尚未移块时写标记、改槽或取得持久返还权。 */
    @Override
    public boolean beginBreak(Block block, FoliaBlockInstance instance, Player actor, Predicate<MachineRef> removable) {
        var ref = presence.at(FoliaBlockPosition.capture(block));
        if (ref == null || !ref.instanceId().equals(instance.instanceId()) || !ref.type().equals(instance.type())
                || !presence.authorized(actor, ref)) {
            report(actor, ref == null || ref.ownerId().equals(actor.getUniqueId()) ? "busy" : "denied");
            return false;
        }
        var mode = actor.getGameMode();
        var player = connection(actor);
        if (player == null || !claims.wrench(actor) || mode != GameMode.SURVIVAL && mode != GameMode.CREATIVE) {
            report(actor, "break_blocked");
            return false;
        }
        var operation = UUID.randomUUID();
        var writer = store.writers().enter("拆机预留", operation);
        if (writer == null) {
            report(actor, "busy");
            return false;
        }
        boolean accepted = false;
        try {
            var checked = store.current(ref);
            if (checked == null || !store.codec().removable(checked) || !removable.test(ref)) {
                report(actor, "remove");
                return false;
            }
            WorkshopReturn receipt;
            try {
                var sample = mode == GameMode.SURVIVAL ? claims.sample(ref.type()) : null;
                receipt = new WorkshopReturn(store.archive(), ref, checked.revision(), operation, player.uuid(), sample);
                if (!receipt.equals(WorkshopReturn.decode(receipt.encode()))) {
                    throw new IllegalStateException("拆机凭据预编码不一致。");
                }
            } catch (IllegalArgumentException | IllegalStateException invalid) {
                // 没有签出预留，也没有改动原机。样品异常只拒绝这次拆机，不应停掉无关仓库的写入。
                logger.error("猫猫工坊", "拆机前无法生成有效的原物凭据，保留原机：" + ref, invalid);
                report(actor, "break_blocked");
                return false;
            }
            if (receipt.sample() != null && !claims.fits(actor, receipt.sample())) {
                report(actor, "remove_full");
                return false;
            }
            long epoch = presence.epoch(ref);
            if (epoch < 0 || !presence.breaking(checked)) {
                report(actor, "busy");
                return false;
            }
            accepted = hold(breaks, instance.instanceId(),
                    new BreakPermit(writer, player, receipt, epoch, new AtomicBoolean()));
            if (!accepted) {
                presence.cancelBreak(ref);
            }
            return accepted;
        } catch (RuntimeException | Error failure) {
            writer.fail(failure);
            throw failure;
        } finally {
            if (!accepted) {
                writer.close();
            }
        }
    }

    /** 原生最终移块前复验本票。普通业务入口此时已经被预留关闭，不能重新申请第二张票。 */
    @Override
    public boolean verifyBreak(Block block, FoliaBlockInstance instance, Player actor) {
        var permit = breaks.get(instance.instanceId());
        if (permit == null || !store.writers().accepting() || !permit.actor().equals(connection(actor))
                || !claims.wrench(actor)) {
            report(actor, "break_blocked");
            return false;
        }
        var receipt = permit.receipt();
        var ref = receipt.ref();
        var row = store.current(ref);
        var sample = receipt.sample();
        if (row == null || row.revision() != receipt.revision() || !presence.mayRemove(actor, ref, permit.epoch())
                || !ref.position().equals(FoliaBlockPosition.capture(block)) || !ref.type().equals(instance.type())
                || !presence.matches(block, ref)
                || actor.getGameMode() != (sample == null ? GameMode.CREATIVE : GameMode.SURVIVAL)) {
            report(actor, "break_blocked");
            return false;
        }
        var anchor = readAnchor(block.getChunk(), ref.position());
        if (anchor == null || !anchor.ref().equals(ref) || anchor.removalRevision() != 0) {
            report(actor, "busy");
            return false;
        }
        if (sample != null && !claims.fits(actor, sample)) {
            report(actor, "remove_full");
            return false;
        }
        return permit.verified().compareAndSet(false, true);
    }

    /** 仅平台确认未移块的同步调用能够撤销本票。 */
    @Override
    public void abortBreak(FoliaBlockInstance instance) {
        var permit = breaks.remove(instance.instanceId());
        if (permit != null) {
            finishEvent(permit.writer(), () -> {
                var ref = permit.receipt().ref();
                if (presence.cancelBreak(ref)) {
                    events.changed(ref, Change.UPDATED);
                }
            });
        }
    }

    /** 结果不明时不允许再开机器，不允许排空成功。 */
    @Override
    public void failBreak(FoliaBlockInstance instance, Throwable failure) {
        var permit = breaks.remove(instance.instanceId());
        if (permit == null) {
            store.writers().fault(instance.instanceId(), failure);
            return;
        }
        var ref = permit.receipt().ref();
        try {
            presence.finishBreak(ref, failure);
            conflict(ref.position(), "移块结果未确认，保留原记录");
        } finally {
            permit.writer().fail(failure);
        }
    }

    /** 原生移块真且原身份已撤后，在同一受保护区块同步写标。后续只凭同号返包，不产生掉落。 */
    @Override
    public void removed(Block block, FoliaBlockInstance instance, FoliaBlockRemoval reason) {
        var permit = breaks.remove(instance.instanceId());
        if (permit == null) {
            conflict(FoliaBlockPosition.capture(block), "机器未经正常拆除而失效");
            if (reason == FoliaBlockRemoval.PLAYER_BREAK) {
                var failure = new IllegalStateException("移块后缺少原预留：" + instance.instanceId());
                store.writers().fault(instance.instanceId(), failure);
                throw failure;
            }
            return;
        }
        var writer = permit.writer();
        var receipt = permit.receipt();
        var ref = receipt.ref();
        try {
            if (!permit.verified().get() || reason != FoliaBlockRemoval.PLAYER_BREAK || !presence.breaking(ref)
                    || !ref.position().equals(FoliaBlockPosition.capture(block)) || !ref.type().equals(instance.type())
                    || block.getType() != Material.AIR) {
                throw new IllegalStateException("机器未经正常拆除而失效：" + instance.instanceId());
            }
            var previous = readAnchor(block.getChunk(), ref.position());
            var row = store.current(ref);
            if (row == null || row.revision() != receipt.revision() || previous == null || !ref.equals(previous.ref())
                    || previous.removalRevision() != 0 || blocks.find(block).isPresent()) {
                throw new IllegalStateException("已拆机器的登记或原锚点发生变化：" + ref);
            }
            var marker = new WorkshopAnchor(receipt);
            anchors.write(block.getChunk(), ref.position(), marker.encode());
            presence.unload(ref);
            presence.finishBreak(ref, null);
            persist(marker, null, writer, block, permit.actor());
        } catch (RuntimeException | Error failure) {
            try {
                presence.finishBreak(ref, failure);
                conflict(ref.position(), "拆机未确认，保留原记录");
            } finally {
                writer.fail(failure);
            }
            throw failure;
        }
        writer.close();
    }

    /** 只续办已验空的同一修订。已结案但未及清标记时仅清标记，绝不再走掉落路径。 */
    private boolean resumeRemoval(Chunk chunk, WorkshopAnchor marker, WorkshopWriters.Lease parent) {
        var ref = marker.ref();
        var position = ref.position();
        var registered = presence.at(position);
        if (registered == null && store.retiredBy(ref.instanceId(), marker.operation())) {
            if (marker.receipt() == null) {
                anchors.remove(chunk, position);
                return false;
            }
            // 已退役且清标前中断。权利可能早已兑现，必须查原操作全文，不能从标记再次签发。
            var receipt = marker.receipt();
            var writer = parent.child("已退役原号复核", marker.operation());
            try {
                store.serial(ref.ownerId(), () -> {
                    var result = store.previous(WorkshopJournal.retirement(receipt));
                    if (!new Transfer(marker.operation(), 1, Transfer.Status.COMMITTED).equals(result)) {
                        throw new IllegalStateException("现场退役凭据与原号结论不符：" + marker.operation());
                    }
                    return CompletableFuture.completedFuture(null);
                }).thenCompose(ignored -> erase(marker)).whenComplete((ignored, error) -> {
                    if (error == null) {
                        writer.close();
                    } else {
                        writer.fail(error);
                        logger.error("猫猫工坊", "已退役原号复核失败：" + marker.operation(), error);
                    }
                });
            } catch (RuntimeException | Error failure) {
                writer.fail(failure);
                throw failure;
            }
            return false;
        }
        var row = store.current(ref);
        if (ref.equals(registered) && presence.breaking(ref)) {
            // 上次接管前若已卸载，仍按原标记续办。正在执行的同一操作由核对占位合并。
            return presence.confirmedRemoval(ref) && row != null && row.revision() == marker.removalRevision()
                    && !store.retired(ref.instanceId());
        }
        if (!ref.equals(registered) || row == null || row.revision() != marker.removalRevision()
                || store.retired(ref.instanceId()) || !store.codec().removable(row) || !presence.resumeRemoval(row)) {
            conflict(position, "拆除标记与库存修订、占位或待核记录冲突");
            return false;
        }
        return true;
    }

    /**
     * 先保存可恢复的实物凭证，再进入放置人的事务队列。任何时刻停服都要等到现场交接完成。
     *
     * @param marker 放置或退役的原始操作凭证
     * @param instance 现场平台身份，已拆除时为空
     * @param parent 接受本次事件的写者
     * @param broken 仅正常玩家拆机时在当前 Region 借用原格，等待同主事件或加载续办都不再借用
     * @param actor 本次在线拆机者的原始连接，重启续办只保留本人领取权
     */
    private void persist(WorkshopAnchor marker, @Nullable FoliaBlockInstance instance, WorkshopWriters.Lease parent,
                         @Nullable Block broken, @Nullable FoliaOnlinePlayerRef actor) {
        var ref = marker.ref();
        var active = presence.beginCheck(marker);
        if (active != null) {
            if (!active.equals(marker)) {
                conflict(ref.position(), "同一机器出现不同的待核凭证");
            }
            return;
        }
        var operation = marker.operation();
        boolean placing = marker.removalRevision() == 0;
        var writer = parent.child(placing ? "机器登记" : "机器退役", operation);
        CompletionStage<Boolean> write;
        try {
            if (placing) {
                permits.restoring(WorkshopArea.at(ref.position()), operation);
            }
            var ready = placing ? CompletableFuture.<Void>completedFuture(null) : presence.removalReady(ref);
            var removedCarrier = marker.receipt() == null ? null : Material.AIR;
            // 只在原破坏栈内借格登记延时任务。即使等待的事件随后在同一线程完成，也不能带回原格。
            var checkpoint = broken != null && ready.toCompletableFuture().state() == Future.State.SUCCESS
                    ? persistence.checkpoint(ref.position(), instance, anchors, marker.encode(), broken, removedCarrier)
                    : ready.thenCompose(ignored ->
                            persistence.checkpoint(ref.position(), instance, anchors, marker.encode(), null, removedCarrier));
            write = checkpoint.thenCompose(saved -> finishCheckpoint(marker, saved));
        } catch (RuntimeException | Error failure) {
            write = CompletableFuture.failedStage(failure);
        }
        CompletionStage<Void> registration = write.whenComplete((saved, failure) -> {
            if (placing && Boolean.TRUE.equals(saved) && !closed) {
                verified.put(ref, marker);
            }
            presence.endCheck(marker);
        }).thenCompose(saved -> {
            if (!saved) {
                // 尚未接管就卸载，不能写库或释放放置许可。原标记留到下次区块加载。
                if (actor != null && marker.receipt() != null && marker.receipt().sample() != null) {
                    claims.verifying(actor);
                }
                return CompletableFuture.completedFuture(null);
            }
            var publishing = publish(marker, writer);
            if (actor != null && marker.receipt() != null && marker.receipt().sample() != null
                    && store.writers().accepting()) {
                // 退役队尾已退出。返包另取写者，不反向等待同主队列，也不阻挡原格清标。
                claims.claim(actor, operation);
            }
            return publishing;
        }).whenComplete((ignored, failure) -> {
            if (failure == null) {
                writer.close();
                return;
            }
            try {
                if (!closed && ref.equals(presence.at(ref.position()))) {
                    conflict(ref.position(), "机器登记或回收未确认，操作号 " + operation);
                }
                logger.error("猫猫工坊", "机器登记或回收失败：" + marker, failure);
            } finally {
                writer.fail(failure);
            }
        });
        if (placing) {
            synchronized (this) {
                if (initial != null) {
                    initial.add(registration.toCompletableFuture());
                }
            }
        }
    }

    /**
     * 物理区块的保存队列退出后才进入放置者队列，避免与容器交付互相等待。
     *
     * @param marker 本次核验的锚点
     * @param saved 是否完成正式回读，接管前已卸载时为假
     * @return 是否可发布已确认的机器状态
     */
    private CompletionStage<Boolean> finishCheckpoint(WorkshopAnchor marker, boolean saved) {
        var ref = marker.ref();
        if (!saved) {
            return CompletableFuture.completedFuture(false);
        }
        if (closed || !ref.equals(presence.at(ref.position())) || store.uncertain(ref)) {
            throw new IllegalStateException("区块保存后机器登记已变化或被隔离：" + ref);
        }
        if (marker.removalRevision() == 0 && store.current(ref) != null) {
            // 历史机器只核验实物，不能按空机覆盖原库存或重写成交记录。
            return CompletableFuture.completedFuture(true);
        }
        var committed = new Transfer(marker.operation(), 1, Transfer.Status.COMMITTED);
        return store.serial(ref.ownerId(), () -> commit(marker, committed)).thenApply(result -> {
            if (!committed.equals(result)) {
                throw new IllegalStateException("工坊机器写入结果未确认：" + marker);
            }
            return true;
        });
    }

    /**
     * 账本和区块均确认后更新占位，并在所属 Region 核对实物或清除同号退役凭证。
     *
     * @param marker 已确认的操作
     * @param writer 在现场交接结束前持续持有的写者
     * @return 现场交接的完成阶段
     */
    private CompletionStage<Void> publish(WorkshopAnchor marker, WorkshopWriters.Lease writer) {
        var ref = marker.ref();
        var operation = marker.operation();
        if (closed) {
            throw new IllegalStateException("工坊关闭时机器尚未完成现场交接：" + marker);
        }
        if (marker.removalRevision() == 0) {
            if (store.current(ref) == null) {
                throw new IllegalStateException("已登记机器缺少已提交快照：" + ref);
            }
            permits.settled(WorkshopArea.at(ref.position()), operation, writer);
            return revisit(ref, block -> {
                if (!ref.equals(presence.at(ref.position())) || presence.breaking(ref)) {
                    return;
                }
                var anchor = anchors.read(block.getChunk(), ref.position());
                if (!presence.matches(block, ref) || anchor.filter(marker.encode()::equals).isEmpty()) {
                    throw new IllegalStateException("登记后实物或锚点已改变：" + ref);
                }
                if (store.uncertain(ref)) {
                    var row = store.current(ref);
                    if (row != null && Objects.equals(invalidInventory.get(ref), row.revision())) {
                        return;
                    }
                    throw new IllegalStateException("登记后机器写入未确认：" + ref);
                }
                open(ref);
            });
        }
        if (!store.retiredBy(ref.instanceId(), operation)) {
            throw new IllegalStateException("机器缺少同号回收凭证：" + marker);
        }
        var claim = Objects.requireNonNull(plots.claim(ref.position()), "回收机器缺少原占位。");
        verified.remove(ref);
        shells.remove(ref);
        presence.forget(ref);
        plots.release(ref.position(), claim.ticket());
        events.changed(ref, Change.REMOVED);
        if (PlanterTier.isPlanter(ref.type())) {
            activateShells(WorkshopArea.at(ref.position()));
        }
        return erase(marker);
    }

    /** 重启或在线都只清除原号原文。不得触碰新一代实物或同格新锚点。 */
    private CompletionStage<Void> erase(WorkshopAnchor marker) {
        var ref = marker.ref();
        return revisit(ref, block -> {
            var chunk = block.getChunk();
            if (anchors.read(chunk, ref.position()).filter(marker.encode()::equals).isEmpty()) {
                // 本次标记可能已经被重新加载的区块清除，不能删除该坐标上的新一代锚点。
                return;
            }
            // 两处调用均已核过退役原号。普通新占用不属于原机，保留其现状，仅清除匹配的工坊凭证。
            if (blocks.find(block).isPresent()) {
                throw new IllegalStateException("拆除标记处出现平台实例，保留现场：" + ref);
            }
            if (anchors.remove(chunk, ref.position()) && marker.receipt() != null) {
                // 持区解除同号保护后再唤醒相邻流体，避免因保护期间的一次拒流而永久悬空。
                persistence.resumeFluids(block);
            }
        });
    }

    /**
     * 目录补扫结束时等齐已发现机器的正式保存和 Region 复核，避免先恢复的空仓只看见一部分供货机。
     * 退役续办本身依赖补扫完成信号，不能反向加入这个等待集合。
     *
     * @return 本轮首次登记与冷加载的完整结果
     */
    synchronized CompletionStage<Void> initialRegistrations() {
        if (closed || initial == null) {
            return CompletableFuture.failedStage(new IllegalStateException("工坊初始实物核对已结束。"));
        }
        var pending = initial;
        initial = null;
        return CompletableFuture.allOf(pending.toArray(CompletableFuture<?>[]::new));
    }

    /** 在同主队列中只创建一次初始状态。拆除时关系变更和回收凭证同事务提交。 */
    private CompletionStage<Transfer> commit(WorkshopAnchor marker, Transfer committed) {
        var ref = marker.ref();
        var operation = marker.operation();
        if (marker.removalRevision() == 0) {
            var row = marker.legacyShell() ? store.codec().recoverShell(ref) : store.codec().initial(ref);
            var batch = new WorkshopStore.Batch(ref.ownerId(), operation, Map.of(),
                    Map.of(ref.instanceId(), row), null);
            return store.finish(batch, committed);
        }
        var row = store.current(ref);
        if (closed || row == null || row.revision() != marker.removalRevision()
                || store.uncertain(ref) || !presence.breaking(ref)) {
            throw new IllegalStateException("回收前机器状态发生变化。");
        }
        var identity = marker.receipt() == null
                ? new WorkshopJournal.Identity(ref.ownerId(), null, ref.instanceId(), true,
                        WorkshopRequest.of(operation, "remove"))
                : WorkshopJournal.retirement(marker.receipt());
        var edit = transactions.edit(identity, row, null);
        events.removing(ref, edit);
        return transactions.settle(edit.seal(true), committed);
    }

    /**
     * 调度取消只能在回调尚未进入时交给下次加载续办。已经认领的回调独立报告真实结果，
     * 即使调度器先取消阶段，也必须等本次发布或清锚完成。
     */
    private CompletionStage<Void> revisit(MachineRef ref, Consumer<Block> action) {
        var claimed = new AtomicBoolean();
        var finished = new CompletableFuture<Void>();
        execution.runAtBlock(ref.position(), block -> {
            if (!claimed.compareAndSet(false, true)) {
                return;
            }
            try {
                action.accept(block);
                finished.complete(null);
            } catch (RuntimeException | Error failure) {
                finished.completeExceptionally(failure);
            }
        }).whenComplete((ignored, failure) -> {
            if (!claimed.compareAndSet(false, true)) {
                return;
            }
            if (!closed && (failure instanceof CancellationException
                    || failure instanceof CompletionException && failure.getCause() instanceof CancellationException)) {
                finished.complete(null);
            } else {
                finished.completeExceptionally(failure != null ? failure
                        : new IllegalStateException("工坊机器未执行所属区块回调：" + ref));
            }
        });
        return finished;
    }

    /** 强制停用仍在等待平台回调的事件不能按撤销处理，也不能替已进入写库的任务退票。 */
    @Override
    public void close() {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            initial = null;
        }
        placements.forEach((id, writer) -> {
            if (placements.remove(id, writer)) {
                writer.fail(new IllegalStateException("停用时工坊放置事件仍未确认：" + id));
            }
        });
        breaks.forEach((id, permit) -> {
            if (breaks.remove(id, permit)) {
                permit.writer().fail(new IllegalStateException("停用时拆机结果仍未确认：" + permit.receipt().removal()));
            }
        });
        verified.clear();
        invalidInventory.clear();
        shells.clear();
        activating.clear();
        permits.close();
        plots.clear();
    }
}
