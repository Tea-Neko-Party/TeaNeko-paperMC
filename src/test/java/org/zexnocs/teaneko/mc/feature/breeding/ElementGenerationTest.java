package org.zexnocs.teaneko.mc.feature.breeding;

import io.papermc.paper.InternalAPIBridge;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence.Column;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange.Outcome;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.breeding.CropTestData.LABELS;
import static org.zexnocs.teaneko.mc.feature.breeding.ElementWork.MARKER;

/**
 * 同一空架两侧各一株，保留原田字段和真实子粒凭证，控制区块回读、教学与玩家换物的完成顺序。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
final class ElementGenerationTest extends PollenFixture {
    private final Player player = mock(Player.class);
    private final FoliaPlayerDirectory players = mock(FoliaPlayerDirectory.class);
    private final IFoliaPlayerExchange exchange = mock(IFoliaPlayerExchange.class);
    private final ElementPractice practice = mock(ElementPractice.class);
    private final IFoliaItemDefinition amber = mock(IFoliaItemDefinition.class);
    private final FoliaItemService items = new FoliaItemService(() -> List.of(new ElementSeedItem(LABELS), amber));
    private final FoliaBlockInstance mateId = new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(),
            Material.FARMLAND);
    private final CompletableFuture<Outcome> payment = new CompletableFuture<>();
    private final Map<UUID, String> committed = new HashMap<>();
    private final Map<FoliaBlockPosition, CompletableFuture<Boolean>> settled = new HashMap<>();
    private final Map<FoliaBlockPosition, Column> frozen = new HashMap<>();
    private final ElementGeneration generation = new ElementGeneration(field, breeding, blocks, persistence, execution,
            players, storage, exchange, items, LABELS, logger, mock(PollenLoans.class), mock(ElementSupply.class), practice);
    private MockedStatic<ItemStack> factory;
    private Block mate;
    private ElementPairing.Quote quote;
    private Map<Integer, ItemStack> costs;
    private UUID ticket;
    private String receipt;

    @BeforeAll
    static void registerItems() {
        doReturn(mock(ItemType.class)).when(Registry.ITEM).get(Material.CLOCK.getKey());
        doReturn(mock(ItemType.class)).when(Registry.ITEM).get(Material.PAPER.getKey());
    }

    @BeforeEach
    void pair() {
        var owner = original.owner();
        var actor = new FoliaOnlinePlayerRef(owner, "甲", UUID.randomUUID());
        var world = target.getWorld();
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call ->
                region.chunk.getBlock(call.getArgument(0), call.getArgument(1), call.getArgument(2)));
        for (int x = 4; x <= 8; x++) {
            for (int z = 4; z <= 6; z++) {
                if (z != 5 || x == 4 || x == 8) {
                    region.block(x, 65, z, Material.AIR);
                }
            }
        }
        mate = region.block(7, 65, 5, Material.FARMLAND);
        var air = region.block(7, 66, 5, Material.AIR);
        when(mate.getRelative(BlockFace.UP)).thenReturn(air);
        when(blocks.find(mate)).thenReturn(Optional.of(mateId));
        when(blocks.wakeAfter(any(), any(), anyLong())).thenReturn(completedFuture(null));
        try (var registries = mockStatic(RegistryAccess.class);
             var bridge = mockStatic(InternalAPIBridge.class)) {
            var access = mock(RegistryAccess.class);
            registries.when(RegistryAccess::registryAccess).thenReturn(access);
            Registry<Biome> biomes = mock();
            when(access.getRegistry(RegistryKey.BIOME)).thenReturn(biomes);
            var internal = mock(InternalAPIBridge.class);
            bridge.when(InternalAPIBridge::get).thenReturn(internal);
            var biome = mock(Biome.class);
            when(biome.key()).thenReturn(Key.key("minecraft:plains"));
            when(source.getBiome()).thenReturn(biome);
            when(mate.getBiome()).thenReturn(biome);
        }
        when(player.getUniqueId()).thenReturn(owner);
        when(player.getWorld()).thenReturn(world);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.isOnline()).thenReturn(true);
        when(player.isValid()).thenReturn(true);
        when(player.getEyeLocation()).thenReturn(new Location(world, 6.5, 67, 5.5));
        var reach = mock(AttributeInstance.class);
        when(reach.getValue()).thenReturn(4.5);
        when(player.getAttribute(any())).thenReturn(reach);
        when(players.referenceOf(player)).thenReturn(actor);
        when(execution.supplyForPlayer(eq(actor), any())).thenAnswer(call -> {
            Function<Player, ?> action = call.getArgument(1);
            return completedFuture(action.apply(player));
        });
        doAnswer(call -> {
            FoliaBlockPosition pos = call.getArgument(0);
            Consumer<Block> action = call.getArgument(1);
            action.accept(world.getBlockAt(pos.x(), pos.y(), pos.z()));
            return completedFuture(null);
        }).when(execution).runAtBlock(any(FoliaBlockPosition.class), any());
        var stacks = new FoliaItemStackFixture();
        factory = mockStatic(ItemStack.class);
        factory.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
        var plugin = mock(JavaPlugin.class);
        when(plugin.namespace()).thenReturn("teanekomc");
        when(amber.key()).thenReturn(CropSamples.AMBER);
        when(amber.version()).thenReturn(1);
        when(amber.createStack()).thenAnswer(call -> ItemStack.of(Material.PAPER));
        items.initialize(plugin);
        costs = Map.of(2, items.create(CropSamples.AMBER, 1), 17, items.create(CropSamples.AMBER, 2));
        var inventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getItem(anyInt())).thenAnswer(call -> costs.get(call.getArgument(0)));
        when(practice.status(owner)).thenReturn(ElementPractice.Status.NONE);
        when(practice.restored()).thenReturn(completedFuture(null));
        when(exchange.ready()).thenReturn(true);
        when(exchange.committed(any())).thenAnswer(call -> Optional.ofNullable(committed.get(call.getArgument(0))));
        when(exchange.exchange(eq(player), eq(actor), any(), anyString(), anyMap(), anyInt(), any(), any()))
                .thenAnswer(call -> {
                    Predicate<Player> allowed = call.getArgument(7);
                    assertTrue(allowed.test(player));
                    Map<Integer, ItemStack> paymentSlots = call.getArgument(4);
                    assertEquals(costs.keySet(), paymentSlots.keySet());
                    costs.forEach((slot, original) -> {
                        var copy = paymentSlots.get(slot);
                        assertNotSame(original, copy);
                        assertTrue(original.isSimilar(copy));
                        assertEquals(original.getAmount(), copy.getAmount());
                    });
                    assertEquals(3, call.getArgument(5, Integer.class));
                    assertNull(ticket);
                    ticket = call.getArgument(2);
                    receipt = call.getArgument(3);
                    assertEquals(ticket, ElementSeedItem.id(items, call.getArgument(6)));
                    return payment;
                });
        when(persistence.checkpointPair(any(Column.class), any(Column.class))).thenAnswer(call -> {
            for (var column : List.of(call.getArgument(0, Column.class), call.getArgument(1, Column.class))) {
                assertArrayEquals(column.state().read(region.chunk, column.position()).orElseThrow(), column.bytes());
                assertEquals(MARKER.read(region.chunk, column.position()).orElseThrow(), column.value());
                frozen.put(column.position(), column);
            }
            return saved;
        });
        when(persistence.checkpointPair(any(), any(), isNull(), any(Material.class), any(), any(), eq(MARKER),
                anyString())).thenAnswer(call -> {
            FoliaBlockPosition pos = call.getArgument(0);
            FoliaBlockField<byte[]> state = call.getArgument(4);
            var chunk = world.getBlockAt(pos.x(), pos.y(), pos.z()).getChunk();
            assertArrayEquals(state.read(chunk, pos).orElseThrow(), call.getArgument(5, byte[].class));
            assertEquals(MARKER.read(chunk, pos).orElseThrow(), call.getArgument(7));
            return settled.computeIfAbsent(pos, ignored -> new CompletableFuture<>());
        });
        generation.initialize(plugin);
        placePair();
    }

    private void placePair() {
        var main = parent(source, sourceId, "water");
        var other = parent(mate, mateId, "earth");
        long now = System.currentTimeMillis();
        field.state.write(target, targetId, CropData.field(CropFieldState.rack(now)));
        rack = field.emptyRack(player, target, now);
        assertNotNull(rack);
        quote = ElementPairing.quote(new ElementPairing.Choice(rack, main, other, Map.of("water", 8),
                Map.of("earth", 8), "life", null));
        assertNotNull(quote);
    }

    /** 让两株的容量均为一百，须用两槽合付三枚，升级所需的水土各八均在半占位以内。 */
    private ElementPairing.Parent parent(Block soil, FoliaBlockInstance instance, String item) {
        var stock = ElementStock.received(Map.of(item, 16, "wind", 4));
        var seed = original.element().origin().seed();
        var origin = new ElementOrigin(UUID.randomUUID(), null, seed, stock, BigDecimal.TWO, BigDecimal.TWO,
                BigDecimal.ZERO, BigDecimal.ZERO, UUID.randomUUID(), UUID.randomUUID(), 1, 0, 100, null);
        var plant = new ElementPlant(origin, 5, stock, 4, seed.growthMillis(), ElementPlant.ALL, false, null,
                ElementHistory.EMPTY);
        field.state.write(soil, instance, CropData.field(CropFieldState.empty(0).planted(original.owner(), plant)));
        return new ElementPairing.Parent(FoliaBlockPosition.capture(soil), instance, original.owner(), plant,
                field.epoch(instance));
    }

    @AfterEach
    void closeGeneration() {
        generation.close();
        items.close();
        if (factory != null) {
            factory.close();
        }
    }

    /** 双亲共同预留回读通过才许一次分槽换物。各田的后像回读分别放行原列。 */
    @Test
    void confirmsOneChildAfterBothReservationsAndHoldsEachSettledColumnUntilProved() throws Exception {
        var pending = generation.confirm(player, quote, costs);
        var a = frozen.get(quote.choice().main().soil());
        var b = frozen.get(quote.choice().mate().soil());
        assertNotNull(a);
        assertNotNull(b);
        var left = ElementWork.parse(a.position(), a.lower(), a.value(), breeding);
        var right = ElementWork.parse(b.position(), b.lower(), b.value(), breeding);
        assertEquals(left.id(), right.id());
        assertEquals(left.receipt(), right.receipt());
        assertEquals(quote.mainLeft(), left.site().next().stock());
        assertEquals(quote.mateLeft(), right.site().next().stock());
        assertNull(ticket);
        assertTrue(field.busy(source, sourceId));
        assertTrue(field.busy(mate, mateId));
        assertEquals(Outcome.REJECTED, await(generation.confirm(player, quote, costs)));
        saved.complete(true);
        assertEquals(left.id(), ticket);
        var child = ElementTicket.carried(ticket, receipt, breeding);
        assertNotNull(child);
        assertEquals(Map.of("life", 8), child.stock().compounds());
        assertEquals(1, child.origin().tier());
        committed.put(ticket, receipt);
        payment.complete(Outcome.COMMITTED);
        var afterMain = field.read(source, sourceId).element();
        var afterMate = field.read(mate, mateId).element();
        assertEquals(quote.mainLeft(), afterMain.stock());
        assertEquals(quote.mateLeft(), afterMate.stock());
        assertTrue(afterMain.history().resting());
        assertTrue(afterMate.history().resting());
        assertEquals(afterMain.running().startedAt(), afterMate.running().startedAt());
        settled.get(a.position()).complete(true);
        assertFalse(ElementWork.pending(source));
        assertTrue(ElementWork.pending(mate));
        assertFalse(pending.toCompletableFuture().isDone());
        settled.get(b.position()).complete(true);
        assertEquals(Outcome.COMMITTED, await(pending));
        assertFalse(ElementWork.pending(mate));
        assertTrue(field.cultivating.isEmpty());
        assertTrue(field.read(target, targetId).supported());
    }

    /** 双列未证时禁止换物。复载查无成交也要逐田回读前像，不能提前放行。 */
    @Test
    void failedPairProofNeverChargesAndEachUnpaidColumnRecoversTheOriginalPlant() throws Exception {
        var pending = generation.confirm(player, quote, costs);
        saved.complete(false);
        assertEquals(Outcome.UNCERTAIN, await(pending));
        verify(exchange, never()).exchange(any(), any(), any(), any(), anyMap(), anyInt(), any(), any());
        generation.recover(source, sourceId);
        generation.recover(mate, mateId);
        assertTrue(field.busy(source, sourceId));
        assertTrue(field.busy(mate, mateId));
        assertEquals(2, settled.size());
        settled.values().forEach(proof -> proof.complete(true));
        assertFalse(ElementWork.pending(source));
        assertFalse(ElementWork.pending(mate));
        assertEquals(quote.choice().main().plant(), field.read(source, sourceId).element());
        assertEquals(quote.choice().mate().plant(), field.read(mate, mateId).element());
    }

    /** 包含两份独立区块字段。东块未证时西块可以凭自己的撤单回读放行，不必等东块再加载。 */
    @Test
    void partialCrossChunkReservationReleasesOnlyTheProvedParent() throws Exception {
        var world = player.getWorld();
        var biome = source.getBiome();
        var west = region;
        // 夹具各自注册同线程的 Bukkit 归属，先交还原注册，再统一指定两个区块的归属。
        west.close();
        region = new FoliaChunkDataFixture(1, 0);
        when(region.chunk.getWorld()).thenReturn(world);
        when(Bukkit.isOwnedByCurrentRegion(world, 0, 0)).thenReturn(true);
        when(Bukkit.isOwnedByCurrentRegion(world, 1, 0)).thenReturn(true);
        when(world.isChunkLoaded(1, 0)).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> {
            int x = call.getArgument(0);
            return (x < 16 ? west : region).chunk.getBlock(x & 15, call.getArgument(1), call.getArgument(2));
        });
        for (int x = 13; x <= 17; x++) {
            for (int z = 4; z <= 6; z++) {
                var type = z == 5 && x > 13 && x < 17 ? Material.FARMLAND : Material.AIR;
                var soil = (x < 16 ? west : region).block(x, 65, z, type);
                when(soil.getWorld()).thenReturn(world);
                when(soil.getBiome()).thenReturn(biome);
            }
        }
        source = world.getBlockAt(14, 65, 5);
        target = world.getBlockAt(15, 65, 5);
        mate = world.getBlockAt(16, 65, 5);
        var leftAir = west.block(14, 66, 5, Material.AIR);
        var top = west.block(15, 66, 5, Material.LIGHT);
        var rightAir = region.block(16, 66, 5, Material.AIR);
        when(source.getRelative(BlockFace.UP)).thenReturn(leftAir);
        when(target.getRelative(BlockFace.UP)).thenReturn(top);
        when(mate.getRelative(BlockFace.UP)).thenReturn(rightAir);
        when(blocks.find(source)).thenReturn(Optional.of(sourceId));
        when(blocks.find(target)).thenReturn(Optional.of(targetId));
        when(blocks.find(top)).thenReturn(Optional.of(rack.rack()));
        when(blocks.find(mate)).thenReturn(Optional.of(mateId));
        when(player.getEyeLocation()).thenReturn(new Location(world, 15.5, 67, 5.5));
        placePair();
        var pending = generation.confirm(player, quote, costs);
        var pos = quote.choice().main().soil();
        var other = quote.choice().mate().soil();
        settled.remove(pos).complete(true);
        when(world.isChunkLoaded(1, 0)).thenReturn(false);
        settled.remove(other).complete(false);
        assertTrue(ElementWork.pending(source));
        settled.remove(pos).complete(true);
        assertEquals(Outcome.UNCERTAIN, await(pending));
        assertFalse(ElementWork.pending(source));
        assertTrue(ElementWork.pending(mate));
        assertEquals(quote.choice().main().plant(), field.read(source, sourceId).element());
        verify(exchange, never()).exchange(any(), any(), any(), any(), anyMap(), anyInt(), any(), any());
        when(world.isChunkLoaded(1, 0)).thenReturn(true);
        generation.recover(mate, mateId);
        settled.remove(other).complete(true);
        assertFalse(ElementWork.pending(mate));
        assertEquals(quote.choice().mate().plant(), field.read(mate, mateId).element());
    }

    /** 满包和拒绝均须按同号解除预留，原存和轮次不改变。 */
    @ParameterizedTest
    @EnumSource(value = Outcome.class, names = {"FULL", "REJECTED"})
    void rejectedPaymentLeavesBothOriginalPlants(Outcome refusal) throws Exception {
        var pending = generation.confirm(player, quote, costs);
        saved.complete(true);
        assertNotNull(ticket);
        payment.complete(refusal);
        assertEquals(2, settled.size());
        settled.values().forEach(proof -> proof.complete(true));
        assertEquals(refusal, await(pending));
        assertEquals(quote.choice().main().plant(), field.read(source, sourceId).element());
        assertEquals(quote.choice().mate().plant(), field.read(mate, mateId).element());
        assertFalse(ElementWork.pending(source));
        assertFalse(ElementWork.pending(mate));
    }

    /** 未决不猜结果。一个原列结清并被后续使用后，另一列复载只按自身的原凭据恢复。 */
    @Test
    void reloadOnlyReconcilesTheRemainingColumnByOriginalReceipt() throws Exception {
        var pending = generation.confirm(player, quote, costs);
        saved.complete(true);
        payment.complete(Outcome.UNCERTAIN);
        assertEquals(Outcome.UNCERTAIN, await(pending));
        when(exchange.pending(ticket)).thenReturn(true);
        generation.recover(source, sourceId);
        assertTrue(settled.isEmpty());
        assertTrue(ElementWork.pending(source));
        when(exchange.pending(ticket)).thenReturn(false);
        committed.put(ticket, receipt);
        generation.recover(source, sourceId);
        settled.get(quote.choice().main().soil()).complete(true);
        assertFalse(ElementWork.pending(source));
        var next = CropFieldState.empty(System.currentTimeMillis());
        field.state.write(source, sourceId, CropData.field(next));
        generation.recover(mate, mateId);
        settled.get(quote.choice().mate().soil()).complete(true);
        assertFalse(ElementWork.pending(mate));
        assertEquals(quote.mateLeft(), field.read(mate, mateId).element().stock());
        assertEquals(next, field.read(source, sourceId));
        verify(exchange).exchange(any(), any(), any(), any(), anyMap(), anyInt(), any(), any());
    }

    /** 在指定田完成一轮实收，保留后续解种要核对的原始产地。 */
    private ElementPlant matureChild(Block soil) {
        var child = ElementPairing.resolve(quote, UUID.randomUUID(), new Random(7)).child();
        var environment = ElementEnvironment.capture(soil, child.origin());
        var started = child.start(0, environment, breeding, original.owner(), false, false, null);
        return started.settle(4 * started.durationMillis(), null, true, original.owner());
    }

    /** 原田的拆分后像已经落在待证列。回读失败后再次核对同一后像，不再拆第二次。 */
    @Test
    void localConversionKeepsOneSettledStockUntilItsColumnIsProved() throws Exception {
        var pos = quote.choice().main().soil();
        var before = matureChild(source);
        field.state.write(source, sourceId, CropData.field(CropFieldState.empty(0).planted(original.owner(), before)));
        var stock = before.stock().convert("life", 1, true, before.origin().tier(), before.origin().capacity());
        assertNotNull(stock);
        var after = before.withStock(stock);
        var pending = generation.change(player, source, sourceId, before, after);
        assertTrue(field.busy(source, sourceId));
        assertEquals(after, field.read(source, sourceId).element());
        settled.remove(pos).complete(false);
        assertEquals(Outcome.UNCERTAIN, await(pending));
        generation.recover(source, sourceId);
        assertTrue(ElementWork.pending(source));
        settled.remove(pos).complete(true);
        assertFalse(ElementWork.pending(source));
        assertEquals(after, field.read(source, sourceId).element());
        assertEquals(7, after.stock().compounds().get("life"));
        assertEquals(quote.choice().mate().plant(), field.read(mate, mateId).element());
        verify(exchange, never()).exchange(any(), any(), any(), any(), anyMap(), anyInt(), any(), any());
    }

    /** 回放最后存下的预留原文。本人另一笔教学已经成立也不能用来清空本株。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void teachingRequiresTheReservedIdForBothLiveSettlementAndColdRecovery(boolean sameId) throws Exception {
        var pos = quote.choice().main().soil();
        var owner = original.owner();
        var retired = matureChild(mate).retire(owner, UUID.randomUUID(), Map.of("life", 1), false);
        var started = retired.start(0, ElementEnvironment.capture(source, retired.origin()), breeding);
        var teacher = started.settle(4 * started.durationMillis(), null, true, owner);
        assertTrue(teacher.canTeach(owner));
        var before = CropData.field(CropFieldState.empty(0).planted(owner, teacher));
        field.state.write(source, sourceId, before);
        var pending = generation.sacrifice(player, source, sourceId, teacher);
        var marker = MARKER.read(region.chunk, pos).orElseThrow();
        var work = ElementWork.parse(pos, sourceId, marker, breeding);
        verify(practice, never()).teach(any(), any(), any());
        var lesson = new CompletableFuture<Boolean>();
        when(practice.teach(owner, work.id(), teacher.origin().plantId())).thenReturn(lesson);
        settled.remove(pos).complete(true);
        assertEquals(teacher, field.read(source, sourceId).element());
        when(practice.taught(owner, sameId ? work.id() : UUID.randomUUID())).thenReturn(true);
        when(practice.status(owner)).thenReturn(ElementPractice.Status.TRIAL);
        lesson.complete(sameId);
        assertEquals(sameId ? null : teacher, field.read(source, sourceId).element());
        settled.remove(pos).complete(false);
        assertEquals(Outcome.UNCERTAIN, await(pending));
        field.state.write(source, sourceId, before);
        MARKER.write(region.chunk, pos, marker);
        generation.recover(source, sourceId);
        assertTrue(ElementWork.pending(source));
        settled.remove(pos).complete(true);
        assertFalse(ElementWork.pending(source));
        assertEquals(sameId ? null : teacher, field.read(source, sourceId).element());
        verify(practice).teach(owner, work.id(), teacher.origin().plantId());
        verify(exchange, never()).exchange(any(), any(), any(), any(), anyMap(), anyInt(), any(), any());
    }

    private static Outcome await(CompletionStage<Outcome> result) throws Exception {
        return result.toCompletableFuture().get(2, TimeUnit.SECONDS);
    }
}
