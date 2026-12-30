package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryPacking;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropPedigree;

import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static net.kyori.adventure.text.Component.text;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.breeding.CropTestData.LABELS;

/**
 * 从真实定收凭据还原所选子粒，验证育成与拆封互斥、现场复验和普通种袋的合堆身份。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.13.0
 * @version MC-1.14.0
 */
class CropSampleRedemptionTest {
    private final CropBreeding breeding = CropTestData.breeding();
    private final CropSampleItem definition = new CropSampleItem(LABELS);
    private final IFoliaItemDefinition amber = mock(IFoliaItemDefinition.class);
    private final FoliaItemService items = new FoliaItemService(() -> List.of(definition, amber, new ElementSeedItem(LABELS),
            PlanterCropFixture.ITEMS.stream().filter(item -> item.key().equals(NekoCrops.CAT_TAIL))
                    .findFirst().orElseThrow()));
    private final IFoliaPlayerExchange exchange = mock(IFoliaPlayerExchange.class);
    private final FoliaPlayerDirectory players = mock(FoliaPlayerDirectory.class);
    private final FoliaStorageService storage = mock(FoliaStorageService.class);
    private final CropField field = spy(new CropField(mock(FoliaBlockService.class), breeding, mock(CropVisuals.class),
            mock(ILogger.class), exchange, mock(FoliaExecutionService.class)));
    private final CropSamples samples = new CropSamples(field, breeding, mock(FoliaBlockService.class),
            mock(FoliaBlockPersistence.class), players, storage, exchange, items, LABELS, mock(ILogger.class));
    private final Player player = mock(Player.class);
    private final PlayerInventory inventory = mock(PlayerInventory.class);
    private final FoliaOnlinePlayerRef actor = new FoliaOnlinePlayerRef(UUID.randomUUID(), "玩家", UUID.randomUUID());
    private final UUID id = UUID.randomUUID();
    private final Map<UUID, String> receipts = new HashMap<>();
    private final CropStrain selected = new CropStrain(NekoCrops.CAT_TAIL, 3, 171, 12, 16, 18,
            Map.of("spring", 2, "reserve", 1));
    private MockedStatic<ItemStack> factory;
    private CropPlant plant;
    private ItemStack sealed;
    private String encoded;

    @BeforeAll
    static void registries() {
        FoliaMenuTypeFixture.initialize();
        for (var material : List.of(Material.PAPER, Material.CLOCK, Material.TORCHFLOWER_SEEDS)) {
            doReturn(mock(ItemType.class)).when(Registry.ITEM).get(material.getKey());
        }
    }

    @BeforeEach
    void prepare() {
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
        when(storage.available()).thenReturn(true);
        samples.initialize(plugin);
        when(exchange.ready()).thenReturn(true);
        when(exchange.committed(any())).thenAnswer(call -> Optional.ofNullable(receipts.get(call.getArgument(0))));
        when(players.referenceOf(player)).thenReturn(actor);
        when(player.isOnline()).thenReturn(true);
        when(player.isValid()).thenReturn(true);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getHeldItemSlot()).thenReturn(3);
        sealed = CropSampleItem.create(items, id);
        when(inventory.getItem(3)).thenReturn(sealed);

