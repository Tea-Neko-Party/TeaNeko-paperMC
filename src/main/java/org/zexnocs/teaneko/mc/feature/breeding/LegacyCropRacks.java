package org.zexnocs.teaneko.mc.feature.breeding;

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
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.state.FoliaBlockState;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.util.concurrent.CancellationException;

/**
 * 将旧架的在田数据迁到正下方的育种田。原实例字段原样保留，另存原位置到旧实例的索引。
 * 只在已加载区块的所属区域内操作，不遍历其他区块，也不发放架子。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.2.0
 * @version MC-1.4.0
 */
@Component
final class LegacyCropRacks {
    private final FoliaBlockState<byte[]> records;
    private final FoliaBlockField<String> archive = new FoliaBlockField<>(
            new NamespacedKey("teaneko", "crop/archived_rack"), PersistentDataType.STRING);
    private final FoliaBlockService blocks;
    private final CropBreeding breeding;
    private final CropField fields;
    private final FoliaExecutionService execution;
    private final ILogger logger;

    LegacyCropRacks(FoliaBlockService blocks, CropBreeding breeding, CropField fields,
                    FoliaExecutionService execution, ILogger logger) {
        this.blocks = blocks;
        this.breeding = breeding;
        this.fields = fields;
        this.execution = execution;
        this.logger = logger;
        records = new FoliaBlockState<>(blocks, new NamespacedKey("teaneko", "crop/rack"),
                PersistentDataType.BYTE_ARRAY);
    }

    /** 新搭的支撑架没有旧版田间字段，不能把它当成待迁移的单架。 */
    boolean contains(Block block, FoliaBlockInstance instance) {
        return records.read(block, instance).isPresent();
    }

    /** 登记新田时直接读取上方旧实例。坏记录阻止登记，不能改写成空田。 */
    @Nullable CropFieldState above(Block soil, long now) {
        var block = soil.getRelative(BlockFace.UP);
        if (block.getType().isAir()) {
            return null;
        }
        var instance = blocks.find(block).filter(value -> value.type().equals(NekoCrops.RACK)
                && value.carrier() == block.getType()).orElseThrow(() -> new IllegalStateException("育种田上方已有方块。"));
        var bytes = records.read(block, instance).orElseThrow(() -> new IllegalStateException("缺少旧架的田间记录。"));
        return CropData.legacyRack(bytes, breeding, now);
    }

    /**
     * 先提交并读回田间状态，最后归档旧实例并移除栅栏门。中断后重入优先使用已经提交的新田。
     * 旧耕地可能因干燥变为泥土，其他材质和已有的异种方块身份都不能覆盖。
     */
    void migrate(Block block, FoliaBlockInstance old) {
        // 归档后仍可读到旧实例字段。迟到的恢复回调不得再次清空同坐标的新方块。
        if (block.getType() != old.carrier() || blocks.find(block).filter(old::equals).isEmpty()) {
            return;
        }
        var soil = block.getRelative(BlockFace.DOWN);
        var existing = blocks.find(soil).orElse(null);
        if (existing != null && (!existing.type().equals(NekoCrops.FIELD) || soil.getType() != Material.FARMLAND)
                || soil.getType() != Material.FARMLAND && soil.getType() != Material.DIRT) {
            throw new IllegalStateException("旧作物架下方缺少可恢复的耕地，已保留原架和数据：" + old.instanceId());
        }
        var position = FoliaBlockPosition.capture(block);
        var id = old.instanceId().toString();
        var saved = archive.read(block.getChunk(), position);
        if (saved.isPresent() && !saved.get().equals(id)) {
            throw new IllegalStateException("该位置已有其他旧作物架记录，已保留两份数据：" + position);
        }
        boolean dry = soil.getType() == Material.DIRT;
        if (dry) {
            soil.setType(Material.FARMLAND, false);
        }
        FoliaBlockInstance target;
        try {
            target = existing != null ? existing : blocks.attach(soil, NekoCrops.FIELD, null);
            fields.read(soil, target);
            if (saved.isEmpty()) {
                archive.write(block.getChunk(), position, id);
            }
        } catch (RuntimeException failure) {
            if (dry && blocks.find(soil).isEmpty()) {
                soil.setType(Material.DIRT, false);
            }
            throw failure;
        }

        block.setType(Material.AIR, false);
        blocks.detach(block, FoliaBlockRemoval.PROGRAMMATIC);
        // 同区块恢复顺序不固定。等相邻旧架也完成迁移后，再结算植株和附近杂交架。
        execution.runAtBlockLater(soil, 1, current -> {
            if (current.getType() == target.carrier() && blocks.find(current).filter(target::equals).isPresent()) {
                fields.settle(current, target, fields.read(current, target), System.currentTimeMillis(), CropField.Update.RESTORE);
            }
        }).whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.error("育种田", "恢复旧架迁移后的田间状态失败：" + position, TaskFuture.unwrapException(failure));
            }
        });
    }
}
