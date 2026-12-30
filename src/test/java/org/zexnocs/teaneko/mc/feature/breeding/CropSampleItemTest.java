package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuSession;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.menu.IFoliaInventoryMenu;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropPedigree;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

import static net.kyori.adventure.text.Component.text;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.breeding.CropTestData.LABELS;

/**
 * 通过物品注册表、主手交互及真实菜单按钮，验证前端不接受空模板、换手或过期封样。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.13.0
 * @version MC-1.14.0
 */
class CropSampleItemTest {
    private final CropSampleItem definition = new CropSampleItem(LABELS);
    private final IFoliaItemDefinition amber = mock(IFoliaItemDefinition.class);
    private final FoliaItemService items = new FoliaItemService(() -> List.of(definition, amber));
    private final CropBreeding breeding = CropTestData.breeding();
    private final CropSamples samples = mock(CropSamples.class);
    private final CropField field = mock(CropField.class);
    private final FoliaBlockService blocks = mock(FoliaBlockService.class);
    private final FoliaMenuService menus = mock(FoliaMenuService.class);
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final CropSampleMenu menu = new CropSampleMenu(items, samples, field, blocks, breeding, LABELS, menus,
            execution, mock(ILogger.class));
    private final Player player = mock(Player.class);
    private final PlayerInventory inventory = mock(PlayerInventory.class);
    private final FoliaOnlinePlayerRef ref = new FoliaOnlinePlayerRef(UUID.randomUUID(), "玩家", UUID.randomUUID());
    private final FoliaMenuActionFixture actions = new FoliaMenuActionFixture(player, ref, UUID.randomUUID());
    private final UUID id = UUID.randomUUID();
    private Map<Integer, FoliaMenuButton> buttons = Map.of();
    private FoliaMenuActionFixture.Deposit deposit;
    private MockedStatic<ItemStack> factory;
    private ItemStack sample;

    @BeforeAll
    static void registries() {
        FoliaMenuTypeFixture.initialize();
        doReturn(mock(ItemType.class)).when(Registry.ITEM).get(Material.CLOCK.getKey());
        doReturn(mock(ItemType.class)).when(Registry.ITEM).get(Material.PAPER.getKey());
    }

    @BeforeEach
    void register() {
        var stacks = new FoliaItemStackFixture();
        factory = mockStatic(ItemStack.class);
        factory.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
        factory.when(() -> ItemStack.deserializeBytes(any())).thenAnswer(call -> stacks.restore(call.getArgument(0)));
        var plugin = mock(JavaPlugin.class);
        var server = mock(Server.class);
        when(plugin.namespace()).thenReturn("teanekomc");
        when(plugin.getServer()).thenReturn(server);
        var manager = mock(PluginManager.class);
        when(server.getPluginManager()).thenReturn(manager);
        when(amber.key()).thenReturn(CropSamples.AMBER);
        when(amber.version()).thenReturn(1);
        when(amber.createStack()).thenAnswer(call -> ItemStack.of(Material.PAPER));
        items.initialize(plugin);
        menu.initialize(plugin);
        sample = CropSampleItem.create(items, id);
    }

    @AfterEach
    void release() {
        menu.close();
        breeding.close();
        items.close();
        if (factory != null) {
            factory.close();
        }
    }

    @Test
    void onlyIntactSingleSamplesCarryAUsableId() {
        assertEquals(new NamespacedKey("teaneko", "crop_sample"), items.keyOf(sample).orElseThrow());
        assertEquals(id, CropSampleItem.id(items, sample.clone()));
        assertNull(CropSampleItem.id(items, items.create(definition.key(), 1)));
        assertFalse(items.modelCategories().containsKey(definition.key()));
        assertFalse(breeding.seedKeys().contains(definition.key()));
        assertFalse(sample.getPersistentDataContainer().has(ICropSeedItem.STRAIN));
        assertFalse(FoliaIngredientMatchers.material(sample.getType()).matches(sample, items));
        assertNull(CropSampleItem.id(items, sample.asQuantity(2)));
        var forged = ItemStack.of(sample.getType());
        forged.editPersistentDataContainer(data ->
                data.set(CropSampleItem.SAMPLE, PersistentDataType.STRING, id.toString()));
        assertNull(CropSampleItem.id(items, forged));
        var changed = sample.clone();
        changed.editPersistentDataContainer(data -> data.set(ICropSeedItem.STRAIN, PersistentDataType.BYTE_ARRAY,
                CropData.seed(breeding.species(NekoCrops.CAT_TAIL).initial())));
        assertNull(CropSampleItem.id(items, changed));
        var model = sample.clone();
        model.editMeta(meta -> meta.setItemModel(new NamespacedKey("teaneko", "crops/journal/back")));
        assertNull(CropSampleItem.id(items, model));
        var version = sample.clone();
        version.editPersistentDataContainer(data -> data.set(new NamespacedKey("teanekomc", "item/version"),
                PersistentDataType.INTEGER, 99));
        assertNull(CropSampleItem.id(items, version));
        var shortId = sample.clone();
        shortId.editPersistentDataContainer(data -> data.set(CropSampleItem.SAMPLE, PersistentDataType.STRING,
                "1-2-3-4-5"));
        assertNull(CropSampleItem.id(items, shortId));
        sample.editPersistentDataContainer(data -> data.set(CropSampleItem.SAMPLE, PersistentDataType.INTEGER, 1));
        assertNull(CropSampleItem.id(items, sample));
    }

