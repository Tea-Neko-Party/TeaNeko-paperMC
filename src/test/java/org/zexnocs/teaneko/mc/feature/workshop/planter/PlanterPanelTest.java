package org.zexnocs.teaneko.mc.feature.workshop.planter;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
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
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.11.0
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
    private final MachineRef ref = new MachineRef(new FoliaBlockPosition(UUID.randomUUID(), 0, 64, 0),
            PlanterContent.PLANTER, UUID.randomUUID(), actor.uuid());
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
        when(workshop.authorized(viewer, ref)).thenReturn(true);
        when(workshop.revision(ref)).thenAnswer(ignored -> revision);
        when(workshop.read(eq(ref), eq("growth"), eq(State.class), any())).thenAnswer(ignored -> state);
        when(shipment.button(eq(ref), eq(actor), anyBoolean(), any()))
                .thenAnswer(ignored -> new FoliaMenuButton(ItemStack.of(Material.CHEST)));
        when(shipment.watch(eq(ref), any())).thenAnswer(ignored -> {
            subscriptions++;
            return (AutoCloseable) () -> subscriptions--;
        });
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
                labels.format("planter.teaneko.deposit.slot", Map.of("slot", 6, "amount", 1, "left", 3)),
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

    @Test
    void seedSelectionRejectsChangedStacksAndConfirmDoesNotSurviveANewRevision() throws Exception {
        storage[5] = items.create(TWIN, 4);
        panel.open(ref, actor);
        assertNull(title.color());
        assertEquals(1, subscriptions);
        assertTrue(buttons.keySet().containsAll(List.of(7, 10, 19, 22, 25, 28)));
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

    @Test
    void aWaitingPlanterAcceptsOnlyItsActualMedicineAndAuditsTheConsumedDose() throws Exception {
        var ready = seed(new CropStrain(TWIN, 21, 189, 200, 200, 200, Map.of("clean", 1)));
        var medicine = sample("herbicide");
        var stocked = cycle.apply(install(ready, "weeder"), Action.PUT_SUPPLY, medicine, 1, 0).state();
        state = cycle.advanceTo(act(stocked, Action.RESUME, 0), System.currentTimeMillis());
        assertEquals(Status.WAIT_HERBICIDE, state.status());
        var waiting = state;
        storage[31] = sample("nitrophosphate").item(2);
        storage[32] = medicine.item(2);
        panel.open(ref, actor);
        deposit.select(31, LEFT);
        press(28, LEFT);
        assertTrue(requests.isEmpty());
        deposit.select(32, RIGHT);
        buttons = deposit.draw();
        var dose = content.messages.format("planter.teaneko.supply.offer",
                Map.of("stock", 1, "amount", 1, "used", 2, "left", 0));
        assertTrue(actions.icon(buttons, 28).getItemMeta().lore().stream()
                .map(PlainTextComponentSerializer.plainText()::serialize).anyMatch(dose::equals));
        press(28, LEFT);
        assertEquals(Status.RUNNING, state.status());
        assertNull(state.supply());
        var slot = new Transfer.Slot(32, medicine, 2, medicine, 1);
        var plan = new Transfer.Plan("player:" + actor.uuid(), List.of(slot), 1);
        assertTrue(new PlanterRecords().matchesTransfer("growth", waiting, state, plan, requests.getFirst()));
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
        press(10, LEFT);
        assertEquals(Module.FERTILIZER, state.module());
        press(40, LEFT);
        assertTrue(state.waitFertilizer());
        var before = state;
        deposit.select(10, RIGHT);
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
        assertTrue(buttons.containsKey(28));
        assertFalse(buttons.containsKey(40));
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
