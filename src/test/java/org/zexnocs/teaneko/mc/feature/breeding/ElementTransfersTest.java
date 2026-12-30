package org.zexnocs.teaneko.mc.feature.breeding;

import io.papermc.paper.InternalAPIBridge;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.key.Key;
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
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.mockito.invocation.InvocationOnMock;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange.Outcome;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.menu.IFoliaInventoryMenu;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.breeding.CropTestData.LABELS;

/**
 * 用真实田档和随身凭证验证种取过账。分别控制玩家账本与区块回读，复载时只允许按原号核账。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
class ElementTransfersTest {
    private final CropBreeding breeding = CropTestData.breeding();
    private final FoliaBlockService blocks = mock(FoliaBlockService.class);
    private final FoliaBlockPersistence saves = mock(FoliaBlockPersistence.class);
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final FoliaPlayerDirectory players = mock(FoliaPlayerDirectory.class);
    private final FoliaStorageService storage = mock(FoliaStorageService.class);
    private final IFoliaPlayerExchange exchange = mock(IFoliaPlayerExchange.class);
    private final ILogger logger = mock(ILogger.class);
    private final ElementPractice practice = mock(ElementPractice.class);
    private final ElementSupply supply = mock(ElementSupply.class);
    private final CropField field = new CropField(blocks, breeding, mock(CropVisuals.class), logger,
            exchange, execution);
    private final FoliaItemService items = new FoliaItemService(() -> List.of(new ElementSeedItem(LABELS)));
    private final Player player = mock(Player.class);
    private final FoliaOnlinePlayerRef actor = new FoliaOnlinePlayerRef(UUID.randomUUID(), "甲", UUID.randomUUID());
    private final Map<UUID, String> receipts = new HashMap<>();
    private final Map<FoliaBlockPosition, String> saved = new HashMap<>();
    private final ArrayDeque<CompletableFuture<Boolean>> proofs = new ArrayDeque<>();
    private final FoliaBlockInstance source = new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(),
            Material.FARMLAND);
    private final FoliaBlockInstance target = new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(),
            Material.FARMLAND);
    private FoliaChunkDataFixture region;
    private MockedStatic<ItemStack> factory;
    private Block second;
    private ElementPlant mature;
    private ItemStack hand;
    private ElementTransfers transfers;
    private Supplier<? extends CompletionStage<Void>> drain;

    @BeforeAll
    static void registries() {
        FoliaMenuTypeFixture.initialize();
        doReturn(mock(ItemType.class)).when(Registry.ITEM).get(Material.CLOCK.getKey());
    }

    @BeforeEach
    void prepare() {
        region = new FoliaChunkDataFixture(0, 0);
        var world = region.chunk.getWorld();
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call ->
                region.chunk.getBlock(call.getArgument(0), call.getArgument(1), call.getArgument(2)));
        when(player.getUniqueId()).thenReturn(actor.uuid());
        when(player.getWorld()).thenReturn(world);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.isOnline()).thenReturn(true);
        when(player.isValid()).thenReturn(true);
        when(player.getEyeLocation()).thenReturn(new Location(world, 6.5, 67, 5.5));
        var reach = mock(AttributeInstance.class);
        when(reach.getValue()).thenReturn(4.5);
        when(player.getAttribute(any())).thenReturn(reach);
        var inventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getHeldItemSlot()).thenReturn(3);
        when(inventory.getItem(3)).thenAnswer(call -> hand);
        when(players.referenceOf(player)).thenReturn(actor);
        when(practice.status(actor.uuid())).thenReturn(ElementPractice.Status.NONE);
        when(practice.restored()).thenReturn(completedFuture(null));
        when(execution.supplyForPlayer(eq(actor), any())).thenAnswer(call -> {
            Function<Player, ?> action = call.getArgument(1);
            return completedFuture(action.apply(player));
        });
        when(execution.runAtBlock(any(FoliaBlockPosition.class), any())).thenAnswer(call -> {
            FoliaBlockPosition pos = call.getArgument(0);
            Consumer<Block> action = call.getArgument(1);
            action.accept(world.getBlockAt(pos.x(), pos.y(), pos.z()));
            return completedFuture(null);
        });
        when(storage.available()).thenReturn(true);
        doAnswer(call -> {
            drain = call.getArgument(1);
            return null;
        }).when(storage).registerDrain(eq(ElementTransfers.class), any(), any());
        when(exchange.ready()).thenReturn(true);
        when(exchange.restored()).thenReturn(completedFuture(null));
        when(exchange.committed(any())).thenAnswer(call -> Optional.ofNullable(receipts.get(call.getArgument(0))));
        when(saves.checkpointPair(any(), any(), isNull(), any(Material.class), any(), any(), eq(ElementTicket.MARKER),
                anyString())).thenAnswer(call -> {
            FoliaBlockPosition pos = call.getArgument(0);
            assertTrue(call.getArgument(3, Material.class).isAir());
            FoliaBlockField<byte[]> state = call.getArgument(4);
            assertArrayEquals(state.read(region.chunk, pos).orElseThrow(), call.getArgument(5, byte[].class));
            assertEquals(ElementTicket.MARKER.read(region.chunk, pos).orElseThrow(), call.getArgument(7));
            saved.put(pos, call.getArgument(7));
            return proofs.isEmpty() ? completedFuture(true) : proofs.remove();
        });
        var stacks = new FoliaItemStackFixture();
        factory = mockStatic(ItemStack.class);
        factory.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
        var plugin = mock(JavaPlugin.class);
        when(plugin.namespace()).thenReturn("teanekomc");
        items.initialize(plugin);
        var seed = breeding.species(NekoCrops.CAT_TAIL).initial();
        var origin = new ElementOrigin(UUID.randomUUID(), UUID.randomUUID(), seed,
                List.of("9.6", "0", "0", "9.6", "2.4", "2.4").stream().map(BigDecimal::new).toList(),
                BigDecimal.TWO, BigDecimal.TWO, BigDecimal.ZERO, BigDecimal.ZERO);
        var initialEnv = new ElementEnvironment(new FoliaBlockPosition(world.getUID(), 5, 65, 5),
                List.of("0", "0", "0", "2.4", "0", "0").stream().map(BigDecimal::new).toList(),
                List.of("0", "0", "0", "0", "1.8", "0").stream().map(BigDecimal::new).toList(),
                List.of("2.4", "2.4", "0", "0", "0", "0").stream().map(BigDecimal::new).toList());
        mature = ElementPlant.initial(origin).start(0, initialEnv, breeding, actor.uuid(), false, false, null)
                .settle(10 * seed.growthMillis(), null, true, actor.uuid()).spendWind(ElementPlant.WIND_COST);
        second = place(7, target, CropFieldState.empty(0));
        transfers = new ElementTransfers(field, breeding, blocks, saves, execution, players, storage, exchange,
                items, LABELS, logger, practice, supply);
        transfers.initialize(plugin);
    }

    private Block place(int x, FoliaBlockInstance instance, CropFieldState plot) {
        var soil = region.block(x, 65, 5, Material.FARMLAND);
        var material = mock(Material.class);
        when(material.isAir()).thenReturn(true);
        var air = region.block(x, 66, 5, material);
        when(soil.getRelative(BlockFace.UP)).thenReturn(air);
        when(air.isEmpty()).thenReturn(true);
        when(blocks.find(soil)).thenReturn(Optional.of(instance));
        field.place(soil, instance, plot, 0);
        return soil;
    }

    @AfterEach
    void close() {
        if (transfers != null) {
            transfers.close();
        }
        field.close();
        breeding.close();
        items.close();
        if (factory != null) {
            factory.close();
        }
        region.close();
    }

    /** 初代凭证的扣种待核时不能先开工，复载只用原先的段首环境和真实成交原文。 */
    @Test
    void firstSowStartsOnlyAfterTheOriginalDebitIsConfirmed() throws Exception {
        var initial = ElementPlant.initial(mature.origin());
        var carry = ElementTicket.redemption(initial.origin().sampleId());
        receipts.put(carry, ElementTicket.birth(initial, 1, breeding.snapshot().config().rulesSha256()));
        hand = ElementSeedItem.create(items, LABELS, breeding, carry, initial);
        var debit = ElementTicket.planting(carry);
        when(exchange.debit(eq(player), eq(actor), eq(debit), anyString(), eq(3), any(), any()))
                .thenReturn(completedFuture(Outcome.UNCERTAIN));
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
            when(second.getBiome()).thenReturn(biome);
            when(second.getWorld().getEnvironment()).thenReturn(World.Environment.NORMAL);
            for (int x = 6; x <= 8; x++) {
                for (int z = 4; z <= 6; z++) {
                    if (x != 7 || z != 5) {
                        region.block(x, 65, z, Material.AIR);
                    }
                }
            }
            assertEquals(Outcome.UNCERTAIN, await(transfers.sow(player, second, target, 3, hand)));
            var pos = FoliaBlockPosition.capture(second);
            var marker = ElementTicket.MARKER.read(region.chunk, pos).orElseThrow();
            when(exchange.pending(debit)).thenReturn(true);
            transfers.recover(second, target);
            assertTrue(ElementTicket.pending(second));
            assertNull(field.read(second, target).element());

            when(exchange.pending(debit)).thenReturn(false);
            receipts.put(debit, marker);
            hand = null;
            when(biome.key()).thenReturn(Key.key("minecraft:desert"));
            transfers.recover(second, target);
            assertFalse(ElementTicket.pending(second));
            var sown = field.read(second, target).element();
            assertEquals(initial.origin(), sown.origin());
            assertEquals(initial.stored(), sown.stored());
            assertTrue(sown.running().startedAt() > 0);
            assertEquals(0, new BigDecimal("2.4").compareTo(sown.income().get(3)));
        }
        verify(exchange).debit(any(), any(), any(), any(), anyInt(), any(), any());
    }

    /** 播种试用与本人原槽一起受理。关闸先于扣种时仍须等待本人占用正式归还。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void trialReservationDrainsThroughTheOriginalSowDecision(boolean stop) throws Exception {
        var initial = ElementPlant.initial(mature.origin());
        var carry = ElementTicket.redemption(initial.origin().sampleId());
        var id = ElementTicket.planting(carry);
        receipts.put(carry, ElementTicket.birth(initial, 1, breeding.snapshot().config().rulesSha256()));
        hand = ElementSeedItem.create(items, LABELS, breeding, carry, initial);
        var pos = FoliaBlockPosition.capture(second);
        var empty = ElementEnvironment.NONE;
        var reserve = new CompletableFuture<Boolean>();
        var finish = new CompletableFuture<Boolean>();
        when(practice.status(actor.uuid())).thenReturn(ElementPractice.Status.TRIAL);
        when(practice.reserve(eq(actor.uuid()), eq(id), anyString())).thenReturn(reserve);
        when(practice.finish(eq(actor.uuid()), eq(id), anyString(), any())).thenReturn(finish);
        when(blocks.wakeAfter(any(), any(), anyLong())).thenReturn(completedFuture(null));
        when(exchange.debit(eq(player), eq(actor), eq(id), anyString(), eq(3), any(), any())).thenAnswer(call -> {
            Predicate<Player> authorized = call.getArgument(6);
            assertTrue(authorized.test(player));
            assertNull(receipts.putIfAbsent(id, call.getArgument(3)));
            hand = null;
            return completedFuture(Outcome.COMMITTED);
        });
        try (var environment = mockStatic(ElementEnvironment.class)) {
            environment.when(() -> ElementEnvironment.capture(second, initial.origin()))
                    .thenReturn(new ElementEnvironment(pos, empty, empty, empty));
            var attempt = transfers.sow(player, second, target, 3, hand, true, null);
            var payload = saved.get(pos);
            verify(practice).reserve(actor.uuid(), id, payload);
            if (stop) {
                when(exchange.ready()).thenReturn(false);
            }
            var draining = stop ? drain.get().toCompletableFuture() : null;
            reserve.complete(true);
            var outcome = stop ? Outcome.REJECTED : Outcome.COMMITTED;
            verify(practice).finish(actor.uuid(), id, payload, outcome);
            assertTrue(ElementTicket.pending(second));
            if (draining != null) {
                assertFalse(draining.isDone());
            }
            when(practice.consumed(actor.uuid(), id)).thenReturn(!stop);
            finish.complete(!stop);
            assertEquals(outcome, await(attempt));
            assertFalse(ElementTicket.pending(second));
            if (draining != null) {
                draining.get(2, TimeUnit.SECONDS);
                assertNotNull(hand);
                assertNull(field.read(second, target).element());
                assertFalse(receipts.containsKey(id));
            } else {
                assertNull(hand);
                var plant = field.read(second, target).element();
                assertTrue(plant.history().practice());
                assertTrue(plant.history().trial());
                assertEquals(payload, receipts.get(id));
            }
        }
    }

    /** 已会者首播和休养搬田均须确认首帧。取消或来源变化时不扣种，首播带上移景，休养只借一段。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void movingMenuOnlyCommitsThePreviewedSourceAndOriginalSeed(boolean resting) throws Exception {
        var q = BigDecimal.valueOf(24, 1);
        var zero = BigDecimal.ZERO;
        var empty = ElementEnvironment.NONE;
        var original = new ElementEnvironment(new FoliaBlockPosition(second.getWorld().getUID(), 5, 65, 5),
                empty, empty, List.of(zero, zero, zero, zero, zero, q));
        when(practice.status(actor.uuid())).thenReturn(ElementPractice.Status.LEARNED);
        if (resting) {
            var paused = mature.retire(actor.uuid(), UUID.randomUUID(), Map.of("water", 8), true)
                    .start(0, original, breeding).withPauseAfter(true)
                    .settle(mature.durationMillis(), null, true, actor.uuid());
            var first = place(5, source, CropFieldState.empty(0).planted(actor.uuid(), paused));
            when(exchange.exchange(eq(player), eq(actor), any(), anyString(), eq(-1), isNull(), anyList(), any()))
                    .thenAnswer(this::acceptCarry);
            assertEquals(Outcome.COMMITTED, await(transfers.take(player, first, source, paused.origin().plantId(),
                    paused.revision())));
        } else {
            var initial = ElementPlant.initial(mature.origin());
            var carry = ElementTicket.redemption(initial.origin().sampleId());
            receipts.put(carry, ElementTicket.birth(initial, 1, breeding.snapshot().config().rulesSha256()));
            hand = ElementSeedItem.create(items, LABELS, breeding, carry, initial);
        }
        var id = ElementTicket.planting(ElementSeedItem.id(items, hand));
        when(exchange.debit(eq(player), eq(actor), eq(id), anyString(), eq(3), any(), any())).thenAnswer(call -> {
            Predicate<Player> authorized = call.getArgument(6);
            assertTrue(authorized.test(player));
            assertNull(receipts.putIfAbsent(id, call.getArgument(3)));
            hand = null;
            return completedFuture(Outcome.COMMITTED);
        });
        var menus = FoliaMenuActionFixture.menus();
        var actions = new FoliaMenuActionFixture(player, actor, UUID.randomUUID());
        var shown = new AtomicReference<IFoliaInventoryMenu>();
        when(menus.openForViewer(eq(actor), eq(""), any())).thenAnswer(call -> {
            Function<Player, ? extends IFoliaInventoryMenu> draw = call.getArgument(2);
            shown.set(draw.apply(player));
            return completedFuture(null);
        });
        when(execution.runForPlayer(eq(actor), any())).thenReturn(completedFuture(null));
        when(blocks.wakeAfter(any(), any(), anyLong())).thenReturn(completedFuture(null));
        var menu = new ElementPracticeMenu(field, transfers, mock(ElementGeneration.class), practice,
                menus, execution, players, blocks, items, LABELS, logger);
        var destination = FoliaBlockPosition.capture(second);
        var water = new ElementEnvironment(destination, empty, empty, List.of(zero, q, zero, zero, zero, zero));
        var cleared = new ElementEnvironment(destination, empty, empty, empty);
        try (var environment = mockStatic(ElementEnvironment.class)) {
            int accept = resting ? 1 : 15;
            environment.when(() -> ElementEnvironment.capture(second, mature.origin())).thenReturn(water);
            menu.sow(player, second, target, 3, hand.clone());
            actions.click(shown.get().buttons(), resting ? 15 : 22, ClickType.LEFT);
            menu.sow(player, second, target, 3, hand.clone());
            environment.when(() -> ElementEnvironment.capture(second, mature.origin())).thenReturn(cleared);
            actions.click(shown.get().buttons(), accept, ClickType.LEFT);
            assertNotNull(hand);
            assertNull(field.read(second, target).element());
            environment.when(() -> ElementEnvironment.capture(second, mature.origin())).thenReturn(water);
            var copy = hand.clone();
            menu.sow(player, second, target, 3, hand.clone());
            actions.click(shown.get().buttons(), accept, ClickType.LEFT);
            assertNull(hand);
            assertNull(transfers.carried(copy));
            var moved = field.read(second, target).element();
            assertFalse(moved.history().practice());
            assertEquals(resting, moved.history().resting());
            assertEquals(!resting, moved.history().trial());
            if (!resting) {
                return;
            }
            assertEquals(0, moved.history().receipts().getLast().neighbors().get(5).compareTo(q));
            assertEquals(0, moved.income().get(5).compareTo(q));
            var resumed = moved.settle(moved.running().endsAt(), null, true, actor.uuid());
            assertEquals(0, resumed.income().get(1).compareTo(q));
            assertEquals(0, resumed.income().get(5).signum());
        }
    }

    /** 接收真实取回请求中的唯一实物，并按该凭证号登记实际交付原文。 */
    private CompletionStage<Outcome> acceptCarry(InvocationOnMock call) {
        Predicate<Player> authorized = call.getArgument(7);
        assertTrue(authorized.test(player));
        List<ItemStack> outputs = call.getArgument(6);
        assertEquals(1, outputs.size());
        hand = outputs.getFirst();
        UUID key = call.getArgument(2);
        assertEquals(key, ElementSeedItem.id(items, hand));
        assertNull(receipts.putIfAbsent(key, call.getArgument(3)));
        return completedFuture(Outcome.COMMITTED);
    }

    /** 满包保留原株。腾出位置后，同一随身凭证只能落在一块田，取回前已用掉的风不能恢复。 */
    @Test
    void moveMaturePlantOnlyOnceAfterBothCheckpoints() throws Exception {
        var first = place(5, source, CropFieldState.empty(0).planted(actor.uuid(), mature));
        var id = mature.origin().plantId();
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        assertEquals(Outcome.REJECTED, await(transfers.take(player, first, source, id, mature.revision())));
        when(player.getUniqueId()).thenReturn(actor.uuid());
        assertEquals(Outcome.REJECTED, await(transfers.take(player, first, source, id, mature.revision() - 1)));
        when(exchange.exchange(eq(player), eq(actor), any(), anyString(), eq(-1), isNull(), anyList(), any()))
                .thenReturn(completedFuture(Outcome.FULL)).thenAnswer(this::acceptCarry);
        assertEquals(Outcome.FULL, await(transfers.take(player, first, source, id, mature.revision())));
        assertEquals(mature, field.read(first, source).element());
        assertFalse(ElementTicket.pending(first));

        var published = new CompletableFuture<Boolean>();
        proofs.add(completedFuture(true));
        proofs.add(published);
        var taking = transfers.take(player, first, source, id, mature.revision());
        assertNotNull(hand);
        assertTrue(ElementTicket.pending(first));
        assertFalse(taking.toCompletableFuture().isDone());
        published.complete(true);
        assertEquals(Outcome.COMMITTED, await(taking));
        assertNull(field.read(first, source).element());
        assertFalse(ElementTicket.pending(first));

        var copy = hand.clone();
        var sowing = ElementTicket.planting(ElementSeedItem.id(items, copy));
        when(exchange.debit(eq(player), eq(actor), eq(sowing), anyString(), eq(3), any(), any())).thenAnswer(call -> {
            Predicate<Player> authorized = call.getArgument(6);
            assertTrue(authorized.test(player));
            assertTrue(hand.isSimilar(call.getArgument(5)));
            assertNull(receipts.putIfAbsent(sowing, call.getArgument(3)));
            hand = null;
            return completedFuture(Outcome.COMMITTED);
        });
        var reserved = new CompletableFuture<Boolean>();
        proofs.add(reserved);
        var planting = transfers.sow(player, second, target, 3, hand);
        assertTrue(ElementTicket.pending(second));
        assertFalse(planting.toCompletableFuture().isDone());
        assertEquals(Outcome.REJECTED, await(transfers.sow(player, first, source, 3, copy)));
        assertFalse(ElementTicket.pending(first));
        assertNotNull(hand);
        reserved.complete(true);
        assertEquals(Outcome.COMMITTED, await(planting));
        assertNull(hand);
        var moved = field.read(second, target);
        assertEquals(actor.uuid(), moved.owner());
        assertEquals(mature.origin(), moved.element().origin());
        assertEquals(mature.stored(), moved.element().stored());
        assertTrue(moved.element().mature());
        hand = copy;
        assertEquals(Outcome.REJECTED, await(transfers.sow(player, first, source, 3, copy)));
        assertNull(field.read(first, source).element());
        verify(exchange).debit(any(), any(), any(), any(), anyInt(), any(), any());
    }

    /** 第一块田预留后卸载且未扣种。重载撞上第二块田同粒在途，待其结案后原田应自行解锁。 */
    @Test
    void abandonedReservationReleasesAfterTheSameSeedIsPlantedElsewhere() throws Exception {
        var first = place(5, source, CropFieldState.empty(0).planted(actor.uuid(), mature));
        when(exchange.exchange(eq(player), eq(actor), any(), anyString(), eq(-1), isNull(), anyList(), any()))
                .thenAnswer(this::acceptCarry);
        assertEquals(Outcome.COMMITTED, await(transfers.take(player, first, source, mature.origin().plantId(),
                mature.revision())));
        var empty = field.read(first, source);
        var pos = FoliaBlockPosition.capture(first);
        var key = ElementTicket.planting(ElementSeedItem.id(items, hand));
        proofs.add(completedFuture(false));
        assertEquals(Outcome.UNCERTAIN, await(transfers.sow(player, first, source, 3, hand)));
        var abandoned = ElementTicket.MARKER.read(region.chunk, pos).orElseThrow();
        assertEquals(empty, field.read(first, source));

        var debit = new CompletableFuture<Outcome>();
        when(exchange.debit(eq(player), eq(actor), eq(key), anyString(), eq(3), any(), any())).thenReturn(debit);
        var planting = transfers.sow(player, second, target, 3, hand);
        var destination = FoliaBlockPosition.capture(second);
        var paid = saved.get(destination);
        verify(exchange).debit(eq(player), eq(actor), eq(key), eq(paid), eq(3), any(), any());
        when(exchange.pending(key)).thenReturn(true);
        transfers.recover(first, source);
        assertEquals(abandoned, ElementTicket.MARKER.read(region.chunk, pos).orElseThrow());
        assertNull(field.read(second, target).element());

        when(exchange.pending(key)).thenReturn(false);
        receipts.put(key, paid);
        hand = null;
        debit.complete(Outcome.COMMITTED);
        assertEquals(Outcome.COMMITTED, await(planting));
        assertFalse(ElementTicket.pending(first));
        assertEquals(empty, field.read(first, source));
        var replanted = field.read(second, target).element();
        assertEquals(mature.origin(), replanted.origin());
        assertEquals(mature.stored(), replanted.stored());
        assertEquals(mature.revision() + 1, replanted.revision());
        assertTrue(replanted.mature());
        assertEquals(Outcome.REJECTED, await(transfers.take(player, second, target, mature.origin().plantId(),
                mature.revision())));

        var released = saved.get(pos);
        var negative = ElementTicket.parse(pos, source, released, breeding);
        assertEquals(abandoned, negative.payload());
        assertTrue(negative.settled() < 0);
        ElementTicket.MARKER.write(region.chunk, pos, released);
        transfers.recover(first, source);
        assertFalse(ElementTicket.pending(first));
        assertEquals(empty, field.read(first, source));
        assertEquals(replanted, field.read(second, target).element());

        // 已发布的正票若碰到另一尝试的成交原文，必须保留原株和待核保护，不能套用旧空田的解锁规则。
        var positive = saved.get(destination);
        ElementTicket.MARKER.write(region.chunk, destination, positive);
        receipts.put(key, abandoned);
        transfers.recover(second, target);
        assertEquals(positive, ElementTicket.MARKER.read(region.chunk, destination).orElseThrow());
        assertEquals(replanted, field.read(second, target).element());
        verify(exchange).debit(any(), any(), any(), any(), anyInt(), any(), any());
    }

    /** 玩家票未恢复时保留原株。匹配后像可重复核实，异文不能替本田解锁。 */
    @ParameterizedTest
    @ValueSource(strings = {"成交", "未成交", "异文"})
    void recoverOnlyTheOriginalTakeWithoutIssuingAnotherItem(String receipt) throws Exception {
        var first = place(5, source, CropFieldState.empty(0).planted(actor.uuid(), mature));
        when(exchange.exchange(eq(player), eq(actor), any(), anyString(), eq(-1), isNull(), anyList(), any()))
                .thenReturn(completedFuture(Outcome.UNCERTAIN));
        assertEquals(Outcome.UNCERTAIN, await(transfers.take(player, first, source, mature.origin().plantId(),
                mature.revision())));
        var pos = FoliaBlockPosition.capture(first);
        var marker = ElementTicket.MARKER.read(region.chunk, pos).orElseThrow();
        var original = ElementTicket.parse(pos, source, marker, breeding);
        assertEquals(mature, field.read(first, source).element());
        transfers.close();
        if (!receipt.equals("未成交")) {
            receipts.put(original.id(), receipt.equals("成交") ? original.payload() : "另一笔操作");
        }
        var restored = new CompletableFuture<Void>();
        when(exchange.restored()).thenReturn(restored);
        when(exchange.ready()).thenReturn(false);
        transfers = new ElementTransfers(field, breeding, blocks, saves, execution, players, storage, exchange,
                items, LABELS, logger, practice, supply);
        transfers.initialize(mock(JavaPlugin.class));
        transfers.recover(first, source);
        assertEquals(marker, ElementTicket.MARKER.read(region.chunk, pos).orElseThrow());
        proofs.add(completedFuture(false));
        when(exchange.ready()).thenReturn(true);
        restored.complete(null);
        assertTrue(ElementTicket.pending(first));
        if (receipt.equals("异文")) {
            assertEquals(marker, ElementTicket.MARKER.read(region.chunk, pos).orElseThrow());
            assertEquals(mature, field.read(first, source).element());
        } else {
            var after = field.read(first, source);
            assertEquals(receipt.equals("成交") ? null : mature, after.element());
            transfers.recover(first, source);
            assertFalse(ElementTicket.pending(first));
            assertEquals(after, field.read(first, source));
        }
        verify(exchange).exchange(any(), any(), any(), any(), anyInt(), any(), anyList(), any());
        verify(exchange, never()).debit(any(), any(), any(), any(), anyInt(), any(), any());
    }

    private static Outcome await(CompletionStage<Outcome> stage) throws Exception {
        return stage.toCompletableFuture().get(3, TimeUnit.SECONDS);
    }
}
