package org.zexnocs.teaneko.mc.feature.workshop.processing;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecipe.Machines.EXTRACTOR;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecipe.Machines.GRINDER;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecords.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingStock.EMPTY;

/**
 * 从手投、自动补料到逐份结算和停写核账，验证新旧库存的授权、出口容量和实际交付。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.14.0
 */
class ProcessingCycleTest {
    private static final StackSample SUGAR = new StackSample(1, "AQ==", 64);
    private static final StackSample RAW = new StackSample(1, "Ag==", 64);
    private static final ProcessingStock.Feed FEED = new ProcessingStock.Feed(ProcessingRecipe.BRINE_SUGAR, RAW, SUGAR);
    private final ProcessingCycle cycle = new ProcessingCycle(EXTRACTOR, mock(IFoliaItemRegistry.class));
    private final ProcessingRecords records = new ProcessingRecords();

    @Test
    void confirmedBatchSurvivesRestartAndStopsAtOneWholeOutput() {
        var running = new ProcessingStock(1, 0, FEED, 10, SUGAR, 61, 8, 8, 8000);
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
        assertEquals(0, finished.depositAmount(FEED, 3, false));
        var cleared = finished.changeInput(FEED, -2, 900000);
        assertEquals(1, cleared.version());
        var restarted = cleared.accept(FEED, 2, 901000);
        assertEquals(2, restarted.version());
        assertEquals(909000, restarted.nextAt());
        assertEquals(27, cycle.advanceTo(restarted, 917000).productCount());
    }

    @Test
    void previousGravelRemainsTheOnlyExportWhileSandIsWaitingForSpace() {
        FoliaMenuTypeFixture.initialize();
        var stacks = new FoliaItemStackFixture();
        try (var factory = mockStatic(ItemStack.class)) {
            factory.when(() -> ItemStack.of(any(Material.class)))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
            factory.when(() -> ItemStack.deserializeBytes(any()))
                    .thenAnswer(call -> stacks.restore(call.getArgument(0)));
            var grinder = new ProcessingCycle(GRINDER, mock(IFoliaItemRegistry.class));
            var stone = ProcessingStock.Feed.of(ProcessingRecipe.COBBLESTONE,
                    ItemStack.of(Material.COBBLESTONE), null);
            var prior = grinder.advanceTo(EMPTY.accept(stone, 1, 0), 8000);
            var gravel = ProcessingStock.Feed.of(ProcessingRecipe.GRAVEL,
                    ItemStack.of(Material.GRAVEL), prior.product());
            assertEquals(0, prior.depositAmount(gravel, 1, false));
            var blocked = new ProcessingStock(1, 8000, gravel, 1, prior.product(), 1, 1, 1, Long.MAX_VALUE);
            grinder.validateLoad(blocked);
            assertEquals(Material.GRAVEL, blocked.product().item(1).getType());
            assertTrue(ProcessingProduct.matches(GRINDER, blocked.product()));
            assertFalse(ProcessingProduct.matches(EXTRACTOR, blocked.product()));
            var renamed = blocked.product().item(1);
            renamed.editMeta(meta -> meta.displayName(Component.text("改名砂砾")));
            assertFalse(ProcessingProduct.matches(GRINDER, StackSample.of(renamed)));
            assertThrows(CancellationException.class, () -> grinder.takeProduct(blocked, 1, 7999));
            assertThrows(IllegalArgumentException.class, () -> grinder.takeProduct(blocked, 2, 8000));
            var resumed = grinder.takeProduct(blocked, 1, 16000);
            assertNull(resumed.product());
            var target = new MachineRef(new FoliaBlockPosition(UUID.randomUUID(), 2, 64, 0),
                    GRINDER, UUID.randomUUID(), UUID.randomUUID());
            var workshop = mock(IWorkshop.class);
            var intake = new ProcessingInput(workshop, grinder.items());
            var edit = mock(IWorkshopEdit.class);
            var stored = new ProcessingStock(1, 0, gravel, 6, null, 0, 0, 0, Long.MAX_VALUE);
            assertSame(stored, grinder.advanceTo(stored, 90000));
            var otherProduct = new ProcessingStock(2, 0, null, 0, prior.product(), 7, 0, 0, Long.MAX_VALUE);
            var unavailable = Map.of("blocked", otherProduct, "busy", resumed,
                    "mismatch", EMPTY.accept(stone, 1, 0), "legacy_input", stored,
                    "recheck", new ProcessingStock(1, Long.MAX_VALUE - 1, null, 0, null, 0, 0, 0, Long.MAX_VALUE));
            for (var state : unavailable.entrySet()) {
                when(workshop.read(target, FIELD, ProcessingStock.class, EMPTY)).thenReturn(state.getValue());
                when(edit.read(target, FIELD, ProcessingStock.class, EMPTY)).thenReturn(state.getValue());
                var quote = intake.inspect(target, gravel.sample());
                assertEquals(state.getKey(), quote.problem());
                assertEquals(state.getValue() == otherProduct ? 7 : 0, quote.clearance());
                assertEquals(Material.SAND, quote.result().item(1).getType());
                assertEquals(0, intake.receive(edit, target, gravel.sample(), quote.recipe(), 8, 3));
            }
            verify(edit, never()).write(any(), anyString(), any());
            var done = grinder.advanceTo(resumed, 24000);
            assertEquals(Material.SAND, done.product().item(1).getType());
        }
    }

