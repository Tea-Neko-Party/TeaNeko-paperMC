package org.zexnocs.teaneko.mc.feature.workshop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver.Change;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopSites;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/**
 * 工坊实物登记。区块只保存可校对的归属锚点，不复制产物和库存。
 * 数据库确认后重新回到原位置，实物仍一致才发布在线资格。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Service
final class WorkshopSites implements IWorkshopSites, AutoCloseable {
    private final FoliaBlockField<String> anchors = new FoliaBlockField<>(
            new NamespacedKey("teaneko", "workshop/site"), PersistentDataType.STRING);
    private final WorkshopPlots plots = new WorkshopPlots();
    private final WorkshopPermits permits;
    private final WorkshopStore store;
    private final WorkshopEvents events;
    private final WorkshopTransactions transactions;
    private final WorkshopPresence presence;
    private final FoliaBlockService blocks;
    private final FoliaExecutionService execution;
    private final ILogger logger;
    private final FoliaMessages labels;
    private volatile boolean indexed;
    private volatile boolean closed;

    WorkshopSites(WorkshopStore store, WorkshopEvents events, WorkshopTransactions transactions,
                  WorkshopPresence presence, FoliaBlockService blocks, FoliaExecutionService execution,
                  ILogger logger, @Value("${teaneko.mc.data-directory}") String directory) {
        this.store = store;
        this.events = events;
        this.transactions = transactions;
        this.presence = presence;
        this.blocks = blocks;
        this.execution = execution;
        this.logger = logger;
        this.permits = new WorkshopPermits(store, plots, logger);
        this.labels = FoliaMessages.load(Path.of(directory), "workshop");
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
        for (var pending : recovery.unresolved()) {
            logger.warn("猫猫工坊", "存在结果待核的外部交付，已冻结原端点和机器：" + pending);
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
        var found = anchors.positions(chunk);
        for (var position : found) {
            var block = chunk.getBlock(position.x() & 15, position.y(), position.z() & 15);
            var anchor = readAnchor(chunk, position);
            if (anchor == null) {
                continue;
            }
            var instance = blocks.find(block).orElse(null);
            if (anchor.removalRevision() > 0 && instance == null) {
                resumeRemoval(chunk, anchor);
            } else if (anchor.removalRevision() == 0 && instance != null && block.getType() == instance.carrier()) {
                load(block, instance, anchor);
            } else {
                conflict(position, "区块锚点与现场实物不符");
            }
        }
        for (var ref : presence.registered(area)) {
            if (!found.contains(ref.position()) && !presence.breaking(ref)) {
                conflict(ref.position(), "已登记的机器缺少区块锚点");
            }
        }
        permits.scanned(area);
    }

    void warm(WorkshopArea area) {
        if (presence.active() && !closed && !permits.ready(area)) {
            permits.warm(area);
        }
    }

    void unloading(WorkshopArea area) {
        permits.unload(area);
    }

    private void report(Player player, String error) {
        player.sendMessage(Component.text(labels.text("workshop.teaneko.error." + error), NamedTextColor.YELLOW));
    }

    @Override
    public boolean reserve(Block block, Player actor, NamespacedKey type, UUID ticket) {
        var position = FoliaBlockPosition.capture(block);
        if (!presence.active() || closed) {
            report(actor, "retry");
            return false;
        }
        var claim = new WorkshopPlots.Claim(ticket, actor.getUniqueId(), type);
        var admission = permits.reserve(position, claim);
        if (admission == WorkshopPlots.Admission.ACCEPTED) {
            return true;
        }
        if (admission == WorkshopPlots.Admission.RETRY && type.equals(WorkshopPlots.PLANTER)) {
            warm(WorkshopArea.at(position));
        }
        report(actor, admission == WorkshopPlots.Admission.LIMIT ? "limit" : "retry");
        return false;
    }

    @Override
    public void abort(FoliaBlockPosition position, UUID ticket, boolean uncertain) {
        if (uncertain) {
            conflict(position, "放置结果未确认，保留预留号 " + ticket);
        } else {
            plots.release(position, ticket);
            permits.settled(WorkshopArea.at(position), ticket);
        }
    }

    /** 放置者来自本次事件预留，手中物品不能指定归属或复用旧实例。 */
    @Override
    public void placed(Block block, FoliaBlockInstance instance) {
        var position = FoliaBlockPosition.capture(block);
        var claim = Objects.requireNonNull(plots.claim(position), "工坊放置缺少现场预留。");
        if (!claim.type().equals(instance.type()) || !presence.active() || closed || presence.at(position) != null) {
            throw new IllegalStateException("工坊放置预留与实际机器不符：" + position);
        }
        var ref = new MachineRef(position, instance.type(), instance.instanceId(), claim.owner());
        anchors.write(block.getChunk(), position, new WorkshopAnchor(ref, claim.ticket(), 0).encode());
        register(ref, claim.ticket());
    }

    /** 补录的初始状态只创建一次，后续装卸不重新生成盆随机数。 */
    private void register(MachineRef ref, UUID ticket) {
        if (!presence.register(ref)) {
            conflict(ref.position(), "位置或实例被其他登记占用");
            return;
        }
        var area = WorkshopArea.at(ref.position());
        permits.restoring(area, ticket);
        store.serial(ref.ownerId(), () -> {
            Map<String, Object> fields = ref.type().equals(WorkshopPlots.PLANTER)
                    ? Map.of("growth", PlanterCycle.State.empty()) : Map.of();
            var row = store.encode(ref, 1, fields);
            var batch = new WorkshopStore.Batch(ref.ownerId(), ticket, Map.of(),
                    Map.of(ref.instanceId(), row), null);
            return store.finish(batch, null, new Transfer(ticket, 1, Transfer.Status.COMMITTED));
        }).whenComplete((ignored, error) -> {
            if (closed) {
                return;
            }
            if (error != null) {
                conflict(ref.position(), "登记失败，预留号 " + ticket);
                logger.error("猫猫工坊", "登记机器失败：" + ref, error);
                return;
            }
            permits.settled(area, ticket);
            execution.runAtBlock(ref.position(), block -> {
                if (presence.matches(block, ref)) {
                    loaded(block, blocks.find(block).orElseThrow());
                } else {
                    conflict(ref.position(), "登记后实物已改变");
                }
            }).exceptionally(failure -> {
                if (!closed && !(failure instanceof CancellationException)
                        && !(failure.getCause() instanceof CancellationException)) {
                    logger.error("猫猫工坊", "首次登记后无法核对机器：" + ref, failure);
                }
                return null;
            });
        });
    }

    /** 原启动流程可能先于目录恢复进入此处，恢复结束还会对已加载区块补扫一次。 */
    @Override
    public void loaded(Block block, FoliaBlockInstance instance) {
        if (!indexed || closed) {
            return;
        }
        var position = FoliaBlockPosition.capture(block);
        var anchor = readAnchor(block.getChunk(), position);
        if (anchor != null) {
            load(block, instance, anchor);
        }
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
    private void load(Block block, FoliaBlockInstance instance, WorkshopAnchor anchor) {
        var ref = anchor.ref();
        var position = ref.position();
        if (anchor.removalRevision() != 0 || !ref.instanceId().equals(instance.instanceId())
                || !ref.type().equals(instance.type()) || store.retired(instance.instanceId())) {
            conflict(position, "实物身份与锚点不符或实例已回收");
            return;
        }
        if (!presence.matches(block, ref)) {
            conflict(position, "机器载体或位置已更换");
            return;
        }
        var existing = presence.at(position);
        if (existing == null) {
            if (!plots.restore(ref)) {
                conflict(position, "补录时发现重复占位");
                return;
            }
            register(ref, anchor.operation());
        } else if (!existing.equals(ref)) {
            conflict(position, "登记与实物的放置者或实例不符");
        } else if (presence.load(ref)) {
            events.changed(ref, Change.LOADED);
        }
    }

    private void conflict(FoliaBlockPosition position, String reason) {
        var ref = presence.at(position);
        if (ref != null) {
            store.isolate(List.of(ref));
            presence.unload(ref);
            events.changed(ref, Change.UNLOADED);
        }
        logger.error("猫猫工坊", reason + "，暂停该位置并保留记录：" + position);
    }

    @Override
    public void unloaded(FoliaBlockPosition position, FoliaBlockInstance instance) {
        var ref = presence.find(instance.instanceId());
        if (ref != null && ref.position().equals(position) && presence.unload(ref)) {
            events.changed(ref, Change.UNLOADED);
        }
    }

    @Override
    public @Nullable FoliaOnlinePlayerRef actor(MachineRef ref, FoliaOnlinePlayerRef input) {
        var result = new AtomicReference<FoliaOnlinePlayerRef>();
        execution.visitOwnedPlayer(input, (connection, player) -> {
            if (presence.authorized(player, ref)) {
                result.set(connection);
            } else {
                report(player, ref.ownerId().equals(connection.uuid()) ? "busy" : "denied");
            }
        });
        return result.get();
    }

    /** 准入和忙碌标记的变更必须发生在掉落前。拿到的修订在标记时再比对。 */
    @Override
    public boolean beginBreak(Block block, FoliaBlockInstance instance, Player actor, Predicate<MachineRef> removable) {
        var ref = presence.at(FoliaBlockPosition.capture(block));
        if (ref == null || !ref.instanceId().equals(instance.instanceId()) || !presence.authorized(actor, ref)) {
            report(actor, ref == null || ref.ownerId().equals(actor.getUniqueId()) ? "busy" : "denied");
            return false;
        }
        var checked = store.current(ref);
        if (checked == null || !removable.test(ref)) {
            report(actor, "remove");
            return false;
        }
        if (!presence.breaking(checked)) {
            report(actor, "busy");
            return false;
        }
        return true;
    }

    @Override
    public void abortBreak(FoliaBlockInstance instance) {
        var ref = presence.find(instance.instanceId());
        if (ref != null && presence.cancelBreak(ref)) {
            events.changed(ref, Change.UPDATED);
        }
    }

    /** 原版已决定是否掉落，数据库回调绝不再次掉落或补发物品。 */
    @Override
    public void removed(Block block, FoliaBlockInstance instance, FoliaBlockRemoval reason) {
        var ref = presence.find(instance.instanceId());
        if (ref == null || reason != FoliaBlockRemoval.PLAYER_BREAK || !presence.breaking(ref)) {
            conflict(FoliaBlockPosition.capture(block), "机器未经正常拆除而失效");
            return;
        }
        var previous = readAnchor(block.getChunk(), ref.position());
        var row = store.current(ref);
        if (row == null || previous == null || !ref.equals(previous.ref()) || previous.removalRevision() != 0
                || blocks.find(block).isPresent()) {
            conflict(ref.position(), "已拆机器的登记或原锚点发生变化");
            return;
        }
        // beginBreak 已验空并锁住该修订。正常停服可能取消队尾，因此不能在此处直接清锚。
        var marker = new WorkshopAnchor(ref, UUID.randomUUID(), row.revision());
        anchors.write(block.getChunk(), ref.position(), marker.encode());
        presence.unload(ref);
        retire(marker);
    }

    /** 只续办已验空的同一修订。已结案但未及清标记时仅清标记，绝不再走掉落路径。 */
    private void resumeRemoval(Chunk chunk, WorkshopAnchor marker) {
        var ref = marker.ref();
        var position = ref.position();
        var registered = presence.at(position);
        if (registered == null && store.retiredBy(ref.instanceId(), marker.operation())) {
            anchors.remove(chunk, position);
            return;
        }
        if (ref.equals(registered) && presence.breaking(ref)) {
            return;
        }
        var row = store.current(ref);
        if (!ref.equals(registered) || row == null || row.revision() != marker.removalRevision()
                || store.retired(ref.instanceId()) || !presence.resumeRemoval(row)) {
            conflict(position, "拆除标记与库存修订、占位或待核记录冲突");
            return;
        }
        retire(marker);
    }

    /** 首次与重启续办共用同一操作号。关系调整、删除登记和写入回收凭证只能整笔生效。 */
    private void retire(WorkshopAnchor marker) {
        var ref = marker.ref();
        var operation = marker.operation();
        var claim = Objects.requireNonNull(plots.claim(ref.position()));
        store.serial(ref.ownerId(), () -> {
            var row = store.current(ref);
            if (closed || row == null || row.revision() != marker.removalRevision()
                    || store.uncertain(ref) || !presence.breaking(ref)) {
                throw new IllegalStateException("回收前机器状态发生变化。");
            }
            var edit = transactions.edit(operation, row, null);
            events.removing(ref, edit);
            var batch = edit.seal(true);
            return transactions.settle(batch, null, new Transfer(operation, 1, Transfer.Status.COMMITTED));
        }).whenComplete((result, error) -> {
            if (closed) {
                return;
            }
            if (error != null || result.status() != Transfer.Status.COMMITTED
                    || !store.retiredBy(ref.instanceId(), operation)) {
                conflict(ref.position(), "回收关系未确认，操作号 " + operation);
                if (error != null) {
                    logger.error("猫猫工坊", "回收机器失败：" + ref, error);
                }
                return;
            }
            presence.forget(ref);
            plots.release(ref.position(), claim.ticket());
            events.changed(ref, Change.REMOVED);
            execution.runAtBlock(ref.position(), block -> {
                var chunk = block.getChunk();
                if (anchors.read(chunk, ref.position()).filter(marker.encode()::equals).isPresent()
                        && blocks.find(block).isEmpty()) {
                    anchors.remove(chunk, ref.position());
                }
            }).exceptionally(failure -> {
                if (!closed && !(failure instanceof CancellationException)
                        && !(failure.getCause() instanceof CancellationException)) {
                    logger.error("猫猫工坊", "回收已结案，等待下次加载清理区块标记：" + ref, failure);
                }
                return null;
            });
        });
    }

    @Override
    public void close() {
        closed = true;
        permits.close();
        plots.clear();
    }
}
