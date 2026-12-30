package org.zexnocs.teaneko.mc.feature.workshop.recycler;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.zexnocs.teaneko.mc.feature.workshop.recycler.RecyclerRecords.*;

/**
 * 验证全域边际收益、整数结转、满出口和离线交付凭据，核账过程不需要还原物品。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.14.0
 */
class RecyclerRecordsTest {
    private final StackSample amber = new StackSample(1, "YW1iZXI=", 64);
    private final StackSample seed = new StackSample(1, "c2VlZA==", 64);
    private final RecyclerValue high = new RecyclerValue(-1, 200, 200, 200);

    @Test
    void everyStatHasTheSameDecreasingIncrementAndHarvestUsesOnlyItsTier() {
        long points = 21_200;
        for (int x = 1; x <= 200; x++) {
            assertEquals(points, new RecyclerValue(-1, x, 1, 1).points());
            assertEquals(points, new RecyclerValue(-1, 1, x, 1).points());
            assertEquals(points, new RecyclerValue(-1, 1, 1, x).points());
            points += 400 - 2L * x;
        }
        assertEquals(140_600, high.points());
        var table = List.of(10_000L, 25_000L, 35_000L, 40_000L);
        for (int tier = 0; tier < table.size(); tier++) {
            assertEquals(table.get(tier), new RecyclerValue(tier, 0, 0, 0).points());
        }
        assertThrows(IllegalArgumentException.class, () -> new RecyclerValue(-1, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new RecyclerValue(-1, 200, 201, 1));
        assertThrows(IllegalArgumentException.class, () -> new RecyclerValue(0, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new RecyclerValue(4, 0, 0, 0));
    }

    @Test
    void oneFieldPreservesCarryAtExactThresholdAndRejectsTheWholeOverflowingStack() {
        var field = new RecyclerRecords().fields(MACHINE).get(FIELD);
        var start = assertInstanceOf(RecyclerStock.class, field.initial().get());
        var cane = new RecyclerValue(0, 0, 0, 0);
        var sugar = new RecyclerValue(1, 0, 0, 0);
        var partial = start.recycle(cane, 64, amber).recycle(sugar, 12, amber);
        assertEquals(new RecyclerStock(1, 940_000, null, 0), partial);
        assertFalse(field.removable(partial));
        var exact = partial.recycle(cane, 6, amber);
        assertEquals(new RecyclerStock(1, 0, amber, 1), exact);
        assertFalse(field.removable(exact));
        assertTrue(field.removable(exact.withdraw(1)));
        var almost = new RecyclerStock(1, 989_999, amber, 55).recycle(cane, 1, amber);
        assertEquals(999_999, almost.progress());
        assertEquals(55, almost.productCount());
        var full = almost.recycle(high, 64, amber);
        assertEquals(new RecyclerStock(1, 998_399, amber, 64), full);
        assertNull(full.recycle(cane, 1, amber));
        assertNull(full.withdraw(8).recycle(high, 64, amber));
        assertEquals(new RecyclerStock(1, 998_399, null, 0), full.withdraw(64));
        assertThrows(IllegalArgumentException.class, () -> new RecyclerStock(1, 1_000_000, null, 0));
        assertThrows(IllegalArgumentException.class, () -> new RecyclerStock(1, 0, null, 1));
        assertThrows(IllegalArgumentException.class, () -> new RecyclerStock(1, 0, amber, 65));
    }

    /** 就算请求、实扣和后像相互吻合，中间件数也只能是按原进度凑足一枚的产物。 */
    @Test
    void partialDebitMustReachTheNextAmberWithTheFewestProducts() {
        var records = new RecyclerRecords();
        var start = new RecyclerStock(1, 0, amber, 63);
        var ear = new StackSample(1, "ZWFy", 64);
        var value = new RecyclerValue(1, 0, 0, 0);
        var player = "player:" + UUID.randomUUID();
        assertEquals(100, start.amountToNext(new RecyclerValue(0, 0, 0, 0)), "甘蔗不能按一组 64 截断");
        for (int amount : List.of(39, 40, 41)) {
            var request = put(UUID.randomUUID(), 1, 5, 64, amount, ear, value, amber);
            var plan = new Transfer.Plan(player, List.of(new Transfer.Slot(5, ear, 64, ear, 64 - amount)), amount);
            plan.validateExternal();
            assertEquals(amount == 40, records.matchesTransfer(FIELD, start, start.recycle(value, amount, amber),
                    plan, request), "原槽扣 " + amount);
        }
        var seedRequest = put(UUID.randomUUID(), 1, 5, 64, 8, seed, high, amber);
        var seeds = new Transfer.Plan(player, List.of(new Transfer.Slot(5, seed, 64, seed, 56)), 8);
        assertFalse(records.matchesTransfer(FIELD, start, new RecyclerStock(1, 124_800, amber, 64), seeds, seedRequest));
    }

    @Test
    void originalSlotWholeCountAndScoringFactsMustExplainTheExactAfterImage() {
        var records = new RecyclerRecords();
        var entry = UUID.randomUUID();
        var request = put(UUID.randomUUID(), 7, 35, 64, 1, seed, high, amber);
        var plan = new Transfer.Plan("player:" + UUID.randomUUID(),
                List.of(new Transfer.Slot(35, seed, 64, seed, 63)), 1);
        plan.validateExternal();
        var before = new RecyclerStock(1, 900_000, null, 0);
        var after = new RecyclerStock(1, 40_600, amber, 1);
        assertTrue(records.matchesSource(entry, entry, 7, request));
        assertFalse(records.matchesSource(entry, UUID.randomUUID(), 7, request));
        assertFalse(records.matchesSource(entry, entry, 8, request));
        assertTrue(records.matchesTransfer(FIELD, before, after, plan, request));
        for (int index : List.of(1, 2, 3, 4, 7, 8, 9, 10, 11, 12)) {
            var changed = new ArrayList<>(request.arguments());
            changed.set(index, "2");
            assertFalse(records.matchesTransfer(FIELD, before, after, plan,
                    new WorkshopRequest(request.opId(), request.action(), changed)), "凭据字段 " + index);
        }
        assertFalse(records.matchesTransfer(FIELD, before, after.withdraw(1), plan, request));
        var pickup = take(UUID.randomUUID(), 8, amber, 1);
        var output = new Transfer.Plan(plan.endpoint(), List.of(new Transfer.Slot(0, null, 0, amber, 1)), 1);
        assertTrue(records.matchesTransfer(FIELD, after, after.withdraw(1), output, pickup));
        assertFalse(records.matchesTransfer(FIELD, after, RecyclerStock.empty(), output, pickup));
        assertFalse(records.matchesTransfer(FIELD, after, after.withdraw(1), output, request));
    }
}
