package org.zexnocs.teaneko.mc.feature.workshop.planter;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuSession;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.ICropSeedItem;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.itembrowser.FoliaItemBrowser;
import org.zexnocs.teaneko.mc.feature.workshop.api.IShipment;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Action;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Module;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.State;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.function.Function;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.bukkit.event.inventory.ClickType.LEFT;
import static org.bukkit.event.inventory.ClickType.RIGHT;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 在实体域夹具通过真实按钮执行选物、确认、提货与计时订阅，仅替代工坊事务和外部库存回执。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
class PlanterPanelTest extends PlanterTestFixture {
    private final IWorkshop workshop = mock(IWorkshop.class);
    private final IWorkshopEdit edit = mock(IWorkshopEdit.class);
    private final IShipment shipment = mock(IShipment.class);
    private final FoliaMenuService menus = mock(FoliaMenuService.class);
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final Player viewer = mock(Player.class);
    private final PlayerInventory inventory = mock(PlayerInventory.class);
    private final ItemStack[] storage = new ItemStack[36];
    private final List<WorkshopRequest> requests = new ArrayList<>();
    private final FoliaOnlinePlayerRef actor = new FoliaOnlinePlayerRef(UUID.randomUUID(), "主人", UUID.randomUUID());
    private MachineRef ref;
    private FoliaMenuActionFixture actions;
    private FoliaMenuActionFixture.Deposit deposit;
    private Component title;
    private MockedStatic<WorkshopIcons> icons;
    private PlanterPanel panel;
    private State state = EMPTY;
    private long revision = 1;
    private int capacity = 64;
    private Map<Integer, FoliaMenuButton> buttons;
    private AutoCloseable watching;
    private CompletableFuture<Void> timer;
    private Consumer<Player> tick;
    private Runnable redraw;
    private int subscriptions;

    @BeforeEach
    void panel() {
        icons = mockStatic(WorkshopIcons.class);
        icons.when(() -> WorkshopIcons.icon(anyString(), any(), anyBoolean()))
                .thenAnswer(call -> ItemStack.of(call.getArgument(1, Material.class)));
        panel = new PlanterPanel(workshop, shipment, cycle, items, mock(FoliaItemBrowser.class), menus, execution,
                content, mock(ILogger.class));
        when(viewer.getInventory()).thenReturn(inventory);
        when(viewer.getUniqueId()).thenReturn(actor.uuid());
        when(viewer.getGameMode()).thenReturn(GameMode.SURVIVAL);
        var cursor = ItemStack.of(Material.AIR, 0);
        when(viewer.getItemOnCursor()).thenReturn(cursor);
        when(inventory.getItem(anyInt())).thenAnswer(call -> storage[call.getArgument(0, Integer.class)]);
        when(execution.supplyForPlayer(eq(actor), any())).thenAnswer(call -> {
            Function<Player, ?> action = call.getArgument(1);
            return completedFuture(action.apply(viewer));
        });
        when(execution.runForPlayer(eq(actor), any())).thenAnswer(call -> {
            Consumer<Player> action = call.getArgument(1);
            action.accept(viewer);
            return completedFuture(null);
        });
        when(execution.runForPlayerLater(eq(actor), anyLong(), any())).thenAnswer(call -> {
            assertTrue(call.getArgument(1, Long.class) > 0);
            timer = new CompletableFuture<>();
            tick = call.getArgument(2);
            return timer;
        });
        when(menus.openSession(eq(actor), eq(""), any())).thenAnswer(call -> open(call.getArgument(2)));
        when(menus.watchDepositForViewer(eq(actor), any(), isNull(), any(), any())).thenAnswer(call -> {
            assertEquals(actions.session(), call.getArgument(1, UUID.class));
            leave();
            Function<Runnable, AutoCloseable> subscribe = call.getArgument(3);
            deposit = actions.deposit(call.getArgument(4));
            watching = subscribe.apply(() -> redraw = () -> buttons = deposit.draw());
            buttons = deposit.draw();
            return completedFuture(null);
        });
        when(menus.watchForViewer(eq(actor), any(), isNull(), any(), any())).thenAnswer(call -> {
            assertEquals(actions.session(), call.getArgument(1, UUID.class));
            leave();
            Function<Runnable, AutoCloseable> subscribe = call.getArgument(3);
            Function<Player, Map<Integer, FoliaMenuButton>> render = call.getArgument(4);
            watching = subscribe.apply(() -> redraw = () -> buttons = render.apply(viewer));
            buttons = render.apply(viewer);
            return completedFuture(null);
        });
        machine(PlanterContent.PLANTER);
    }

    private void machine(NamespacedKey type) {
        ref = new MachineRef(new FoliaBlockPosition(UUID.randomUUID(), 0, 64, 0), type, UUID.randomUUID(), actor.uuid());
        state = type.equals(PlanterContent.PLANTER) ? EMPTY : State.empty(type);
        when(workshop.authorized(viewer, ref)).thenReturn(true);
        when(workshop.revision(ref)).thenAnswer(ignored -> revision);
        when(workshop.read(eq(ref), eq("growth"), eq(State.class), any())).thenAnswer(ignored -> state);
        when(shipment.button(eq(ref), eq(actor), anyBoolean(), any()))
                .thenAnswer(ignored -> new FoliaMenuButton(ItemStack.of(Material.CHEST)));
        when(shipment.watch(eq(ref), any())).thenAnswer(ignored -> {
            subscriptions++;
            return (AutoCloseable) () -> subscriptions--;
        });
        when(edit.require(eq(ref), anyLong(), eq(true))).thenAnswer(call -> call.getArgument(1, Long.class) == revision);
        when(edit.read(eq(ref), eq("growth"), eq(State.class), any())).thenAnswer(ignored -> state);
        when(edit.deposit(anyInt(), any(), anyInt(), anyInt())).thenAnswer(call -> completedFuture(call.getArgument(3)));
        when(edit.withdraw(any(), anyInt())).thenAnswer(call ->
                completedFuture(Math.min(capacity, call.getArgument(1, Integer.class))));
        doAnswer(call -> {
            state = call.getArgument(2);
            revision++;
            return null;
        }).when(edit).write(eq(ref), eq("growth"), any());
        when(workshop.submit(eq(ref), eq(actor), any(), any())).thenAnswer(call -> {
            WorkshopRequest request = call.getArgument(2);
            requests.add(request);
            Function<IWorkshopEdit, CompletionStage<Integer>> work = call.getArgument(3);
            return work.apply(edit).thenApply(count -> new Transfer(request.opId(), count,
                    count == 0 ? Transfer.Status.REJECTED : Transfer.Status.COMMITTED));
        });
    }

