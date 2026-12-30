package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.state.FoliaBlockState;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaChangeListeners;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryChanges;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.HybridSnapshot;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 在育种田所属区域同步提交背包与田间状态。每格只预约下一个生长阶段或授粉边界。
 * 移走亲本时先兑现邻田已到期的子代，由后续唤醒通知更远的育种田，避免递归结算整片田地。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.1.0
 * @version MC-1.14.0
 */
@Component
final class CropField implements AutoCloseable {
    /**
     * 恢复仍要重新计算邻田和截止时间，但不能重放成熟或授粉效果。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    enum Update {
        CHANGE, RESTORE, WAKE
    }

    private final FoliaBlockService blocks;
    final FoliaBlockState<byte[]> state;
    static final FoliaBlockField<String> HARVEST = new FoliaBlockField<>(
            new NamespacedKey("teaneko", "crop/harvest"), PersistentDataType.STRING);
    private final IFoliaPlayerExchange exchange;
    private final FoliaExecutionService execution;
    private final Map<FoliaBlockPosition, Publication> publishing = new ConcurrentHashMap<>();
    private final Map<UUID, ArrayDeque<Departure>> departures = new ConcurrentHashMap<>();
    private final Map<UUID, Runnable> deferred = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong();
    private final Map<UUID, Long> epochs = new ConcurrentHashMap<>();
    static final FoliaBlockField<String> POLLEN = new FoliaBlockField<>(
            new NamespacedKey("teaneko", "crop/borrow_pollen"), PersistentDataType.STRING);
    final Map<UUID, PollenWindow.Loan> loans = new ConcurrentHashMap<>();
    final Map<UUID, EmptyRack> cultivating = new ConcurrentHashMap<>();
    private final CropBreeding breeding;
    private final CropVisuals visuals;
    private final ILogger logger;
    final FoliaChangeListeners<FoliaBlockPosition> changes = new FoliaChangeListeners<>();

    CropField(FoliaBlockService blocks, CropBreeding breeding, CropVisuals visuals, ILogger logger,
              IFoliaPlayerExchange exchange, FoliaExecutionService execution) {
        this.blocks = blocks;
        this.exchange = exchange;
        this.execution = execution;
        this.state = new FoliaBlockState<>(blocks, new NamespacedKey("teaneko", "crop/field"),
                PersistentDataType.BYTE_ARRAY);
        this.breeding = breeding;
        this.visuals = visuals;
        this.logger = logger;
    }

    /** 同高九格包含当前为空、之后可能播种的位置。只登记不可变坐标，不加载或持有对应区块。 */
    AutoCloseable watch(FoliaBlockPosition center, Runnable refresh) {
        var handles = new ArrayList<AutoCloseable>(9);
        for (int slot = 0; slot < 9; slot++) {
            var position = new FoliaBlockPosition(center.worldId(), center.x() + slot % 3 - 1,
                    center.y(), center.z() + slot / 3 - 1);
            handles.add(changes.watch(position, refresh));
        }
        return () -> {
            for (var handle : handles) {
                handle.close();
            }
        };
    }

    /** 释放未随窗口关闭的观察登记。 */
    @Override
    public void close() {
        epochs.clear();
        loans.clear();
        cultivating.clear();
        deferred.clear();
        publishing.clear();
        departures.clear();
        changes.close();
    }

    /** 迁移时先只写入原状态。所有相邻旧架完成登记后再统一按时间结算。 */
    void place(Block block, FoliaBlockInstance instance, @Nullable CropFieldState previous, long now) {
        if (pending(block) || HARVEST.read(block.getChunk(), FoliaBlockPosition.capture(block)).isPresent()) {
            throw new IllegalStateException("原格仍有未结清的定收记录，不能覆盖。");
        }
        var initial = previous == null ? CropFieldState.empty(now) : previous;
        state.write(block, instance, CropData.field(initial));
        if (previous == null) {
            try {
                settle(block, instance, initial, now, Update.CHANGE);
            } catch (RuntimeException failure) {
                state.remove(block, instance);
                throw failure;
            }
        }
    }

    /** 旧实例字段即使缺失也不回填初始空田，以免覆盖尚可恢复的品系。 */
    private byte[] stored(Block block, FoliaBlockInstance instance) {
        return state.read(block, instance)
                .orElseThrow(() -> new IllegalStateException("育种田没有对应的田间记录。"));
    }

