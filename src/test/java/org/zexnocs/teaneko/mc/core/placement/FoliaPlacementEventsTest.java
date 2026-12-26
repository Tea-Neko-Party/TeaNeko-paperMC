package org.zexnocs.teaneko.mc.core.placement;

import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementEvents;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 原生事件分发与项目提交的次序。模拟同人同手的嵌套放置，以及细雪桶产生的第二次否决。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
class FoliaPlacementEventsTest {
    private final Block block = mock();
    private final Player player = mock();
    private final ItemStack stack = mock();

    private BlockPlaceEvent event() {
        return spy(new BlockPlaceEvent(block, mock(BlockState.class), block, stack, player, true, EquipmentSlot.OFF_HAND));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void bucketWaitsForTheEntireUseAndDoesNotDeferAnUnrelatedNestedEvent(boolean success) {
        var first = event();
        var nested = event();
        var second = event();
        var results = new ArrayList<String>();
        doAnswer(call -> {
            FoliaPlacementEvents.after(first, placed -> results.add("首个" + placed.isCancelled()));
            FoliaPlacementEvents.after(nested, placed -> results.add("嵌套" + placed.isCancelled()));
            assertEquals(List.of("嵌套false"), results);
            return true;
        }).when(first).callEvent();
        doAnswer(call -> {
            FoliaPlacementEvents.after(second, placed -> results.add("第二个" + placed.isCancelled()));
            second.setBuild(false);
            return true;
        }).when(second).callEvent();

        assertEquals(success, FoliaPlacementEvents.defer(() -> {
            assertTrue(FoliaPlacementEvents.dispatch(first, () -> true));
            assertEquals(List.of("嵌套false"), results);
            if (!success) {
                assertFalse(FoliaPlacementEvents.dispatch(second, () -> true));
                assertEquals(List.of("嵌套false"), results);
            }
            return success;
        }));
        assertEquals(success ? List.of("嵌套false", "首个false")
                : List.of("嵌套false", "首个true", "第二个true"), results);
        verify(first).callEvent();
        verify(second, times(success ? 0 : 1)).callEvent();
    }

    @Test
    void exceptionDuringUseReleasesPendingDecisionsAndLeavesNoScopeBehind() {
        var event = event();
        var cancelled = new ArrayList<Boolean>();
        doAnswer(call -> {
            FoliaPlacementEvents.after(event, placed -> cancelled.add(placed.isCancelled()));
            return true;
        }).when(event).callEvent();
        assertThrows(IllegalStateException.class, () -> FoliaPlacementEvents.defer(() -> {
            assertTrue(FoliaPlacementEvents.dispatch(event, () -> true));
            throw new IllegalStateException("原生使用异常");
        }));
        assertEquals(List.of(true), cancelled);
        FoliaPlacementEvents.after(event, placed -> cancelled.add(placed.isCancelled()));
        assertEquals(List.of(true, true), cancelled);
    }
}