    private CompletionStage<FoliaMenuSession> open(Function<Player, ?> render) throws Exception {
        leave();
        actions = new FoliaMenuActionFixture(viewer, actor, UUID.randomUUID());
        var session = mock(FoliaMenuSession.class);
        when(session.id()).thenReturn(actions.session());
        var menu = assertInstanceOf(FoliaMenu.class, render.apply(viewer));
        assertEquals(5, menu.rows());
        title = menu.title();
        buttons = menu.buttons();
        assertTrue(buttons.isEmpty(), () -> "首次订阅刷新前已出现栽培盆操作：" + buttons.keySet());
        return completedFuture(session);
    }

    /** 同窗动作由生产投料页消费报价，再让夹具读取刷新后的真实按钮。 */
    private void press(int slot, ClickType click) throws Exception {
        deposit.click(slot, click);
        buttons = deposit.draw();
    }

    private List<String> lore(int slot) {
        return actions.icon(buttons, slot).getItemMeta().lore().stream()
                .map(PlainTextComponentSerializer.plainText()::serialize).toList();
    }

    private void leave() throws Exception {
        if (watching != null) {
            watching.close();
            watching = null;
        }
        redraw = null;
    }

    @AfterEach
    void closePanel() throws Exception {
        try {
            leave();
            panel.close();
            assertEquals(0, subscriptions);
        } finally {
            icons.close();
        }
    }

    @Test
    void losingAccessBeforeResumingRejectsTheConfirmation() {
        state = seed(breeding.species(TWIN).initial());
        panel.open(ref, actor);
        when(workshop.authorized(viewer, ref)).thenReturn(false);
        assertThrows(CancellationException.class, () -> actions.click(buttons, 42, LEFT));
        verify(viewer).closeInventory();
        verifyNoInteractions(edit);
    }

    @Test
    void plantingAndAbortConfirmationShareTheMainSkinAndExpireOnUnload() throws Exception {
        when(menus.hasMenuResources(viewer)).thenReturn(true);
        panel.open(ref, actor);
        var main = actions.session();
        assertEquals(Key.key("teaneko", "menu/planter_live"), title.children().getFirst().font());
        assertFalse(buttons.containsKey(35));
        storage[35] = items.create(TWIN, 1);
        var change = mock(PlayerInventorySlotChangeEvent.class);
        when(change.getPlayer()).thenReturn(viewer);
        when(change.getSlot()).thenReturn(36, 35);
        panel.onSlotChange(change);
        assertNull(redraw);
        panel.onSlotChange(change);
        redraw.run();
        deposit.select(35, LEFT);
        press(22, LEFT);
        press(19, RIGHT);
        assertTrue(requests.isEmpty());
        press(19, LEFT);
        assertEquals(TWIN, cycle.strain(state).species());
        assertEquals(Status.RUNNING, state.status());
        actions.click(buttons, 38, LEFT);
        assertEquals(main, actions.session());
        assertTrue(buttons.containsKey(41));
        panel.onSlotChange(change);
        assertNull(redraw);
        panel.changed(ref, IWorkshopObserver.Change.UNLOADED);
        panel.changed(ref, IWorkshopObserver.Change.LOADED);
        redraw.run();
        assertFalse(buttons.containsKey(41));
        actions.click(buttons, 39, LEFT);
        assertEquals(main, actions.session());
        assertEquals(Status.RUNNING, state.status());
    }

    @ParameterizedTest
    @CsvSource({"cat_tail,cat_tail_ear", "night_moss,night_dew", "fire_wheat,fire_ear",
            "bone_daisy,bone_tuft", "gel_flower,gel_bead", "spider_orchid,dream_cocoon"})
    void packetAndHarvestPreviewsUseTheRegisteredProductEvenWhenAllSharePaper(String seed, String product)
            throws Exception {
        storage[0] = ItemStack.of(Material.CARROT);
        storage[1] = items.create(new NamespacedKey("teaneko", product), 1);
        storage[2] = items.create(new NamespacedKey("teaneko", seed), 4);
        panel.open(ref, actor);
        var plain = PlainTextComponentSerializer.plainText();
        assertTrue(actions.icon(buttons, 19).getItemMeta().lore().stream().map(plain::serialize)
                .anyMatch(content.messages.text("planter.teaneko.mother.select_packet")::equals));
        deposit.select(0, LEFT);
        press(19, LEFT);
        deposit.select(1, LEFT);
        press(19, LEFT);
        assertTrue(requests.isEmpty());
        deposit.select(2, LEFT);
        press(19, LEFT);
        verify(edit).deposit(eq(2), any(StackSample.class), eq(4), eq(1));
        var name = content.messages.text("item.teaneko." + product + ".name");
        for (int slot : List.of(19, 22, 25)) {
            var lines = actions.icon(buttons, slot).getItemMeta().lore();
            assertTrue(lines.stream().map(plain::serialize).anyMatch(line -> line.contains(name)));
        }
        assertEquals(Status.RUNNING, state.status());
        state = cycle.advanceTo(state, state.at() + 86_400_000);
        assertEquals(Status.FULL, state.status());
        revision++;
        panel.changed(ref, IWorkshopObserver.Change.UPDATED);
        redraw.run();
        var stock = content.messages.format("planter.teaneko.product.stock",
                Map.of("product", name, "amount", state.productCount(), "limit", state.product().maxStackSize()));
        assertTrue(actions.icon(buttons, 25).getItemMeta().lore().stream().map(plain::serialize).anyMatch(stock::equals));
        press(25, RIGHT);
        verify(edit).withdraw(eq(state.product()), eq(1));
    }