    /** 仅在田块身份仍有效时，将旧格式迁为可以独立恢复时间锚点的格式。 */
    CropFieldState read(Block block, FoliaBlockInstance instance) {
        var saved = stored(block, instance);
        long now = System.currentTimeMillis();
        if (saved.length == 1 && saved[0] == CropData.HARVEST) {
            var position = FoliaBlockPosition.capture(block);
            var encoded = HARVEST.read(block.getChunk(), position)
                    .orElseThrow(() -> new IllegalStateException("定收田缺少原始收成记录。"));
            var plot = CropData.field(Base64.getDecoder().decode(encoded), breeding, now);
            var lot = plot.harvest();
            if (lot == null || !instance.instanceId().equals(lot.field())) {
                throw new IllegalStateException("定收记录与当前育种田实例不符。");
            }
            var retry = deferred.remove(lot.id());
            if (retry != null) {
                retry.run();
            }
            var writing = publishing.get(position);
            if (writing != null) {
                if (!writing.lot().equals(lot.id())) {
                    throw new IllegalStateException("同格正在保存另一批定收记录。");
                }
                return new CropFieldState(plot.supported(), plot.emptySince(), -1, -1, plot.plant(),
                        new CropLot(lot.id(), lot.field(), lot.harvestedAt(), lot.time(), lot.companion(),
                                lot.result(), lot.groups(), lot.rules(), false));
            }
            return plot;
        }
        var plot = CropData.field(saved, breeding, now);
        if (plot.harvest() != null) {
            throw new IllegalStateException("未经区块核验的定收记录不能直接作为田块旧档。");
        }
        if (saved[0] < CropData.FIELD) {
            state.write(block, instance, CropData.field(plot));
        }
        return plot;
    }

    /**
     * 原田卸载期间也能按坐标查到未决批次。邻架登记与发布取走整组共用原坐标的并发映射锁。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    private record Publication(UUID lot, UUID plant, Map<FoliaBlockPosition, FoliaBlockInstance> waiting) {
    }

    /**
     * 同一持区内把原实例字段换成定收指针。可核验的字符串含完整原株和本批实收，
     * 两个字段随同一原生区块快照发布，未取得正式回读前不给其他观察者展示结果。
     */
    String freeze(Block block, FoliaBlockInstance instance, CropFieldState plot) {
        var position = FoliaBlockPosition.capture(block);
        var lot = Objects.requireNonNull(plot.harvest());
        var plant = Objects.requireNonNull(plot.plant());
        var writing = new Publication(lot.id(), plant.id(), new HashMap<>());
        String encoded = Base64.getEncoder().encodeToString(CropData.field(plot));
        if (encoded.length() > 65_535 || pending(block) || HARVEST.read(block.getChunk(), position).isPresent()
                || publishing.putIfAbsent(position, writing) != null) {
            throw new IllegalStateException("育种田定收记录过长或已被占用。");
        }
        try {
            HARVEST.write(block.getChunk(), position, encoded);
            state.write(block, instance, new byte[]{CropData.HARVEST});
        } catch (RuntimeException failure) {
            publishing.remove(position, writing);
            HARVEST.remove(block.getChunk(), position);
            throw failure;
        }
        // 两字段已经同时生效。仅在这一刻补入原株，结清截至定收时刻的旧窗口。
        // 正式回读、续办、成交清株和区块重载都不能再次补入这株。
        blocks.cancelWake(block, instance);
        notifyNeighbors(block, lot.harvestedAt(), plant, true, Update.CHANGE);
        changes.changed(position);
        return encoded;
    }

    /** 仅保存接管前卸载的原批可续办。重载或下次接触原田时才交回持区，不循环轮询。 */
    void deferred(UUID lot, Runnable retry) {
        deferred.put(lot, retry);
    }

