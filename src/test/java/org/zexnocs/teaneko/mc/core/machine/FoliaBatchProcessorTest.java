package org.zexnocs.teaneko.mc.core.machine;

import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 通过输入、输出库存验证加工额度、物品守恒、空间分配和提交失败恢复。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class FoliaBatchProcessorTest extends FoliaInventoryTestSupport {
    private final Material grain = item("谷物", 64);
    private final Material bale = item("草捆", 64);
    private final Material ingot = item("金属锭", 64);
    private final Material block = item("金属块", 64);
    private final Material pearl = item("珍珠", 16);

    @Test
    void shouldPoolAllStorageSlotsAndPreserveCustomItems() {
        var namedWheat = stack(grain, 64, true);
        var namedHay = stack(bale, 1, true);
        var input = inventory(64, stack(grain, 4, false), stack(ingot, 9, false),
                namedWheat, stack(grain, 8, false), stack(grain, 9, false));
        var output = inventory(64, null, stack(bale, 63, false), namedHay, null);
        var processor = new FoliaBatchProcessor(List.of(
                new FoliaBatchRecipe(ingot, 9, block, 1),
                new FoliaBatchRecipe(grain, 9, bale, 1)));

        assertEquals(3, processor.process(input, output));
        assertNull(input.getItem(0));
        assertNull(input.getItem(1));
        assertSame(namedWheat, input.getItem(2));
        assertNull(input.getItem(3));
        assertEquals(3, input.getItem(4).getAmount());
        assertEquals(bale, output.getItem(0).getType());
        assertEquals(1, output.getItem(0).getAmount());
        assertEquals(64, output.getItem(1).getAmount());
        assertSame(namedHay, output.getItem(2));
        assertEquals(block, output.getItem(3).getType());
        assertEquals(0, processor.process(input, output));
    }

    @Test
    void shouldConsumeOnlyWholeBatchesWithinInventoryLimit() {
        var input = inventory(64, stack(block, 4, false), null);
        var output = inventory(11, stack(ingot, 8, false), null);
        var processor = new FoliaBatchProcessor(List.of(new FoliaBatchRecipe(block, 1, ingot, 9)));

        assertEquals(1, processor.process(input, output));
        assertEquals(3, input.getItem(0).getAmount());
        assertEquals(11, output.getItem(0).getAmount());
        assertEquals(6, output.getItem(1).getAmount());
        assertEquals(0, processor.process(input, output));
        assertEquals(3, input.getItem(0).getAmount());
    }

    @Test
    void shouldShareOneBudgetAcrossRecipesInInputOrder() {
        var processor = new FoliaBatchProcessor(List.of(
                new FoliaBatchRecipe(ingot, 9, block, 1),
                new FoliaBatchRecipe(grain, 4, bale, 2)));
        var input = inventory(64, stack(grain, 5, false), stack(ingot, 19, false), stack(grain, 4, false));
        var output = inventory(64, null, null);

        assertEquals(3, processor.process(input, output, 3));
        assertNull(input.getItem(0));
        assertEquals(1, input.getItem(2).getAmount());
        assertEquals(10, input.getItem(1).getAmount());
        assertEquals(bale, output.getItem(0).getType());
        assertEquals(4, output.getItem(0).getAmount());
        assertEquals(block, output.getItem(1).getType());
        assertEquals(1, output.getItem(1).getAmount());

        assertEquals(1, processor.process(input, output, 3));
        assertEquals(1, input.getItem(1).getAmount());
        assertEquals(2, output.getItem(1).getAmount());
        assertEquals(0, processor.process(input, output, 3));
    }

    @Test
    void shouldLeaveBlockedRecipeForRetryWithoutReservingItsShare() {
        var processor = new FoliaBatchProcessor(List.of(
                new FoliaBatchRecipe(grain, 1, bale, 1),
                new FoliaBatchRecipe(ingot, 1, block, 1)));
        var input = inventory(64, stack(grain, 3, false), stack(ingot, 1, false));
        var output = inventory(64, stack(block, 63, false));

        assertEquals(1, processor.process(input, output, 1));
        assertEquals(3, input.getItem(0).getAmount());
        assertNull(input.getItem(1));
        assertEquals(64, output.getItem(0).getAmount());
        assertEquals(0, processor.process(input, output, 2));

        output.setItem(0, null);
        assertEquals(2, processor.process(input, output, 2));
        assertEquals(1, input.getItem(0).getAmount());
        assertEquals(bale, output.getItem(0).getType());
        assertEquals(2, output.getItem(0).getAmount());
    }

    @Test
    void shouldHandleZeroAndNegativeBudgetBeforeAccessingSlots() {
        var processor = new FoliaBatchProcessor(List.of(new FoliaBatchRecipe(grain, 1, bale, 1)));
        var input = mock(Inventory.class);
        var output = mock(Inventory.class);

        assertEquals(0, processor.process(input, output, 0));
        assertThrows(IllegalArgumentException.class, () -> processor.process(input, output, -1));
        verifyNoInteractions(input, output);
    }

    @Test
    void shouldGiveEarlierIngredientsSpaceWithinItemLimit() {
        var input = inventory(64, stack(grain, 2, false), stack(ingot, 1, false), null);
        var output = inventory(64, (ItemStack) null);
        var processor = new FoliaBatchProcessor(List.of(
                new FoliaBatchRecipe(ingot, 1, block, 1),
                new FoliaBatchRecipe(grain, 1, pearl, 16)));

        assertEquals(1, processor.process(input, output));
        assertEquals(1, input.getItem(0).getAmount());
        assertEquals(1, input.getItem(1).getAmount());
        assertEquals(pearl, output.getItem(0).getType());
        assertEquals(16, output.getItem(0).getAmount());
    }

    @Test
    void shouldRestoreBothInventoriesIfTheOutputWritePartlySucceeds() {
        var wheat = stack(grain, 2, false);
        var input = inventory(64, wheat, null);
        var slots = new ItemStack[2];
        var output = inventory(64, slots);
        var processor = new FoliaBatchProcessor(List.of(new FoliaBatchRecipe(grain, 1, bale, 64)));
        var failure = new IllegalStateException("模拟输出槽写入失败");
        doAnswer(call -> {
            slots[1] = call.getArgument(1);
            if (slots[1] != null) {
                throw failure;
            }
            return null;
        }).when(output).setItem(eq(1), any());

        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> processor.process(input, output)));
        assertSame(wheat, input.getItem(0));
        assertNull(output.getItem(0));
        assertNull(output.getItem(1));
    }

    @Test
    void shouldContinueRollbackAfterAnIndividualRestoreFails() {
        var input = inventory(64, stack(grain, 2, false));
        var output = inventory(64, null, null);
        var processor = new FoliaBatchProcessor(List.of(new FoliaBatchRecipe(grain, 1, bale, 64)));
        var write = new IllegalStateException("模拟写入失败");
        var restore = new IllegalStateException("模拟当前槽恢复失败");
        doThrow(write, restore).when(output).setItem(eq(1), any());

        var failure = assertThrows(IllegalStateException.class, () -> processor.process(input, output));
        assertSame(write, failure);
        assertArrayEquals(new Throwable[]{restore}, failure.getSuppressed());
        assertNull(output.getItem(0));
        assertEquals(2, input.getItem(0).getAmount());
    }

    @Test
    void shouldRejectTheSameStorageBeforeWriting() {
        var inventory = inventory(64, stack(grain, 9, false));
        var processor = new FoliaBatchProcessor(List.of(new FoliaBatchRecipe(grain, 9, bale, 1)));

        assertThrows(IllegalArgumentException.class, () -> processor.process(inventory, inventory));
        assertEquals(9, inventory.getItem(0).getAmount());
        verify(inventory, never()).setItem(anyInt(), any());
    }

    @Test
    void shouldLeaveOversizedStacksUntouchedDuringAnotherConversion() {
        var oversizedInput = stack(grain, 80, false);
        var oversizedOutput = stack(bale, 60, false);
        var input = inventory(64, oversizedInput, stack(grain, 3, false));
        var output = inventory(32, oversizedOutput, null);
        var processor = new FoliaBatchProcessor(List.of(new FoliaBatchRecipe(grain, 3, bale, 1)));

        assertEquals(1, processor.process(input, output));
        assertSame(oversizedInput, input.getItem(0));
        assertSame(oversizedOutput, output.getItem(0));
        assertEquals(1, output.getItem(1).getAmount());
        verify(input, never()).setItem(eq(0), any());
        verify(output, never()).setItem(eq(0), any());
    }

    @Test
    void shouldValidateRecipeDeclarationsAndSnapshotTheirCollection() {
        var recipe = new FoliaBatchRecipe(grain, 1, bale, 1);
        assertThrows(IllegalArgumentException.class, () -> new FoliaBatchProcessor(List.of(recipe, recipe)));
        assertThrows(IllegalArgumentException.class, () -> new FoliaBatchRecipe(Material.AIR, 1, bale, 1));
        assertThrows(IllegalArgumentException.class, () -> new FoliaBatchRecipe(grain, 1, mock(Material.class), 1));
        assertThrows(IllegalArgumentException.class, () -> new FoliaBatchRecipe(grain, 0, bale, 1));

        var recipes = new ArrayList<>(List.of(recipe));
        var processor = new FoliaBatchProcessor(recipes);
        recipes.clear();
        var output = inventory(64, (ItemStack) null);
        assertEquals(1, processor.process(inventory(64, stack(grain, 1, false)), output));
        assertEquals(bale, output.getItem(0).getType());
    }
}