        var first = new CropParent(0, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), 1);
        var second = new CropParent(8, breeding.starter(Material.DANDELION).orElseThrow(), 1);
        var strain = breeding.species(NekoCrops.CAT_TAIL).initial();
        var birth = new CropPedigree(first, second, 4.5, 3.5, 3, strain);
        plant = new CropPlant(UUID.randomUUID(), strain, 2, birth, strain.growthMillis(), 0, 2, 0, 0, strain).stopped();
        var rules = breeding.snapshot().config();
        var child = rules.species().get(strain.species());
        var basis = new CropLot.Basis(rules.release(), rules.channel(), rules.rulesSha256(), child.tier(),
                rules.species().get(first.strain().species()).pollen(),
                rules.species().get(second.strain().species()).pollen(), child.target());
        var groups = new LinkedHashMap<CropStrain, Integer>();
        groups.put(strain, 1);
        groups.put(selected, 1);
        var lot = new CropLot(id, UUID.randomUUID(), plant.matureAt(), 0, false, new CropHarvest(1, 2, List.of()),
                groups, basis, true);
        var plot = new CropFieldState(false, 0, -1, -1, plant, lot);
        encoded = Base64.getEncoder().encodeToString(CropData.field(plot));
        receipts.put(id, CropData.receipt(encoded, 2));
    }

    @AfterEach
    void release() {
        samples.close();
        field.close();
        breeding.close();
        items.close();
        if (factory != null) {
            factory.close();
        }
    }

    @Test
    void selectedSeedRedeemsOnceAndStacksWithTheSameOrdinaryStrain() throws Exception {
        var template = items.create(definition.key(), 1);
        template.editPersistentDataContainer(data -> data.set(CropSampleItem.SAMPLE, PersistentDataType.STRING,
                id.toString()));
        assertTrue(sealed.isSimilar(template));
        sealed.editMeta(meta -> {
            meta.itemName(text("早期封样"));
            meta.lore(List.of(text("此前的说明")));
            meta.displayName(text("春种"));
        });
        var before = sealed.clone();
        assertEquals(new CropSamples.Origin(plant.id(), plant.strain(), plant.pedigree(), selected, plant.matureAt()),
                samples.lookup(id));

        var ordinary = ICropSeedItem.create(items, breeding.species(selected.species()), selected, 7, LABELS);
        var bag = new ItemStack[]{ordinary};
        when(exchange.exchange(eq(player), eq(actor), any(), anyString(), eq(3), any(ItemStack.class), anyList(), any()))
                .thenAnswer(call -> {
                    ItemStack input = call.getArgument(5);
                    assertTrue(before.isSimilar(input));
                    assertEquals(id, CropSampleItem.id(items, input));
                    Predicate<Player> authorized = call.getArgument(7);
                    assertTrue(authorized.test(player));
                    List<ItemStack> outputs = call.getArgument(6);
                    assertEquals(1, outputs.size());
                    var seed = outputs.getFirst();
                    assertEquals(1, seed.getAmount());
                    assertEquals(selected, ICropSeedItem.read(seed, items.keyOf(seed).orElseThrow(), breeding));
                    assertFalse(seed.getPersistentDataContainer().has(CropSampleItem.SAMPLE));
                    assertEquals(1, FoliaInventoryPacking.fitBatches(bag, seed, 64, 1, 1));
                    assertNull(receipts.putIfAbsent(call.getArgument(2), call.getArgument(3)));
                    return completedFuture(IFoliaPlayerExchange.Outcome.COMMITTED);
                });
        assertEquals(CropSamples.Result.OK, restore());
        assertEquals(8, bag[0].getAmount());
        assertEquals(CropData.receipt(encoded, 2), receipts.get(id));
        assertNull(samples.lookup(id));
        // 让同号原件仍出现在原槽，排除仅靠清空背包防重的实现。
        assertEquals(CropSamples.Result.CHANGED, restore());
        sealed.editMeta(meta -> meta.displayName(text("重命名也不能再次拆封")));
        assertEquals(CropSamples.Result.CHANGED, restore());
        verify(exchange).exchange(eq(player), eq(actor), any(), anyString(), eq(3), any(), anyList(), any());
    }

    @Test
    void displayChangesInvalidateBothInitialAndFinalSlotChecksWithoutRedeeming() throws Exception {
        var opened = sealed.clone();
        sealed.editMeta(meta -> meta.lore(List.of(text("开窗后说明变化"))));
        assertEquals(id, CropSampleItem.id(items, sealed));
        assertEquals(CropSamples.Result.CHANGED,
                samples.restore(player, 3, opened).toCompletableFuture().get(3, TimeUnit.SECONDS));
        verify(exchange, never()).exchange(any(), any(), any(), any(), anyInt(), any(), anyList(), any());

        when(exchange.exchange(eq(player), eq(actor), any(), anyString(), eq(3), any(ItemStack.class), anyList(), any()))
                .thenAnswer(call -> {
                    Predicate<Player> authorized = call.getArgument(7);
                    assertTrue(authorized.test(player));
                    sealed.editMeta(meta -> meta.displayName(text("排队期间改名")));
                    assertEquals(id, CropSampleItem.id(items, sealed));
                    assertFalse(authorized.test(player));
                    return completedFuture(IFoliaPlayerExchange.Outcome.REJECTED);
                });
        assertEquals(CropSamples.Result.CHANGED, restore());
        assertNotNull(samples.lookup(id));
    }

    @Test
    void ordinaryReceiptOrSwitchingHandsCannotConsumeTheSample() throws Exception {
        receipts.put(id, CropData.receipt(encoded, 0));
        assertEquals(CropSamples.Result.CHANGED, restore());
        receipts.put(id, CropData.receipt(encoded, 2));
        when(inventory.getHeldItemSlot()).thenReturn(4);
        assertEquals(CropSamples.Result.CHANGED, restore());
        verify(exchange, never()).exchange(any(), any(), any(), any(), anyInt(), any(), anyList(), any());

        when(inventory.getHeldItemSlot()).thenReturn(3);
        when(exchange.exchange(eq(player), eq(actor), any(), anyString(), eq(3), any(ItemStack.class), anyList(), any()))
                .thenAnswer(call -> {
                    Predicate<Player> authorized = call.getArgument(7);
                    when(inventory.getHeldItemSlot()).thenReturn(4);
                    assertFalse(authorized.test(player));
                    return completedFuture(IFoliaPlayerExchange.Outcome.REJECTED);
                });
        assertEquals(CropSamples.Result.CHANGED, restore());
        var remaining = samples.lookup(id);
        assertNotNull(remaining);
        assertEquals(selected, remaining.seed());
    }

    private EmptyRack rack(FoliaChunkDataFixture region) {
        var soil = region.block(4, 72, 8, Material.FARMLAND);
        var rack = new EmptyRack(FoliaBlockPosition.capture(soil),
                new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(), Material.FARMLAND),
                new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.LIGHT), 23, 5);
        var world = soil.getWorld();
        when(player.getWorld()).thenReturn(world);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(world.getBlockAt(4, 72, 8)).thenReturn(soil);
        doReturn(rack).when(field).emptyRack(eq(player), same(soil), anyLong());
        return rack;
    }

    @Test
    void sameSampleCanBecomeEitherAnOrdinarySeedOrOneSignedInitialPlant() throws Exception {
        try (var region = new FoliaChunkDataFixture(0, 0)) {
            var rack = rack(region);
            var payment = items.create(CropSamples.AMBER, 7);
            when(inventory.getItem(19)).thenReturn(payment);
            var key = ElementTicket.redemption(id);
            var sample = sealed.clone();
            when(exchange.exchange(eq(player), eq(actor), eq(key), anyString(), eq(3), any(), eq(19), any(), any(), any()))
                    .thenAnswer(call -> {
                        Predicate<Player> allowed = call.getArgument(9);
                        when(exchange.pending(key)).thenReturn(true);
                        assertNull(samples.lookup(id));
                        assertTrue(allowed.test(player));
                        assertEquals(7, call.getArgument(7, ItemStack.class).getAmount());
                        var written = call.getArgument(8, ItemStack.class);
                        assertEquals(key, ElementSeedItem.id(items, written));
                        assertNull(CropSampleItem.id(items, written));
                        String payload = call.getArgument(3);
                        var plant = ElementTicket.carried(key, payload, breeding);
                        assertNotNull(plant);
                        assertEquals(selected, plant.origin().seed());
                        assertEquals(id, plant.origin().sampleId());
                        assertEquals(plant.origin().innate(), plant.stored());
                        assertNull(plant.running());
                        receipts.put(key, payload);
                        when(exchange.pending(key)).thenReturn(false);
                        return completedFuture(IFoliaPlayerExchange.Outcome.COMMITTED);
                    });
            assertEquals(selected, samples.preview(id).seed());
            assertEquals(CropSamples.Result.OK, samples.cultivate(player, 3, sample, rack, 19, payment.clone())
                    .toCompletableFuture().get(3, TimeUnit.SECONDS));
            verify(field).claimed(rack);
            assertNull(samples.preview(id));
            assertEquals(CropSamples.Result.CHANGED, restore());
            assertEquals(CropSamples.Result.CHANGED, samples.cultivate(player, 3, sample, rack, 19, payment.clone())
                    .toCompletableFuture().get(3, TimeUnit.SECONDS));
        }
    }

    @Test
    void changedStackOrOccupiedRackCanVetoAnAlreadyQueuedCultivation() throws Exception {
        try (var region = new FoliaChunkDataFixture(0, 0)) {
            var rack = rack(region);
            var payment = items.create(CropSamples.AMBER, 7);
            when(inventory.getItem(19)).thenReturn(payment);
            doReturn(true).when(field).borrowing(rack);
            assertEquals(CropSamples.Result.CHANGED, samples.cultivate(player, 3, sealed.clone(), rack, 19, payment.clone())
                    .toCompletableFuture().get(3, TimeUnit.SECONDS));
            doReturn(false).when(field).borrowing(rack);
            when(exchange.exchange(eq(player), eq(actor), any(), anyString(), eq(3), any(), eq(19), any(), any(), any()))
                    .thenAnswer(call -> {
                        Predicate<Player> allowed = call.getArgument(9);
                        assertTrue(allowed.test(player));
                        payment.setAmount(6);
                        assertFalse(allowed.test(player));
                        payment.setAmount(7);
                        doReturn(null).when(field).emptyRack(eq(player), any(), anyLong());
                        assertFalse(allowed.test(player));
                        return completedFuture(IFoliaPlayerExchange.Outcome.REJECTED);
                    });
            assertEquals(CropSamples.Result.CHANGED, samples.cultivate(player, 3, sealed.clone(), rack, 19, payment.clone())
                    .toCompletableFuture().get(3, TimeUnit.SECONDS));
            verify(field, never()).claimed(any());
            assertNotNull(samples.lookup(id));
        }
    }

    @Test
    void anotherAttemptCannotUseAnEmptyRackUntilTheOriginalIsDefinitelyRejected() throws Exception {
        try (var region = new FoliaChunkDataFixture(0, 0)) {
            var rack = rack(region);
            var payment = items.create(CropSamples.AMBER, 7);
            when(inventory.getItem(19)).thenReturn(payment);
            var pending = new CompletableFuture<IFoliaPlayerExchange.Outcome>();
            when(exchange.exchange(eq(player), eq(actor), any(), anyString(), eq(3), any(), eq(19), any(), any(), any()))
                    .thenReturn(pending).thenReturn(completedFuture(IFoliaPlayerExchange.Outcome.UNCERTAIN));
            var first = samples.cultivate(player, 3, sealed.clone(), rack, 19, payment.clone());
            assertEquals(CropSamples.Result.BUSY, samples.cultivate(player, 3, sealed.clone(), rack, 19, payment.clone())
                    .toCompletableFuture().get(3, TimeUnit.SECONDS));
            pending.complete(IFoliaPlayerExchange.Outcome.REJECTED);
            assertEquals(CropSamples.Result.CHANGED, first.toCompletableFuture().get(3, TimeUnit.SECONDS));
            for (int i = 0; i < 2; i++) {
                assertEquals(CropSamples.Result.BUSY, samples.cultivate(player, 3, sealed.clone(), rack, 19, payment.clone())
                        .toCompletableFuture().get(3, TimeUnit.SECONDS));
            }
            verify(exchange, times(2)).exchange(eq(player), eq(actor), any(), anyString(), eq(3), any(), eq(19),
                    any(), any(), any());
        }
    }

    private CropSamples.Result restore() throws Exception {
        return samples.restore(player, 3, sealed.clone()).toCompletableFuture().get(3, TimeUnit.SECONDS);
    }
}
