package org.zexnocs.teaneko.mc.feature.workshop.planter;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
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
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.9.0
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
        when(inventory.getStorageContents()).thenAnswer(ignored -> storage.clone());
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
        when(menus.replaceForViewer(any(), eq(""), any())).thenAnswer(call -> {
            FoliaMenuClick source = call.getArgument(0);
            assertEquals(actions.session(), source.sessionId());
            assertEquals(actor, source.player());
            return open(call.getArgument(2));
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
    void losingAccessBeforeTheOptionsWindowOpensRejectsTheReplacement() {
        panel.open(ref, actor);
        when(workshop.authorized(viewer, ref)).thenReturn(false);
        assertThrows(CancellationException.class, () -> actions.click(buttons, 10, LEFT));
        verify(viewer).closeInventory();
        verifyNoInteractions(edit);
    }

    @Test
    void optionsUseTheirOwnSkinAndUpdateInPlaceWhileTheirSourceIsValid() throws Exception {
        when(menus.hasMenuResources(viewer)).thenReturn(true);
        panel.open(ref, actor);
        var main = actions.session();
        assertEquals(Key.key("teaneko", "menu/planter"), title.children().getFirst().font());
        actions.click(buttons, 10, LEFT);
        var options = actions.session();
        assertNotEquals(main, options);
        assertEquals(Key.key("teaneko", "menu/planter_options"), title.children().getFirst().font());
        assertFalse(buttons.containsKey(35));
        storage[35] = items.create(TWIN, 1);
        var change = mock(PlayerInventorySlotChangeEvent.class);
        when(change.getPlayer()).thenReturn(viewer);
        when(change.getSlot()).thenReturn(36, 35);
        panel.onSlotChange(change);
        assertNull(redraw);
        panel.onSlotChange(change);
        redraw.run();
        assertEquals(options, actions.session());
        actions.click(buttons, 35, LEFT);
        assertNotEquals(options, actions.session());
        assertEquals(Key.key("teaneko", "menu/planter"), title.children().getFirst().font());
        actions.click(buttons, 40, LEFT);
        var confirming = actions.session();
        assertEquals(Key.key("teaneko", "menu/planter_options"), title.children().getFirst().font());
        assertTrue(buttons.containsKey(21));
        panel.onSlotChange(change);
        assertNull(redraw);
        revision++;
        panel.changed(ref, IWorkshopObserver.Change.UPDATED);
        redraw.run();
        assertFalse(buttons.containsKey(21));
        assertEquals(confirming, actions.session());
        actions.click(buttons, 43, LEFT);
        assertNotEquals(confirming, actions.session());
        assertEquals(Status.IDLE, state.status());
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
        assertTrue(actions.icon(buttons, 10).getItemMeta().lore().stream().map(plain::serialize)
                .anyMatch(content.messages.text("planter.teaneko.mother.select_packet")::equals));
        actions.click(buttons, 10, LEFT);
        assertFalse(buttons.containsKey(0));
        assertFalse(buttons.containsKey(1));
        actions.click(buttons, 2, LEFT);
        verify(edit).deposit(eq(2), any(StackSample.class), eq(4), eq(1));
        var name = content.messages.text("item.teaneko." + product + ".name");
        for (int slot : List.of(10, 12, 16)) {
            var lines = actions.icon(buttons, slot).getItemMeta().lore();
            assertTrue(lines.stream().map(plain::serialize).anyMatch(line -> line.contains(name)));
        }
        var running = act(state, Action.START, state.at());
        state = cycle.advanceTo(running, running.at() + 86_400_000);
        assertEquals(Status.FULL, state.status());
        revision++;
        panel.changed(ref, IWorkshopObserver.Change.UPDATED);
        redraw.run();
        var stock = content.messages.format("planter.teaneko.product.stock",
                Map.of("product", name, "amount", state.productCount(), "limit", state.product().maxStackSize()));
        assertTrue(actions.icon(buttons, 16).getItemMeta().lore().stream().map(plain::serialize).anyMatch(stock::equals));
        actions.click(buttons, 16, RIGHT);
        verify(edit).withdraw(eq(state.product()), eq(1));
    }

    @Test
    void seedSelectionRejectsChangedStacksAndConfirmDoesNotSurviveANewRevision() throws Exception {
        storage[5] = items.create(TWIN, 4);
        panel.open(ref, actor);
        assertNull(title.color());
        assertEquals(1, subscriptions);
        assertTrue(buttons.keySet().containsAll(List.of(1, 4, 7, 10, 12, 13, 14, 16, 22, 40, 43)));
        assertFalse(buttons.containsKey(31));
        actions.click(buttons, 10, LEFT);
        assertEquals(0, subscriptions);
        storage[5].setAmount(3);
        actions.click(buttons, 5, LEFT);
        verify(edit, never()).deposit(anyInt(), any(), anyInt(), anyInt());
        actions.click(buttons, 10, LEFT);
        actions.click(buttons, 5, LEFT);
        verify(edit).deposit(eq(5), any(StackSample.class), eq(3), eq(1));
        assertEquals(1, requests.size());
        assertEquals("planter.PUT_SEED", requests.getFirst().action());
        assertTrue(requests.getFirst().arguments().containsAll(List.of("5", "3", state.mother().original().encoded())));
        assertEquals(TWIN, cycle.strain(state).species());
        actions.click(buttons, 40, LEFT);
        assertEquals(Status.IDLE, state.status());
        revision++;
        actions.click(buttons, 21, LEFT);
        assertEquals(Status.IDLE, state.status());
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 21, LEFT);
        assertEquals(Status.RUNNING, state.status());
        assertFalse(timer.isDone());
        var deadline = timer;
        actions.click(buttons, 19, LEFT);
        assertTrue(deadline.isCancelled());
        assertEquals(0, subscriptions);
        capacity = 0;
        actions.click(buttons, 21, LEFT);
        assertEquals(Status.RUNNING, state.status());
        capacity = 1;
        actions.click(buttons, 19, LEFT);
        actions.click(buttons, 21, LEFT);
        assertTrue(state.removable());
    }

    @Test
    void actualWithdrawalIsBoundedAndChangesRedrawOnlyWhileWatching() throws Exception {
        state = seed(new CropStrain(TWIN, 11, 180, 100, 100, 100, Map.of()));
        state = cycle.advanceTo(act(state, Action.START, 0), System.currentTimeMillis());
        panel.open(ref, actor);
        assertEquals(Status.FULL, state.status());
        assertNull(timer);
        capacity = 0;
        actions.click(buttons, 16, LEFT);
        assertEquals(64, state.productCount());
        capacity = 3;
        actions.click(buttons, 16, LEFT);
        assertEquals(61, state.productCount());
        assertNotEquals(requests.getFirst().opId(), requests.getLast().opId());
        assertEquals(requests.getFirst().arguments(), requests.getLast().arguments());
        assertEquals(Status.RUNNING, state.status());
        actions.click(buttons, 16, RIGHT);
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
        actions.click(buttons, 22, LEFT);
        actions.click(buttons, 3, LEFT);
        assertEquals(Module.FERTILIZER, state.module());
        actions.click(buttons, 31, LEFT);
        assertTrue(state.waitFertilizer());
        actions.click(buttons, 25, LEFT);
        actions.click(buttons, 10, RIGHT);
        assertEquals(1, state.supplyCount());
        actions.click(buttons, 22, LEFT);
        assertEquals(Module.FERTILIZER, state.module());
        actions.click(buttons, 25, LEFT);
        actions.click(buttons, 38, LEFT);
        assertEquals(0, state.supplyCount());
        actions.click(buttons, 22, LEFT);
        assertEquals(Module.NONE, state.module());
        assertFalse(buttons.containsKey(25));
        assertFalse(buttons.containsKey(31));
    }

    @Test
    void batchControlsOnlyChangeWhileStoppedAndOneHarvestCanBeReserved() throws Exception {
        state = install(seed(new CropStrain(TWIN, 11, 180, 100, 100, 100, Map.of())), "counter");
        panel.open(ref, actor);
        assertFalse(buttons.containsKey(25));
        assertFalse(buttons.containsKey(33));
        actions.click(buttons, 31, LEFT);
        assertTrue(state.batch());
        assertEquals(8, actions.icon(buttons, 33).getAmount());
        actions.click(buttons, 33, LEFT);
        actions.click(buttons, 30, LEFT);
        assertEquals(8, state.target());
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 21, LEFT);
        assertEquals(8, state.remaining());
        assertFalse(buttons.containsKey(33));
        actions.click(buttons, 31, LEFT);
        assertTrue(state.batch());
        actions.click(buttons, 40, LEFT);
        assertTrue(state.stopAfterRound());
        state = cycle.advanceTo(state, state.round().start() + state.round().duration());
        revision++;
        panel.changed(ref, IWorkshopObserver.Change.UPDATED);
        redraw.run();
        assertEquals(7, state.remaining());
        assertTrue(state.stopped());
        assertTrue(timer.isCancelled());
        assertTrue(buttons.containsKey(33));
    }

    @Test
    void pendingTreatmentRequiresSeparateAbandonmentAndPermissionIsCheckedAgain() throws Exception {
        state = seed(new CropStrain(TWIN, 21, 189, 200, 200, 200, Map.of("clean", 1)));
        state = cycle.advanceTo(act(install(state, "weeder"), Action.START, 0), System.currentTimeMillis());
        panel.open(ref, actor);
        assertEquals(Status.WAIT_HERBICIDE, state.status());
        assertNull(timer);
        icons.verify(() -> WorkshopIcons.icon(eq("gauge_4"), any(), eq(false)), atLeastOnce());
        icons.verify(() -> WorkshopIcons.icon(eq("gauge_2"), any(), eq(false)), atLeastOnce());
        icons.verify(() -> WorkshopIcons.icon(eq("gauge_0"), any(), eq(false)), atLeastOnce());
        actions.click(buttons, 19, LEFT);
        verify(edit, never()).withdraw(any(), anyInt());
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 23, LEFT);
        assertEquals(Status.WAIT_HERBICIDE, state.status());
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 21, LEFT);
        assertEquals(Status.DEGRADED, state.status());
        when(workshop.authorized(viewer, ref)).thenReturn(false);
        actions.click(buttons, 19, LEFT);
        verify(edit, never()).withdraw(any(), anyInt());
        verify(viewer).closeInventory();
    }
}
