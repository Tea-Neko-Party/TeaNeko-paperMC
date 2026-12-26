package org.zexnocs.teaneko.mc.feature.workshop.processing;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecipe.Machines.EXTRACTOR;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecords.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingStock.EMPTY;

/**
 * 从首次投料到整批结算和停写核账，验证出口容量、续做和实际交付的库存守恒。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
class ProcessingCycleTest {
    private static final StackSample SUGAR = new StackSample(1, "AQ==", 64);
    private static final StackSample RAW = new StackSample(1, "Ag==", 64);
    private static final ProcessingStock.Feed FEED = new ProcessingStock.Feed(ProcessingRecipe.BRINE_SUGAR, RAW, SUGAR);
    private final ProcessingCycle cycle = new ProcessingCycle(EXTRACTOR, mock(IFoliaItemRegistry.class));
    private final ProcessingRecords records = new ProcessingRecords();

    @Test
    void confirmedBatchSurvivesRestartAndStopsAtOneWholeOutput() {
        var initial = new ProcessingStock(1, 0, FEED, 10, SUGAR, 61, 0, 0, Long.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, () -> initial.start(9, 0));
        var running = initial.start(8, 0);
        assertSame(running, cycle.advanceTo(running, 7999));
        var blocked = cycle.advanceTo(running, 64000);
        assertEquals(64, blocked.productCount());
        assertEquals(9, blocked.inputCount());
        assertEquals(7, blocked.remaining());
        assertEquals(2, blocked.available());
        assertEquals(Long.MAX_VALUE, blocked.nextAt());
        assertThrows(IllegalArgumentException.class, () -> blocked.changeInput(FEED, -3, 65000));
        var mapper = JsonMapper.builder().build();
        var restored = mapper.readValue(mapper.writeValueAsString(blocked), ProcessingStock.class);
        assertSame(restored, cycle.advanceTo(restored, 90000));
        var resumed = cycle.takeProduct(restored, 64, 90000);
        assertEquals(98000, resumed.nextAt());
        var finished = cycle.advanceTo(resumed, 146000);
        assertEquals(21, finished.productCount());
        assertEquals(2, finished.inputCount());
        assertEquals(0, finished.remaining());
        assertSame(finished, cycle.advanceTo(finished, 900000));
    }

    @Test
    void partialPickupAndAdditionalInputCannotResetOrExtendTheBatch() {
        var stock = new ProcessingStock(1, 0, FEED, 2, SUGAR, 63, 0, 0, Long.MAX_VALUE).start(1, 0);
        var partial = stock.withdraw(1, 1000);
        assertEquals(Long.MAX_VALUE, partial.nextAt());
        var resumed = partial.withdraw(1, 3000);
        var topped = resumed.changeInput(FEED, 3, 4000).withdraw(1, 5000);
        assertEquals(11000, topped.nextAt());
        assertEquals(4, topped.available());
        var mapper = JsonMapper.builder().build();
        var restored = mapper.readValue(mapper.writeValueAsString(topped), ProcessingStock.class);
        assertSame(restored, cycle.advanceTo(restored, 10999));
        var done = cycle.advanceTo(restored, 11000);
        assertEquals(63, done.productCount());
        assertEquals(4, done.inputCount());
        assertEquals(0, done.remaining());
    }

    @Test
    void coldProofBindsSlotRevisionAndDirectionAndCannotAlterTheBatch() {
        var inventory = records.fields(EXTRACTOR).get(FIELD);
        assertNull(inventory.initial());
        var entry = UUID.randomUUID();
        var endpoint = "player:" + UUID.randomUUID();
        var put = transfer(UUID.randomUUID(), PUT, "3", "RIGHT", 5, 10, RAW, FEED);
        var deposit = new Transfer.Plan(endpoint, List.of(new Transfer.Slot(5, RAW, 10, RAW, 9)), 1);
        var filled = EMPTY.changeInput(FEED, 1, 500);
        assertTrue(records.matchesSource(entry, entry, 3, put));
        assertFalse(records.matchesSource(entry, entry, 4, put));
        assertFalse(records.matchesSource(entry, UUID.randomUUID(), 3, put));
        assertTrue(records.matchesTransfer(FIELD, null, filled, deposit, put));
        assertFalse(inventory.removable(filled));
        assertFalse(records.matchesTransfer(FIELD, null, filled.start(1, 500), deposit, put));
        var another = transfer(put.opId(), PUT, "3", "RIGHT", 4, 10, RAW, FEED);
        assertFalse(records.matchesTransfer(FIELD, null, filled, deposit, another));
        var returned = new Transfer.Plan(endpoint, List.of(new Transfer.Slot(5, RAW, 9, RAW, 10)), 1);
        var back = transfer(UUID.randomUUID(), RETURN, "4", "LEFT", -1, 0, RAW, null);
        var empty = filled.changeInput(FEED, -1, 700);
        assertTrue(records.matchesTransfer(FIELD, filled, empty, returned, back));
        assertFalse(records.matchesTransfer(FIELD, filled.start(1, 600), empty, returned, back));
        var finished = cycle.advanceTo(filled.start(1, 600), 8600);
        assertFalse(inventory.removable(finished));
        var pickup = new Transfer.Plan(endpoint, List.of(new Transfer.Slot(4, null, 0, SUGAR, 3)), 3);
        var take = transfer(UUID.randomUUID(), TAKE, "6", "LEFT", -1, 0, SUGAR, null);
        var cleared = finished.withdraw(3, 9900);
        assertTrue(records.matchesTransfer(FIELD, finished, cleared, pickup, take));
        assertTrue(inventory.removable(cleared));
        assertFalse(records.matchesTransfer(FIELD, finished, finished.withdraw(2, 9900), pickup, take));
    }
}
