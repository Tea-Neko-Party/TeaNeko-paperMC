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
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryChanges;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 在育种田所属区域同步提交背包与田间状态。每格只预约下一个生长阶段或授粉边界。
 * 移走亲本时先兑现邻田已到期的子代，由后续唤醒通知更远的育种田，避免递归结算整片田地。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.3.1
 */
@Component
final class CropField {
    private final FoliaBlockService blocks;
    private final FoliaBlockState<byte[]> state;
    private final CropBreeding breeding;
    private final CropVisuals visuals;
    private final ILogger logger;

    CropField(FoliaBlockService blocks, CropBreeding breeding, CropVisuals visuals, ILogger logger) {
        this.blocks = blocks;
        this.state = new FoliaBlockState<>(blocks, new NamespacedKey("teaneko", "crop/field"),
                PersistentDataType.BYTE_ARRAY);
        this.breeding = breeding;
        this.visuals = visuals;
        this.logger = logger;
    }

    /** 迁移时先只写入原状态。所有相邻旧架完成登记后再统一按时间结算。 */
    void place(Block block, FoliaBlockInstance instance, @Nullable CropFieldState previous, long now) {
        var initial = previous == null ? CropFieldState.empty(now) : previous;
        state.write(block, instance, CropData.field(initial));
        if (previous == null) {
            try {
                settle(block, instance, initial, now, false);
            } catch (RuntimeException failure) {
                state.remove(block, instance);
                throw failure;
            }
        }
    }

    /** 旧实例字段即使缺失也不回填初始空田，以免覆盖尚可恢复的品系。 */
    CropFieldState read(Block block, FoliaBlockInstance instance) {
        return CropData.field(state.read(block, instance)
                .orElseThrow(() -> new IllegalStateException("育种田没有对应的田间记录。")), breeding);
    }

    /** 田面上方的实际占用随世界保存，不给普通建筑方块登记作物架身份。 */
    static boolean covered(Block block) {
        return !block.getRelative(BlockFace.UP).isEmpty();
    }

    /** 放置事件中的方块尚未确认，按放置前的田间记录保护已有植株和到期未结算的子代。 */
    boolean canCover(Block block, FoliaBlockInstance instance, long now) {
        var plot = read(block, instance);
        return plot.plant() == null && !plot.supported() && window(block, plot, now).due() > now;
    }

    /** 只在放置已确认时停止本次接粉，保留土壤身份和肥效。 */
    void cover(Block block, FoliaBlockInstance instance) {
        var plot = read(block, instance);
        if (plot.plant() != null || plot.supported()) {
            return;
        }
        if (plot.pollenSince() >= 0) {
            state.write(block, instance, CropData.field(CropFieldState.empty(System.currentTimeMillis())));
        }
        blocks.cancelWake(block, instance);
    }

    /** 拆除事件结束前上方仍可能是旧方块，按确认腾空的时刻重新起算，避免补算被遮挡的时间。 */
    void uncover(Block block, FoliaBlockInstance instance, long now) {
        var empty = CropFieldState.empty(now);
        state.write(block, instance, CropData.field(empty));
        waitForPollen(block, instance, empty, window(block, empty, now), now);
    }

    private PollenWindow window(Block block, CropFieldState plot, long now) {
        return PollenWindow.calculate(plot, neighbors(block), now, breeding);
    }

    /**
     * 玩家可能先于延迟的区域唤醒操作空田。此时先兑现到期的自然子代，再决定能否播种、搭架或恢复耕地。
     */
    CropFieldState current(Block block, FoliaBlockInstance instance, long now) {
        var plot = read(block, instance);
        if (!plot.supported() && plot.plant() == null && !covered(block)) {
            var window = window(block, plot, now);
            if (window.due() <= now) {
                plot = germinate(block, instance, plot, window.parents(), window.due());
                settle(block, instance, plot, now, false);
            }
        }
        return plot;
    }