    /** 正式回读后只重排原空架。回调可在任意线程完成，逐格回持区复核实例，不强载邻区。 */
    void published(FoliaBlockPosition position, UUID lot) {
        var writing = publishing.get(position);
        if (writing == null || !writing.lot().equals(lot) || !publishing.remove(position, writing)) {
            return;
        }
        changes.changed(position);
        writing.waiting().forEach((target, expected) -> execution.runAtBlock(target, block -> {
            if (block.getType() != expected.carrier() || blocks.find(block).filter(expected::equals).isEmpty()) {
                return;
            }
            var plot = read(block, expected);
            if (plot.supported() && plot.plant() == null) {
                settle(block, expected, plot, System.currentTimeMillis(), Update.WAKE);
            }
        }).whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.error("育种田", "定收后恢复邻架接粉失败：" + target, TaskFuture.unwrapException(failure));
            }
        }));
    }

    /** 成交后和启动补扫共用按原实例回读的入口。卸载只推迟清理，不撤销成交。 */
    void reconcileHarvest(FoliaBlockPosition position, FoliaBlockInstance instance) {
        execution.runAtBlock(position, block -> {
            if (blocks.find(block).filter(instance::equals).isPresent() && block.getType() == instance.carrier()) {
                current(block, instance, System.currentTimeMillis());
            }
        }).whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.error("育种田", "复核定收田失败，保留原始凭据：" + position, TaskFuture.unwrapException(failure));
            }
        });
    }

    static boolean pollenPending(Block soil) {
        return POLLEN.read(soil.getChunk(), FoliaBlockPosition.capture(soil)).isPresent();
    }

    /** 任一原号未结时，不向普通田、播种或借粉让出此格。 */
    static boolean pending(Block block) {
        return CropRackTicket.pending(block) || ElementTicket.pending(block) || pollenPending(block)
                || ElementWork.pending(block) || ElementDebit.pending(block);
    }

    boolean busy(Block block, FoliaBlockInstance instance) {
        var position = FoliaBlockPosition.capture(block);
        return pending(block) || publishing.containsKey(position) || departures.containsKey(instance.instanceId())
                || HARVEST.read(block.getChunk(), position).isPresent();
    }

    /** 玩家域同步复核手能触及的实际方块，不读取未加载或异区方块。 */
    static boolean reachable(Player player, Block block) {
        var world = player.getWorld();
        var range = player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
        if (range == null || !player.isOnline() || !player.isValid() || player.isDead()
                || player.getGameMode() != GameMode.SURVIVAL || !world.equals(block.getWorld())
                || !Bukkit.isOwnedByCurrentRegion(world, block.getX() >> 4, block.getZ() >> 4)
                || !world.isChunkLoaded(block.getX() >> 4, block.getZ() >> 4)) {
            return false;
        }
        var eye = player.getEyeLocation();
        double dx = eye.getX() - Math.clamp(eye.getX(), block.getX(), block.getX() + 1);
        double dy = eye.getY() - Math.clamp(eye.getY(), block.getY(), block.getY() + 1);
        double dz = eye.getZ() - Math.clamp(eye.getZ(), block.getZ(), block.getZ() + 1);
        return dx * dx + dy * dy + dz * dz <= range.getValue() * range.getValue();
    }

    /** 只认准星实际点中的田或上架。先结普通到期，再核八邻可读及上下两件实物。 */
    @Nullable EmptyRack emptyRack(Player player, Block clicked, long now) {
        return emptyRack(player, clicked, now, ignored -> false);
    }

    /** 成交前只允许本笔已按原号、田实例和前像核实的两亲预留，不豁免任何其他待办。 */
    @Nullable EmptyRack emptyRack(Player player, Block clicked, long now, java.util.function.Predicate<Block> own) {
        if (!reachable(player, clicked)) {
            return null;
        }
        var soil = clicked.getType() == Material.FARMLAND ? clicked : clicked.getRelative(BlockFace.DOWN);
        if (soil.getType() != Material.FARMLAND || soil.getY() + 1 >= soil.getWorld().getMaxHeight()) {
            return null;
        }
        var top = soil.getRelative(BlockFace.UP);
        var rack = blocks.find(top).filter(value -> value.type().equals(NekoCrops.RACK)).orElse(null);
        var field = blocks.find(soil).filter(value -> value.type().equals(NekoCrops.FIELD)).orElse(null);
        if (rack == null || field == null || top.getType() != rack.carrier() || soil.getType() != field.carrier()
                || pending(soil)) {
            return null;
        }
        var plot = current(soil, field, now);
        if (!plot.supported() || plot.plant() != null || busy(soil, field)) {
            return null;
        }
        boolean[] unstable = {false};
        boolean complete = visitFields(soil, (slot, other, neighbor) -> {
            if (pending(other) && !own.test(other) || publishing.containsKey(FoliaBlockPosition.capture(other))) {
                unstable[0] = true;
            }
        });
        if (!complete || unstable[0]) {
            return null;
        }
        return new EmptyRack(FoliaBlockPosition.capture(soil), field, rack, plot.emptySince(), epoch(field));
    }

    /** 同一实例卸载、换田或被认领后，旧选择不能复用。 */
    long epoch(FoliaBlockInstance instance) {
        return epochs.computeIfAbsent(instance.instanceId(), ignored -> sequence.incrementAndGet());
    }

    /** 同架的育成和借粉均在持区内认领。预览可读，普通自然接粉不受影响。 */
    boolean borrowing(EmptyRack rack) {
        return loans.containsKey(rack.field().instanceId());
    }

    /** 只失效原窗，迟到的旧号不能消耗下一代的空架。 */
    void claimed(EmptyRack rack) {
        if (epochs.remove(rack.field().instanceId(), rack.epoch())) {
            changes.changed(rack.soil());
        }
    }

    /** 授权只活到当前一次加载，恢复时不沿用旧窗口或借粉唤醒。 */
    void loaded(FoliaBlockInstance instance) {
        epochs.remove(instance.instanceId());
        var active = loans.get(instance.instanceId());
        if (active != null) {
            active.revoke.accept(false);
        }
    }

    /** 调用者刚刚在同一持区核过原株修订，原位切换吸收、暂停或续养。 */
    void updateElement(Block block, FoliaBlockInstance instance, CropFieldState after, long now) {
        if (after.element() == null || busy(block, instance)) {
            throw new IllegalStateException("噬元种已移走或仍在交付。");
        }
        state.write(block, instance, CropData.field(after));
        settle(block, instance, after, now, Update.CHANGE);
    }

    /** 普通建筑只占空间，不会让空田接粉。 */
    static boolean covered(Block block) {
        return !block.getRelative(BlockFace.UP).isEmpty();
    }

    boolean canCover(Block block, FoliaBlockInstance instance) {
        if (pending(block)) {
            return false;
        }
        var plot = read(block, instance);
        return plot.plant() == null && plot.element() == null && !plot.supported();
    }

    /** 拆架前先兑现已经到期的检测。植株、草级和已完成的生长进度仍属于原田。 */
    void dismount(Block block, FoliaBlockInstance instance, long now) {
        if (pending(block)) {
            // 交付持有者自己解除上格身份，下格后像仍须和原号一起核实。
            return;
        }
        var plot = current(block, instance, now);
        if (plot.harvest() != null) {
            throw new IllegalStateException("育种田尚有定收物，不能拆除杂交架。");
        }
        if (!plot.supported()) {
            return;
        }
        epochs.remove(instance.instanceId());
        var after = plot.plant() == null ? CropFieldState.empty(now)
                : CropFieldState.empty(plot.emptySince()).planted(plot.plant());
        state.write(block, instance, CropData.field(after));
        departures.remove(instance.instanceId());
        changes.changed(FoliaBlockPosition.capture(block));
        if (after.plant() == null) {
            blocks.cancelWake(block, instance);
        }
    }

    /** 玩家操作也可能早于迟到的区域唤醒，先按相同的时间边界结算。 */
    CropFieldState current(Block block, FoliaBlockInstance instance, long now) {
        var plot = read(block, instance);
        if (pending(block)) {
            return plot;
        }
        if (plot.harvest() != null) {
            return exchange.committed(plot.harvest().id()).isPresent()
                    ? settle(block, instance, plot, now, Update.CHANGE) : plot;
        }
        var element = plot.element();
        if (element != null) {
            return element.running() != null && element.running().endsAt() <= now
                    ? settle(block, instance, plot, now, Update.CHANGE) : plot;
        }
        if (plot.supported() && plot.plant() == null) {
            return settle(block, instance, plot, now, Update.CHANGE);
        }
        if (plot.plant() != null) {
            var adjusted = reconcile(block, plot.plant(), now);
            if (adjusted != plot.plant()) {
                plot = plot.planted(adjusted);
                state.write(block, instance, CropData.field(plot));
                changes.changed(FoliaBlockPosition.capture(block));
                schedule(block, instance, now, now);
            }
        }
        return plot;
    }

    /** 先提交田间数据，背包提交失败时还原精确的旧快照，成功后才影响邻田。 */
    void change(Block block, FoliaBlockInstance instance, CropFieldState before, CropFieldState after,
                FoliaInventoryChanges inventory, long now) {
        if (pending(block) || before.element() != null || after.element() != null
                || before.harvest() != null || after.harvest() != null
                || !before.equals(read(block, instance))) {
            throw new IllegalStateException("育种田已经定收或在操作前发生了变化。");
        }
        state.write(block, instance, CropData.field(after));
        try {
            inventory.commit();
        } catch (RuntimeException failure) {
            try {
                state.write(block, instance, CropData.field(before));
            } catch (RuntimeException rollback) {
                failure.addSuppressed(rollback);
            }
            throw failure;
        }
        epochs.remove(instance.instanceId());
        departures.remove(instance.instanceId());
        settle(block, instance, after, now, Update.CHANGE);
        changes.changed(FoliaBlockPosition.capture(block));
        if (before.plant() != null) {
            notifyNeighbors(block, now, before.plant(), true, Update.CHANGE);
        }
    }

    /** 预留期间冻结两格。正式回读完成才能按当前邻田重建唤醒，旧面板和上一副架的离田记录不能复用。 */
    void rackChanged(Block block, FoliaBlockInstance instance) {
        epochs.remove(instance.instanceId());
        if (pending(block)) {
            blocks.cancelWake(block, instance);
        } else {
            var plot = read(block, instance);
            if (!plot.supported()) {
                departures.remove(instance.instanceId());
            }
            settle(block, instance, plot, System.currentTimeMillis(), Update.RESTORE);
        }
        changes.changed(FoliaBlockPosition.capture(block));
    }

    /** 空田不安排唤醒。空架只预约检测，生长中的植株只预约下一阶段或半程变草。 */
    CropFieldState settle(Block block, FoliaBlockInstance instance, CropFieldState plot, long now, Update update) {
        if (pending(block)) {
            return plot;
        }
        var element = plot.element();
        if (element != null) {
            boolean offline = update == Update.RESTORE;
            var segment = element.running();
            boolean sample = !element.pauseAfter() && element.completed() < 3
                    && segment != null && segment.endsAt() <= now && !offline
                    || !element.pauseAfter() && segment == null && element.completed() > 0 && !element.mature();
            var supply = sample ? ElementEnvironment.capture(block, element.origin()) : null;
            var next = element.settle(now, supply, offline, plot.owner());
            if (next != element) {
                plot = plot.planted(plot.owner(), next);
                state.write(block, instance, CropData.field(plot));
            }
            long deadline = next.nextWake(now);
            if (deadline != Long.MAX_VALUE) {
                schedule(block, instance, deadline, now);
            } else if (!next.pauseAfter() && !next.mature() && next.completed() > 0) {
                // 邻区尚未取得时不虚构来源，短暂补采只从成功读到现场的时刻续段。
                schedule(block, instance, now + 1000, now);
            } else {
                blocks.cancelWake(block, instance);
            }
            visuals.render(block, instance, plot, now, false);
            changes.changed(FoliaBlockPosition.capture(block));
            return plot;
        }
        var lot = plot.harvest();
        if (lot != null) {
            var position = FoliaBlockPosition.capture(block);
            boolean restoring = update == Update.RESTORE && !exchange.ready();
            var paid = exchange.committed(lot.id());
            if (paid.isPresent()) {
                // 正式回执先于清株。若在两步之间中断，只能清同号原田，不能再次交付。
                CropData.selection(paid.get(), HARVEST.read(block.getChunk(), position).orElseThrow(), lot);
                plot = plot.cleared(now);
                state.write(block, instance, CropData.field(plot));
                HARVEST.remove(block.getChunk(), position);
            } else {
                if (restoring) {
                    exchange.restored().thenRun(() -> reconcileHarvest(position, instance));
                }
                blocks.cancelWake(block, instance);
                if (update == Update.RESTORE) {
                    changes.changed(position);
                }
                visuals.render(block, instance, plot, now, false);
                return plot;
            }
        }
        boolean wake = update == Update.WAKE;
        boolean started = plot.plant() == null;
        if (started && plot.supported()) {
            plot = pollen(block, instance, plot, now, update, -1, null);
            if (plot.plant() == null && wake && lot == null) {
                return plot;
            }
        } else if (started) {
            blocks.cancelWake(block, instance);
        }
        var plant = plot.plant();
        if (plant != null) {
            if (!plant.finished() && (!wake && !started || plant.weed(now) > 0 || plant.matureAt() <= now)) {
                var adjusted = reconcile(block, plant, now);
                if (adjusted.matureAt() <= now) {
                    adjusted = adjusted.stopped();
                }
                if (adjusted != plant) {
                    plant = adjusted;
                    plot = plot.planted(plant);
                    state.write(block, instance, CropData.field(plot));
                }
            }
            if (plant.weed(now) > 0 || plant.matureAt() <= now) {
                blocks.cancelWake(block, instance);
                notifyNeighbors(block, now, plant, false, update);
            } else {
                schedule(block, instance, plant.nextStageAt(now), now);
            }
        }
        if (lot != null || update == Update.RESTORE || wake && plant != null && (plant.finished() || started)) {
            changes.changed(FoliaBlockPosition.capture(block));
        }
        visuals.render(block, instance, plot, now, wake);
        return plot;
    }

    /** 移除回调到达时平台已解除身份。只解码并删除原实例字段，不能在这里触发格式回写。 */
    void remove(Block block, FoliaBlockInstance instance, long now) {
        if (HARVEST.read(block.getChunk(), FoliaBlockPosition.capture(block)).isPresent()) {
            throw new IllegalStateException("不能移除仍有定收记录的育种田。");
        }
        var original = CropData.field(stored(block, instance), breeding, now);
        if (original.element() != null || pending(block)) {
            throw new IllegalStateException("育种田仍有噬元种或在途交付。");
        }
        epochs.remove(instance.instanceId());
        var removed = original.plant();
        departures.remove(instance.instanceId());
        state.remove(block, instance);
        changes.changed(FoliaBlockPosition.capture(block));
        visuals.remove(block, instance);
        if (removed != null) {
            notifyNeighbors(block, now, reconcile(block, removed, now), true, Update.CHANGE);
        }
    }

    /** 面板与实际检测使用同一份候选筛选。待领原株仍占田，但不能再计为可选亲本。 */
    Map<Integer, CropPlant> neighbors(Block center, long now) {
        var plants = new LinkedHashMap<Integer, CropPlant>();
        collectNeighbors(center, now, plants);
        return Collections.unmodifiableMap(plants);
    }

    /** 收集可用邻株，同时区分确实空缺与所在区块暂时不可读。 */
    private boolean collectNeighbors(Block center, long now, Map<Integer, CropPlant> plants) {
        return visitFields(center, (slot, block, instance) -> {
            if (pollenPending(block)) {
                return;
            }
            var plot = read(block, instance);
            if (plot.harvest() == null && plot.plant() != null) {
                plants.put(slot, neighborPlant(block, plot.plant(), now));
            }
        });
    }

    /**
     * 拆回未结清时，空架的原田是交付前像，不能记录邻株离田。保留供粉株直到清标，
     * 让拒绝或未付恢复时仍能按真实亲本兑现旧期限。只查看持区内已加载的八邻田。
     */
    boolean departureBlocked(Block center, FoliaBlockInstance source, long now) {
        var blocked = new boolean[1];
        visitFields(center, (slot, block, instance) -> {
            if (blocked[0]) {
                return;
            }
            // 破坏预检只查原票，避免读取无关邻田时触发旧档迁移或定收续办。
            var position = FoliaBlockPosition.capture(block);
            var marker = CropRackTicket.MARKER.read(block.getChunk(), position);
            if (marker.isPresent()) {
                var ticket = CropRackTicket.parse(position, instance, marker.orElseThrow());
                blocked[0] = ticket.slot() == -1 && ticket.settled() <= 0
                        && CropData.field(ticket.before(), breeding, now).plant() == null;
            }
        });
        if (!blocked[0]) {
            return false;
        }
        var plant = CropData.field(stored(center, source), breeding, now).plant();
        return plant != null && neighborPlant(center, plant, now).matureAt() <= now;
    }

    /** 伴生按真实在田成熟株判定，待领期间仅停止供粉，不改变相邻作物的田收加成。 */
    boolean hasCompanion(Block center, long now) {
        var found = new boolean[1];
        visitFields(center, (slot, block, instance) -> {
            if (pollenPending(block)) {
                return;
            }
            var plant = read(block, instance).plant();
            if (!found[0] && plant != null && plant.strain().species().equals(NekoCrops.FIRE_SEED)
                    && neighborPlant(block, plant, now).matureAt() <= now) {
                found[0] = true;
            }
        });
        return found[0];
    }

    /** 成熟或半程边界先计入邻草造成的延迟，避免把迟到的唤醒当作已成熟。 */
    private CropPlant neighborPlant(Block block, CropPlant plant, long now) {
        return !plant.finished() && (plant.weed(now) > 0 || plant.matureAt() <= now)
                ? reconcile(block, plant, now) : plant;
    }

    /** 读取减速来源不追溯健康亲本，避免相邻两田互相查询成熟状态。 */
    List<CropPlant> weeds(Block center, long now) {
        var result = new ArrayList<CropPlant>(8);
        visitFields(center, (slot, block, instance) -> {
            if (pollenPending(block)) {
                return;
            }
            var plant = read(block, instance).plant();
            if (plant != null && plant.weed(now) > 0) {
                var actual = plant.pendingWeed(now) ? resolveWeed(block, plant, now) : plant;
                if (actual.weed(now) > 0) {
                    result.add(actual);
                }
            }
        });
        return result;
    }

    /** 已完成的时间锚点不可逆。普通植株只需合并八邻格的有效减速区间。 */
    private CropPlant reconcile(Block block, CropPlant plant, long now) {
        if (plant.pendingWeed(now)) {
            return resolveWeed(block, plant, now);
        }
        return plant.finished() ? plant : applyWeeds(plant, weeds(block, now), now, null);
    }

    /**
     * 离田期间的风险株会互相拖慢。只沿更早且更强的候选草追溯，等时到达半程的两株互不干扰。
     * 每次确定一株草或提高一次压力后重排时间。临时快照只在当前区域调用内有效，不从邻田读取路径写回。
     */
    private CropPlant resolveWeed(Block block, CropPlant plant, long now) {
        var path = new ArrayDeque<WeedSite>();
        var resolved = new HashMap<Block, CropPlant>();
        path.push(new WeedSite(block, plant));
        while (!path.isEmpty()) {
            var site = path.pop();
            var target = site.plant();
            var candidates = new ArrayList<WeedSite>(8);
            visitFields(site.block(), (slot, neighbor, instance) -> {
                if (pollenPending(neighbor)) {
                    return;
                }
                var other = resolved.getOrDefault(neighbor, read(neighbor, instance).plant());
                if (other != null && other.weed(now) > target.pressure() && other.weedAt() < target.weedAt()) {
                    candidates.add(new WeedSite(neighbor, other));
                }
            });
            var first = candidates.stream().min(Comparator.comparingLong(value -> value.plant().weedAt())).orElse(null);
            if (first == null) {
                resolved.put(site.block(), target.pendingWeed(now) ? target.stopped() : target);
            } else if (first.plant().pendingWeed(now)) {
                path.push(site);
                path.push(first);
            } else {
                var weed = first.plant();
                var delayed = target.affected(weed.weedLevel(), Math.max(target.since(), weed.weedAt()));
                resolved.put(site.block(), delayed);
                if (path.isEmpty() || delayed.weedAt() < path.peek().plant().weedAt()) {
                    path.push(new WeedSite(site.block(), delayed));
                }
            }
        }
        return resolved.get(block);
    }

    /**
     * 同步追溯半程事件时借用的位置和植株，不进入调度或持久化。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    private record WeedSite(Block block, CropPlant plant) {
    }

    /** 借用本次结算的草列表，按半程时间施加减速。刚拔掉的草只影响此前的区间。 */
    private static CropPlant applyWeeds(CropPlant plant, List<CropPlant> weeds, long now,
                                       @Nullable CropPlant removed) {
        if (removed != null && removed.weed(now) > 0) {
            weeds.add(removed);
        }
        weeds.sort(Comparator.comparingLong(CropPlant::weedAt));
        int remaining = 0;
        for (var weed : weeds) {
            if (weed.weedLevel() > plant.pressure()) {
                plant = plant.affected(weed.weedLevel(), Math.max(plant.since(), weed.weedAt()));
            }
            if (weed != removed) {
                remaining = Math.max(remaining, weed.weedLevel());
            }
        }
        return plant.affected(remaining, now);
    }

    /** 植株移除时，在原亲本仍生效的时段内先结算到期检测或减速。后续传播交给区域任务。 */
    private void notifyNeighbors(Block center, long now, CropPlant source, boolean removed, Update update) {
        boolean weed = source.weed(now) > 0;
        if (!weed && source.matureAt() > now) {
            return;
        }
        visitFields(center, (slot, block, instance) -> {
            if (pending(block)) {
                return;
            }
            var plot = read(block, instance);
            if ((!weed || removed) && plot.supported() && plot.plant() == null) {
                var changed = pollen(block, instance, plot, now, update, 8 - slot, removed ? source : null);
                if (changed.plant() != null) {
                    schedule(block, instance, now, now);
                }
            } else if (weed && plot.plant() != null && !plot.plant().finished()) {
                var adjusted = applyWeeds(plot.plant(), weeds(block, now), now, removed ? source : null);
                if (adjusted.pendingWeed(now)) {
                    adjusted = adjusted.stopped();
                }
                if (adjusted != plot.plant()) {
                    state.write(block, instance, CropData.field(plot.planted(adjusted)));
                    changes.changed(FoliaBlockPosition.capture(block));
                    schedule(block, instance, now, now);
                }
            }
        });
    }

    /**
     * 邻架回读期间再次离田，若已有到期机会或时钟尚未建立，保留该次变更的不可变现场。
     * 按田块实例和本轮空架起点隔离，在原持区按离田顺序结算，不提前抽取。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    private record Departure(long emptySince, long at, int slot, CropPlant source,
                             Map<Integer, CropPlant> adjacent, boolean complete, HybridSnapshot rules) {
    }

    /** 当前等待期间增加第三株不会改写截止时间。只在截止、恢复或邻田变化时重新计算。 */
    private CropFieldState pollen(Block block, FoliaBlockInstance instance, CropFieldState plot,
                                  long now, Update update, int slot, @Nullable CropPlant removed) {
        boolean paused = false;
        boolean blocked = false;
        if (!publishing.isEmpty()) {
            var center = FoliaBlockPosition.capture(block);
            for (int index = 0; index < 9; index++) {
                if (index == 4) {
                    continue;
                }
                var target = new FoliaBlockPosition(center.worldId(), center.x() + index % 3 - 1,
                        center.y(), center.z() + index / 3 - 1);
                var writing = publishing.computeIfPresent(target, (ignored, current) -> {
                    current.waiting().put(center, instance);
                    return current;
                });
                if (writing != null) {
                    paused = true;
                    // 本次定收只准按原阵容结到自己的截止时刻。其他移除须等更早的原批核实。
                    blocked |= removed == null || index != slot || !writing.plant().equals(removed.id());
                }
            }
        }
        var loan = loans.get(instance.instanceId());
        if (loan != null && (paused || blocked || departures.containsKey(instance.instanceId()))) {
            loan.revoke.accept(false);
            loan = null;
        }
        if (blocked && removed == null) {
            blocks.cancelWake(block, instance);
            return plot;
        }
        var adjacent = new LinkedHashMap<Integer, CropPlant>();
        boolean complete = collectNeighbors(block, now, adjacent);
        if (loan != null) {
            // 原亲本刚成熟又离田时，这一次普通检测仍可能同时有两亲。
            long mature = adjacent.values().stream().filter(plant -> plant.matureAt() <= now).count();
            if (removed != null && removed.matureAt() <= now) {
                mature++;
            }
            if (!complete || mature != 1 || removed != null && removed.matureAt() <= now) {
                loan.revoke.accept(mature >= 2);
                loan = null;
            }
        }
        if (blocked) {
            if (plot.pollenDue() > now) {
                // 旧截止尚未到，当前离田前没有要补抽的机会。整块可能先于回读回调保存，
                // 只有八邻都可读且确实断粉时，才在同一持区立即作废旧期限。
                if (complete && adjacent.values().stream().filter(plant -> plant.matureAt() <= now).count() < 2) {
                    plot = plot.cleared(now);
                    state.write(block, instance, CropData.field(plot));
                    changes.changed(FoliaBlockPosition.capture(block));
                }
            } else {
                var captured = new Departure(plot.emptySince(), now, slot, removed,
                        Collections.unmodifiableMap(adjacent), complete, breeding.snapshot());
                departures.computeIfAbsent(instance.instanceId(), ignored -> new ArrayDeque<>()).addLast(captured);
            }
            blocks.cancelWake(block, instance);
            return plot;
        }

        var current = plot;
        var history = departures.remove(instance.instanceId());
        if (history != null) {
            for (var exit : history) {
                if (exit.emptySince() == plot.emptySince()) {
                    // 一旦出苗不再检测，但仍要结清后续拔草时刻的减速。
                    current = window(current, exit.adjacent(), exit.complete(), exit.at(), exit.slot(), exit.source(),
                            exit.rules()).state();
                }
            }
        }
        var window = window(current, adjacent, complete, now, slot, removed, breeding.snapshot());
        var result = window.state();
        if (!result.equals(plot)) {
            state.write(block, instance, CropData.field(result));
            changes.changed(FoliaBlockPosition.capture(block));
        }
        if (result.plant() != null) {
            epochs.remove(instance.instanceId());
            if (loan != null) {
                loan.revoke.accept(true);
            }
        } else {
            long next = loan == null ? window.next() : Math.min(window.next(), loan.next(now));
            if (paused || next == Long.MAX_VALUE) {
                blocks.cancelWake(block, instance);
            } else {
                schedule(block, instance, next, now);
            }
            if (update != Update.RESTORE && result.pollenSince() >= 0 && plot.pollenSince() < 0) {
                visuals.pollen(block, window.parents());
            }
        }
        return result;
    }

    /** 在同一代规则下，用原亲本结清本段已到期的检测，再以剩余亲本决定下一个期限。 */
    private PollenWindow window(CropFieldState plot, Map<Integer, CropPlant> adjacent, boolean complete,
                                long now, int slot, @Nullable CropPlant removed, HybridSnapshot snapshot) {
        var parents = new ArrayList<CropParent>();
        adjacent.forEach((index, plant) -> {
            if (plant.matureAt() != Long.MAX_VALUE) {
                parents.add(new CropParent(index, plant.strain(), plant.matureAt()));
            }
        });
        var current = plot;
        if (removed != null && removed.matureAt() <= now) {
            parents.add(new CropParent(slot, removed.strain(), removed.matureAt()));
            current = checkPollen(plot, parents, complete, now, snapshot).state();
            parents.removeLast();
        }
        var window = checkPollen(current, parents, complete, now, snapshot);
        var result = window.state();
        if (result.plant() != null) {
            var active = new ArrayList<CropPlant>(8);
            for (var other : adjacent.values()) {
                if (other.weed(now) > 0) {
                    active.add(other);
                }
            }
            var settled = seedling(result, result.plant(), active, now, removed);
            return new PollenWindow(settled, window.parents(), window.next());
        }
        return window;
    }

    /** 自然出苗与借粉出苗均按实际相邻杂草计入半程与成熟边界。 */
    CropFieldState seedling(CropFieldState plot, CropPlant plant, List<CropPlant> weeds, long now,
                            @Nullable CropPlant removed) {
        var child = applyWeeds(plant, weeds, now, removed);
        return plot.planted(child.weed(now) > 0 || child.matureAt() <= now ? child.stopped() : child);
    }

    /** 邻区不可读时仍能按可见亲本检测，但不能用不完整的现场证明断粉。保留期限，不虚构亲本或抽取。 */
    private PollenWindow checkPollen(CropFieldState plot, List<CropParent> parents, boolean complete, long now,
                                     HybridSnapshot snapshot) {
        var window = PollenWindow.calculate(plot, parents, now, breeding, snapshot, ThreadLocalRandom.current());
        if (!complete && plot.pollenSince() >= 0 && window.state().plant() == null && window.state().pollenSince() < 0) {
            return new PollenWindow(plot, window.parents(), window.next());
        }
        return window;
    }

    /**
     * 以同高田块为中心，不加载区块，不跨区域读取。
     *
     * @return 八个邻位是否全部在当前持区且区块已加载
     */
    private boolean visitFields(Block center, IFieldVisitor visitor) {
        var world = center.getWorld();
        boolean complete = true;
        for (int slot = 0; slot < 9; slot++) {
            if (slot == 4) {
                continue;
            }
            int x = center.getX() + slot % 3 - 1;
            int z = center.getZ() + slot / 3 - 1;
            if (!Bukkit.isOwnedByCurrentRegion(world, x >> 4, z >> 4) || !world.isChunkLoaded(x >> 4, z >> 4)) {
                complete = false;
                continue;
            }
            var block = world.getBlockAt(x, center.getY(), z);
            if (block.getType() != Material.FARMLAND) {
                continue;
            }
            var instance = blocks.find(block).orElse(null);
            if (instance != null && instance.type().equals(NekoCrops.FIELD)) {
                visitor.visit(slot, block, instance);
            }
        }
        return complete;
    }

    /** 到期后重新按实例身份读取，已移除或换代的田块由平台取消。 */
    private void schedule(Block block, FoliaBlockInstance instance, long deadline, long now) {
        long ticks = Math.max(1L, Math.ceilDiv(deadline - now, 50L));
        blocks.wakeAfter(block, instance, ticks).whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.error("育种田", "到期结算失败，实例 " + instance.instanceId(), TaskFuture.unwrapException(failure));
            }
        });
    }

    /**
     * 同步访问已登记的邻田。由调用方按需读取田间记录，不得持有当前区域的方块。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.1.0
     * @version MC-1.13.0
     */
    @FunctionalInterface
    private interface IFieldVisitor {
        void visit(int slot, Block block, FoliaBlockInstance instance);
    }
}
