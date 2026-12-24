package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import io.papermc.paper.event.entity.EntityToggleSitEvent;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Barrel;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.Container;
import org.bukkit.block.data.type.Chest.Type;
import org.bukkit.block.data.type.Piston;
import org.bukkit.entity.Cat;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.DoubleChestInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status.*;

/**
 * 通过实际的目标区域回调、箱桶订阅和槽位提交入口核对身份、容量、恢复及部分写入失败。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class ContainerTargetTest {
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final ContainerTarget target = new ContainerTarget(execution, mock(ILogger.class));
    private final World world = mock(World.class);
    private final Block block = mock(Block.class);
    private final Chest chest = mock(Chest.class);
    private final Inventory inventory = mock(Inventory.class);
    private final ItemStack[] slots = new ItemStack[3];
    private final Map<NamespacedKey, Object> values = new HashMap<>();
    private final List<Runnable> tasks = new ArrayList<>();
    private final List<ContainerSeal.Ref> notices = new ArrayList<>();
    private final UUID owner = UUID.randomUUID();
    private final UUID worldId = UUID.randomUUID();
    private final FoliaBlockPosition position = new FoliaBlockPosition(worldId, 16, 64, 3);
    private final MachineRef collector = machine(15, "collector", owner);
    private final MachineRef planter = machine(8, "planter", owner);
    private final StackSample ear = new StackSample(1, "AQ==", 64);
    private final StackSample wheat = new StackSample(1, "Ag==", 64);
    private ContainerEvents events;
    private MockedStatic<ItemStack> stacks;
    private boolean delay;

    @BeforeEach
    void prepare() {
        FoliaMenuTypeFixture.initialize();
        var plugin = mock(JavaPlugin.class);
        var server = mock(Server.class);
        var plugins = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(plugins);
        target.initialize(plugin);
        var captor = ArgumentCaptor.forClass(ContainerEvents.class);
        verify(plugins).registerEvents(captor.capture(), same(plugin));
        events = captor.getValue();

        when(world.getUID()).thenReturn(worldId);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(position.x());
        when(block.getY()).thenReturn(position.y());
        when(block.getZ()).thenReturn(position.z());
        when(block.getType()).thenReturn(Material.CHEST);
        var shape = mock(org.bukkit.block.data.type.Chest.class);
        when(shape.getType()).thenReturn(Type.SINGLE);
        when(block.getBlockData()).thenReturn(shape);
        install(chest);
        when(chest.getBlockInventory()).thenReturn(inventory);
        when(inventory.getType()).thenReturn(InventoryType.CHEST);
        when(inventory.getLocation()).thenReturn(new Location(world, 16, 64, 3));
        when(inventory.getStorageContents()).thenAnswer(call -> slots.clone());
        when(inventory.getMaxStackSize()).thenReturn(64);
        when(inventory.getItem(anyInt())).thenAnswer(call -> slots[call.getArgument(0, Integer.class)]);
        doAnswer(call -> {
            slots[call.getArgument(0, Integer.class)] = call.getArgument(1);
            return null;
        }).when(inventory).setItem(anyInt(), any());

        when(execution.runAtBlock(any(), any())).thenAnswer(call -> {
            assertEquals(position, call.getArgument(0));
            Consumer<Block> action = call.getArgument(1);
            var stage = new CompletableFuture<Void>();
            Runnable task = () -> {
                try {
                    action.accept(block);
                    stage.complete(null);
                } catch (RuntimeException failure) {
                    stage.completeExceptionally(failure);
                }
            };
            if (delay) {
                tasks.add(task);
            } else {
                task.run();
            }
            return stage;
        });
        when(execution.runAtBlockLater(same(block), eq(3L), any())).thenAnswer(call -> {
            Consumer<Block> action = call.getArgument(2);
            var stage = new CompletableFuture<Void>();
            tasks.add(() -> {
                action.accept(block);
                stage.complete(null);
            });
            return stage;
        });
        stacks = mockStatic(ItemStack.class);
        stacks.when(() -> ItemStack.deserializeBytes(any())).thenAnswer(call ->
                stack(call.getArgument(0, byte[].class)[0] == 1, 1));
    }

    @AfterEach
    void release() {
        target.close();
        if (stacks != null) {
            stacks.close();
        }
    }

    @Test
    void singleChestAndReceiptRoundTripAcrossCollectorAndOwnerChanges() throws Exception {
        var ref = select();
        var mapper = JsonMapper.builder().build();
        assertEquals(ref, mapper.readValue(mapper.writeValueAsBytes(ref), ContainerSeal.Ref.class));
        assertTrue(await(target.cursor(ref)).value().isEmpty());
        slots[0] = stack(false, 3);
        slots[1] = stack(true, 59);
        slots[2] = stack(false, 64);
        var plan = await(target.plan(collector, ref, offer(ear, 60))).value();
        assertEquals(5, plan.amount());
        assertEquals(List.of(new Transfer.Slot(1, ear, 59, ear, 64)), plan.slots());
        assertEquals(59, slots[1].getAmount());
        var operation = UUID.randomUUID();
        assertEquals(COMMITTED, await(target.apply(collector, ref, plan, operation, planter)));
        assertArrayEquals(new long[]{1, ref.instanceId().getMostSignificantBits(),
                        ref.instanceId().getLeastSignificantBits(), 1, operation.getMostSignificantBits(),
                        operation.getLeastSignificantBits(), planter.instanceId().getMostSignificantBits(),
                        planter.instanceId().getLeastSignificantBits(), 8, 64, 3},
                (long[]) values.get(new NamespacedKey("teaneko", "workshop/receipt")));
        assertEquals(64, slots[1].getAmount());
        assertEquals(3, slots[0].getAmount());
        var other = machine(17, "collector", UUID.randomUUID());
        var same = await(target.preview(other, position)).value();
        assertEquals(ref, same);
        assertEquals(new NetworkRoutes.Cursor(planter.position(), planter.instanceId()),
                await(target.cursor(same)).value().orElseThrow());
        slots[1] = stack(true, 59);
        assertEquals(UNCERTAIN, await(target.apply(collector, ref, plan, operation, planter)));
        assertEquals(59, slots[1].getAmount());
        verify(chest, never()).getInventory();
        verify(block, never()).getState();
    }

    @Test
    void mixedBarrelAcceptsOnlyMatchingComponentsAndFillsPartialBeforeEmptySlots() throws Exception {
        var barrel = mock(Barrel.class);
        install(barrel);
        when(block.getType()).thenReturn(Material.BARREL);
        when(barrel.getInventory()).thenReturn(inventory);
        slots[0] = stack(false, 64);
        slots[1] = stack(false, 62);
        slots[2] = stack(false, 64);
        var ref = select();
        assertEquals("sink_full", await(target.plan(collector, ref, offer(ear, 60))).reason());
        var first = await(target.plan(collector, ref, offer(wheat, 6))).value();
        assertEquals(2, first.amount());
        assertEquals(COMMITTED, await(target.apply(collector, ref, first, UUID.randomUUID(), planter)));
        slots[0] = null;
        slots[2] = stack(false, 60);
        var next = await(target.plan(collector, ref, offer(wheat, 6))).value();
        assertEquals(COMMITTED, await(target.apply(collector, ref, next, UUID.randomUUID(), planter)));
        assertEquals(2, slots[0].getAmount());
        assertEquals(64, slots[2].getAmount());
    }

    @Test
    void rejectsInaccessibleOrChangedTargetsWithoutWriting() throws Exception {
        assertEquals("no_container", await(target.preview(collector,
                new FoliaBlockPosition(worldId, 16, 65, 3))).reason());
        assertEquals("no_container", await(target.preview(collector,
                new FoliaBlockPosition(UUID.randomUUID(), 16, 64, 3))).reason());
        verifyNoInteractions(execution);
        when(chest.isBlocked()).thenReturn(true);
        assertEquals("container_denied", await(target.preview(collector, position)).reason());
        when(chest.isBlocked()).thenReturn(false);
        when(chest.hasLootTable()).thenReturn(true);
        assertEquals("container_denied", await(target.preview(collector, position)).reason());
        when(chest.hasLootTable()).thenReturn(false);
        var ref = select();
        var plan = await(target.plan(collector, ref, offer(ear, 3))).value();
        when(chest.isLocked()).thenReturn(true);
        assertEquals(REJECTED, await(target.apply(collector, ref, plan, UUID.randomUUID(), planter)));
        when(chest.isLocked()).thenReturn(false);
        values.clear();
        assertEquals("replaced", await(target.confirm(collector, ref)).reason());
        assertEquals(REJECTED, await(target.apply(collector, ref, plan, UUID.randomUUID(), planter)));
        assertNotEquals(ref.instanceId(), await(target.preview(collector, position)).value().instanceId());
        verify(inventory, never()).setItem(anyInt(), any());
    }

    @Test
    void partnerPlacementInvalidatesEvenIfRestoredBeforeNextTick() throws Exception {
        var ref = select();
        target.unwatch(collector);
        when(execution.visitLoadedBlock(same(world), eq(position), any())).thenAnswer(call -> {
            Consumer<Block> action = call.getArgument(2);
            action.accept(block);
            return true;
        });
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(world, 1, 0)).thenReturn(true);
            events.placed(partnerPlacement());
        }
        assertEquals("replaced", await(target.confirm(collector, ref)).reason());
        var restored = select();
        var chestData = (org.bukkit.block.data.type.Chest) block.getBlockData();
        when(chestData.getType()).thenReturn(Type.RIGHT);
        assertEquals("double_chest", await(target.confirm(collector, restored)).reason());
        when(chestData.getType()).thenReturn(Type.SINGLE);
        assertEquals("replaced", await(target.confirm(collector, restored)).reason());
        verifyNoInteractions(inventory);
    }

    @Test
    void deliveryAlreadyQueuedBeforeCrossRegionRevocationCannotReuseOldSeal() throws Exception {
        var ref = select();
        var plan = await(target.plan(collector, ref, offer(ear, 3))).value();
        delay = true;
        var delivery = target.apply(collector, ref, plan, UUID.randomUUID(), planter);
        try (var ignored = mockStatic(Bukkit.class)) {
            events.placed(partnerPlacement());
        }
        assertEquals(2, tasks.size());
        tasks.removeFirst().run();
        assertEquals(REJECTED, await(delivery));
        verify(inventory, never()).setItem(anyInt(), any());
        delay = false;
        var next = select();
        tasks.removeFirst().run();
        assertEquals(next, await(target.confirm(collector, next)).value());
        assertNotEquals(ref, next);
    }

    @Test
    void cancelledCrossRegionRevocationResumesOnLoadWithoutCollectorOrPanel() throws Exception {
        select();
        target.unwatch(collector);
        doReturn(CompletableFuture.failedFuture(new CancellationException("邻箱区块已卸载。")))
                .when(execution).runAtBlock(eq(position), any());
        try (var ignored = mockStatic(Bukkit.class)) {
            events.placed(partnerPlacement());
        }
        assertFalse(values.isEmpty());
        doAnswer(call -> {
            Consumer<Block> action = call.getArgument(1);
            action.accept(block);
            return CompletableFuture.completedFuture(null);
        }).when(execution).runAtBlock(eq(position), any());
        events.loaded(new ChunkLoadEvent(chunk(), false));
        assertTrue(values.isEmpty());
        assertTrue(notices.isEmpty());
        verifyNoInteractions(inventory);
    }

    @Test
    void lackOfAccessCanRecoverOnOpenWithoutPreviousCapacityCheck() throws Exception {
        var ref = select();
        var open = mock(InventoryOpenEvent.class);
        when(open.getInventory()).thenReturn(inventory);
        when(chest.isLocked()).thenReturn(true);
        assertEquals("container_denied", await(target.cursor(ref)).reason());
        events.opened(open);
        assertTrue(notices.isEmpty());
        when(chest.isLocked()).thenReturn(false);
        events.opened(open);
        events.opened(open);
        assertEquals(List.of(ref), notices);
    }

    @Test
    void independentPageObserversNeitherGrantDeliveryNorTrackEveryInventoryMove() throws Exception {
        var refreshes = new AtomicInteger();
        Runnable changed = refreshes::incrementAndGet;
        var open = mock(InventoryOpenEvent.class);
        var close = mock(InventoryCloseEvent.class);
        var click = mock(InventoryClickEvent.class);
        var move = mock(InventoryMoveItemEvent.class);
        when(open.getInventory()).thenReturn(inventory);
        when(close.getInventory()).thenReturn(inventory);
        when(click.getInventory()).thenReturn(inventory);
        when(move.getSource()).thenReturn(inventory);
        when(move.getDestination()).thenReturn(inventory);

        var first = target.observe(position, changed);
        var second = target.observe(position, changed);
        events.clicked(click);
        events.moved(move);
        verifyNoInteractions(execution);
        events.opened(open);
        assertEquals(2, refreshes.get());
        assertTrue(values.isEmpty());
        first.close();
        first.close();
        var ref = await(target.preview(collector, position)).value();
        assertEquals("revoked", await(target.plan(collector, ref, offer(ear, 1))).reason());
        target.watch(collector, ref, notices::add);
        events.closed(close);
        assertEquals(3, refreshes.get());
        assertTrue(notices.isEmpty());
        target.unwatch(collector);
        events.opened(open);
        assertEquals(4, refreshes.get());
        delay = true;
        events.closed(close);
        second.close();
        tasks.removeFirst().run();
        events.opened(open);
        assertTrue(tasks.isEmpty());
        assertEquals(4, refreshes.get());
    }

    @Test
    void unloadNotifiesSharedTargetAndPageThenRejectsPreUnloadInspection() throws Exception {
        var ref = select();
        var other = machine(17, "collector", UUID.randomUUID());
        target.watch(other, ref, notices::add);
        var refreshes = new AtomicInteger();
        var observer = target.observe(position, refreshes::incrementAndGet);
        var open = mock(InventoryOpenEvent.class);
        when(open.getInventory()).thenReturn(inventory);
        delay = true;
        events.opened(open);
        events.unloaded(new ChunkUnloadEvent(chunk()));
        assertEquals(List.of(ref), notices);
        assertEquals(1, refreshes.get());
        delay = false;
        assertEquals("unloaded", await(target.confirm(collector, ref)).reason());
        delay = true;
        events.loaded(new ChunkLoadEvent(chunk(), false));
        assertEquals(2, tasks.size());
        tasks.removeFirst().run();
        assertEquals(1, refreshes.get());
        assertEquals(List.of(ref), notices);
        tasks.removeFirst().run();
        assertEquals(2, refreshes.get());
        assertEquals(List.of(ref, ref), notices);
        delay = false;
        assertEquals(ref, await(target.confirm(collector, ref)).value());
        observer.close();
        target.unwatch(other);
        events.unloaded(new ChunkUnloadEvent(chunk()));
        assertEquals(2, refreshes.get());
        assertEquals(List.of(ref, ref, ref), notices);
        verify(inventory).getType();
        verify(inventory).getLocation();
        verifyNoMoreInteractions(inventory);
    }

    @Test
    void pageClosedByCollectorUpdateIgnoresTheSameUnloadNotification() throws Exception {
        var ref = select();
        var changed = new AtomicInteger();
        var page = target.observe(position, changed::incrementAndGet);
        target.watch(collector, ref, ignored -> assertDoesNotThrow(page::close));
        events.unloaded(new ChunkUnloadEvent(chunk()));
        assertEquals(0, changed.get());
        events.loaded(new ChunkLoadEvent(chunk(), false));
        assertEquals(0, changed.get());
    }

    @Test
    void accessAndSealChangesWakeWithoutWaitingProductAndNeverResign() throws Exception {
        var ref = select();
        var close = mock(InventoryCloseEvent.class);
        when(close.getInventory()).thenReturn(inventory);
        when(chest.isLocked()).thenReturn(true);
        events.closed(close);
        events.closed(close);
        assertEquals(List.of(ref), notices);
        assertEquals("container_denied", await(target.confirm(collector, ref)).reason());
        when(chest.isLocked()).thenReturn(false);
        events.closed(close);
        assertEquals(List.of(ref, ref), notices);
        assertEquals(ref, await(target.confirm(collector, ref)).value());
        values.clear();
        events.closed(close);
        assertEquals(List.of(ref, ref, ref), notices);
        assertEquals("replaced", await(target.confirm(collector, ref)).reason());
        assertTrue(values.isEmpty());
        verify(inventory, never()).getStorageContents();
    }

    @Test
    void productsWaitingAtOldSealCannotInspectReplacementStock() throws Exception {
        var ref = select();
        slots[0] = stack(false, 64);
        slots[1] = stack(false, 64);
        slots[2] = stack(false, 64);
        assertEquals("sink_full", await(target.plan(collector, ref, offer(ear, 3))).reason());
        values.clear();
        var other = machine(17, "collector", UUID.randomUUID());
        assertNotEquals(ref, await(target.preview(other, position)).value());
        var open = mock(InventoryOpenEvent.class);
        when(open.getInventory()).thenReturn(inventory);
        events.opened(open);
        events.opened(open);
        assertEquals(List.of(ref), notices);
        verify(inventory, times(1)).getStorageContents();
    }

    @Test
    void doubleChestUsesIndividualLocationsAndDisassemblyDoesNotRestoreSeal() throws Exception {
        var ref = select();
        var shape = (org.bukkit.block.data.type.Chest) block.getBlockData();
        when(shape.getType()).thenReturn(Type.RIGHT);
        var other = mock(Inventory.class);
        when(other.getType()).thenReturn(InventoryType.CHEST);
        when(other.getLocation()).thenReturn(new Location(world, 15, 64, 3));
        var both = mock(DoubleChestInventory.class);
        when(both.getType()).thenReturn(InventoryType.CHEST);
        when(both.getLeftSide()).thenReturn(other);
        when(both.getRightSide()).thenReturn(inventory);
        var open = mock(InventoryOpenEvent.class);
        when(open.getInventory()).thenReturn(both);
        var refreshes = new AtomicInteger();
        try (var observer = target.observe(position, refreshes::incrementAndGet)) {
            events.opened(open);
            assertEquals(1, refreshes.get());
            assertEquals(List.of(ref), notices);
            assertEquals("double_chest", await(target.confirm(collector, ref)).reason());
            when(shape.getType()).thenReturn(Type.SINGLE);
            assertEquals("replaced", await(target.confirm(collector, ref)).reason());
            verify(both, never()).getLocation();
            verify(both, never()).getStorageContents();
            verify(chest, never()).getInventory();
        }
    }

    @Test
    void burnedCoverWakesOnlyTheWatchedChestBelowTheActualFire() throws Exception {
        var ref = select();
        when(chest.isBlocked()).thenReturn(true);
        assertEquals("container_denied", await(target.cursor(ref)).reason());
        var cover = coverAt(16, 3);
        when(cover.getType()).thenReturn(Material.OAK_PLANKS);
        var fire = new BlockBurnEvent(cover, null);
        fire.setCancelled(true);
        clearInvocations(execution);
        events.burned(fire);
        events.burned(new BlockBurnEvent(coverAt(15, 3), null));
        verifyNoInteractions(execution);
        fire.setCancelled(false);
        delay = true;
        events.burned(fire);
        assertTrue(notices.isEmpty());
        assertEquals(1, tasks.size());
        when(chest.isBlocked()).thenReturn(false);
        tasks.removeFirst().run();
        delay = false;
        assertEquals(List.of(ref), notices);
        assertEquals(ref, await(target.confirm(collector, ref)).value());
        assertNull(target.problem(ref));
        target.unwatch(collector);
        clearInvocations(execution);
        events.burned(fire);
        verifyNoInteractions(execution, inventory);
    }

    @Test
    void catPoseChecksOnlyOwnedChangesIntersectingAnObservedChestTop() throws Exception {
        var ref = select();
        var cat = mock(Cat.class);
        when(cat.getWorld()).thenReturn(world);
        var sit = new EntityToggleSitEvent(cat, true);
        var rise = new EntityToggleSitEvent(cat, false);
        clearInvocations(execution);
        try (var bukkit = mockStatic(Bukkit.class)) {
            events.catPose(sit);
            verify(cat, never()).getBoundingBox();
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(cat)).thenReturn(true);
            sit.setCancelled(true);
            events.catPose(sit);
            verify(cat, never()).getBoundingBox();
            sit.setCancelled(false);
            when(cat.getBoundingBox()).thenReturn(new BoundingBox(15.4, 64.875, 3.2, 16, 65.575, 3.8));
            events.catPose(sit);
            verifyNoInteractions(execution);

            // 猫脚低于箱顶所在整格，身体横跨区块边缘。两个相交区块中只观察了东侧单箱。
            when(cat.getBoundingBox()).thenReturn(new BoundingBox(15.9, 64.875, 3.2, 16.5, 65.575, 3.8));
            delay = true;
            events.catPose(sit);
            assertEquals(1, tasks.size());
            when(cat.isSitting()).thenReturn(true);
            when(chest.isBlocked()).thenReturn(true);
            tasks.removeFirst().run();
            assertEquals(List.of(ref), notices);
            events.catPose(sit);
            assertTrue(tasks.isEmpty());
            events.catPose(rise);
            when(cat.isSitting()).thenReturn(false);
            when(chest.isBlocked()).thenReturn(false);
            tasks.removeFirst().run();
            assertEquals(List.of(ref, ref), notices);
            target.unwatch(collector);
            events.catPose(sit);
            assertTrue(tasks.isEmpty());
        }
        verifyNoInteractions(inventory);
    }

    @Test
    void pushedCoverAndStickyPullWakeOnlyAfterTheOwnedChestSettles() throws Exception {
        var ref = select();
        var base = pistonAt(14, 3);
        var front = coverAt(15, 3);
        var above = coverAt(16, 3);
        clearInvocations(chest);
        delay = true;
        events.extended(new BlockPistonExtendEvent(base, List.of(front), BlockFace.EAST));
        assertEquals(1, tasks.size());
        tasks.removeFirst().run();
        assertEquals(1, tasks.size());
        verify(chest, never()).isBlocked();
        assertTrue(notices.isEmpty());
        when(chest.isBlocked()).thenReturn(true);
        tasks.removeFirst().run();
        assertEquals(List.of(ref), notices);
        delay = false;
        assertEquals("container_denied", await(target.cursor(ref)).reason());
        assertEquals("container_denied", target.problem(ref));

        events.retracted(new BlockPistonRetractEvent(base, List.of(above), BlockFace.WEST));
        assertEquals(1, tasks.size());
        when(chest.isBlocked()).thenReturn(false);
        tasks.removeFirst().run();
        assertTrue(tasks.isEmpty());
        assertEquals(List.of(ref, ref), notices);
        assertTrue(await(target.cursor(ref)).value().isEmpty());
        assertNull(target.problem(ref));
        assertEquals(ref, await(target.confirm(collector, ref)).value());
        verify(base, never()).getRelative(any(BlockFace.class));
        verify(front, never()).getRelative(any(BlockFace.class));
        verify(above, never()).getBlockData();
        verifyNoInteractions(inventory);
    }

    @Test
    void slimeSideBlockCanLeaveOnExtensionAndCoverOnRetraction() throws Exception {
        var ref = select();
        var base = pistonAt(15, 2);
        var slime = coverAt(16, 2);
        var side = coverAt(16, 3);
        when(chest.isBlocked()).thenReturn(true);
        assertEquals("container_denied", await(target.cursor(ref)).reason());
        events.extended(new BlockPistonExtendEvent(base, List.of(slime, side), BlockFace.EAST));
        when(chest.isBlocked()).thenReturn(false);
        tasks.removeFirst().run();
        assertEquals(List.of(ref), notices);
        assertEquals(ref, await(target.confirm(collector, ref)).value());

        events.retracted(new BlockPistonRetractEvent(base, List.of(coverAt(17, 2), coverAt(17, 3)), BlockFace.WEST));
        when(chest.isBlocked()).thenReturn(true);
        tasks.removeFirst().run();
        assertEquals(List.of(ref, ref), notices);
        assertEquals("container_denied", await(target.cursor(ref)).reason());
        assertTrue(tasks.isEmpty());
        verifyNoInteractions(inventory);
    }

    @Test
    void emptyRetractChecksHeadAndIgnoresCancelledAndUnrelatedMotions() throws Exception {
        var ref = select();
        var base = pistonAt(15, 3);
        var push = new BlockPistonExtendEvent(base, List.of(), BlockFace.EAST);
        var pull = new BlockPistonRetractEvent(base, List.of(), BlockFace.EAST);
        push.setCancelled(true);
        pull.setCancelled(true);
        clearInvocations(execution);
        events.extended(push);
        events.retracted(pull);
        events.retracted(new BlockPistonRetractEvent(pistonAt(14, 3), List.of(), BlockFace.EAST));
        verifyNoInteractions(execution);
        pull.setCancelled(false);
        events.retracted(pull);
        assertEquals(1, tasks.size());
        tasks.removeFirst().run();
        assertEquals(List.of(ref), notices);
        assertTrue(tasks.isEmpty());
        assertEquals(ref, await(target.confirm(collector, ref)).value());
    }

    @Test
    void unloadCancelsSettlingPistonAndReloadIgnoresLateCallback() throws Exception {
        var ref = select();
        events.extended(new BlockPistonExtendEvent(pistonAt(15, 3), List.of(), BlockFace.EAST));
        assertEquals(1, tasks.size());
        events.unloaded(new ChunkUnloadEvent(chunk()));
        assertEquals("unloaded", target.problem(ref));
        events.loaded(new ChunkLoadEvent(chunk(), false));
        assertEquals(List.of(ref, ref), notices);
        tasks.removeFirst().run();
        assertEquals(List.of(ref, ref), notices);
        assertTrue(tasks.isEmpty());
    }

    @Test
    void explosionRemovingCoverKeepsOriginalSealForBothExplosionSources() throws Exception {
        var ref = select();
        var cover = coverAt(16, 3);
        var blockBlast = mock(BlockExplodeEvent.class);
        var entityBlast = mock(EntityExplodeEvent.class);
        when(blockBlast.blockList()).thenReturn(List.of(cover));
        when(entityBlast.blockList()).thenReturn(List.of(cover));
        List<Runnable> blasts = List.of(() -> events.exploded(blockBlast), () -> events.exploded(entityBlast));
        for (var blast : blasts) {
            when(chest.isBlocked()).thenReturn(true);
            assertEquals("container_denied", await(target.cursor(ref)).reason());
            delay = true;
            blast.run();
            when(chest.isBlocked()).thenReturn(false);
            tasks.removeFirst().run();
            delay = false;
            assertEquals(ref, await(target.confirm(collector, ref)).value());
            assertNull(target.problem(ref));
        }
        assertEquals(List.of(ref, ref), notices);
        verifyNoInteractions(inventory);
    }

    @Test
    void breakAndReplacementInvalidateTheOriginalTargetEvenWithNoPageOpen() throws Exception {
        var ref = select();
        var broken = mock(BlockBreakEvent.class);
        when(broken.getBlock()).thenReturn(block);
        var placed = mock(BlockPlaceEvent.class);
        when(placed.getBlockPlaced()).thenReturn(block);
        when(placed.canBuild()).thenReturn(true);
        var refreshes = new AtomicInteger();
        var observer = target.observe(position, refreshes::incrementAndGet);
        events.broken(broken);
        assertEquals(List.of(ref), notices);
        assertEquals(1, refreshes.get());
        assertEquals("replaced", await(target.confirm(collector, ref)).reason());
        assertEquals("replaced", target.problem(ref));
        observer.close();
        events.placed(placed);
        assertEquals(List.of(ref, ref), notices);
        assertEquals(1, refreshes.get());
        assertNotEquals(ref, await(target.preview(collector, position)).value());
        assertEquals("replaced", await(target.cursor(ref)).reason());
        assertEquals("replaced", target.problem(ref));
        target.unwatch(collector);
        assertNull(target.problem(ref));
        verifyNoInteractions(inventory);
    }

    @Test
    void interveningHopperLeavesOriginalSlotsAndRequestsOneFreshPlan() throws Exception {
        var ref = select();
        slots[1] = stack(true, 60);
        var first = await(target.plan(collector, ref, offer(ear, 7))).value();
        slots[1] = stack(true, 61);
        assertEquals(REJECTED, await(target.apply(collector, ref, first, UUID.randomUUID(), planter)));
        assertEquals(61, slots[1].getAmount());
        assertNull(slots[0]);
        assertEquals(List.of(ref), notices);
        assertTrue(await(target.cursor(ref)).value().isEmpty());
    }

    @Test
    void partialWriteRollsBackAllSlotsButFailedRestorationRequiresReview() throws Exception {
        var ref = select();
        slots[0] = stack(true, 62);
        var plan = await(target.plan(collector, ref, offer(ear, 4))).value();
        var writes = new AtomicInteger();
        doAnswer(call -> {
            int index = writes.incrementAndGet();
            if (index == 7) {
                throw new IllegalStateException("恢复当前槽失败。");
            }
            slots[call.getArgument(0, Integer.class)] = call.getArgument(1);
            if (index == 2 || index == 6) {
                throw new IllegalStateException("第二个槽位写入一半时失败。");
            }
            return null;
        }).when(inventory).setItem(anyInt(), any());
        assertEquals(REJECTED, await(target.apply(collector, ref, plan, UUID.randomUUID(), planter)));
        assertEquals(62, slots[0].getAmount());
        assertNull(slots[1]);
        plan = await(target.plan(collector, ref, offer(ear, 4))).value();
        assertEquals(UNCERTAIN, await(target.apply(collector, ref, plan, UUID.randomUUID(), planter)));
        assertEquals(62, slots[0].getAmount());
        assertEquals(2, slots[1].getAmount());
        assertTrue(await(target.cursor(ref)).value().isEmpty());
    }

    @Test
    void receiptFailureRestoresPreviousCursorAlongsideInventory() throws Exception {
        var ref = select();
        var first = await(target.plan(collector, ref, offer(ear, 2))).value();
        assertEquals(COMMITTED, await(target.apply(collector, ref, first, UUID.randomUUID(), planter)));
        var next = await(target.plan(collector, ref, offer(ear, 4))).value();
        when(chest.update(false, false)).thenReturn(false, true);
        assertEquals(REJECTED, await(target.apply(collector, ref, next, UUID.randomUUID(),
                machine(9, "planter", owner))));
        assertEquals(2, slots[0].getAmount());
        assertEquals(planter.instanceId(), await(target.cursor(ref)).value().orElseThrow().instanceId());
    }

    @Test
    void onlyRealSpaceForWaitingProductWakesOnceAndUnwatchCancelsPendingReads() throws Exception {
        var ref = select();
        var obsolete = new ArrayList<ContainerSeal.Ref>();
        target.watch(collector, ref, obsolete::add);
        target.watch(collector, ref, notices::add);
        slots[0] = stack(true, 64);
        slots[1] = stack(false, 64);
        slots[2] = stack(false, 64);
        assertEquals("sink_full", await(target.plan(collector, ref, offer(ear, 4))).reason());
        delay = true;
        var click = mock(InventoryClickEvent.class);
        var close = mock(InventoryCloseEvent.class);
        var move = mock(InventoryMoveItemEvent.class);
        var other = mock(Inventory.class);
        when(other.getType()).thenReturn(InventoryType.CHEST);
        when(other.getLocation()).thenReturn(new Location(world, 17, 64, 3));
        when(click.getInventory()).thenReturn(inventory);
        when(close.getInventory()).thenReturn(inventory);
        when(move.getSource()).thenReturn(other, inventory);
        when(move.getDestination()).thenReturn(other);
        events.moved(move);
        assertTrue(tasks.isEmpty());
        events.clicked(click);
        events.closed(close);
        assertEquals(1, tasks.size());
        slots[1] = stack(false, 63);
        tasks.removeFirst().run();
        assertTrue(notices.isEmpty());
        events.moved(move);
        slots[0] = stack(true, 63);
        tasks.removeFirst().run();
        assertEquals(List.of(ref), notices);
        assertTrue(obsolete.isEmpty());
        events.closed(close);
        tasks.removeFirst().run();
        assertEquals(List.of(ref), notices);
        var chunk = chunk();
        events.loaded(new ChunkLoadEvent(chunk, false));
        target.unwatch(collector);
        tasks.removeFirst().run();
        assertEquals(List.of(ref), notices);
    }

    @Test
    void priorTrialCannotReauthorizeItselfAfterRebindingOrReload() throws Exception {
        var ref = select();
        delay = true;
        var beforeRebinding = target.plan(collector, ref, offer(ear, 3));
        target.unwatch(collector);
        target.watch(collector, ref, notices::add);
        tasks.removeFirst().run();
        assertEquals("revoked", await(beforeRebinding).reason());

        var beforeReload = target.plan(collector, ref, offer(ear, 3));
        events.unloaded(new ChunkUnloadEvent(chunk()));
        assertEquals("unloaded", await(target.plan(collector, ref, offer(ear, 3))).reason());
        delay = false;
        events.loaded(new ChunkLoadEvent(chunk(), false));
        var current = await(target.plan(collector, ref, offer(ear, 3))).value();
        tasks.removeFirst().run();
        assertEquals("revoked", await(beforeReload).reason());
        assertEquals(COMMITTED, await(target.apply(collector, ref, current, UUID.randomUUID(), planter)));
        assertEquals(3, slots[0].getAmount());
    }

    @Test
    void staleApplyCallbacksCannotPassNewSubscriptionUnloadOrClose() throws Exception {
        var ref = select();
        var plan = await(target.plan(collector, ref, offer(ear, 3))).value();
        delay = true;
        var stale = target.apply(collector, ref, plan, UUID.randomUUID(), planter);
        target.unwatch(collector);
        target.watch(collector, ref, notices::add);
        tasks.removeFirst().run();
        assertEquals(REJECTED, await(stale));
        var unloaded = target.apply(collector, ref, plan, UUID.randomUUID(), planter);
        events.unloaded(new ChunkUnloadEvent(chunk()));
        tasks.removeFirst().run();
        assertEquals(REJECTED, await(unloaded));
        var pending = target.apply(collector, ref, plan, UUID.randomUUID(), planter);
        target.close();
        target.close();
        tasks.removeFirst().run();
        assertEquals(REJECTED, await(pending));
        verify(inventory, never()).setItem(anyInt(), any());
    }

    @Test
    void abandonedPartialPlanCannotCauseWakeOrReplaceCurrentProposal() throws Exception {
        var ref = select();
        slots[0] = stack(true, 63);
        slots[1] = stack(false, 64);
        slots[2] = stack(false, 64);
        var discarded = await(target.plan(collector, ref, offer(ear, 3))).value();
        var close = mock(InventoryCloseEvent.class);
        when(close.getInventory()).thenReturn(inventory);
        events.closed(close);
        assertTrue(notices.isEmpty());
        var accepted = await(target.plan(collector, ref, offer(ear, 3))).value();
        assertEquals(REJECTED, await(target.apply(collector, ref, discarded, UUID.randomUUID(), planter)));
        assertEquals(COMMITTED, await(target.apply(collector, ref, accepted, UUID.randomUUID(), planter)));
        events.closed(close);
        assertTrue(notices.isEmpty());
        slots[0] = stack(true, 63);
        events.closed(close);
        assertEquals(List.of(ref), notices);
    }

    @Test
    void sameValuedPlanAfterUnloadDoesNotAuthorizePreUnloadRequest() throws Exception {
        var ref = select();
        var old = await(target.plan(collector, ref, offer(ear, 3))).value();
        events.unloaded(new ChunkUnloadEvent(chunk()));
        events.loaded(new ChunkLoadEvent(chunk(), false));
        var current = await(target.plan(collector, ref, offer(ear, 3))).value();
        assertEquals(old, current);
        assertEquals(REJECTED, await(target.apply(collector, ref, old, UUID.randomUUID(), planter)));
        assertNull(slots[0]);
        assertEquals(COMMITTED, await(target.apply(collector, ref, current, UUID.randomUUID(), planter)));
        assertEquals(3, slots[0].getAmount());
    }

    @Test
    void cancelledBeforeRegionAccessPausesWithoutReplacing() throws Exception {
        var ref = select();
        doReturn(CompletableFuture.failedFuture(new CancellationException("目标已卸载。")))
                .when(execution).runAtBlock(eq(position), any());
        assertEquals("unloaded", await(target.confirm(collector, ref)).reason());
        assertEquals("unloaded", target.problem(ref));
    }

    @Test
    void initialCursorCancellationWithoutUnloadEventIsVisibleUntilRechecked() throws Exception {
        var ref = select();
        var visit = holdNextVisit();
        var cursor = target.cursor(ref);
        visit.cancel(false);
        assertEquals("unloaded", await(cursor).reason());
        assertEquals("unloaded", target.problem(ref));
        events.loaded(new ChunkLoadEvent(chunk(), false));
        assertEquals(List.of(ref), notices);
        assertTrue(await(target.cursor(ref)).value().isEmpty());
        assertNull(target.problem(ref));
        verifyNoInteractions(inventory);
    }

    @Test
    void cancelledReadCannotOverrideLoadEventOrLaterAccessCheck() throws Exception {
        var ref = select();
        var visit = holdNextVisit();
        var old = target.cursor(ref);
        events.loaded(new ChunkLoadEvent(chunk(), false));
        visit.cancel(false);
        assertEquals("unloaded", await(old).reason());
        assertNull(target.problem(ref));

        visit = holdNextVisit();
        old = target.cursor(ref);
        when(chest.isLocked()).thenReturn(true);
        assertEquals("container_denied", await(target.confirm(collector, ref)).reason());
        visit.cancel(false);
        assertEquals("unloaded", await(old).reason());
        assertEquals("container_denied", target.problem(ref));
        verifyNoInteractions(inventory);
    }

    @Test
    void cancelledReadCannotFollowTheSameSealAcrossRebinding() throws Exception {
        var ref = select();
        try (var page = target.observe(position, () -> fail("改向不应触发箱桶变化。"))) {
            var visit = holdNextVisit();
            var old = target.confirm(collector, ref);
            target.unwatch(collector);
            target.watch(collector, ref, notices::add);
            visit.cancel(false);
            assertEquals("unloaded", await(old).reason());
            assertNull(target.problem(ref));
        }
    }

    @Test
    void cancellationDuringWriteCannotReleaseReservedGoodsAndLateCallbackCannotWrite() throws Exception {
        var ref = select();
        var plan = await(target.plan(collector, ref, offer(ear, 3))).value();
        var before = new CompletableFuture<Void>();
        var during = new CompletableFuture<Void>();
        doReturn(before, during).when(execution).runAtBlock(eq(position), any());
        var first = target.apply(collector, ref, plan, UUID.randomUUID(), planter);
        before.cancel(false);
        assertEquals(REJECTED, await(first));
        ArgumentCaptor<Consumer<Block>> callbacks = ArgumentCaptor.captor();
        verify(execution, atLeastOnce()).runAtBlock(eq(position), callbacks.capture());
        callbacks.getValue().accept(block);
        verify(inventory, never()).setItem(anyInt(), any());

        doAnswer(call -> {
            during.cancel(false);
            slots[0] = call.getArgument(1);
            return null;
        }).when(inventory).setItem(eq(0), any());
        var second = target.apply(collector, ref, plan, UUID.randomUUID(), planter);
        verify(execution, atLeastOnce()).runAtBlock(eq(position), callbacks.capture());
        callbacks.getValue().accept(block);
        assertEquals(UNCERTAIN, await(second));
        assertNull(target.problem(ref));
        assertEquals(3, slots[0].getAmount());
    }

    /** 首次调度悬停在进入区域之前，后续复验照常完成，用于模拟旧调度迟到的取消。 */
    private CompletableFuture<Void> holdNextVisit() {
        var visit = new CompletableFuture<Void>();
        doReturn(visit).doAnswer(call -> {
            Consumer<Block> callback = call.getArgument(1);
            callback.accept(block);
            return CompletableFuture.completedFuture(null);
        }).when(execution).runAtBlock(eq(position), any());
        return visit;
    }

    private ContainerSeal.Ref select() throws Exception {
        var ref = await(target.preview(collector, position)).value();
        assertNotNull(ref);
        assertEquals(ref, await(target.confirm(collector, ref)).value());
        target.watch(collector, ref, notices::add);
        return ref;
    }

    private MachineRef machine(int x, String type, UUID ownerId) {
        return new MachineRef(new FoliaBlockPosition(worldId, x, 64, 3), new NamespacedKey("teaneko", type),
                UUID.randomUUID(), ownerId);
    }

    private Transfer.Offer offer(StackSample sample, int amount) {
        return new Transfer.Offer(planter, 1, sample, amount);
    }

    private Block coverAt(int x, int z) {
        var cover = mock(Block.class);
        when(cover.getWorld()).thenReturn(world);
        when(cover.getX()).thenReturn(x);
        when(cover.getY()).thenReturn(65);
        when(cover.getZ()).thenReturn(z);
        when(cover.getType()).thenReturn(Material.STONE);
        return cover;
    }

    private Block pistonAt(int x, int z) {
        var piston = coverAt(x, z);
        var data = mock(Piston.class);
        when(data.getFacing()).thenReturn(BlockFace.EAST);
        when(piston.getType()).thenReturn(Material.STICKY_PISTON);
        when(piston.getBlockData()).thenReturn(data);
        return piston;
    }

    private BlockPlaceEvent partnerPlacement() {
        var partner = mock(Block.class);
        when(partner.getWorld()).thenReturn(world);
        when(partner.getX()).thenReturn(15);
        when(partner.getY()).thenReturn(64);
        when(partner.getZ()).thenReturn(3);
        when(partner.getType()).thenReturn(Material.CHEST);
        var shape = mock(org.bukkit.block.data.type.Chest.class);
        when(shape.getFacing()).thenReturn(BlockFace.NORTH);
        when(shape.getType()).thenReturn(Type.LEFT);
        when(partner.getBlockData()).thenReturn(shape);
        var place = mock(BlockPlaceEvent.class);
        when(place.canBuild()).thenReturn(true);
        when(place.getBlockPlaced()).thenReturn(partner);
        return place;
    }

    private Chunk chunk() {
        var chunk = mock(Chunk.class);
        when(chunk.getWorld()).thenReturn(world);
        when(chunk.getX()).thenReturn(1);
        return chunk;
    }

    private void install(Container container) {
        var data = mock(PersistentDataContainer.class);
        when(data.has(any(NamespacedKey.class))).thenAnswer(call -> values.containsKey(call.getArgument(0)));
        when(data.get(any(), any())).thenAnswer(call -> values.get(call.getArgument(0)));
        doAnswer(call -> values.put(call.getArgument(0), call.getArgument(2))).when(data).set(any(), any(), any());
        doAnswer(call -> values.remove(call.getArgument(0))).when(data).remove(any(NamespacedKey.class));
        when(container.getPersistentDataContainer()).thenReturn(data);
        when(container.update(false, false)).thenReturn(true);
        when(block.getState(false)).thenReturn(container);
    }

    /** 两类样品模拟同载体不同组件，并使数量变更作用于当前物品。 */
    private static ItemStack stack(boolean custom, int initial) {
        var stack = mock(ItemStack.class);
        var count = new AtomicInteger(initial);
        when(stack.hasItemMeta()).thenReturn(custom);
        when(stack.getAmount()).thenAnswer(call -> count.get());
        doAnswer(call -> {
            count.set(call.getArgument(0));
            return null;
        }).when(stack).setAmount(anyInt());
        when(stack.getMaxStackSize()).thenReturn(64);
        when(stack.isSimilar(any(ItemStack.class))).thenAnswer(call ->
                call.getArgument(0, ItemStack.class).hasItemMeta() == custom);
        when(stack.asQuantity(anyInt())).thenAnswer(call -> stack(custom, call.getArgument(0)));
        when(stack.clone()).thenAnswer(call -> stack(custom, count.get()));
        return stack;
    }

    private static <T> T await(CompletionStage<T> stage) throws Exception {
        return stage.toCompletableFuture().get(2, TimeUnit.SECONDS);
    }
}
