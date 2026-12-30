package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryChanges;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropPedigree;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.breeding.CropSamples.Result;
import static org.zexnocs.teaneko.mc.feature.breeding.CropTestData.LABELS;

/**
 * 使用真实的区块字段、品系与种袋，核对定收前后的邻架接粉、正式保存与唯一交付。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.13.0
 * @version MC-1.13.0
 */
class CropSamplesTest {
    private final CropBreeding breeding = spy(CropTestData.breeding());
    private final FoliaBlockService blocks = mock(FoliaBlockService.class);
    private final FoliaBlockPersistence saves = mock(FoliaBlockPersistence.class);
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final IFoliaPlayerExchange exchange = mock(IFoliaPlayerExchange.class);
    private final FoliaPlayerDirectory players = mock(FoliaPlayerDirectory.class);
    private final FoliaStorageService storage = mock(FoliaStorageService.class);
    private final CropVisuals visuals = mock(CropVisuals.class);
    private final ILogger logger = mock(ILogger.class);
    private final CropField field = new CropField(blocks, breeding, visuals, logger, exchange, execution);
    private final FoliaItemService items = new FoliaItemService(() -> List.of(new CropSampleItem(LABELS),
            PlanterCropFixture.HARVESTS.get(NekoCrops.CAT_TAIL_EAR),
            PlanterCropFixture.ITEMS.stream().filter(item -> item.key().equals(NekoCrops.CAT_TAIL))
                    .findFirst().orElseThrow()));
    private final CropSamples samples = new CropSamples(field, breeding, blocks, saves, players, storage, exchange,
            items, LABELS, logger);
    private final Player player = mock(Player.class);
    private final FoliaBlockInstance instance = new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(),
            Material.FARMLAND);
    private final FoliaBlockInstance receiver = new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(),
            Material.FARMLAND);
    private final Map<UUID, String> receipts = new HashMap<>();
    private final CropStrain strain = breeding.species(NekoCrops.CAT_TAIL).initial();
    private final CropStrain seed = new CropStrain(NekoCrops.CAT_TAIL, 3, 171, 12, 16, 18, Map.of("spring", 2));
    private final CompletableFuture<Boolean> checkpoint = new CompletableFuture<>();
    private FoliaChunkDataFixture region;
    private MockedStatic<ItemStack> factory;
    private Block soil;
    private Block neighbor;
    private CropFieldState shown;
    private FoliaBlockPosition position;

    @BeforeAll
    static void registries() {
        FoliaMenuTypeFixture.initialize();
        for (var material : List.of(Material.PAPER, Material.CLOCK, Material.TORCHFLOWER_SEEDS, Material.SUGAR,
                Material.WHEAT)) {
            doReturn(mock(ItemType.class)).when(Registry.ITEM).get(material.getKey());
        }
    }

    @BeforeEach
    void prepare() {
        region = new FoliaChunkDataFixture(0, 0);
        var world = region.chunk.getWorld();
        soil = region.block(5, 65, 5, Material.FARMLAND);
        position = FoliaBlockPosition.capture(soil);
        var air = region.block(5, 66, 5, Material.AIR);
        when(soil.getRelative(BlockFace.UP)).thenReturn(air);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(air);
        when(world.getBlockAt(5, 65, 5)).thenReturn(soil);
        when(blocks.find(soil)).thenReturn(Optional.of(instance));
        when(blocks.wakeAfter(any(), any(), anyLong())).thenReturn(completedFuture(null));
        when(execution.runAtBlock(any(FoliaBlockPosition.class), any())).thenAnswer(call -> {
            FoliaBlockPosition target = call.getArgument(0);
            Consumer<Block> action = call.getArgument(1);
            action.accept(world.getBlockAt(target.x(), target.y(), target.z()));
            return completedFuture(null);
        });
        when(player.getWorld()).thenReturn(world);
        when(player.getEyeLocation()).thenReturn(new Location(world, 5.5, 67, 5.5));
        var reach = mock(AttributeInstance.class);
        when(reach.getValue()).thenReturn(4.5);
        when(player.getAttribute(any())).thenReturn(reach);
        when(player.isValid()).thenReturn(true);
        when(player.isOnline()).thenReturn(true);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(players.referenceOf(player)).thenReturn(new FoliaOnlinePlayerRef(UUID.randomUUID(), "甲", UUID.randomUUID()));
        var stacks = new FoliaItemStackFixture();
        factory = mockStatic(ItemStack.class);
        factory.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
        var plugin = mock(JavaPlugin.class);
        when(plugin.namespace()).thenReturn("teanekomc");
        items.initialize(plugin);
        when(storage.available()).thenReturn(true);
        samples.initialize(plugin);
        when(exchange.ready()).thenReturn(true);
        when(exchange.committed(any())).thenAnswer(call -> Optional.ofNullable(receipts.get(call.getArgument(0))));
        when(saves.checkpoint(eq(position), eq(instance), eq(CropField.HARVEST), anyString(), isNull(), isNull()))
                .thenReturn(checkpoint);
        var first = new CropParent(0, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), 1);
        var second = new CropParent(8, breeding.starter(Material.DANDELION).orElseThrow(), 1);
        var birth = new CropPedigree(first, second, 4.5, 3.5, 3, strain);
        var plant = new CropPlant(UUID.randomUUID(), strain, 2, birth, strain.growthMillis(), 0, 2, 0, 0, strain);
        field.place(soil, instance, CropFieldState.empty(0).planted(plant.stopped()), 0);
        shown = field.read(soil, instance);
    }

    @AfterEach
    void close() {
        samples.close();
        field.close();
        items.close();
        breeding.close();
        if (factory != null) {
            factory.close();
        }
        region.close();
    }

    /** 原株在邻架西侧，另两株在东侧和东北侧。只固定检测成功与序号，亲本与时刻仍由田间结算决定。 */
    private CropFieldState waitingRack(boolean thirdParent) {
        var world = soil.getWorld();
        var birth = shown.plant().pedigree();
        for (var parent : thirdParent ? List.of(birth.first(), birth.second()) : List.of(birth.first())) {
            int z = parent == birth.first() ? 5 : 4;
            var block = region.block(7, 65, z, Material.FARMLAND);
            var identity = new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(), Material.FARMLAND);
            when(world.getBlockAt(7, 65, z)).thenReturn(block);
            when(blocks.find(block)).thenReturn(Optional.of(identity));
            var plant = CropPlant.start(breeding.species(parent.strain().species()), parent.strain(), 0, null);
            field.place(block, identity, CropFieldState.empty(0).planted(plant.stopped()), 0);
        }
        neighbor = region.block(6, 65, 5, Material.FARMLAND);
        when(world.getBlockAt(6, 65, 5)).thenReturn(neighbor);
        when(blocks.find(neighbor)).thenReturn(Optional.of(receiver));
        doAnswer(call -> {
            List<CropParent> parents = call.getArgument(0);
            assertEquals(2, parents.size());
            var pair = new CropPedigree(parents.getFirst(), parents.getLast(), 4.5, 3.5, 3, strain);
            return new CropBreeding.Offspring(strain, pair, 1);
        }).when(breeding).detect(anyList(), anyLong(), any(), any());
        long start = 1_000_000;
        field.place(neighbor, receiver, CropFieldState.rack(start), start);
        var waiting = field.current(neighbor, receiver, start);
        assertTrue(waiting.pollenDue() > start);
        return waiting;
    }

    /** 用同区块内指定植株和固定定收时刻，避免回读、重启和交付依赖实际运行速度。 */
    private CropLot freezeAt(Block source, long at) {
        var identity = blocks.find(source).orElseThrow();
        var plot = field.read(source, identity);
        var config = breeding.snapshot().config();
        var birth = plot.plant().pedigree();
        var type = config.species().get(strain.species());
        var basis = new CropLot.Basis(config.release(), config.channel(), config.rulesSha256(), type.tier(),
                config.species().get(birth.first().strain().species()).pollen(),
                config.species().get(birth.second().strain().species()).pollen(), type.target());
        var lot = new CropLot(UUID.randomUUID(), identity.instanceId(), at, 0, false,
                new CropHarvest(1, 1, List.of()), Map.of(seed, 1), basis, false);
        field.freeze(source, identity, new CropFieldState(plot.supported(), plot.emptySince(), -1, -1,
                plot.plant(), lot));
        return lot;
    }

    /** 双亲记录可核、同品系但植株标识不同的第二株，既能定收也能按普通收获离田。 */
    private void placeParent(Block block, FoliaBlockInstance identity) {
        var second = new CropPlant(UUID.randomUUID(), strain, 2, shown.plant().pedigree(), strain.growthMillis(),
                0, 2, 0, 0, strain).stopped();
        field.place(block, identity, CropFieldState.empty(0).planted(second), 0);
    }

    /** 每一组都有同实例回读、原田先载、邻架先载。零表示没有第四株。 */
    private static Stream<Arguments> pollenDeadlines() {
        var cases = Stream.<Arguments>builder();
        for (int maturity : List.of(2, 7, 10, 11, 0)) {
            for (boolean ordinary : List.of(false, true)) {
                cases.add(Arguments.of(maturity, ordinary, false, false));
                cases.add(Arguments.of(maturity, ordinary, true, false));
                cases.add(Arguments.of(maturity, ordinary, true, true));
            }
        }
        return cases.build();
    }

    /** 同块西、东两株在第 3 秒先后离田。东北株始终成熟，正北株可早于两次离田或其后才成熟。 */
    @ParameterizedTest
    @MethodSource("pollenDeadlines")
    void doubleFixKeepsTheDeadlineOnlyWithContinuousPollen(int matureSeconds, boolean ordinary,
                                                          boolean restart, boolean rackFirst) {
        var waiting = waitingRack(true);
        long start = waiting.pollenSince();
        assertEquals(start + 10_000, waiting.pollenDue());
        var world = soil.getWorld();
        var east = world.getBlockAt(7, 65, 5);
        var eastId = blocks.find(east).orElseThrow();
        placeParent(east, eastId);
        long mature = start + matureSeconds * 1_000L;
        if (matureSeconds > 0) {
            var north = region.block(6, 65, 4, Material.FARMLAND);
            var northId = new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(), Material.FARMLAND);
            when(world.getBlockAt(6, 65, 4)).thenReturn(north);
            when(blocks.find(north)).thenReturn(Optional.of(northId));
            var wheat = shown.plant().pedigree().first().strain();
            var replacement = CropPlant.start(breeding.species(wheat.species()), wheat,
                    mature - wheat.growthMillis(), null);
            field.place(north, northId, CropFieldState.empty(0).planted(replacement), 0);
        }

        var first = rackFirst ? east : soil;
        var next = rackFirst ? soil : east;
        var firstId = blocks.find(first).orElseThrow();
        var nextId = blocks.find(next).orElseThrow();
        long at = start + 3_000;
        var a = freezeAt(first, at);
        CropLot b = null;
        if (ordinary) {
            field.change(next, nextId, field.read(next, nextId), CropFieldState.empty(at),
                    new FoliaInventoryChanges(), at);
        } else {
            b = freezeAt(next, at);
            assertFalse(field.read(next, nextId).harvest().published());
        }
        assertFalse(field.read(first, firstId).harvest().published());
        long wake = start + 11_000;
        if (restart) {
            // 销毁原实例的发布表和离田队列，下面只读区块里的指针、定收原文、空架和邻株。
            field.close();
        } else {
            // 由下方固定时刻驱动重排的唤醒，避免用现实系统时间提前结算。
            var target = FoliaBlockPosition.capture(neighbor);
            when(execution.runAtBlock(eq(target), any())).thenReturn(completedFuture(null));
            field.current(neighbor, receiver, wake);
            verify(breeding, never()).detect(anyList(), anyLong(), any(), any());
            field.published(FoliaBlockPosition.capture(first), a.id());
            if (b != null) {
                field.current(neighbor, receiver, wake);
                verify(breeding, never()).detect(anyList(), anyLong(), any(), any());
                field.published(FoliaBlockPosition.capture(next), b.id());
            }
        }

        try (var active = restart ? new CropField(blocks, breeding, visuals, logger, exchange, execution) : field) {
            if (restart && !rackFirst) {
                active.settle(first, firstId, active.read(first, firstId), wake, CropField.Update.RESTORE);
                active.settle(next, nextId, active.read(next, nextId), wake, CropField.Update.RESTORE);
            }
            var moment = active.settle(neighbor, receiver, active.read(neighbor, receiver), wake,
                    restart ? CropField.Update.RESTORE : CropField.Update.WAKE);
            if (rackFirst) {
                active.settle(first, firstId, active.read(first, firstId), wake, CropField.Update.RESTORE);
                active.settle(next, nextId, active.read(next, nextId), wake, CropField.Update.RESTORE);
            }
            var restored = active.read(first, firstId).harvest();
            assertTrue(restored.published());
            assertEquals(a.id(), restored.id());
            if (b == null) {
                assertNull(active.read(next, nextId).plant());
            } else {
                var other = active.read(next, nextId).harvest();
                assertTrue(other.published());
                assertEquals(b.id(), other.id());
            }
            if (matureSeconds == 0) {
                assertNull(moment.plant());
                assertEquals(-1, moment.pollenDue());
                verify(breeding, never()).detect(anyList(), anyLong(), any(), any());
                return;
            }
            long expected = matureSeconds == 2 ? start + 10_000 : mature + 10_000;
            if (expected > wake) {
                assertNull(moment.plant(), "第 3 秒断粉，不能在原第 10 秒检测");
                verify(breeding, never()).detect(anyList(), anyLong(), any(), any());
                assertEquals(mature, moment.pollenSince());
                assertEquals(expected, moment.pollenDue());
                moment = active.current(neighbor, receiver, expected);
            }
            var child = moment.plant();
            assertNotNull(child);
            assertEquals(expected, child.plantedAt());
            assertEquals(Set.of(1, 2), Set.of(child.pedigree().first().slot(), child.pedigree().second().slot()));
            verify(breeding).detect(anyList(), eq(1L), any(), any());
        }
    }

    @Test
    void unreadableNeighborChunkCannotProveThatPollenStopped() {
        var world = soil.getWorld();
        var west = region.block(5, 65, 15, Material.FARMLAND);
        var east = region.block(7, 65, 15, Material.FARMLAND);
        var north = region.block(6, 65, 14, Material.FARMLAND);
        for (var parent : List.of(west, east, north)) {
            var identity = new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(), Material.FARMLAND);
            int x = parent.getX();
            int z = parent.getZ();
            when(world.getBlockAt(x, 65, z)).thenReturn(parent);
            when(blocks.find(parent)).thenReturn(Optional.of(identity));
            placeParent(parent, identity);
        }
        var rack = region.block(6, 65, 15, Material.FARMLAND);
        when(world.getBlockAt(6, 65, 15)).thenReturn(rack);
        when(blocks.find(rack)).thenReturn(Optional.of(receiver));
        long start = 1_000_000;
        field.place(rack, receiver, CropFieldState.rack(start), start);
        var waiting = field.current(rack, receiver, start);
        assertEquals(start + 10_000, waiting.pollenDue());
        var a = freezeAt(west, start + 3_000);
        var b = freezeAt(east, start + 3_000);
        assertEquals(waiting, field.read(rack, receiver));
        field.published(FoliaBlockPosition.capture(west), a.id());
        field.published(FoliaBlockPosition.capture(east), b.id());
        assertEquals(waiting, field.read(rack, receiver));
        verify(breeding, never()).detect(anyList(), anyLong(), any(), any());
        verify(world, never()).getBlockAt(anyInt(), anyInt(), eq(16));
        // 南侧区块恢复可读，确认三个邻位均为空，这时才有充分依据停表。
        when(Bukkit.isOwnedByCurrentRegion(world, 0, 1)).thenReturn(true);
        when(world.isChunkLoaded(0, 1)).thenReturn(true);
        var stopped = field.current(rack, receiver, start + 11_000);
        assertEquals(-1, stopped.pollenDue());
        verify(breeding, never()).detect(anyList(), anyLong(), any(), any());
    }

    /** 拆架未成交仍要保住原接粉窗口。只有相邻空架会因本株离田丢失时限依据。 */
    @ParameterizedTest
    @CsvSource({"6,false,BUSY", "8,false,OK", "6,true,OK"})
    void onlyPendingRemovalOfAnAdjacentEmptyRackBlocksFix(int x, boolean occupied, Result expected)
            throws Exception {
        var world = soil.getWorld();
        if (x == 6 && !occupied) {
            waitingRack(false);
        } else {
            neighbor = region.block(x, 65, 5, Material.FARMLAND);
            when(world.getBlockAt(x, 65, 5)).thenReturn(neighbor);
            when(blocks.find(neighbor)).thenReturn(Optional.of(receiver));
            var rack = CropFieldState.rack(0);
            if (occupied) {
                placeParent(neighbor, receiver);
                rack = rack.planted(field.read(neighbor, receiver).plant());
            }
            field.place(neighbor, receiver, rack, 0);
        }
        var upper = region.block(x, 66, 5, Material.LIGHT);
        var rack = new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.LIGHT);
        when(neighbor.getRelative(BlockFace.UP)).thenReturn(upper);
        when(world.getBlockAt(x, 66, 5)).thenReturn(upper);
        when(blocks.find(upper)).thenReturn(Optional.of(rack));
        var ticket = CropRackTicket.create(neighbor, receiver, rack, UUID.randomUUID(), "minecraft:air",
                -1, ItemStack.of(Material.OAK_FENCE_GATE), -1, null, false,
                field.state.read(neighbor, receiver).orElseThrow());
        CropRackTicket.MARKER.write(region.chunk, ticket.position(), ticket.payload());
        var before = field.state.read(soil, instance).orElseThrow();
        checkpoint.complete(true);
        var fixed = samples.fix(player, soil, instance, shown, breeding.snapshot(),
                new CropHarvest(1, 1, List.of()), Map.of(seed, 1), 0, false);
        assertEquals(expected, fixed.toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertArrayEquals(ticket.before(), field.state.read(neighbor, receiver).orElseThrow());
        if (expected == Result.BUSY) {
            verifyNoInteractions(saves);
            assertArrayEquals(before, field.state.read(soil, instance).orElseThrow());
            assertTrue(CropField.HARVEST.read(region.chunk, position).isEmpty());
        }
    }

    @Test
    void rejectedFixKeepsBothParentsAndSuccessfulFixSettlesTheOverdueCheck() throws Exception {
        var waiting = waitingRack(false);
        var invalid = new CropStrain(NekoCrops.CAT_TAIL, 0, 176, 5, 4, 3, Map.of());
        assertThrows(IllegalArgumentException.class, () -> samples.fix(player, soil, instance, shown,
                breeding.snapshot(), new CropHarvest(1, 1, List.of()), Map.of(invalid, 1), 0, false));
        assertEquals(shown, field.read(soil, instance));
        assertTrue(CropField.HARVEST.read(region.chunk, position).isEmpty());
        assertEquals(waiting, field.read(neighbor, receiver));
        assertEquals(Set.of(3, 5), field.neighbors(neighbor, waiting.pollenDue()).keySet());

        var fixed = samples.fix(player, soil, instance, shown, breeding.snapshot(),
                new CropHarvest(1, 1, List.of()), Map.of(seed, 1), 0, false);
        checkpoint.complete(true);
        assertEquals(Result.OK, fixed.toCompletableFuture().get(2, TimeUnit.SECONDS));
        var child = field.read(neighbor, receiver).plant();
        assertNotNull(child);
        assertEquals(waiting.pollenDue(), child.plantedAt());
        assertEquals(Set.of(3, 5), Set.of(child.pedigree().first().slot(), child.pedigree().second().slot()));
        assertEquals(Set.of(5), field.neighbors(neighbor, System.currentTimeMillis()).keySet());
    }

    @Test
    void verificationDefersTheNextCheckAndOnlyTheTwoRemainingParentsContribute() {
        var waiting = waitingRack(true);
        var lot = freezeAt(soil, waiting.pollenDue() - 1);
        long late = waiting.pollenDue() + 60_000;
        field.settle(neighbor, receiver, field.read(neighbor, receiver), late, CropField.Update.WAKE);
        verify(breeding, never()).detect(anyList(), anyLong(), any(), any());
        field.published(position, lot.id());
        var child = field.read(neighbor, receiver).plant();
        assertNotNull(child);
        assertEquals(waiting.pollenDue(), child.plantedAt());
        assertEquals(Set.of(2, 5), Set.of(child.pedigree().first().slot(), child.pedigree().second().slot()));
    }

    @ParameterizedTest
    @CsvSource({"false, 0", "false, 1", "true, 0", "true, 1"})
    void secondRemovalDuringReadbackPreservesTheAlreadyDuePair(boolean alsoFixed, int afterDue) {
        var waiting = waitingRack(true);
        long due = waiting.pollenDue();
        var world = soil.getWorld();
        var east = world.getBlockAt(7, 65, 5);
        var identity = blocks.find(east).orElseThrow();
        if (alsoFixed) {
            placeParent(east, identity);
        }
        var lot = freezeAt(soil, due - 1);
        var air = soil.getRelative(BlockFace.UP);
        when(world.getBlockAt(5, 65, 5)).thenReturn(air);
        CropLot other = null;
        if (alsoFixed) {
            other = freezeAt(east, due + afterDue);
        } else {
            field.change(east, identity, field.read(east, identity), CropFieldState.empty(due + afterDue),
                    new FoliaInventoryChanges(), due + afterDue);
        }
        verify(breeding, never()).detect(anyList(), anyLong(), any(), any());
        assertNull(field.read(neighbor, receiver).plant());
        field.published(position, lot.id());
        if (other != null) {
            verify(breeding, never()).detect(anyList(), anyLong(), any(), any());
            field.published(FoliaBlockPosition.capture(east), other.id());
        }
        var child = field.read(neighbor, receiver).plant();
        assertNotNull(child);
        assertEquals(due, child.plantedAt());
        assertEquals(Set.of(2, 5), Set.of(child.pedigree().first().slot(), child.pedigree().second().slot()));
        verify(breeding).detect(anyList(), eq(1L), any(), any());
    }

    @Test
    void olderRackCannotUseTheReplacementParentBeforeItMatures() {
        var waiting = waitingRack(true);
        var world = soil.getWorld();
        var air = soil.getRelative(BlockFace.UP);
        when(world.getBlockAt(6, 65, 5)).thenReturn(air);
        var lot = freezeAt(soil, waiting.pollenDue() - 1);
        field.published(position, lot.id());
        when(world.getBlockAt(6, 65, 5)).thenReturn(neighbor);

        var replacement = world.getBlockAt(7, 65, 4);
        var identity = blocks.find(replacement).orElseThrow();
        var other = shown.plant().pedigree().second().strain();
        long mature = waiting.pollenDue() + 500;
        var plant = CropPlant.start(breeding.species(other.species()), other, mature - other.growthMillis(), null);
        field.place(replacement, identity, CropFieldState.empty(0).planted(plant.stopped()), 0);
        var recovered = field.settle(neighbor, receiver, field.read(neighbor, receiver),
                mature + 1, CropField.Update.RESTORE);
        verify(breeding, never()).detect(anyList(), anyLong(), any(), any());
        assertNull(recovered.plant());
        assertEquals(mature, recovered.pollenSince());
    }

    @Test
    void waitingFireWheatKeepsItsCompanionEffectButCannotSupplyPollen() throws Exception {
        var fire = breeding.species(NekoCrops.FIRE_SEED).initial();
        var parents = shown.plant().pedigree();
        var birth = new CropPedigree(parents.first(), parents.second(), 4.5, 3.5, 3, fire);
        var plant = new CropPlant(UUID.randomUUID(), fire, 2, birth, fire.growthMillis(), 0, 2, 0, 0, fire);
        field.place(soil, instance, CropFieldState.empty(0).planted(plant.stopped()), 0);
        var adjacent = region.block(6, 65, 5, Material.FARMLAND);
        long now = System.currentTimeMillis();
        assertTrue(field.hasCompanion(adjacent, now));
        assertEquals(Set.of(3), field.neighbors(adjacent, now).keySet());
        var fixed = samples.fix(player, soil, instance, field.read(soil, instance), breeding.snapshot(),
                new CropHarvest(1, 0, List.of()), Map.of(), 0, false);
        checkpoint.complete(true);
        assertEquals(Result.OK, fixed.toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertTrue(field.hasCompanion(adjacent, now));
        assertTrue(field.neighbors(adjacent, now).isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"true,false", "false,false", "true,true", "false,true"})
    void pendingParentNeverReturnsToTheRackOnReloadOrLateDelivery(boolean rackFirst, boolean paidBeforeRestart)
            throws Exception {
        mountRack();
        var waiting = waitingRack(false);
        var lot = freezeAt(soil, waiting.pollenDue() - 1);
        assertEquals(Result.BUSY, collect(lot.id(), null, false));
        field.published(position, lot.id());
        when(exchange.exchange(eq(player), any(), eq(lot.id()), anyString(), eq(-1), isNull(), anyList(), any()))
                .thenReturn(completedFuture(IFoliaPlayerExchange.Outcome.FULL))
                .thenAnswer(call -> {
                    assertNull(receipts.putIfAbsent(lot.id(), call.getArgument(3)));
                    return completedFuture(IFoliaPlayerExchange.Outcome.COMMITTED);
                });
        assertEquals(Result.FULL, collect(lot.id(), null, false));
        var pending = field.read(soil, instance);
        assertEquals(lot.id(), pending.harvest().id());
        assertEquals(shown.plant(), pending.plant());
        assertEquals(-1, field.read(neighbor, receiver).pollenSince());
        if (paidBeforeRestart) {
            // 账本已经成交，模拟持区清株回调尚未执行就停服。
            when(execution.runAtBlock(eq(position), any())).thenReturn(completedFuture(null));
            assertEquals(Result.OK, collect(lot.id(), null, false));
            assertEquals(pending, field.read(soil, instance));
        }

        long late = System.currentTimeMillis();
        try (var loaded = new CropField(blocks, breeding, visuals, logger, exchange, execution)) {
            if (rackFirst) {
                loaded.settle(neighbor, receiver, loaded.read(neighbor, receiver), late, CropField.Update.RESTORE);
            }
            loaded.settle(soil, instance, loaded.read(soil, instance), late, CropField.Update.RESTORE);
            if (!rackFirst) {
                loaded.settle(neighbor, receiver, loaded.read(neighbor, receiver), late, CropField.Update.RESTORE);
            }
            assertEquals(Set.of(5), loaded.neighbors(neighbor, late).keySet());
            assertEquals(-1, loaded.read(neighbor, receiver).pollenDue());
            if (!paidBeforeRestart) {
                assertEquals(pending, loaded.read(soil, instance));
                var resumed = new CropSamples(loaded, breeding, blocks, saves, players, storage, exchange,
                        items, LABELS, logger);
                try {
                    resumed.initialize(mock(JavaPlugin.class));
                    assertEquals(Result.OK, resumed.collect(player, soil, instance, lot.id(), null, false)
                            .toCompletableFuture().get(2, TimeUnit.SECONDS));
                } finally {
                    resumed.close();
                }
            }
            var cleared = loaded.read(soil, instance);
            assertTrue(cleared.supported());
            assertNull(cleared.plant());
            assertNull(loaded.read(neighbor, receiver).plant());
        }
        verify(breeding, never()).detect(anyList(), anyLong(), any(), any());
    }

    private Block mountRack() {
        var rack = soil.getRelative(BlockFace.UP);
        when(rack.getType()).thenReturn(Material.LIGHT);
        when(rack.getRelative(BlockFace.DOWN)).thenReturn(soil);
        when(blocks.find(rack)).thenReturn(Optional.of(new FoliaBlockInstance(NekoCrops.RACK,
                UUID.randomUUID(), Material.LIGHT)));
        field.place(soil, instance, CropFieldState.rack(0).planted(shown.plant()), 0);
        shown = field.read(soil, instance);
        return rack;
    }

    @Test
    void unloadBeforeSaveRechecksTheSameBatchAndGuardsBothBlocks() throws Exception {
        var rack = mountRack();
        var result = new CropHarvest(1, 1, List.of());
        var first = samples.fix(player, soil, instance, shown, breeding.snapshot(), result, Map.of(seed, 1), 4, false);
        var lot = field.read(soil, instance).harvest();
        assertFalse(lot.published());
        assertEquals(Result.BUSY, collect(lot.id(), seed, true));
        assertEquals(Result.CHANGED, samples.fix(player, soil, instance, shown, breeding.snapshot(), result,
                Map.of(seed, 1), 7, false).toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertThrows(IllegalStateException.class, () -> field.dismount(soil, instance, System.currentTimeMillis()));
        var events = new CropEvents.Handler(items, blocks, mock(BreedingField.class), field, execution, logger,
                breeding, LABELS, Set.of());
        for (var block : List.of(soil, rack)) {
            var event = new BlockBreakEvent(block, player);
            events.breakSoil(event);
            assertTrue(event.isCancelled());
        }
        String original = CropField.HARVEST.read(region.chunk, position).orElseThrow();
        checkpoint.complete(false);
        assertEquals(Result.BUSY, first.toCompletableFuture().get(2, TimeUnit.SECONDS));
        var retry = new CompletableFuture<Boolean>();
        when(saves.checkpoint(position, instance, CropField.HARVEST, original, null, null)).thenReturn(retry);
        field.settle(soil, instance, field.read(soil, instance), System.currentTimeMillis(), CropField.Update.RESTORE);
        assertEquals(Result.BUSY, collect(lot.id(), seed, true));
        retry.complete(true);
        assertEquals(Result.LAST, collect(lot.id(), seed, false));
        assertEquals(original, CropField.HARVEST.read(region.chunk, position).orElseThrow());
        verify(saves, times(2)).checkpoint(position, instance, CropField.HARVEST, original, null, null);
        verify(exchange, never()).exchange(any(), any(), any(), any(), anyInt(), any(), anyList(), any());
    }

    @Test
    void mixedBatchSurvivesFullBagAndColdRestartBetweenReceiptAndClearing() throws Exception {
        var groups = new LinkedHashMap<CropStrain, Integer>();
        groups.put(strain, 1);
        groups.put(seed, 2);
        var harvest = new CropHarvest(2, 3, List.of(Material.SUGAR));
        checkpoint.complete(true);
        assertEquals(Result.OK, samples.fix(player, soil, instance, shown, breeding.snapshot(), harvest, groups,
                18_100, true).toCompletableFuture().get(2, TimeUnit.SECONDS));
        var lot = field.read(soil, instance).harvest();
        var config = breeding.snapshot().config();
        var birth = shown.plant().pedigree();
        assertEquals(config.rulesSha256(), lot.rules().sha256());
        assertEquals(config.species().get(birth.first().strain().species()).pollen(), lot.rules().first());
        assertEquals(config.species().get(birth.second().strain().species()).pollen(), lot.rules().second());
        assertEquals(config.species().get(strain.species()).target(), lot.rules().target());
        assertEquals(harvest, lot.result());
        var original = CropField.HARVEST.read(region.chunk, position).orElseThrow();
        when(exchange.exchange(eq(player), any(), eq(lot.id()), anyString(), eq(-1), isNull(), anyList(), any()))
                .thenReturn(completedFuture(IFoliaPlayerExchange.Outcome.FULL))
                .thenAnswer(call -> {
                    Predicate<Player> authorize = call.getArgument(7);
                    assertTrue(authorize.test(player));
                    when(player.getGameMode()).thenReturn(GameMode.SPECTATOR);
                    assertFalse(authorize.test(player));
                    return completedFuture(IFoliaPlayerExchange.Outcome.REJECTED);
                }).thenAnswer(call -> {
                    List<ItemStack> outputs = call.getArgument(6);
                    assertEquals(5, outputs.size());
                    assertEquals(strain, ICropSeedItem.read(outputs.get(0), NekoCrops.CAT_TAIL, breeding));
                    assertEquals(seed, ICropSeedItem.read(outputs.get(1), NekoCrops.CAT_TAIL, breeding));
                    assertEquals(lot.id(), CropSampleItem.id(items, outputs.get(2)));
                    assertEquals(Material.SUGAR, outputs.get(3).getType());
                    assertEquals(NekoCrops.CAT_TAIL_EAR, items.keyOf(outputs.get(4)).orElseThrow());
                    assertEquals(List.of(1, 1, 1, 1, 2), outputs.stream().map(ItemStack::getAmount).toList());
                    assertEquals(CropData.receipt(original, 2), call.getArgument(3, String.class));
                    assertNull(receipts.putIfAbsent(lot.id(), call.getArgument(3)));
                    return completedFuture(IFoliaPlayerExchange.Outcome.COMMITTED);
                });
        assertEquals(Result.FULL, collect(lot.id(), strain, false));
        assertEquals(Result.CHANGED, collect(lot.id(), seed, false));
        assertEquals(lot, field.read(soil, instance).harvest());
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(execution.runAtBlock(eq(position), any())).thenReturn(completedFuture(null));
        assertEquals(Result.OK, collect(lot.id(), seed, false));
        assertEquals(seed, samples.lookup(lot.id()).seed());
        assertEquals(original, CropField.HARVEST.read(region.chunk, position).orElseThrow());

        // 成交后清田回调未执行。先载入原区块，再开放账本，必须补清原田及展示，不能再交付。
        try (var loaded = new CropField(blocks, breeding, visuals, logger, exchange, execution)) {
            var restored = new CompletableFuture<Void>();
            when(exchange.ready()).thenReturn(false);
            when(exchange.restored()).thenReturn(restored);
            var receipt = receipts.remove(lot.id());
            var saved = loaded.read(soil, instance);
            assertEquals(lot, saved.harvest());
            loaded.settle(soil, instance, saved, System.currentTimeMillis(), CropField.Update.RESTORE);
            when(execution.runAtBlock(eq(position), any())).thenAnswer(call -> {
                Consumer<Block> action = call.getArgument(1);
                action.accept(soil);
                return completedFuture(null);
            });
            receipts.put(lot.id(), receipt);
            when(exchange.ready()).thenReturn(true);
            restored.complete(null);
            assertTrue(CropField.HARVEST.read(region.chunk, position).isEmpty());
            var cleared = loaded.read(soil, instance);
            assertNull(cleared.plant());
            verify(visuals).render(eq(soil), eq(instance), eq(cleared), anyLong(), eq(false));
            assertEquals(Result.CHANGED, collect(lot.id(), seed, false));
        }
    }

    @Test
    void onlyOrdinaryProductsAreDeliveredWhenNoGrainsWereHarvested() throws Exception {
        checkpoint.complete(true);
        assertEquals(Result.OK, samples.fix(player, soil, instance, shown, breeding.snapshot(),
                new CropHarvest(2, 0, List.of()), Map.of(), 0, false).toCompletableFuture().get(2, TimeUnit.SECONDS));
        var lot = field.read(soil, instance).harvest();
        assertEquals(Result.CHANGED, collect(lot.id(), seed, false));
        var encoded = CropField.HARVEST.read(region.chunk, position).orElseThrow();
        when(execution.runAtBlock(eq(position), any())).thenReturn(completedFuture(null));
        when(exchange.exchange(eq(player), any(), eq(lot.id()), eq(CropData.receipt(encoded, 0)),
                eq(-1), isNull(), anyList(), any())).thenAnswer(call -> {
                    List<ItemStack> products = call.getArgument(6);
                    assertEquals(1, products.size());
                    assertEquals(2, products.getFirst().getAmount());
                    assertEquals(NekoCrops.CAT_TAIL_EAR, items.keyOf(products.getFirst()).orElseThrow());
                    receipts.put(lot.id(), call.getArgument(3));
                    return completedFuture(IFoliaPlayerExchange.Outcome.COMMITTED);
                });
        assertEquals(Result.OK, collect(lot.id(), null, false));
        assertNull(samples.lookup(lot.id()));
        assertEquals(Result.CHANGED, collect(lot.id(), null, false));
    }

    private Result collect(UUID id, @Nullable CropStrain choice, boolean confirmed) throws Exception {
        return samples.collect(player, soil, instance, id, choice, confirmed).toCompletableFuture()
                .get(2, TimeUnit.SECONDS);
    }
}