    /** 试送立即锁首份，忙时只接手投。再次空闲才接受补料，并沿用出口的同品编码。 */
    @Test
    void supplyStartsTheGrinderAndWaitsForTheCurrentQueueToFinish() {
        FoliaMenuTypeFixture.initialize();
        var stacks = new FoliaItemStackFixture();
        try (var factory = mockStatic(ItemStack.class)) {
            factory.when(() -> ItemStack.of(any(Material.class)))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
            factory.when(() -> ItemStack.deserializeBytes(any()))
                    .thenAnswer(call -> stacks.restore(call.getArgument(0)));
            var target = new MachineRef(new FoliaBlockPosition(UUID.randomUUID(), 2, 64, 0),
                    GRINDER, UUID.randomUUID(), UUID.randomUUID());
            var workshop = mock(IWorkshop.class);
            var edit = mock(IWorkshopEdit.class);
            var items = mock(IFoliaItemRegistry.class);
            var intake = new ProcessingInput(workshop, items);
            var stock = new AtomicReference<>(EMPTY);
            when(workshop.read(target, FIELD, ProcessingStock.class, EMPTY)).thenAnswer(call -> stock.get());
            when(edit.read(target, FIELD, ProcessingStock.class, EMPTY)).thenAnswer(call -> stock.get());
            doAnswer(call -> {
                stock.set(call.getArgument(2));
                return null;
            }).when(edit).write(eq(target), eq(FIELD), any(ProcessingStock.class));
            var gravel = StackSample.of(ItemStack.of(Material.GRAVEL));
            var quote = intake.inspect(target, gravel);
            assertEquals("teaneko:grinder/gravel", quote.recipe().asString());
            assertEquals(1, intake.receive(edit, target, gravel, quote.recipe(), 6, 1));
            var first = stock.get();
            assertEquals(first.at() + 8000, first.nextAt());
            assertEquals(0, first.available());
            var more = StackSample.of(ItemStack.of(Material.GRAVEL));
            assertEquals(1, intake.inspect(target, more).stored());
            assertEquals("busy", intake.inspect(target, more).problem());
            assertEquals(0, intake.receive(edit, target, more, quote.recipe(), 6, 8));
            var grinder = new ProcessingCycle(GRINDER, items);
            var done = grinder.advanceTo(first, first.nextAt());
            assertEquals(1, done.productCount());
            assertEquals(Material.SAND, done.product().item(1).getType());
            // 模拟已结算并在本次报价前生效的空机，保留首次试送的成品。
            stock.set(new ProcessingStock(2, 0, null, 0, done.product(), 1, 0, 0, Long.MAX_VALUE));
            assertEquals(5, intake.receive(edit, target, more, quote.recipe(), 5, 8));
            var ready = stock.get();
            assertEquals(first.feed().result(), ready.feed().result());
            done = grinder.advanceTo(ready, ready.at() + 40000);
            assertEquals(6, done.productCount());
            assertEquals(Material.SAND, done.product().item(1).getType());
        }
    }

