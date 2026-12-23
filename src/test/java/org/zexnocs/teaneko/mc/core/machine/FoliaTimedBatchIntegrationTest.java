package org.zexnocs.teaneko.mc.core.machine;

import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.Inventory;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.actuator.timer.ElapsedPeriods;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 在区块数据容器与库存替身上组合实际的时间计算、方块字段和批量加工入口。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class FoliaTimedBatchIntegrationTest extends FoliaInventoryTestSupport {
    @Test
    void resumesUnspentPeriodsAfterOutputSpaceBecomesAvailable() {
        try (var region = new FoliaChunkDataFixture(-1, 1)) {
            var position = new FoliaBlockPosition(region.worldId, -1, 40, 16);
            var key = new NamespacedKey("test", "checkpoint");
            var field = new FoliaBlockField<>(key, PersistentDataType.LONG);
            field.write(region.chunk, position, 1_000L);
            var ingredient = item("原料", 64);
            var product = item("产物", 64);
            var processor = new FoliaBatchProcessor(List.of(new FoliaBatchRecipe(ingredient, 2, product, 1)));
            var input = inventory(64, stack(ingredient, 15, false));
            var output = inventory(64, stack(product, 63, false));

            // 已过五个完整周期，输出槽只能再容纳一份。
            assertEquals(1, settle(field, region.chunk, position, 1_165L, processor, input, output));
            assertEquals(13, input.getItem(0).getAmount());
            assertEquals(64, output.getItem(0).getAmount());
            var restoredField = new FoliaBlockField<>(key, PersistentDataType.LONG);
            assertEquals(1_030L, restoredField.read(region.chunk, position).orElseThrow());
            assertEquals(0, settle(restoredField, region.chunk, position, 1_165L, processor, input, output));

            output.setItem(0, null);
            assertEquals(4, settle(restoredField, region.chunk, position, 1_165L, processor, input, output));
            assertEquals(1_150L, restoredField.read(region.chunk, position).orElseThrow());
            assertEquals(4, output.getItem(0).getAmount());
            assertEquals(5, input.getItem(0).getAmount());

            // 下一份在原来的时间轴上到期，重复检查不会清零余量。
            assertEquals(0, settle(restoredField, region.chunk, position, 1_179L, processor, input, output));
            assertEquals(1, settle(restoredField, region.chunk, position, 1_180L, processor, input, output));
            assertEquals(5, output.getItem(0).getAmount());
            assertEquals(3, input.getItem(0).getAmount());
            assertEquals(1_180L, restoredField.read(region.chunk, position).orElseThrow());
        }
    }

    private static int settle(FoliaBlockField<Long> field, Chunk chunk, FoliaBlockPosition position,
                              long now, FoliaBatchProcessor processor, Inventory input, Inventory output) {
        long checkpoint = field.read(chunk, position).orElseThrow();
        var periods = new ElapsedPeriods(checkpoint, now, 30, 8);
        int processed = processor.process(input, output, periods.available());
        if (processed > 0) {
            field.write(chunk, position, periods.checkpointAfter(processed));
        }
        return processed;
    }
}
