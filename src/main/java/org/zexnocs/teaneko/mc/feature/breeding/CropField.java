package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Bukkit;
import org.bukkit.Material;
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
import org.zexnocs.teaneko.mc.core.execution.FoliaChangeListeners;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryChanges;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 在育种田所属区域同步提交背包与田间状态。每格只预约下一个生长阶段或授粉边界。
 * 移走亲本时先兑现邻田已到期的子代，由后续唤醒通知更远的育种田，避免递归结算整片田地。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.1.0
 * @version MC-1.8.0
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
    private final FoliaBlockState<byte[]> state;
    private final CropBreeding breeding;
    private final CropVisuals visuals;
    private final ILogger logger;
    private final FoliaChangeListeners<FoliaBlockPosition> changes = new FoliaChangeListeners<>();

    CropField(FoliaBlockService blocks, CropBreeding breeding, CropVisuals visuals, ILogger logger) {
        this.blocks = blocks;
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
        changes.close();
    }

    /** 迁移时先只写入原状态。所有相邻旧架完成登记后再统一按时间结算。 */
    void place(Block block, FoliaBlockInstance instance, @Nullable CropFieldState previous, long now) {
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
        var plot = CropData.field(saved, breeding, System.currentTimeMillis());
        if (saved[0] != CropData.FIELD) {
            state.write(block, instance, CropData.field(plot));
        }
        return plot;
    }

    /** 普通建筑只占空间，不会让空田接粉。 */
    static boolean covered(Block block) {
        return !block.getRelative(BlockFace.UP).isEmpty();
    }

    boolean canCover(Block block, FoliaBlockInstance instance) {
        var plot = read(block, instance);
        return plot.plant() == null && !plot.supported();
    }

    /** 拆架前先兑现已经到期的检测。植株、草级和已完成的生长进度仍属于原田。 */
    void dismount(Block block, FoliaBlockInstance instance, long now) {
        var plot = current(block, instance, now);
        if (!plot.supported()) {
            return;
        }
        var after = plot.plant() == null ? CropFieldState.empty(now)
                : CropFieldState.empty(plot.emptySince()).planted(plot.plant());
        state.write(block, instance, CropData.field(after));
        changes.changed(FoliaBlockPosition.capture(block));
        if (after.plant() == null) {
            blocks.cancelWake(block, instance);
        }
    }

    /** 玩家操作也可能早于迟到的区域唤醒，先按相同的时间边界结算。 */
    CropFieldState current(Block block, FoliaBlockInstance instance, long now) {
        var plot = read(block, instance);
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
        settle(block, instance, after, now, Update.CHANGE);
        changes.changed(FoliaBlockPosition.capture(block));
        if (before.plant() != null) {
            notifyNeighbors(block, now, before.plant(), true, Update.CHANGE);
        }
    }

    /** 空田不安排唤醒。空架只预约检测，生长中的植株只预约下一阶段或半程变草。 */
    CropFieldState settle(Block block, FoliaBlockInstance instance, CropFieldState plot, long now, Update update) {
        boolean wake = update == Update.WAKE;
        boolean started = plot.plant() == null;
        if (started && plot.supported()) {
            plot = pollen(block, instance, plot, neighbors(block, now), now, update, -1, null);
            if (plot.plant() == null && wake) {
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
        if (update == Update.RESTORE || wake && plant != null && (plant.finished() || started)) {
            changes.changed(FoliaBlockPosition.capture(block));
        }
        visuals.render(block, instance, plot, now, wake);
        return plot;
    }

    /** 移除回调到达时平台已解除身份。只解码并删除原实例字段，不能在这里触发格式回写。 */
    void remove(Block block, FoliaBlockInstance instance, long now) {
        var removed = CropData.field(stored(block, instance), breeding, now).plant();
        state.remove(block, instance);
        changes.changed(FoliaBlockPosition.capture(block));
        visuals.remove(block, instance);
        if (removed != null) {
            notifyNeighbors(block, now, reconcile(block, removed, now), true, Update.CHANGE);
        }
    }

    /** 地图、接粉和杂草只借用归属当前区域且已经加载的田。 */
    Map<Integer, CropPlant> neighbors(Block center, long now) {
        var result = new LinkedHashMap<Integer, CropPlant>();
        visitFields(center, (slot, block, instance, plot) -> {
            if (plot.plant() != null) {
                var plant = plot.plant();
                if (!plant.finished() && (plant.weed(now) > 0 || plant.matureAt() <= now)) {
                    plant = reconcile(block, plant, now);
                }
                result.put(slot, plant);
            }
        });
        return Collections.unmodifiableMap(result);
    }

    /** 读取减速来源不追溯健康亲本，避免相邻两田互相查询成熟状态。 */
    private List<CropPlant> weeds(Block center, long now) {
        var result = new ArrayList<CropPlant>(8);
        visitFields(center, (slot, block, instance, plot) -> {
            var plant = plot.plant();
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
            visitFields(site.block(), (slot, neighbor, instance, plot) -> {
                var other = resolved.getOrDefault(neighbor, plot.plant());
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
        visitFields(center, (slot, block, instance, plot) -> {
            if ((!weed || removed) && plot.supported() && plot.plant() == null) {
                var changed = pollen(block, instance, plot, neighbors(block, now), now, update, 8 - slot,
                        removed ? source : null);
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

    /** 当前等待期间增加第三株不会改写截止时间。只在截止、恢复或邻田变化时重新计算。 */
    private CropFieldState pollen(Block block, FoliaBlockInstance instance, CropFieldState plot,
                                  Map<Integer, CropPlant> adjacent, long now, Update update,
                                  int slot, @Nullable CropPlant removed) {
        // 结算开始后即使发布新规则，移除亲本前后两次补算也共用这一代。
        var snapshot = breeding.snapshot();
        var parents = new ArrayList<CropParent>();
        adjacent.forEach((index, plant) -> {
            if (plant.matureAt() != Long.MAX_VALUE) {
                parents.add(new CropParent(index, plant.strain(), plant.matureAt()));
            }
        });
        var random = ThreadLocalRandom.current();
        var current = plot;
        if (removed != null && removed.matureAt() <= now) {
            parents.add(new CropParent(slot, removed.strain(), removed.matureAt()));
            current = PollenWindow.calculate(plot, parents, now, breeding, snapshot, random).state();
            parents.removeLast();
        }
        var window = PollenWindow.calculate(current, parents, now, breeding, snapshot, random);
        var result = window.state();
        if (result.plant() != null) {
            var active = new ArrayList<CropPlant>(8);
            for (var other : adjacent.values()) {
                if (other.weed(now) > 0) {
                    active.add(other);
                }
            }
            var child = applyWeeds(result.plant(), active, now, removed);
            result = result.planted(child.weed(now) > 0 || child.matureAt() <= now ? child.stopped() : child);
        }
        if (!result.equals(plot)) {
            state.write(block, instance, CropData.field(result));
            changes.changed(FoliaBlockPosition.capture(block));
        }
        if (result.plant() == null) {
            if (window.next() == Long.MAX_VALUE) {
                blocks.cancelWake(block, instance);
            } else {
                schedule(block, instance, window.next(), now);
            }
            if (update != Update.RESTORE && result.pollenSince() >= 0 && plot.pollenSince() < 0) {
                visuals.pollen(block, window.parents());
            }
        }
        return result;
    }

    /** 以相同高度的田块为中心，不加载区块，不跨区域读取。 */
    private void visitFields(Block center, IFieldVisitor visitor) {
        var world = center.getWorld();
        for (int slot = 0; slot < 9; slot++) {
            if (slot == 4) {
                continue;
            }
            int x = center.getX() + slot % 3 - 1;
            int z = center.getZ() + slot / 3 - 1;
            if (!Bukkit.isOwnedByCurrentRegion(world, x >> 4, z >> 4) || !world.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }
            var block = world.getBlockAt(x, center.getY(), z);
            if (block.getType() != Material.FARMLAND) {
                continue;
            }
            var instance = blocks.find(block).orElse(null);
            if (instance != null && instance.type().equals(NekoCrops.FIELD)) {
                visitor.visit(slot, block, instance, read(block, instance));
            }
        }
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
     * 同步访问一格相邻的已登记育种田，不得持有当前区域的方块。
     *
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.1.0
     * @version MC-1.2.0
     */
    @FunctionalInterface
    private interface IFieldVisitor {
        void visit(int slot, Block block, FoliaBlockInstance instance, CropFieldState plot);
    }
}