    /** 完整种袋沿用原说明，丢失说明的旧袋仍须能在实际放入前读到本粒属性。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void motherOfferShowsTheCostAndSeedValuesOnceBeforeAccepting(boolean hasLore) {
        var seed = items.create(TWIN, 4);
        if (!hasLore) {
            seed.editMeta(meta -> meta.lore(null));
        }
        storage[5] = seed;
        var original = seed.getItemMeta().lore();
        var labels = content.messages;
        var strain = breeding.species(TWIN).initial();
        panel.open(ref, actor);
        deposit.select(5, LEFT);
        var offer = actions.icon(deposit.draw(), 19).getItemMeta().lore();
        var lines = offer.stream().map(PlainTextComponentSerializer.plainText()::serialize).toList();
        int start = original == null ? 0 : original.size();
        assertEquals(List.of(labels.format("planter.teaneko.deposit.confirm", Map.of("amount", 1)),
                labels.format("planter.teaneko.deposit.source", Map.of("source",
                        labels.format("planter.teaneko.source.hotbar", Map.of("slot", 6)), "amount", 1, "left", 3)),
                labels.text("planter.teaneko.deposit.pending")), lines.subList(start, start + 3));
        assertEquals(1, lines.stream().filter(labels.format("seed.teaneko.potential",
                Map.of("potential", strain.potential(), "cap", strain.limit()))::equals).count());
        assertEquals(1, lines.stream().filter(labels.format("seed.teaneko.stats", Map.of("growth", strain.growth(),
                "yield", strain.yield(), "resistance", strain.resistance()))::equals).count());
        assertFalse(lines.contains(labels.format("planter.teaneko.mother.info", Map.of(
                "crop", labels.text("species.teaneko.cat_tail"), "growth", strain.growth(),
                "yield", strain.yield(), "resistance", strain.resistance()))));
        assertEquals(original, seed.getItemMeta().lore());
        assertEquals(4, seed.getAmount());
        assertTrue(requests.isEmpty());
    }

    private State jointPlanter() {
        machine(PlanterContent.POWERED);
        return cycle.apply(install(state, "joint"), Action.PUT_PLUGIN, sample("planter_fertilizer"), 1, 0, 1).state();
    }

    /** 从真实满仓起步，分别保留母种和取回母种，区分试装余位与假设取空的比较。 */
    private State fullJointPlanter() {
        var setup = jointPlanter();
        var wheat = new NamespacedKey("teaneko", "fire_wheat");
        var mother = seed(new CropStrain(wheat, 21, 200, 25, 15, 60, Map.of())).mother().original();
        var start = cycle.apply(setup, Action.PUT_SEED_AUTO, mother, 1, 0).state();
        var full = cycle.advanceTo(start, System.currentTimeMillis());
        assertEquals(Status.FULL, full.status());
        return full;
    }

    @Test
    void emptyPlanterQuotesOnlyTheRoomThatCanActuallyStart() throws Exception {
        var full = fullJointPlanter();
        state = act(full, Action.TAKE_SEED, full.at());
        storage[1] = items.create(TWIN, 1);
        storage[5] = full.mother().original().item(2);
        var labels = content.messages;
        panel.open(ref, actor);
        deposit.select(1, LEFT);
        press(19, LEFT);
        assertTrue(requests.isEmpty(), "旧收成与候选种袋不兼容");
        deposit.select(5, LEFT);
        buttons = deposit.draw();
        assertTrue(lore(19).contains(labels.text("planter.teaneko.preview.full")));
        press(44, LEFT);
        press(25, RIGHT);
        assertEquals(63, state.productCount());
        deposit.select(5, LEFT);
        buttons = deposit.draw();
        var offer = lore(19);
        assertNull(state.mother());
        press(19, LEFT);
        assertEquals(1, state.round().shares());
        assertEquals(440_000L, state.round().duration());
        var time = labels.format("planter.teaneko.time", Map.of("minutes", 7, "seconds", 20));
        assertTrue(offer.contains(labels.format("planter.teaneko.preview.round", Map.of("amount", 1, "time", time))));
        assertFalse(offer.contains(labels.format("planter.teaneko.duration.next", Map.of("time", time))));
    }

    @Test
    void waitingPreviewStartsOnlyAfterThePromisedDoseArrives() throws Exception {
        state = act(jointPlanter(), Action.TOGGLE_FERTILIZER, 0);
        var wheat = new NamespacedKey("teaneko", "fire_wheat");
        storage[5] = seed(new CropStrain(wheat, 21, 200, 28, 15, 60, Map.of())).mother().original().item(1);
        storage[6] = sample("nitrophosphate").item(1);
        panel.open(ref, actor);
        deposit.select(5, LEFT);
        buttons = deposit.draw();
        var offer = lore(19);
        press(19, LEFT);
        assertEquals(Status.WAIT_FERTILIZER, state.status());
        deposit.select(6, LEFT);
        press(28, LEFT);
        assertTrue(state.round().fertilized());
        assertEquals(2, state.round().shares());
        assertEquals(338L, Math.ceilDiv(state.round().duration(), 1000));
        var time = content.messages.format("planter.teaneko.time", Map.of("minutes", 5, "seconds", 38));
        assertTrue(offer.contains(content.messages.format("planter.teaneko.preview.wait",
                Map.of("missing", 1, "amount", 2, "time", time))));
    }

    @Test
    void emptyJointPlanterShowsTheVisibleCellAndChargesOnlyTheConfirmedSeed() throws Exception {
        state = jointPlanter();
        var wheat = new NamespacedKey("teaneko", "fire_wheat");
        var grain = seed(new CropStrain(wheat, 21, 200, 25, 15, 60, Map.of())).mother().original();
        storage[14] = grain.item(1);
        when(menus.hasMenuResources(viewer)).thenReturn(true);
        panel.open(ref, actor);
        deposit.select(14, LEFT);
        buttons = deposit.draw();
        var labels = content.messages;
        var position = labels.format("planter.teaneko.source.bag", Map.of("row", 1, "column", 6));
        var cost = labels.format("planter.teaneko.deposit.source", Map.of("source", position, "amount", 1, "left", 0));
        var time = labels.format("planter.teaneko.time", Map.of("minutes", 7, "seconds", 20));
        var round = labels.format("planter.teaneko.preview.round", Map.of("amount", 2, "time", time));
        var hints = lore(19);
        assertTrue(hints.containsAll(List.of(cost, round)));
        var lines = actions.icon(buttons, 19).getItemMeta().lore();
        for (var label : List.of(cost, round)) {
            assertEquals(TextDecoration.State.FALSE, lines.get(hints.indexOf(label)).decoration(TextDecoration.ITALIC));
        }
        press(44, LEFT);
        assertTrue(requests.isEmpty());
        assertEquals(1, storage[14].getAmount());
        assertTrue(grain.similar(StackSample.of(storage[14])));
        deposit.select(14, LEFT);
        press(19, LEFT);
        var submitted = ArgumentCaptor.forClass(StackSample.class);
        verify(edit).deposit(eq(14), submitted.capture(), eq(1), eq(1));
        assertTrue(grain.similar(submitted.getValue()));
        assertEquals(2, state.round().shares());
        assertEquals(440_000L, state.round().duration());
    }