    @Test
    void twoDeliveriesResumeQueuedSugarOnlyWhenAllThreeFit() {
        var stock = EMPTY.accept(FEED, 24, 0);
        var blocked = cycle.advanceTo(stock, 300000);
        assertEquals(63, blocked.productCount());
        assertTrue(blocked.blocked());
        assertEquals(3, blocked.available());
        assertEquals(2, blocked.clearance(FEED));
        assertEquals(0, blocked.depositAmount(FEED, 1, true));
        var partial = cycle.takeProduct(blocked, 1, 301000);
        assertEquals(62, partial.productCount());
        assertEquals(0, partial.remaining());
        assertEquals(Long.MAX_VALUE, partial.nextAt());
        assertSame(partial, cycle.advanceTo(partial, 320000));
        var resumed = cycle.takeProduct(partial, 1, 321000);
        assertEquals(61, resumed.productCount());
        assertEquals(2, resumed.available());
        assertSame(resumed, cycle.advanceTo(resumed, 328999));
        var done = cycle.advanceTo(resumed, 329000);
        assertEquals(64, done.productCount());
        assertEquals(2, done.available());
        var returned = done.changeInput(FEED, -2, 330000);
        assertFalse(returned.blocked());
        assertEquals(0, returned.depositAmount(FEED, 1, true));
        assertEquals(Long.MAX_VALUE, returned.withdraw(64, 331000).nextAt());
    }

    @Test
    void queuedInputSurvivesColdCatchUpAndPartialWithdrawalsDoNotResetTheClock() {
        var running = EMPTY.accept(FEED, 10, 3000);
        var mapper = JsonMapper.builder().build();
        var restored = mapper.readValue(mapper.writeValueAsString(running), ProcessingStock.class);
        assertSame(restored, cycle.advanceTo(restored, 10999));
        var active = cycle.advanceTo(restored, 20000);
        assertEquals(8, active.inputCount());
        assertEquals(1, active.remaining());
        assertEquals(7, active.available());
        var topped = cycle.takeProduct(active.accept(FEED, 3, 21000), 1, 22000);
        assertEquals(27000, topped.nextAt());
        assertThrows(IllegalArgumentException.class, () -> topped.changeInput(FEED, -11, 23000));
        var reduced = topped.changeInput(FEED, -10, 23000);
        var done = cycle.advanceTo(reduced, 27000);
        assertEquals(8, done.productCount());
        assertEquals(0, done.inputCount());
        assertThrows(IllegalArgumentException.class,
                () -> new ProcessingStock(2, 0, FEED, 1, null, 0, 0, 0, Long.MAX_VALUE));
    }

    @Test
    void coldProofRequiresTheQuotedDepositButAllowsPartialReturnsBeforeTheDeadline() {
        var endpoint = "player:" + UUID.randomUUID();
        // 使用旧版库存和九参数票据的原始字段，避免读写两端同时变更掩盖兼容性问题。
        var running = JsonMapper.builder().build().readValue("""
                {"version":1,"at":100,"feed":{"recipe":"BRINE_SUGAR",
                  "sample":{"format":1,"encoded":"Ag==","maxStackSize":64},
                  "result":{"format":1,"encoded":"AQ==","maxStackSize":64}},
                 "inputCount":62,"product":null,"productCount":0,"batch":8,"remaining":8,"nextAt":8100}
                """, ProcessingStock.class);
        var put = WorkshopRequest.of(UUID.randomUUID(), "processing.put", "7", "LEFT", "5", "10",
                "Ag==", "64", "BRINE_SUGAR", "AQ==", "64");
        var deposit = new Transfer.Plan(endpoint, List.of(new Transfer.Slot(5, RAW, 10, RAW, 8)), 2);
        var filled = running.changeInput(FEED, 2, 1000);
        assertTrue(records.matchesTransfer(FIELD, running, filled, deposit, put));

        // 即使背包与机器都只变动一件，也不能把左键的两件报价改成一件。
        var shortPlan = new Transfer.Plan(endpoint, List.of(new Transfer.Slot(5, RAW, 10, RAW, 9)), 1);
        assertFalse(records.matchesTransfer(FIELD, running, running.changeInput(FEED, 1, 1000), shortPlan, put));
        var back = transfer(UUID.randomUUID(), RETURN, "8", "LEFT", -1, 0, RAW, null);
        var partial = new Transfer.Plan(endpoint, List.of(new Transfer.Slot(5, RAW, 63, RAW, 64)), 1);
        var returned = filled.changeInput(FEED, -1, 8099);
        assertTrue(records.matchesTransfer(FIELD, filled, returned, partial, back));
        assertEquals(8, returned.remaining());
        assertEquals(8100, returned.nextAt());
        var rescheduled = new ProcessingStock(1, 8100, FEED, 63, null, 0, 8, 8, 16100);
        assertFalse(records.matchesTransfer(FIELD, filled, rescheduled, partial, back));
    }