    /** 先核对实例并保存田间变化。库存事务失败时恢复旧字段，成功后才改变唤醒和外观。 */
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
        settle(block, instance, after, now, false);
        if (before.plant() != null) {
            notifyNeighbors(block, now, before.plant());
        }
    }

    /**
     * 成熟与出苗都按绝对时间结算。自然出苗只抽一次，立即写入品系与出生记录。
     * 成熟后不再预排下一株，玩家收走或清除后才会重新启动。
     */
    void settle(Block block, FoliaBlockInstance instance, CropFieldState plot, long now, boolean wake) {
        var plant = plot.plant();
        boolean wasEmpty = plant == null;
        boolean blocked = plant == null && (plot.supported() || covered(block));
        if (plant == null && !blocked) {
            var window = window(block, plot, now);
            if (window.due() <= now) {
                plot = germinate(block, instance, plot, window.parents(), window.due());
                plant = plot.plant();
            } else {
                waitForPollen(block, instance, plot, window, now);
            }
        }
        if (plant != null) {
            boolean mature = plant.matureAt() <= now;
            if (!mature) {
                schedule(block, instance, plant.nextStageAt(now), now);
            }
            // 单纯长高不会改变可用花粉。播种、恢复、自然出苗和成熟时才更新邻田。
            if (!wake || mature || wasEmpty) {
                notifyNeighbors(block, now, null);
            }
        } else if (blocked) {
            blocks.cancelWake(block, instance);
        }
        visuals.render(block, instance, plot, now, wake);
    }

    /** 移除后只清理旧实例字段与显示，周围的空育种田按剩余亲本重新计时。 */
    void remove(Block block, FoliaBlockInstance instance, long now) {
        var removed = read(block, instance).plant();
        state.remove(block, instance);
        visuals.remove(block, instance);
        if (removed != null) {
            notifyNeighbors(block, now, removed);
        }
    }

    /** 先固定配对和出生时刻，再发布外观或预约下一次唤醒。 */
    private CropFieldState germinate(Block block, FoliaBlockInstance instance, CropFieldState plot,
                                     List<CropParent> parents, long plantedAt) {
        var child = breeding.breed(parents, ThreadLocalRandom.current());
        var plant = new CropPlant(UUID.randomUUID(), child.strain(), plantedAt, child.pedigree());
        var planted = new CropFieldState(false, plot.emptySince(), -1, plant);
        state.write(block, instance, CropData.field(planted));
        return planted;
    }

    /** 仅取得同高度八格内的作物快照，按北向九宫格排序。 */
    List<CropParent> neighbors(Block center) {
        var result = new ArrayList<CropParent>();
        visitFields(center, (slot, block, instance, plot) -> {
            var plant = plot.plant();
            if (plant != null) {
                result.add(new CropParent(slot, plant.strain(), plant.matureAt()));
            }
        });
        return List.copyOf(result);
    }

    /** 仅通知相邻空育种田。已经存在的子代不受任何亲本变化影响。 */
    private void notifyNeighbors(Block center, long now, @Nullable CropPlant removed) {
        visitFields(center, (slot, block, instance, plot) -> {
            if (plot.supported() || plot.plant() != null || covered(block)) {
                return;
            }
            var remaining = neighbors(block);
            if (removed != null && removed.matureAt() <= now) {
                // 区域任务可能比截止时间晚到。原亲本在邻田视角位于九宫格的对向格。
                var previous = new ArrayList<>(remaining);
                previous.add(new CropParent(8 - slot, removed.strain(), removed.matureAt()));
                var prior = PollenWindow.calculate(plot, previous, now, breeding);
                if (prior.due() <= now) {
                    germinate(block, instance, plot, prior.parents(), prior.due());
                    schedule(block, instance, now, now);
                    return;
                }
            }
            var window = PollenWindow.calculate(plot, remaining, now, breeding);
            if (removed != null && window.due() <= now) {
                // 例如第三株被移走后，抱绒刚刚使已等待的时间达标，不能把新效果追溯到移走之前。
                germinate(block, instance, plot, window.parents(), now);
                schedule(block, instance, now, now);
                return;
            }
            waitForPollen(block, instance, plot, window, now);
        });
    }

    /** 不跨区域读取，不通过相对位置强制加载邻区块。跨区块的植株恢复时也会通知相邻空田。 */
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

    /** 少于两株时持久化清零。只在进入新一轮有效等待时播放花粉提示。 */
    private void waitForPollen(Block block, FoliaBlockInstance instance, CropFieldState plot,
                               PollenWindow window, long now) {
        if (window.start() != plot.pollenSince()) {
            var updated = new CropFieldState(false, plot.emptySince(), window.start(), null);
            state.write(block, instance, CropData.field(updated));
        }
        if (window.next() == Long.MAX_VALUE) {
            blocks.cancelWake(block, instance);
        } else {
            schedule(block, instance, window.next(), now);
        }
        if (window.start() >= 0 && plot.pollenSince() < 0 && window.due() > now) {
            visuals.pollen(block, window.parents());
        }
    }

    /** 同位置最多保留一次唤醒。替换、卸载、关闭均为正常取消，其他失败需要保留位置和原因。 */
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