    @Test
    void comparingBagsKeepsTheLockedRoundAndStockReadOnlyUntilCancelled() throws Exception {
        var full = fullJointPlanter();
        var supplied = cycle.apply(full, Action.PUT_SUPPLY, sample("nitrophosphate"), 1, full.at(), 1).state();
        state = cycle.takeProduct(supplied, 1, System.currentTimeMillis());
        assertTrue(state.round().fertilized());
        assertEquals(0, state.rack().available(Module.FERTILIZER));
        var original = state;
        var wheat = cycle.strain(state).species();
        storage[15] = seed(new CropStrain(wheat, 21, 200, 28, 14, 60, Map.of())).mother().original().item(2);
        storage[6] = seed(new CropStrain(wheat, 21, 200, 28, 15, 60, Map.of())).mother().original().item(1);
        var candidate = StackSample.of(storage[15]);
        var labels = content.messages;
        var slow = labels.format("planter.teaneko.time", Map.of("minutes", 7, "seconds", 20));
        var fast = labels.format("planter.teaneko.time", Map.of("minutes", 7, "seconds", 2));
        var current = labels.format("planter.teaneko.compare.round", Map.of("amount", 2, "time", slow));
        var first = labels.format("planter.teaneko.compare.round", Map.of("amount", 1, "time", fast));
        var second = labels.format("planter.teaneko.compare.round", Map.of("amount", 2, "time", fast));
        panel.open(ref, actor);
        var session = actions.session();
        deposit.select(15, LEFT);
        tick.accept(viewer);
        redraw.run();
        assertEquals(cycle.strain(original), ICropSeedItem.read(actions.icon(buttons, 19), wheat, breeding));
        var name = breeding.species(wheat).seedName();
        var row = labels.format("planter.teaneko.source.bag", Map.of("row", 1, "column", 7));
        var compare = List.of(labels.text("planter.teaneko.compare.head"), labels.text("planter.teaneko.compare.basis"),
                labels.format("planter.teaneko.compare.mother", Map.of("seed", name)),
                labels.format("planter.teaneko.compare.stats", Map.of("growth", 25, "yield", 15,
                        "resistance", 60, "round", current)),
                labels.format("planter.teaneko.compare.source", Map.of("source", row, "seed", name)),
                labels.format("planter.teaneko.compare.stats", Map.of("growth", 28, "yield", 14,
                        "resistance", 60, "round", first)));
        var originalLore = original.mother().original().item(1).getItemMeta().lore();
        var shown = actions.icon(buttons, 19).getItemMeta().lore();
        int start = originalLore.size();
        assertEquals(originalLore, shown.subList(0, start));
        assertEquals(compare, lore(19).subList(start, start + compare.size()));
        assertTrue(shown.subList(start, start + compare.size()).stream()
                .allMatch(line -> line.decoration(TextDecoration.ITALIC) == TextDecoration.State.FALSE));
        assertTrue(lore(22).contains(labels.format("planter.teaneko.joint.round", Map.of("amount", 1))));
        assertEquals(63, actions.icon(buttons, 25).getAmount());
        // 未撤选即可换袋。真正的待确认报价会占住原槽选择，拒绝下一袋。
        deposit.select(6, RIGHT);
        buttons = deposit.draw();
        var changed = labels.format("planter.teaneko.compare.stats", Map.of("growth", 28, "yield", 15,
                "resistance", 60, "round", second));
        assertTrue(lore(19).contains(changed));
        assertFalse(lore(19).contains(compare.getLast()));
        for (var click : List.of(LEFT, RIGHT)) {
            press(19, click);
            press(25, click);
        }
        assertTrue(lore(19).contains(changed));
        assertEquals(original, state);
        assertEquals(2, storage[15].getAmount());
        assertTrue(candidate.similar(StackSample.of(storage[15])));
        assertTrue(requests.isEmpty());
        verifyNoInteractions(edit);
        press(44, LEFT);
        assertFalse(lore(19).contains(changed));
        assertEquals(session, actions.session());
        press(25, RIGHT);
        assertEquals(62, state.productCount());
        assertEquals(original.round(), state.round());
    }

    @Test
    void changedSourceOrReloadDropsComparisonAndRevokedAccessClosesIt() {
        state = seed(breeding.species(TWIN).initial());
        storage[5] = items.create(new NamespacedKey("teaneko", "fire_wheat"), 2);
        panel.open(ref, actor);
        var head = content.messages.text("planter.teaneko.compare.head");
        deposit.select(5, LEFT);
        buttons = deposit.draw();
        assertTrue(lore(19).contains(head));
        storage[5].editMeta(meta -> meta.displayName(Component.text("改名种袋")));
        buttons = deposit.draw();
        assertFalse(lore(19).contains(head));
        deposit.select(5, LEFT);
        buttons = deposit.draw();
        assertTrue(lore(19).contains(head));
        when(workshop.loadEpoch(ref)).thenReturn(2L);
        buttons = deposit.draw();
        assertFalse(lore(19).contains(head));
        deposit.select(5, LEFT);
        when(workshop.authorized(viewer, ref)).thenReturn(false);
        assertThrows(CancellationException.class, deposit::draw);
        verify(viewer).closeInventory();
        verifyNoInteractions(edit);
    }