    @Test
    void coldProofBindsSlotRevisionAndDirectionAndCannotAlterTheBatch() {
        var inventory = records.fields(EXTRACTOR).get(FIELD);
        assertNull(inventory.initial());
        var entry = UUID.randomUUID();
        var endpoint = "player:" + UUID.randomUUID();
        var put = transfer(UUID.randomUUID(), PUT, "3", "RIGHT", 5, 10, RAW, FEED);
        var deposit = new Transfer.Plan(endpoint, List.of(new Transfer.Slot(5, RAW, 10, RAW, 9)), 1);
        var filled = new ProcessingStock(1, 500, FEED, 1, null, 0, 0, 0, Long.MAX_VALUE);
        var auto = transfer(UUID.randomUUID(), PUT_AUTO, "3", "RIGHT", 5, 10, RAW, FEED);
        var started = EMPTY.accept(FEED, 1, 500);
        assertTrue(records.matchesSource(entry, entry, 3, put));
        assertTrue(records.matchesSource(entry, entry, 3, auto));
        assertFalse(records.matchesSource(entry, entry, 4, put));
        assertFalse(records.matchesSource(entry, UUID.randomUUID(), 3, put));
        assertTrue(records.matchesTransfer(FIELD, null, filled, deposit, put));
        assertTrue(records.matchesTransfer(FIELD, null, started, deposit, auto));
        assertFalse(inventory.removable(filled));
        assertFalse(records.matchesTransfer(FIELD, null, started, deposit, put));
        assertFalse(records.matchesTransfer(FIELD, null, filled, deposit, auto));
        var early = new ProcessingStock(2, 500, FEED, 1, null, 0, 1, 1, 8499);
        assertFalse(records.matchesTransfer(FIELD, null, early, deposit, auto));
        var added = started.accept(FEED, 1, 700);
        assertTrue(records.matchesTransfer(FIELD, started, added, deposit, auto));
        assertFalse(records.matchesTransfer(FIELD, started, added, deposit, put));
        assertFalse(records.matchesTransfer(FIELD, filled, added, deposit, auto));
        var another = transfer(put.opId(), PUT, "3", "RIGHT", 4, 10, RAW, FEED);
        assertFalse(records.matchesTransfer(FIELD, null, filled, deposit, another));
        var returned = new Transfer.Plan(endpoint, List.of(new Transfer.Slot(5, RAW, 9, RAW, 10)), 1);
        var back = transfer(UUID.randomUUID(), RETURN, "4", "LEFT", -1, 0, RAW, null);
        var empty = filled.changeInput(FEED, -1, 700);
        assertTrue(records.matchesTransfer(FIELD, filled, empty, returned, back));
        assertFalse(records.matchesTransfer(FIELD, started, empty, returned, back));
        assertTrue(records.matchesTransfer(FIELD, added, added.changeInput(FEED, -1, 800), returned, back));
        var finished = cycle.advanceTo(started, 8600);
        assertFalse(inventory.removable(finished));
        var pickup = new Transfer.Plan(endpoint, List.of(new Transfer.Slot(4, null, 0, SUGAR, 3)), 3);
        var take = transfer(UUID.randomUUID(), TAKE, "6", "LEFT", -1, 0, SUGAR, null);
        var cleared = finished.withdraw(3, 9900);
        assertTrue(records.matchesTransfer(FIELD, finished, cleared, pickup, take));
        assertTrue(inventory.removable(cleared));
        assertFalse(records.matchesTransfer(FIELD, finished, finished.withdraw(2, 9900), pickup, take));
    }
}