    /** 菜单服务在原连接绘制页面，样本服务提供实际子粒和亲本，确认后的核销由服务端独立验证。 */
    private void holdSample() {
        when(player.getUniqueId()).thenReturn(ref.uuid());
        when(player.getName()).thenReturn(ref.name());
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.isOnline()).thenReturn(true);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getHeldItemSlot()).thenReturn(3);
        when(inventory.getItem(3)).thenReturn(sample);
        when(execution.visitOwnedPlayer(any(), any())).thenAnswer(call -> {
            BiConsumer<FoliaOnlinePlayerRef, Player> visit = call.getArgument(1);
            visit.accept(ref, player);
            return true;
        });
        when(execution.runForPlayer(eq(ref), any())).thenAnswer(call -> {
            Consumer<Player> visit = call.getArgument(1);
            visit.accept(player);
            return CompletableFuture.completedFuture(null);
        });
        when(menus.hasMenuResources(player)).thenReturn(true);
        when(menus.openForViewer(eq(ref), eq(""), any())).thenAnswer(call -> {
            Function<Player, IFoliaInventoryMenu> render = call.getArgument(2);
            try {
                buttons = render.apply(player).buttons();
                return CompletableFuture.completedFuture(null);
            } catch (CancellationException cancelled) {
                return CompletableFuture.failedFuture(cancelled);
            }
        });
        when(menus.updateForViewer(eq(ref), eq(actions.session()), isNull(), any())).thenAnswer(call -> {
            Function<Player, Map<Integer, FoliaMenuButton>> render = call.getArgument(3);
            buttons = render.apply(player);
            return CompletableFuture.completedFuture(null);
        });
        var plant = breeding.species(NekoCrops.CAT_TAIL).initial();
        var first = new CropParent(0, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), 1);
        var second = new CropParent(8, breeding.starter(Material.DANDELION).orElseThrow(), 1);
        var pedigree = new CropPedigree(first, second, 4.5, 3.5, 3, plant);
        var seed = new CropStrain(NekoCrops.CAT_TAIL, 0, 176, 5, 4, 3, Map.of("early", 1));
        when(samples.lookup(id)).thenReturn(new CropSamples.Origin(UUID.randomUUID(), plant, pedigree, seed, 123));
    }

    @Test
    void inspectActualSeedAndConfirmOnceInTheSameWindow() throws Exception {
        holdSample();
        menu.interact(new PlayerInteractEvent(player, Action.RIGHT_CLICK_AIR, sample, null, BlockFace.SELF,
                EquipmentSlot.OFF_HAND));
        assertTrue(buttons.isEmpty());
        var event = new PlayerInteractEvent(player, Action.RIGHT_CLICK_AIR, sample, null, BlockFace.SELF,
                EquipmentSlot.HAND);
        menu.interact(event);
        assertEquals(Event.Result.DENY, event.useItemInHand());
        var lines = actions.icon(buttons, 2).getItemMeta().lore().stream()
                .map(PlainTextComponentSerializer.plainText()::serialize).toList();
        assertTrue(lines.contains(LABELS.field("sample.origin", Map.of(
                "first", LABELS.messages.text("species.teaneko.wheat_seedling"),
                "second", LABELS.messages.text("species.teaneko.dandelion_seedling")))));
        assertTrue(lines.contains(LABELS.field("growth.base", Map.of("seconds", 176))));
        assertTrue(lines.stream().anyMatch(line -> line.contains(LABELS.traitName("early"))));
        actions.click(buttons, 6, ClickType.LEFT);
        actions.click(buttons, 6, ClickType.LEFT);
        assertFalse(buttons.containsKey(4));
        actions.click(buttons, 6, ClickType.LEFT);
        actions.click(buttons, 4, ClickType.RIGHT);
        verify(samples, never()).restore(any(), anyInt(), any());
        when(samples.restore(eq(player), eq(3), any())).thenReturn(CompletableFuture.completedFuture(CropSamples.Result.OK));
        actions.click(buttons, 4, ClickType.LEFT);
        verify(player).sendMessage(LABELS.field("sample.restored"));
        when(samples.lookup(id)).thenReturn(null);
        buttons = Map.of();
        menu.interact(new PlayerInteractEvent(player, Action.RIGHT_CLICK_AIR, sample, null, BlockFace.SELF,
                EquipmentSlot.HAND));
        assertTrue(buttons.isEmpty());
        verify(player).sendMessage(LABELS.field("sample.invalid"));
        verify(samples).restore(eq(player), eq(3), argThat(sample::isSimilar));
    }

    /** 走原始命中和同包的方块分发。迟到拒绝时，引导不再提交候选。 */
    private void dispatch(Block clicked, FoliaBlockInstance instance, Consumer<PlayerInteractEvent> beforeDecision) {
        when(clicked.getType()).thenReturn(instance.carrier());
        when(blocks.find(clicked)).thenReturn(Optional.of(instance));
        var event = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, sample, clicked, BlockFace.UP,
                EquipmentSlot.HAND);
        var packet = new FoliaPlacementUse.Interaction();
        packet.scope().run(() -> {
            menu.interact(event);
            assertNotEquals(Event.Result.DENY, event.useInteractedBlock());
            assertNotEquals(Event.Result.DENY, event.useItemInHand());
            assertFalse(FoliaPlacementUse.Interaction.dispatch(event, failure -> fail(failure), () -> {
                menu.request(ref, player, clicked, sample);
                return true;
            }));
            assertTrue(packet.requested(event));
            verifyNoInteractions(menus);
            beforeDecision.accept(event);
            if (event.useInteractedBlock() != Event.Result.DENY && event.useItemInHand() != Event.Result.DENY) {
                assertTrue(packet.commit(event));
            }
        });
    }

    /** 保留真实菜单选槽、报价失效和原窗确认行为，成交边界只观察送出的实物副本。 */
    private EmptyRack openRack(ItemStack cost, boolean upper) {
        holdSample();
        var clicked = mock(Block.class);
        var rack = new EmptyRack(new FoliaBlockPosition(UUID.randomUUID(), 6, 64, 7),
                new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(), Material.FARMLAND),
                new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.LIGHT), 12, 4);
        when(field.emptyRack(eq(player), same(clicked), anyLong())).thenReturn(rack);
        when(samples.current(player, rack)).thenReturn(true);
        var basis = new CropLot.Basis("旧版", "正式", "a".repeat(64), 1,
                Map.of("GRAIN", 100), Map.of("FLUFF", 100), Map.of("GRAIN", 50, "FLUFF", 50));
        var preview = ElementOrigin.derive(id, samples.lookup(id).seed(), basis);
        when(samples.preview(id)).thenReturn(preview);
        var empty = ItemStack.of(Material.AIR);
        empty.setAmount(0);
        when(player.getItemOnCursor()).thenReturn(empty);
        when(inventory.getItem(17)).thenReturn(cost);
        var session = mock(FoliaMenuSession.class);
        when(session.id()).thenReturn(actions.session());
        when(menus.openSession(eq(ref), eq(""), any())).thenAnswer(call -> {
            Function<Player, IFoliaInventoryMenu> factory = call.getArgument(2);
            assertTrue(factory.apply(player).buttons().isEmpty());
            return CompletableFuture.completedFuture(session);
        });
        when(menus.watchDepositForViewer(eq(ref), eq(actions.session()), isNull(), any(), any())).thenAnswer(call -> {
            Function<Runnable, AutoCloseable> subscribe = call.getArgument(3);
            deposit = actions.deposit(call.getArgument(4));
            subscribe.apply(() -> buttons = deposit.draw());
            buttons = deposit.draw();
            return CompletableFuture.completedFuture(null);
        });
        dispatch(clicked, upper ? rack.rack() : rack.field(), event -> {});
        verify(field).emptyRack(eq(player), same(clicked), anyLong());
        verify(field).watch(eq(rack.soil()), any());
        return rack;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rackRequiresARealAmberSelectionAndLeftConfirmationOfOneFromTheOriginalStack(boolean upper) throws Exception {
        var cost = items.create(CropSamples.AMBER, 7);
        var rack = openRack(cost, upper);
        var paper = ItemStack.of(Material.PAPER);
        when(inventory.getItem(18)).thenReturn(paper);
        deposit.select(18, ClickType.LEFT);
        deposit.click(4, ClickType.LEFT);
        deposit.select(17, ClickType.LEFT);
        var lines = actions.icon(deposit.draw(), 4).getItemMeta().lore().stream()
                .map(PlainTextComponentSerializer.plainText()::serialize).toList();
        assertEquals(List.of(LABELS.field("initial.cost"), LABELS.field("initial.gain")), lines);
        deposit.click(8, ClickType.LEFT);
        deposit.click(4, ClickType.LEFT);
        deposit.select(17, ClickType.RIGHT);
        deposit.click(4, ClickType.RIGHT);
        verify(samples, never()).cultivate(any(), anyInt(), any(), any(), anyInt(), any());
        when(samples.cultivate(eq(player), eq(3), any(), eq(rack), eq(17), any()))
                .thenReturn(CompletableFuture.completedFuture(CropSamples.Result.OK));
        deposit.click(4, ClickType.LEFT);
        verify(samples).cultivate(eq(player), eq(3), argThat(it -> it != sample && sample.isSimilar(it)),
                eq(rack), eq(17), argThat(it -> it != cost && it.getAmount() == 7 && cost.isSimilar(it)));
        verify(samples, never()).restore(any(), anyInt(), any());
        verify(player).sendMessage(LABELS.field("initial.done"));
    }

    @Test
    void changedAmberAndAReplacedRackInvalidateTheQuoteButNotFreeUnsealing() throws Exception {
        var cost = items.create(CropSamples.AMBER, 2);
        var rack = openRack(cost, false);
        deposit.select(17, ClickType.LEFT);
        cost.setAmount(1);
        deposit.click(4, ClickType.LEFT);
        deposit.select(17, ClickType.LEFT);
        when(samples.current(player, rack)).thenReturn(false);
        var stale = deposit.draw();
        assertEquals(LABELS.field("initial.changed"), PlainTextComponentSerializer.plainText()
                .serialize(actions.icon(stale, 4).getItemMeta().itemName()));
        deposit.click(4, ClickType.LEFT);
        verify(samples, never()).cultivate(any(), anyInt(), any(), any(), anyInt(), any());
        deposit.click(0, ClickType.LEFT);
        when(samples.restore(eq(player), eq(3), any())).thenReturn(CompletableFuture.completedFuture(CropSamples.Result.OK));
        actions.click(buttons, 4, ClickType.LEFT);
        verify(samples).restore(eq(player), eq(3), argThat(sample::isSimilar));
    }

    @Test
    void closingTheWindowCannotSubstituteRenamedAmberOfTheSameCount() throws Exception {
        var cost = items.create(CropSamples.AMBER, 7);
        openRack(cost, true);
        deposit.select(17, ClickType.LEFT);
        doAnswer(call -> {
            cost.editMeta(meta -> meta.displayName(text("另一叠芽珀")));
            return null;
        }).when(player).closeInventory();
        deposit.click(4, ClickType.LEFT);
        verify(player).sendMessage(LABELS.field("initial.amberChanged"));
        verify(samples, never()).cultivate(any(), anyInt(), any(), any(), anyInt(), any());
    }

    @Test
    void insufficientHistoricalEvidenceOffersOnlyFreeUnsealing() throws Exception {
        holdSample();
        var clicked = mock(Block.class);
        when(field.emptyRack(eq(player), same(clicked), anyLong())).thenReturn(mock(EmptyRack.class));
        dispatch(clicked, new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(), Material.FARMLAND), event -> {});
        verify(player).sendMessage(LABELS.field("initial.evidence"));
        verify(menus, never()).openSession(any(), anyString(), any());
        actions.click(buttons, 6, ClickType.LEFT);
        when(samples.restore(eq(player), eq(3), any())).thenReturn(CompletableFuture.completedFuture(CropSamples.Result.OK));
        actions.click(buttons, 4, ClickType.LEFT);
        verify(samples).restore(eq(player), eq(3), argThat(sample::isSimilar));
    }

    @ParameterizedTest
    @ValueSource(strings = {"拒绝物品", "拒绝方块", "换手", "换架"})
    void noMenuBeforeTheFinalDecisionOrAfterSubstitution(String change) {
        holdSample();
        var clicked = mock(Block.class);
        var rack = new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.LIGHT);
        when(blocks.find(clicked)).thenReturn(Optional.of(rack));
        menu.request(ref, player, clicked, sample);
        dispatch(clicked, rack, event -> {
            switch (change) {
                case "拒绝物品" -> event.setUseItemInHand(Event.Result.DENY);
                case "拒绝方块" -> event.setUseInteractedBlock(Event.Result.DENY);
                case "换手" -> when(inventory.getHeldItemSlot()).thenReturn(4);
                case "换架" -> when(blocks.find(clicked)).thenReturn(Optional.of(
                        new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.LIGHT)));
            }
        });
        verifyNoInteractions(menus, field);
        verify(samples, never()).cultivate(any(), anyInt(), any(), any(), anyInt(), any());
    }

    @Test
    void unrelatedBlockStillOffersOnlyFreeUnsealing() throws Exception {
        holdSample();
        var clicked = mock(Block.class);
        var event = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, sample, clicked, BlockFace.UP,
                EquipmentSlot.HAND);
        menu.interact(event);
        assertEquals(Event.Result.DENY, event.useItemInHand());
        verifyNoInteractions(field);
        verify(samples, never()).preview(any());
        actions.click(buttons, 6, ClickType.LEFT);
        when(samples.restore(eq(player), eq(3), any()))
                .thenReturn(CompletableFuture.completedFuture(CropSamples.Result.OK));
        actions.click(buttons, 4, ClickType.LEFT);
        verify(samples).restore(eq(player), eq(3), argThat(sample::isSimilar));
    }

    @Test
    void oldLabelsRemainUsableButRenamingDuringConfirmationRequiresReopening() throws Exception {
        holdSample();
        sample.editMeta(meta -> {
            meta.itemName(text("旧版封样"));
            meta.lore(List.of(text("旧版说明")));
        });
        assertEquals(id, CropSampleItem.id(items, sample));
        assertEquals(text("旧版封样"), sample.getItemMeta().itemName());
        // 保留同一对象和核验号，模拟确认期间原槽的展示组件被改动。
        confirmAfter(() -> sample.editMeta(meta -> meta.displayName(text("留给春天"))));
        verify(samples, never()).restore(any(), anyInt(), any());
        verify(player).sendMessage(LABELS.field("sample.invalid"));
        when(samples.restore(eq(player), eq(3), any())).thenReturn(CompletableFuture.completedFuture(CropSamples.Result.OK));
        menu.interact(new PlayerInteractEvent(player, Action.RIGHT_CLICK_AIR, sample, null, BlockFace.SELF,
                EquipmentSlot.HAND));
        actions.click(buttons, 6, ClickType.LEFT);
        actions.click(buttons, 4, ClickType.LEFT);
        verify(samples).restore(eq(player), eq(3), argThat(item -> item != sample && sample.isSimilar(item)));
        assertEquals(text("留给春天"), sample.getItemMeta().displayName());
        assertEquals(List.of(text("旧版说明")), sample.getItemMeta().lore());
    }

    @Test
    void closingTheConfirmWindowCannotSubstituteAnotherCopyOfTheSameSample() throws Exception {
        holdSample();
        var renamed = sample.clone();
        renamed.editMeta(meta -> meta.displayName(text("同号副本")));
        assertEquals(id, CropSampleItem.id(items, renamed));
        doAnswer(call -> {
            when(inventory.getItem(3)).thenReturn(renamed);
            return null;
        }).when(player).closeInventory();
        menu.interact(new PlayerInteractEvent(player, Action.RIGHT_CLICK_AIR, sample, null, BlockFace.SELF,
                EquipmentSlot.HAND));
        actions.click(buttons, 6, ClickType.LEFT);
        actions.click(buttons, 4, ClickType.LEFT);
        verify(player).sendMessage(LABELS.field("sample.invalid"));
        verify(samples, never()).restore(any(), anyInt(), any());
    }

    @Test
    void confirmationRejectsSlotSampleAndModeChanges() throws Exception {
        holdSample();
        var other = CropSampleItem.create(items, UUID.randomUUID());
        confirmAfter(() -> when(inventory.getHeldItemSlot()).thenReturn(4));
        when(inventory.getHeldItemSlot()).thenReturn(3);
        confirmAfter(() -> when(inventory.getItem(3)).thenReturn(other));
        when(inventory.getItem(3)).thenReturn(sample);
        confirmAfter(() -> when(player.getGameMode()).thenReturn(GameMode.CREATIVE));
        verify(samples, never()).restore(any(), anyInt(), any());
        verify(player, times(2)).sendMessage(LABELS.field("sample.invalid"));
        verify(player).sendMessage(LABELS.field("sample.survival"));
    }

    private void confirmAfter(Runnable change) throws Exception {
        menu.interact(new PlayerInteractEvent(player, Action.RIGHT_CLICK_AIR, sample, null, BlockFace.SELF,
                EquipmentSlot.HAND));
        actions.click(buttons, 6, ClickType.LEFT);
        change.run();
        actions.click(buttons, 4, ClickType.LEFT);
    }
}
