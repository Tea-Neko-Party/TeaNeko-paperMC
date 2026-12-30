package org.zexnocs.teaneko.mc.feature.workshop.processing;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Levelled;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.ElementSupply;
import org.zexnocs.teaneko.mc.feature.workshop.api.IBowPorts;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static java.util.concurrent.CompletableFuture.failedFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.IndustryRecords.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.IndustryStock.Line.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecipe.Machines.SMELTER;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecipe.Machines.STORAGE_INTERFACE;

/**
 * 以库存、原号和交付核账验证整批空间、撤权后交货、分路原件与剩余额度。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
class IndustryLineTest {
    private final ElementSupply.Source plant = new ElementSupply.Source(
            new FoliaBlockPosition(UUID.randomUUID(), 5, 64, 5), UUID.randomUUID(), UUID.randomUUID(), 1, 2);
    private final IBowPorts.Seals seals = new IBowPorts.Seals(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    private final IndustryRecords records = new IndustryRecords();

    @Test
    void onlyRestoredDirectoryCanReleasePlantOrExcludeItsOwnMachine() {
        var workshop = mock(IWorkshop.class);
        var receipts = new IndustryReceipts(workshop, mock());
        var soil = plant.soil();
        var owner = UUID.randomUUID();
        var ref = new MachineRef(new FoliaBlockPosition(soil.worldId(), 4, 64, 4), SMELTER, UUID.randomUUID(), owner);
        assertTrue(receipts.bound(soil, owner, plant.fieldId(), plant.plantId(), null));
        when(workshop.ready()).thenReturn(true);
        when(workshop.machines(owner)).thenReturn(List.of(ref));
        var empty = IndustryStock.empty(FURNACE);
        when(workshop.read(ref, FIELD, IndustryStock.class, empty)).thenReturn(empty.authorize(plant, 2, null));
        assertTrue(receipts.bound(soil, owner, plant.fieldId(), plant.plantId(), null));
        assertFalse(receipts.bound(soil, owner, plant.fieldId(), plant.plantId(), ref.instanceId()));
        when(workshop.ready()).thenReturn(false);
        assertTrue(receipts.bound(soil, owner, plant.fieldId(), plant.plantId(), ref.instanceId()));
    }

    @ParameterizedTest
    @CsvSource({"COMMITTED,true", "REJECTED,false", "NOT_ACCEPTED,false", "UNCERTAIN,", "FAILED,"})
    void furnaceRechecksWaterAfterFreezeAndSettlesOnlyTheOriginalOrder(String outcome, @Nullable Boolean paid) {
        FoliaMenuTypeFixture.initialize();
        try (var region = new FoliaChunkDataFixture(0, 0)) {
            var body = region.block(4, 64, 4, Material.GLASS);
            var water = region.block(4, 64, 3, Material.AIR);
            when(body.getWorld().isChunkLoaded(0, 0)).thenReturn(true);
            when(body.getRelative(BlockFace.NORTH)).thenReturn(water);
            when(water.getBlockData()).thenReturn(mock(Levelled.class));
            var ref = new MachineRef(FoliaBlockPosition.capture(body), SMELTER, UUID.randomUUID(), UUID.randomUUID());
            var source = new ElementSupply.Source(new FoliaBlockPosition(region.worldId, 5, 64, 5),
                    UUID.randomUUID(), UUID.randomUUID(), 1, 2);
            var instance = new FoliaBlockInstance(SMELTER, ref.instanceId(), Material.GLASS);
            var stock = IndustryStock.empty(FURNACE).authorize(source, 2, null)
                    .move(false, 0, new StackSample(1, "AQ==", 64), 2)
                    .move(false, 1, new StackSample(1, "Ag==", 64), 2);
            var workshop = mock(IWorkshop.class);
            var supply = mock(ElementSupply.class);
            var line = new IndustryLine(workshop, mock(), mock(), supply, mock(), mock());
            when(workshop.revision(ref)).thenReturn(7L);
            when(workshop.read(ref, FIELD, IndustryStock.class, IndustryStock.empty(FURNACE))).thenReturn(stock);
            line.wake(ref, body, instance, stock);
            verifyNoInteractions(supply);

            var frozen = new AtomicReference<UUID>();
            var site = new AtomicReference<Predicate<Block>>();
            var edit = mock(IWorkshopEdit.class);
            when(water.getType()).thenReturn(Material.WATER);
            when(supply.candidates(body, ref.ownerId(), "furnace")).thenReturn(List.of(source));
            when(supply.freeze(eq(body), eq(ref.instanceId()), eq(ref.ownerId()), eq("furnace"),
                    eq(source), any(), anyList())).thenAnswer(call -> {
                frozen.set(call.getArgument(5));
                return completedFuture(true);
            });
            when(supply.settle(eq(source), any(), any())).thenReturn(completedFuture(null));
            when(supply.valid(eq(body), eq(ref.instanceId()), any(), eq(source))).thenReturn(true);
            when(edit.require(ref, 7, true)).thenReturn(true);
            when(edit.read(ref, FIELD, IndustryStock.class, IndustryStock.empty(FURNACE))).thenReturn(stock);
            doAnswer(call -> {
                site.set(call.getArgument(0));
                return null;
            }).when(edit).requireSite(any());
            when(workshop.submit(eq(ref), any(), any())).thenAnswer(call -> {
                WorkshopRequest request = call.getArgument(1);
                if ("NOT_ACCEPTED".equals(outcome)) {
                    return failedFuture(mock(IWorkshop.NotAccepted.class));
                }
                if ("FAILED".equals(outcome)) {
                    return failedFuture(new RejectedExecutionException("受理状态未知"));
                }
                Function<IWorkshopEdit, CompletionStage<Integer>> work = call.getArgument(2);
                return work.apply(edit).thenApply(amount -> {
                    var status = Transfer.Status.valueOf(outcome);
                    if (status == Transfer.Status.REJECTED) {
                        when(water.getType()).thenReturn(Material.AIR);
                    }
                    return new Transfer(request.opId(), status == Transfer.Status.COMMITTED ? amount : 0, status);
                });
            });
            line.wake(ref, body, instance, stock);
            assertNotNull(frozen.get());
            verify(workshop).submit(eq(ref), argThat(request -> frozen.get().equals(request.opId())), any());
            verify(supply).settle(source, frozen.get(), paid);
            if ("REJECTED".equals(outcome)) {
                assertFalse(site.get().test(body));
                when(water.getType()).thenReturn(Material.WATER);
                assertTrue(site.get().test(body));
            }
        }
    }

    @Test
    void wholeOutputsAndPaidBatchSurviveStopAndColdRead() {
        FoliaMenuTypeFixture.initialize();
        var stacks = new FoliaItemStackFixture();
        try (var factory = mockStatic(ItemStack.class)) {
            factory.when(() -> ItemStack.of(any(Material.class)))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
            factory.when(() -> ItemStack.deserializeBytes(any())).thenAnswer(call -> stacks.restore(call.getArgument(0)));
            var raw = StackSample.of(ItemStack.of(Material.PAPER));
            var powder = StackSample.of(ItemStack.of(Material.GUNPOWDER));
            var full = new IndustryStock(FURNACE, Map.of(), Map.of(0, new IndustryStock.Pile(powder, 63)),
                    plant, 2, null, null, 0, List.of(), List.of()).move(false, 0, raw, 2).move(false, 1, raw, 2);
            assertNull(full.start(UUID.randomUUID(), 1));
            var first = full.move(true, 0, powder, -2).start(UUID.randomUUID(), 1);
            assertEquals(1, first.remaining());
            assertEquals(1, first.inputs().get(0).count());
            var mapper = JsonMapper.builder().build();
            var restored = mapper.readValue(mapper.writeValueAsString(first.authorize(null, 0, null)), IndustryStock.class);
            assertSame(restored, restored.finish(6000));
            var done = restored.finish(6001);
            assertEquals(64, done.outputs().get(0).count());
            assertNull(done.move(true, 0, powder, -3).start(UUID.randomUUID(), 8000));

            var wet = IndustryStock.empty(SPRING).authorize(plant, 2, null).move(false, 0, raw, 2);
            var paid = wet.start(UUID.randomUUID(), 1);
            assertTrue(paid.finish(8000).outputs().isEmpty());
            var ready = paid.finish(8001);
            var log = ready.outputs().get(0);
            var paper = ready.outputs().get(1);
            assertEquals(Material.SPRUCE_LOG, log.sample().item(log.count()).getType());
            assertEquals(1, log.count());
            assertEquals(Material.PAPER, paper.sample().item(paper.count()).getType());
            assertEquals(3, paper.count());
            var blocked = new IndustryStock(SPRING, ready.inputs(), Map.of(0, new IndustryStock.Pile(log.sample(), 64)),
                    plant, 1, null, null, 0, List.of(), List.of());
            assertNull(blocked.start(UUID.randomUUID(), 8001));
            assertNotNull(blocked.move(true, 0, log.sample(), -1).start(UUID.randomUUID(), 8001));
        }
    }

    @Test
    void hopperCannotRefillByReturningAuthorizedBows() {
        var bow = new StackSample(1, "AQ==", 1);
        var authorized = IndustryStock.empty(PIVOT).authorize(plant, 1, seals);
        var stored = authorized.move(false, 0, bow, 1);
        var plan = new Transfer.Plan("container:" + seals.hopper(),
                List.of(new Transfer.Slot(0, bow, 1, null, 0)), 1);
        var request = transfer(UUID.randomUUID(), HOPPER, 2, 0, -1, 0, 1, null);
        assertTrue(records.matchesTransfer(FIELD, authorized, stored, plan, request));
        assertThrows(IllegalArgumentException.class, () -> stored.move(false, 0, bow, -1));
        var player = new Transfer.Plan("player:" + UUID.randomUUID(),
                List.of(new Transfer.Slot(3, null, 0, bow, 1)), 1);
        var refund = transfer(UUID.randomUUID(), RETURN, 3, 0, -1, 0, 1, bow);
        assertFalse(records.matchesTransfer(FIELD, stored, authorized, player, refund));
        var stopped = stored.authorize(null, 0, null);
        assertTrue(records.matchesTransfer(FIELD, stopped, stopped.move(false, 0, bow, -1), player, refund));
    }

    @Test
    void finalBatchSendsOriginalNamedBowEastWhenWestIsBlocked() {
        FoliaMenuTypeFixture.initialize();
        var stacks = new FoliaItemStackFixture();
        var plain = new StackSample(1, "AQ==", 1);
        var named = new StackSample(1, "Ag==", 1);
        var full = IndustryStock.empty(PIVOT).authorize(plant, 1, seals);
        for (int i = 0; i < 4; i++) {
            full = full.move(false, i, plain, 1);
        }
        assertNull(full.start(UUID.randomUUID(), 1));
        IndustryStock sorted;
        try (var factory = mockStatic(ItemStack.class)) {
            factory.when(() -> ItemStack.of(Material.BOW))
                    .thenAnswer(call -> stacks.stack(Material.BOW, 1, new HashMap<>()));
            factory.when(() -> ItemStack.deserializeBytes(any())).thenAnswer(call -> {
                var bow = mock(ItemStack.class);
                when(bow.getType()).thenReturn(Material.BOW);
                when(bow.getMaxStackSize()).thenReturn(1);
                when(bow.getAmount()).thenReturn(1);
                var meta = mock(Damageable.class);
                when(meta.getDamage()).thenReturn(8);
                when(bow.getItemMeta()).thenReturn(meta);
                var copy = ItemStack.of(Material.BOW);
                if (call.getArgument(0, byte[].class)[0] == 2) {
                    copy.editMeta(item -> item.displayName(Component.text("留看")));
                }
                when(copy.setItemMeta(meta)).thenReturn(true);
                when(bow.clone()).thenReturn(copy);
                return bow;
            });
            sorted = full.move(false, 4, named, 1).start(UUID.randomUUID(), 2);
        }
        assertEquals(List.of(plain, plain, plain, plain), sorted.west());
        assertEquals(List.of(named), sorted.east());
        assertNull(sorted.source());
        var ref = new MachineRef(new FoliaBlockPosition(plant.soil().worldId(), 4, 64, 4), STORAGE_INTERFACE,
                UUID.randomUUID(), UUID.randomUUID());
        var workshop = mock(IWorkshop.class);
        var ports = mock(IBowPorts.class);
        var edit = mock(IWorkshopEdit.class);
        var body = mock(Block.class);
        var after = new AtomicReference<IndustryStock>();
        var request = new AtomicReference<WorkshopRequest>();
        when(workshop.find(ref.instanceId())).thenReturn(ref);
        when(workshop.online(ref)).thenReturn(true);
        when(workshop.read(ref, FIELD, IndustryStock.class, IndustryStock.empty(PIVOT))).thenReturn(sorted);
        when(workshop.revision(ref)).thenReturn(7L);
        when(edit.require(ref, 7, true)).thenReturn(true);
        when(edit.read(ref, FIELD, IndustryStock.class, IndustryStock.empty(PIVOT))).thenReturn(sorted);
        doAnswer(call -> {
            after.set(call.getArgument(2));
            return null;
        }).when(edit).write(eq(ref), eq(FIELD), any());
        when(workshop.submit(eq(ref), any(), any())).thenAnswer(call -> {
            request.set(call.getArgument(1));
            Function<IWorkshopEdit, CompletionStage<Integer>> work = call.getArgument(2);
            return work.apply(edit).thenApply(amount -> new Transfer(request.get().opId(), amount, Transfer.Status.COMMITTED));
        });
        when(ports.ready(ref, body, seals, 0, 0)).thenReturn(true);
        when(ports.ready(ref, body, seals, 0, 1)).thenReturn(true);
        when(ports.output(edit, ref, seals, false, named)).thenReturn(completedFuture(true));
        var line = new IndustryLine(workshop, mock(), mock(), mock(), ports, mock());
        var machine = new ProcessingBlock.StorageInterface(
                new ProcessingBlock.Assembly(workshop, mock(), mock(), mock(), mock(), mock(), line));
        machine.onWake(body, new FoliaBlockInstance(STORAGE_INTERFACE, ref.instanceId(), Material.GLASS));
        verify(ports).update(eq(ref), eq(seals), any());
        machine.changed(ref, IWorkshopObserver.Change.UNLOADED);
        verify(ports, never()).update(eq(ref), isNull(), any());
        when(workshop.online(ref)).thenReturn(false);
        machine.changed(ref, IWorkshopObserver.Change.UNLOADED);
        verify(ports).update(eq(ref), isNull(), any());
        var east = new Transfer.Plan("container:" + seals.east(),
                List.of(new Transfer.Slot(1, null, 0, named, 1)), 1);
        assertTrue(records.matchesSource(ref.instanceId(), ref.instanceId(), 7, request.get()));
        assertTrue(records.matchesTransfer(FIELD, sorted, after.get(), east, request.get()));
        var rest = after.get();
        for (int i = 0; i < 4; i++) {
            rest = rest.dispatch(true);
        }
        assertTrue(rest.clear());
        assertNull(rest.seals());
    }
}