    @Test
    void seedSelectionRejectsChangedStacksAndConfirmDoesNotSurviveANewRevision() throws Exception {
        storage[5] = items.create(TWIN, 4);
        panel.open(ref, actor);
        assertNull(title.color());
        assertEquals(1, subscriptions);
        assertTrue(buttons.keySet().containsAll(List.of(7, 10, 19, 22, 25)));
        assertFalse(buttons.containsKey(28));
        assertFalse(buttons.containsKey(42));
        deposit.select(5, LEFT);
        assertEquals(1, subscriptions);
        storage[5].setAmount(3);
        press(19, LEFT);
        verify(edit, never()).deposit(anyInt(), any(), anyInt(), anyInt());
        deposit.select(5, LEFT);
        press(19, LEFT);
        press(19, LEFT);
        verify(edit).deposit(eq(5), any(StackSample.class), eq(3), eq(1));
        assertEquals(1, requests.size());
        assertEquals("planter.PUT_SEED_AUTO", requests.getFirst().action());
        assertTrue(requests.getFirst().arguments().containsAll(List.of("5", "3", state.mother().original().encoded())));
        assertEquals(TWIN, cycle.strain(state).species());
        assertEquals(Status.RUNNING, state.status());
        assertFalse(timer.isDone());
        var deadline = timer;
        actions.click(buttons, 38, LEFT);
        assertTrue(deadline.isCancelled());
        assertEquals(0, subscriptions);
        revision++;
        actions.click(buttons, 41, LEFT);
        verify(edit, never()).withdraw(any(), anyInt());
        actions.click(buttons, 39, LEFT);
        capacity = 0;
        actions.click(buttons, 38, LEFT);
        actions.click(buttons, 41, LEFT);
        assertEquals(Status.RUNNING, state.status());
        capacity = 1;
        actions.click(buttons, 38, LEFT);
        actions.click(buttons, 41, RIGHT);
        assertEquals(Status.RUNNING, state.status());
        actions.click(buttons, 41, LEFT);
        assertTrue(state.removable());
    }

    @Test
    void aClosedOrReplacedSelectionCannotCrossALoadGenerationOrLostPermission() throws Exception {
        storage[0] = items.create(TWIN, 2);
        panel.open(ref, actor);
        deposit.select(0, LEFT);
        press(44, LEFT);
        press(19, LEFT);
        deposit.select(0, LEFT);
        when(workshop.loadEpoch(ref)).thenReturn(2L);
        press(19, LEFT);
        assertNull(state.mother(), "同修订重载先于异步通知时，旧报价不能装种");
        deposit.select(0, LEFT);
        panel.changed(ref, IWorkshopObserver.Change.UNLOADED);
        panel.changed(ref, IWorkshopObserver.Change.LOADED);
        press(19, LEFT);
        assertTrue(requests.isEmpty());
        deposit.select(0, LEFT);
        leave();
        panel.open(ref, actor);
        press(19, LEFT);
        assertNull(state.mother());
        deposit.select(0, LEFT);
        when(workshop.authorized(viewer, ref)).thenReturn(false);
        assertThrows(CancellationException.class, () -> deposit.click(19, LEFT));
        verify(viewer).closeInventory();
        assertTrue(requests.isEmpty());
        verifyNoInteractions(edit);
    }

    @Test
    void legacySeedRetainsItsFertilizerUntilTheOwnerConfirmsResumption() throws Exception {
        state = install(seed(breeding.species(TWIN).initial()), "fertilizer");
        storage[12] = sample("nitrophosphate").item(2);
        panel.open(ref, actor);
        deposit.select(12, RIGHT);
        press(28, LEFT);
        assertEquals(Status.IDLE, state.status());
        assertEquals(1, state.supplyCount());
        assertNull(timer);
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 39, LEFT);
        assertEquals(1, state.supplyCount());
        assertNull(state.round());
        actions.click(buttons, 42, LEFT);
        when(workshop.loadEpoch(ref)).thenReturn(2L);
        actions.click(buttons, 41, LEFT);
        assertEquals(1, state.supplyCount(), "重载前的续养确认不能扣肥");
        assertNull(state.round());
        actions.click(buttons, 39, LEFT);
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 41, LEFT);
        assertTrue(state.round().fertilized());
        assertEquals(0, state.supplyCount());
        assertEquals(1, state.rounds());
        verify(edit).deposit(eq(12), any(), eq(2), eq(1));
        verify(edit, never()).withdraw(any(), anyInt());
    }

    @Test
    void runningSupplyQuotesSurviveTicksButClearOnCancelSlotReplacementAndPendingWrites() throws Exception {
        state = act(install(seed(breeding.species(TWIN).initial()), "fertilizer"), Action.RESUME,
                System.currentTimeMillis());
        var meal = new NamespacedKey("teaneko", "nitrophosphate");
        storage[8] = items.create(meal, 5);
        panel.open(ref, actor);
        deposit.select(8, LEFT);
        tick.accept(viewer);
        redraw.run();
        assertEquals(5, actions.icon(buttons, 28).getAmount());
        press(44, LEFT);
        tick.accept(viewer);
        redraw.run();
        press(28, LEFT);
        deposit.select(8, LEFT);
        storage[8] = items.create(TWIN, 5);
        press(28, LEFT);
        storage[8] = items.create(meal, 5);
        deposit.select(8, LEFT);
        when(workshop.pending(ref)).thenReturn(true);
        press(28, LEFT);
        assertTrue(requests.isEmpty());
        when(workshop.pending(ref)).thenReturn(false);
        panel.changed(ref, IWorkshopObserver.Change.UPDATED);
        redraw.run();
        deposit.select(8, LEFT);
        tick.accept(viewer);
        redraw.run();
        press(28, LEFT);
        press(28, LEFT);
        assertEquals(5, state.supplyCount());
        assertEquals(1, requests.size());
        verify(edit).deposit(eq(8), any(), eq(5), eq(5));
    }

    @Test
    void supplyIsCappedByTheActualRoomAndAChangedPlanCannotPartiallyCharge() throws Exception {
        var ready = install(EMPTY, "fertilizer");
        var meal = sample("nitrophosphate");
        int limit = meal.maxStackSize();
        state = cycle.apply(ready, Action.PUT_SUPPLY, meal, limit - 2, ready.at()).state();
        storage[11] = meal.item(6);
        panel.open(ref, actor);
        deposit.select(11, LEFT);
        buttons = deposit.draw();
        assertEquals(2, actions.icon(buttons, 28).getAmount());
        when(edit.deposit(eq(11), eq(meal), eq(6), eq(2)))
                .thenReturn(completedFuture(1)).thenReturn(completedFuture(2));
        press(28, LEFT);
        assertEquals(limit - 2, state.supplyCount());
        verify(edit, never()).write(any(), any(), any());
        deposit.select(11, LEFT);
        press(28, LEFT);
        assertEquals(limit, state.supplyCount());
        deposit.select(11, LEFT);
        press(28, LEFT);
        assertEquals(2, requests.size());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aWaitingPlanterAcceptsOnlyItsActualMedicineAndAuditsTheConsumedDose(boolean useReserve) throws Exception {
        var ready = seed(new CropStrain(TWIN, 21, 189, 200, 200, 200, Map.of("clean", 1)));
        if (useReserve) {
            machine(PlanterContent.AUTO);
            // 同一粒母种和随机序列供两种机型判草。联收只增加开工份数。
            ready = new State(2, 0, ready.random(), 0, Status.IDLE, ready.mother(), null, false, Module.NONE,
                    null, false, false, 1, 0, null, 0, null, 0, state.rack());
            ready = cycle.apply(ready, Action.PUT_PLUGIN, sample("planter_joint"), 1, 0, 1).state();
            ready = cycle.apply(ready, Action.PUT_PLUGIN, sample("planter_reserve"), 1, 0, 2).state();
        }
        var medicine = sample("herbicide");
        var stocked = cycle.apply(install(ready, "weeder"), Action.PUT_SUPPLY, medicine, 1, 0).state();
        state = cycle.advanceTo(act(stocked, Action.RESUME, 0), System.currentTimeMillis());
        assertEquals(Status.WAIT_HERBICIDE, state.status());
        var waiting = state;
        storage[31] = sample("nitrophosphate").item(2);
        storage[32] = medicine.item(2);
        panel.open(ref, actor);
        if (useReserve) {
            var shares = content.messages.format("planter.teaneko.joint.round", Map.of("amount", 4));
            assertTrue(actions.icon(buttons, 22).getItemMeta().lore().stream()
                    .map(PlainTextComponentSerializer.plainText()::serialize).anyMatch(shares::equals));
        }
        deposit.select(31, LEFT);
        press(28, LEFT);
        assertTrue(requests.isEmpty());
        deposit.select(32, RIGHT);
        buttons = deposit.draw();
        var dose = content.messages.format("planter.teaneko.supply.offer",
                Map.of("stock", 1, "amount", 1, "used", 2, "left", 0));
        int target = useReserve ? 27 : 28;
        assertTrue(lore(target).contains(dose));
        press(target, LEFT);
        assertEquals(Status.RUNNING, state.status());
        assertEquals(0, state.rack().available(Module.WEEDER));
        if (useReserve) {
            assertTrue(buttons.containsKey(41));
            assertEquals(Module.WEEDER, state.rack().reserveFor());
        }
        var request = requests.getFirst();
        var material = ArgumentCaptor.forClass(StackSample.class);
        verify(edit).deposit(eq(32), material.capture(), eq(2), eq(1));
        var deposited = material.getValue();
        assertTrue(medicine.similar(deposited));
        var slot = new Transfer.Slot(32, deposited, 2, deposited, 1);
        var plan = new Transfer.Plan("player:" + actor.uuid(), List.of(slot), 1);
        assertTrue(new PlanterRecords().matchesTransfer("growth", waiting, state, plan, request));
    }

    @Test
    void actualWithdrawalIsBoundedAndChangesRedrawOnlyWhileWatching() throws Exception {
        state = seed(new CropStrain(TWIN, 11, 180, 100, 100, 100, Map.of()));
        state = cycle.advanceTo(act(state, Action.RESUME, 0), System.currentTimeMillis());
        panel.open(ref, actor);
        assertEquals(Status.FULL, state.status());
        assertNull(timer);
        capacity = 0;
        press(25, LEFT);
        assertEquals(64, state.productCount());
        capacity = 3;
        press(25, LEFT);
        assertEquals(61, state.productCount());
        assertNotEquals(requests.getFirst().opId(), requests.getLast().opId());
        assertEquals(requests.getFirst().arguments(), requests.getLast().arguments());
        assertEquals(Status.RUNNING, state.status());
        press(25, RIGHT);
        assertEquals(60, state.productCount());
        clearInvocations(shipment);
        tick.accept(viewer);
        redraw.run();
        verify(shipment, never()).button(any(), any(), anyBoolean(), any());
        var deadline = timer;
        panel.changed(ref, IWorkshopObserver.Change.UPDATED);
        assertNotNull(redraw);
        redraw.run();
        verify(shipment).button(eq(ref), eq(actor), eq(false), any());
        assertTrue(deadline.isCancelled());
        leave();
        assertTrue(timer.isCancelled());
        panel.changed(ref, IWorkshopObserver.Change.UPDATED);
        assertNull(redraw);
    }

    @Test
    void installingAndRemovingTheRealModuleChangesTheAvailableSettings() throws Exception {
        storage[3] = items.create(PlanterContent.FERTILIZER, 1);
        storage[10] = items.create(new NamespacedKey("teaneko", "nitrophosphate"), 5);
        panel.open(ref, actor);
        var session = actions.session();
        deposit.select(3, LEFT);
        buttons = deposit.draw();
        var labels = content.messages;
        var hotbar = labels.format("planter.teaneko.source.hotbar", Map.of("slot", 4));
        assertTrue(lore(10).contains(labels.format("planter.teaneko.deposit.source",
                Map.of("source", hotbar, "amount", 1, "left", 0))));
        press(10, LEFT);
        assertEquals(Module.FERTILIZER, state.module());
        press(40, LEFT);
        assertTrue(state.waitFertilizer());
        var before = state;
        deposit.select(10, RIGHT);
        buttons = deposit.draw();
        var cell = labels.format("planter.teaneko.source.bag", Map.of("row", 1, "column", 2));
        assertTrue(lore(28).contains(labels.format("planter.teaneko.deposit.source",
                Map.of("source", cell, "amount", 1, "left", 4))));
        press(28, LEFT);
        assertEquals(1, state.supplyCount());
        assertEquals("RIGHT", requests.getLast().arguments().get(2));
        var slot = new Transfer.Slot(10, state.supply(), 5, state.supply(), 4);
        var plan = new Transfer.Plan("player:" + actor.uuid(), List.of(slot), 1);
        assertTrue(new PlanterRecords().matchesTransfer("growth", before, state, plan, requests.getLast()));
        press(10, LEFT);
        press(28, LEFT);
        assertEquals(Module.FERTILIZER, state.module());
        assertEquals(1, state.supplyCount());
        press(37, LEFT);
        assertEquals(0, state.supplyCount());
        press(36, LEFT);
        assertEquals(session, actions.session());
        assertEquals(Module.NONE, state.module());
        assertFalse(buttons.containsKey(28));
        assertFalse(buttons.containsKey(40));
    }

    @Test
    void completedBatchStillAllowsTheOwnerToRemoveTheOtherPluginInPlace() throws Exception {
        machine(PlanterContent.POWERED);
        storage[0] = items.create(PlanterContent.COUNTER, 1);
        storage[1] = items.create(PlanterContent.FERTILIZER, 1);
        storage[1].editMeta(meta -> meta.displayName(Component.text("我的施肥件")));
        storage[2] = items.create(TWIN, 1);
        storage[3] = sample("nitrophosphate").item(1);
        panel.open(ref, actor);
        var session = actions.session();
        assertEquals(content.messages.text("item.teaneko.powered_planter.name"),
                PlainTextComponentSerializer.plainText().serialize(title));
        assertFalse(buttons.containsKey(0));
        deposit.select(0, LEFT);
        press(10, LEFT);
        deposit.select(0, LEFT);
        press(9, LEFT);
        assertEquals(1, requests.size());
        deposit.select(1, LEFT);
        press(9, LEFT);
        press(39, LEFT);
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 37, LEFT);
        actions.click(buttons, 44, LEFT);
        deposit.select(2, LEFT);
        press(19, LEFT);
        assertEquals(Status.WAIT_FERTILIZER, state.status());
        deposit.select(3, LEFT);
        press(28, LEFT);
        state = cycle.advanceTo(state, state.round().start() + state.round().duration());
        assertEquals(Status.COMPLETED, state.status());
        revision++;
        panel.changed(ref, IWorkshopObserver.Change.UPDATED);
        redraw.run();
        var completed = state;
        actions.click(buttons, 36, LEFT);
        actions.click(buttons, 10, LEFT);
        assertEquals(completed, state);
        actions.click(buttons, 9, LEFT);
        assertEquals(session, actions.session());
        assertEquals(Status.COMPLETED, state.status());
        assertTrue(state.batch());
        assertFalse(state.waitFertilizer());
        assertFalse(state.rack().has(Module.FERTILIZER));
        var original = completed.rack().slots().get(1).plugin();
        assertTrue(original.item(1).isSimilar(storage[1]));
        verify(edit).withdraw(original, 1);
        var slot = new Transfer.Slot(1, null, 0, original, 1);
        var plan = new Transfer.Plan("player:" + actor.uuid(), List.of(slot), 1);
        assertTrue(new PlanterRecords().matchesTransfer("growth", completed, state, plan, requests.getLast()));

        var counterOnly = state;
        storage[4] = items.create(PlanterContent.GLEANER, 1);
        deposit.select(4, LEFT);
        press(9, LEFT);
        assertTrue(state.rack().has(Module.GLEANER));
        var gleaner = state.rack().slots().get(1).plugin();
        actions.click(buttons, 36, LEFT);
        actions.click(buttons, 9, LEFT);
        verify(edit).withdraw(gleaner, 1);
        assertEquals(counterOnly.rack(), state.rack());
        assertEquals(counterOnly.mother(), state.mother());
        assertEquals(counterOnly.rounds(), state.rounds());
        assertEquals(counterOnly.productCount(), state.productCount());
        assertEquals(Status.COMPLETED, state.status());
        assertEquals(0, state.remaining());
    }

    @Test
    void equalStacksKeepTheirSupplyRolesThroughBindingAndWithdrawal() throws Exception {
        machine(PlanterContent.AUTO);
        state = install(state, "reserve");
        state = cycle.apply(state, Action.PUT_PLUGIN, sample("planter_weeder"), 1, 0, 1).state();
        storage[4] = sample("herbicide").item(1);
        var plain = PlainTextComponentSerializer.plainText();
        var primary = content.messages.text("planter.teaneko.supply.primary");
        var backup = content.messages.text("planter.teaneko.supply.backup");
        var take = content.messages.text("planter.teaneko.select.take");
        var medicine = Map.of("item", content.messages.text("item.teaneko.herbicide.name"));
        panel.open(ref, actor);
        assertTrue(lore(27).contains(content.messages.text("planter.teaneko.reserve.bind")));
        deposit.select(4, LEFT);
        buttons = deposit.draw();
        assertTrue(lore(28).contains(primary));
        assertTrue(lore(27).contains(content.messages.format("planter.teaneko.reserve.offer", medicine)));
        press(28, LEFT);
        assertEquals(primary, plain.serialize(actions.icon(buttons, 37).getItemMeta().itemName()));
        deposit.select(4, LEFT);
        press(27, LEFT);
        assertTrue(lore(10).contains(content.messages.format("planter.teaneko.reserve.only", medicine)));
        assertTrue(lore(27).contains(backup));
        assertTrue(lore(28).contains(primary));
        deposit.select(4, LEFT);
        buttons = deposit.draw();
        assertTrue(lore(27).contains(backup));
        press(44, LEFT);
        actions.click(buttons, 37, LEFT);
        assertTrue(lore(28).containsAll(List.of(primary, take)));
        assertTrue(lore(27).containsAll(List.of(backup, take)));
        actions.click(buttons, 28, LEFT);
        assertEquals(backup, plain.serialize(actions.icon(buttons, 37).getItemMeta().itemName()));
        assertEquals(List.of(take), lore(37));
        press(37, RIGHT);
        assertEquals(0, state.rack().available(Module.WEEDER));
        assertTrue(lore(41).contains(content.messages.format("planter.teaneko.reserve.only", medicine)));
    }

    @Test
    void choosingTheReserveUsesItsOwnQuoteAndNeverMovesTheOtherTwoStacks() throws Exception {
        machine(PlanterContent.AUTO);
        when(menus.hasMenuResources(viewer)).thenReturn(true);
        storage[0] = items.create(PlanterContent.WEEDER, 1);
        storage[1] = items.create(PlanterContent.FERTILIZER, 1);
        storage[2] = items.create(PlanterContent.RESERVE, 1);
        storage[3] = sample("herbicide").item(3);
        storage[4] = sample("nitrophosphate").item(62);
        storage[5] = sample("nitrophosphate").item(6);
        panel.open(ref, actor);
        var session = actions.session();
        assertEquals(Key.key("teaneko", "menu/auto_planter_live"), title.children().getFirst().font());
        deposit.select(0, LEFT);
        press(10, LEFT);
        deposit.select(3, LEFT);
        press(28, LEFT);
        deposit.select(1, LEFT);
        press(9, LEFT);
        assertEquals(3, actions.icon(buttons, 18).getAmount());
        assertFalse(buttons.containsKey(27));
        deposit.select(2, LEFT);
        press(0, LEFT);
        assertTrue(lore(18).contains(content.messages.text("planter.teaneko.supply.primary")));
        deposit.select(4, LEFT);
        press(28, LEFT);
        deposit.select(5, LEFT);
        buttons = deposit.draw();
        assertEquals(2, actions.icon(buttons, 28).getAmount());
        assertEquals(6, actions.icon(buttons, 27).getAmount());
        assertFalse(lore(18).contains(content.messages.text("planter.teaneko.supply.primary")));
        press(28, LEFT);
        assertNull(state.rack().reserveFor());
        var before = state;
        deposit.select(5, LEFT);
        press(28, LEFT);
        assertSame(before, state);
        press(27, LEFT);
        assertEquals(Module.FERTILIZER, state.rack().reserveFor());
        assertEquals(70, state.rack().available(Module.FERTILIZER));
        var slot = new Transfer.Slot(5, state.rack().slots().get(2).supply(), 6, null, 0);
        var plan = new Transfer.Plan("player:" + actor.uuid(), List.of(slot), 6);
        assertTrue(new PlanterRecords().matchesTransfer("growth", before, state, plan, requests.getLast()));
        deposit.select(3, RIGHT);
        press(27, LEFT);
        press(44, LEFT);
        assertEquals(3, state.rack().available(Module.WEEDER));
        actions.click(buttons, 37, LEFT);
        assertTrue(lore(18).contains(content.messages.text("planter.teaneko.supply.take")));
        actions.click(buttons, 44, LEFT);
        assertEquals(70, state.rack().available(Module.FERTILIZER));
        actions.click(buttons, 37, LEFT);
        actions.click(buttons, 18, RIGHT);
        assertEquals(2, state.rack().available(Module.WEEDER));
        actions.click(buttons, 37, LEFT);
        actions.click(buttons, 27, LEFT);
        assertEquals(64, state.rack().available(Module.FERTILIZER));
        press(41, LEFT);
        assertNull(state.rack().reserveFor());
        deposit.select(3, RIGHT);
        press(27, LEFT);
        assertEquals(Module.WEEDER, state.rack().reserveFor());
        assertEquals(3, state.rack().available(Module.WEEDER));
        assertEquals(session, actions.session());
    }

    @Test
    void quotaStopsAfterOneHarvestAndResumesOnlyTheTwoRemainingRounds() throws Exception {
        state = install(EMPTY, "counter");
        storage[3] = items.create(TWIN, 1);
        panel.open(ref, actor);
        var main = actions.session();
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 37, LEFT);
        panel.changed(ref, IWorkshopObserver.Change.UPDATED);
        redraw.run();
        for (int step = 0; step < 2; step++) {
            actions.click(buttons, 41, LEFT);
            panel.changed(ref, IWorkshopObserver.Change.UPDATED);
            redraw.run();
        }
        assertEquals(3, state.target());
        actions.click(buttons, 44, LEFT);
        deposit.select(3, LEFT);
        press(19, LEFT);
        assertEquals(3, state.remaining());
        assertFalse(buttons.containsKey(40));
        press(42, LEFT);
        assertTrue(state.stopAfterRound());
        state = cycle.advanceTo(state, state.round().start() + state.round().duration());
        revision++;
        panel.changed(ref, IWorkshopObserver.Change.UPDATED);
        redraw.run();
        assertEquals(2, state.remaining());
        assertTrue(state.stopped());
        assertTrue(timer.isCancelled());
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 44, LEFT);
        var stopped = state;
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 39, LEFT);
        assertEquals(stopped, state);
        actions.click(buttons, 38, LEFT);
        capacity = 0;
        actions.click(buttons, 41, LEFT);
        assertEquals(stopped, state);
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 41, LEFT);
        assertEquals(main, actions.session());
        assertEquals(Status.RUNNING, state.status());
        assertEquals(2, state.remaining());
        assertEquals(stopped.mother(), state.mother());
        assertEquals("planter.RESUME", requests.getLast().action());
        state = cycle.advanceTo(state, state.at() + 86_400_000);
        revision++;
        panel.changed(ref, IWorkshopObserver.Change.UPDATED);
        redraw.run();
        assertEquals(Status.COMPLETED, state.status());
        assertFalse(buttons.containsKey(42));
        assertEquals(3, state.rounds());
    }

    @Test
    void pendingTreatmentRequiresSeparateAbandonmentAndPermissionIsCheckedAgain() throws Exception {
        state = seed(new CropStrain(TWIN, 21, 189, 200, 200, 200, Map.of("clean", 1)));
        state = cycle.advanceTo(act(install(state, "weeder"), Action.RESUME, 0), System.currentTimeMillis());
        panel.open(ref, actor);
        assertEquals(Status.WAIT_HERBICIDE, state.status());
        assertNull(timer);
        icons.verify(() -> WorkshopIcons.icon(eq("planter_4"), any(), eq(false)), atLeastOnce());
        storage[5] = items.create(TWIN, 1);
        deposit.select(5, LEFT);
        buttons = deposit.draw();
        assertFalse(lore(19).contains(content.messages.text("planter.teaneko.compare.head")));
        assertFalse(buttons.containsKey(38));
        actions.click(buttons, 19, LEFT);
        verify(edit, never()).withdraw(any(), anyInt());
        actions.click(buttons, 43, LEFT);
        actions.click(buttons, 39, LEFT);
        assertEquals(Status.WAIT_HERBICIDE, state.status());
        actions.click(buttons, 43, LEFT);
        actions.click(buttons, 41, LEFT);
        assertEquals(Status.DEGRADED, state.status());
        assertFalse(buttons.containsKey(42));
        when(workshop.authorized(viewer, ref)).thenReturn(false);
        actions.click(buttons, 38, LEFT);
        verify(edit, never()).withdraw(any(), anyInt());
        verify(viewer).closeInventory();
    }
}
