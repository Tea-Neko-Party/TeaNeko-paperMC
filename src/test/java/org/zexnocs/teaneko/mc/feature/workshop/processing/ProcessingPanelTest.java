package org.zexnocs.teaneko.mc.feature.workshop.processing;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuSession;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.*;
import org.zexnocs.teaneko.mc.feature.workshop.transfer.PlayerSlots;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecords.FIELD;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingStock.EMPTY;

/**
 * 从加工机开窗入口核对同窗选料、按原槽交付、批量加工、取货和关窗释放。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
class ProcessingPanelTest {
    private final Player owner = mock();
    private final FoliaOnlinePlayerRef player = new FoliaOnlinePlayerRef(UUID.randomUUID(), "主人", UUID.randomUUID());
    private final FoliaItemStackFixture stacks = new FoliaItemStackFixture();
    private final ItemStack[] storage = new ItemStack[36];
    private final IFoliaItemRegistry items = mock();
    private final IWorkshop workshop = mock();
    private final FoliaMenuService menus = mock();
    private final FoliaMenuActionFixture actions = new FoliaMenuActionFixture(owner, player, UUID.randomUUID());
    private MockedStatic<ItemStack> factory;
    private MockedStatic<WorkshopIcons> icons;
    private MachineRef ref;
    private ProcessingContent content;
    private ProcessingPanel panel;
    private ProcessingStock stock = EMPTY;
    private long revision = 1;
    private Transfer.Plan plan;
    private WorkshopRequest lastRequest;
    private AutoCloseable subscription;
    private Map<Integer, FoliaMenuButton> buttons;
    private FoliaMenuActionFixture.Deposit menu;
    private CompletableFuture<Void> timer;

    @BeforeAll
    static void registry() {
        FoliaMenuTypeFixture.initialize();
        for (var material : List.of(Material.COBBLESTONE, Material.GRAVEL, Material.SAND,
                Material.GUNPOWDER, Material.BONE_MEAL, Material.SUGAR)) {
            doReturn(mock(ItemType.class)).when(Registry.ITEM).get(material.getKey());
            when(material.asItemType().translationKey()).thenReturn("item.minecraft." + material.getKey().getKey());
        }
    }

    @AfterEach
    void close() throws Exception {
        try (var itemFactory = factory; var models = icons; var watch = subscription) {
            if (panel != null) {
                panel.close();
            }
        }
    }

    /** 模拟存盘边界，实际试算、逐槽外部校验和机型审计都通过后，才把计划后像应用到背包。 */
    private void open(ProcessingRecipe recipe, Path directory) {
        ref = new MachineRef(new FoliaBlockPosition(UUID.randomUUID(), 0, 64, 0),
                recipe.machine, UUID.randomUUID(), player.uuid());
        factory = mockStatic(ItemStack.class);
        factory.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
        factory.when(() -> ItemStack.deserializeBytes(any())).thenAnswer(call -> stacks.restore(call.getArgument(0)));
        icons = mockStatic(WorkshopIcons.class);
        icons.when(() -> WorkshopIcons.icon(anyString(), any(), anyBoolean()))
                .thenAnswer(call -> ItemStack.of(call.getArgument(1, Material.class)));
        var execution = mock(FoliaExecutionService.class);
        var slots = new PlayerSlots(mock(), execution, mock());
        var inventory = mock(PlayerInventory.class);
        var edit = mock(IWorkshopEdit.class);
        var records = new ProcessingRecords();
        content = new ProcessingContent(directory.toString());
        panel = new ProcessingPanel(workshop, items, menus, execution, content, mock());
        when(owner.getUniqueId()).thenReturn(player.uuid());
        when(owner.getGameMode()).thenReturn(GameMode.SURVIVAL);
        var emptyCursor = stacks.stack(Material.AIR, 0, new HashMap<>());
        when(owner.getItemOnCursor()).thenReturn(emptyCursor);
        when(owner.getInventory()).thenReturn(inventory);
        when(inventory.getStorageContents()).thenAnswer(call -> storage.clone());
        when(inventory.getItem(anyInt())).thenAnswer(call -> storage[call.getArgument(0, Integer.class)]);
        when(inventory.getMaxStackSize()).thenReturn(64);
        when(workshop.authorized(owner, ref)).thenReturn(true);
        when(workshop.revision(ref)).thenAnswer(call -> revision);
        when(workshop.read(ref, FIELD, ProcessingStock.class, EMPTY)).thenAnswer(call -> stock);
        when(execution.runForPlayer(eq(player), any())).thenAnswer(call -> {
            Consumer<Player> callback = call.getArgument(1);
            callback.accept(owner);
            return completedFuture(null);
        });
        when(execution.runForPlayerLater(eq(player), anyLong(), any())).thenAnswer(call -> {
            timer = new CompletableFuture<>();
            return timer;
        });
        when(menus.openSession(eq(player), eq(""), any())).thenAnswer(call -> {
            Function<Player, ?> create = call.getArgument(2);
            var window = assertInstanceOf(FoliaMenu.class, create.apply(owner));
            assertTrue(window.buttons().isEmpty(), "加工机订阅就绪前不可显示操作");
            var session = mock(FoliaMenuSession.class);
            when(session.id()).thenReturn(actions.session());
            return completedFuture(session);
        });
        when(menus.watchDepositForViewer(eq(player), eq(actions.session()), isNull(), any(), any())).thenAnswer(call -> {
            Function<Runnable, AutoCloseable> subscribe = call.getArgument(3);
            menu = actions.deposit(call.getArgument(4));
            subscription = subscribe.apply(() -> buttons = menu.draw());
            buttons = menu.draw();
            return completedFuture(null);
        });
        when(edit.require(eq(ref), anyLong(), eq(true))).thenAnswer(call -> call.getArgument(1, Long.class) == revision);
        when(edit.read(ref, FIELD, ProcessingStock.class, EMPTY)).thenAnswer(call -> stock);
        when(edit.deposit(anyInt(), any(), anyInt(), anyInt())).thenAnswer(call -> {
            plan = slots.deposit(owner, call.getArgument(0), call.getArgument(1),
                    call.getArgument(2), call.getArgument(3));
            return completedFuture(plan == null ? 0 : plan.amount());
        });
        when(edit.withdraw(any(), anyInt())).thenAnswer(call -> {
            plan = slots.withdraw(owner, call.getArgument(0), call.getArgument(1));
            return completedFuture(plan == null ? 0 : plan.amount());
        });
        doAnswer(call -> {
            stock = call.getArgument(2);
            return null;
        }).when(edit).write(eq(ref), eq(FIELD), any());
        when(workshop.submit(eq(ref), eq(player), any(), any())).thenAnswer(call -> {
            WorkshopRequest request = call.getArgument(2);
            Function<IWorkshopEdit, CompletionStage<Integer>> work = call.getArgument(3);
            var before = stock;
            plan = null;
            return work.apply(edit).thenApply(count -> {
                if (count == 0) {
                    assertEquals(before, stock);
                    return new Transfer(request.opId(), 0, Transfer.Status.REJECTED);
                }
                lastRequest = request;
                if (plan != null) {
                    assertEquals(count.intValue(), plan.amount());
                    plan.validateExternal();
                    assertTrue(records.matchesSource(ref.instanceId(), ref.instanceId(), revision, request));
                    assertTrue(records.matchesTransfer(FIELD, before == EMPTY ? null : before, stock, plan, request));
                    for (var slot : plan.slots()) {
                        storage[slot.index()] = slot.after() == null ? null : slot.after().item(slot.afterCount());
                    }
                }
                revision++;
                panel.changed(ref, IWorkshopObserver.Change.UPDATED);
                return new Transfer(request.opId(), count, Transfer.Status.COMMITTED);
            });
        });
        panel.open(ref, player);
        assertNotNull(menu);
    }

    @ParameterizedTest
    @CsvSource({"BRINE_SUGAR, RIGHT, 1, 1", "COBBLESTONE, LEFT, 10, 7"})
    void inputPreviewAndPickupFollowTheSameCommittedMachine(ProcessingRecipe recipe, ClickType select,
            int input, int batch, @TempDir Path directory) throws Exception {
        if (recipe == ProcessingRecipe.BRINE_SUGAR) {
            storage[35] = stacks.stack(Material.PAPER, 2, new HashMap<>());
            when(items.keyOf(any())).thenAnswer(call -> call.getArgument(0, ItemStack.class).getType() == Material.PAPER
                    ? Optional.of(recipe.ingredient) : Optional.empty());
        } else {
            storage[35] = stacks.stack(Material.COBBLESTONE, 10, new HashMap<>());
        }
        storage[19] = storage[35].clone();
        int before = storage[35].getAmount();
        open(recipe, directory);
        menu.select(35, select);
        var preview = actions.icon(menu.draw(), 19);
        assertEquals(input, preview.getAmount());
        assertEquals(storage[35].getType(), preview.getType());
        assertEquals(before, storage[35].getAmount());
        assertTrue(stock.removable());
        menu.click(19, RIGHT);
        verify(workshop, never()).submit(eq(ref), eq(player), any(), any());
        menu.click(19, LEFT);
        assertEquals(select.name(), lastRequest.arguments().get(1));
        assertEquals(35, plan.slots().getFirst().index());
        assertEquals(before, storage[19].getAmount(), "不能从同号的玩家储物格扣料");
        assertEquals(before - input, storage[35] == null ? 0 : storage[35].getAmount());
        assertEquals(input, stock.inputCount());
        menu.click(19, LEFT);
        verify(workshop).submit(eq(ref), eq(player), any(), any());
        assertFalse(menu.draw().containsKey(14));
        if (input > batch) {
            menu.click(12, LEFT);
            assertTrue(menu.draw().containsKey(14));
        }
        menu.click(13, LEFT);
        assertEquals(3, revision, "投料和开工应各提交一次");
        assertEquals(batch, stock.remaining());
        assertNotNull(timer);
        var next = stock.nextAt();
        if (input > batch) {
            menu.click(10, RIGHT);
            assertEquals(9, stock.inputCount());
            assertEquals(2, stock.available());
            assertEquals(next, stock.nextAt());
        }
        subscription.close();
        assertTrue(timer.isCancelled());
        var closed = buttons;
        panel.changed(ref, IWorkshopObserver.Change.UPDATED);
        assertSame(closed, buttons, "关窗后不再跟随机器变化重绘");
        var cycle = recipe == ProcessingRecipe.BRINE_SUGAR
                ? content.extractorProduction(items) : content.grinderProduction(items);
        assertEquals(batch * recipe.amount, cycle.advanceTo(stock, next + 48000).productCount());
        verify(menus).openSession(eq(player), eq(""), any());
        verify(menus, never()).replaceForViewer(any(), anyString(), any());
    }

    @Test
    void previewCapsTheOriginalStackAtFreeSpaceAndRejectsOtherInputs(@TempDir Path directory) throws Exception {
        storage[0] = stacks.stack(Material.COBBLESTONE, 62, new HashMap<>());
        storage[1] = stacks.stack(Material.GRAVEL, 3, new HashMap<>());
        storage[2] = stacks.stack(Material.COBBLESTONE, 9, new HashMap<>());
        open(ProcessingRecipe.COBBLESTONE, directory);
        menu.select(0, LEFT);
        menu.click(19, LEFT);
        menu.select(1, LEFT);
        assertFalse(menu.draw().containsKey(25));
        menu.select(2, LEFT);
        assertEquals(2, actions.icon(menu.draw(), 19).getAmount());
        assertEquals(62, actions.icon(menu.draw(), 10).getAmount());
        menu.click(19, LEFT);
        assertEquals(64, stock.inputCount());
        assertEquals(7, storage[2].getAmount());
        menu.select(2, RIGHT);
        assertFalse(menu.draw().containsKey(25));
        menu.click(19, LEFT);
        verify(workshop, times(2)).submit(eq(ref), eq(player), any(), any());
    }

    @Test
    void cancelOrSourceAndMachineChangesRevokeConfirmation(@TempDir Path directory) throws Exception {
        storage[9] = stacks.stack(Material.COBBLESTONE, 6, new HashMap<>());
        storage[8] = storage[9].clone();
        open(ProcessingRecipe.COBBLESTONE, directory);
        menu.click(13, LEFT);
        menu.select(9, LEFT);
        menu.select(8, RIGHT);
        assertEquals(6, actions.icon(menu.draw(), 19).getAmount());
        menu.click(25, LEFT);
        menu.click(19, LEFT);
        var event = mock(PlayerInventorySlotChangeEvent.class);
        when(event.getPlayer()).thenReturn(owner);
        when(event.getSlot()).thenReturn(9);
        menu.select(9, LEFT);
        storage[9].setAmount(5);
        panel.onSlotChange(event);
        assertFalse(buttons.containsKey(25));
        storage[9].setAmount(6);
        menu.click(19, LEFT);
        menu.select(9, LEFT);
        storage[9].editMeta(meta -> meta.itemName(Component.text("替换过的原料")));
        menu.click(19, LEFT);
        storage[9] = storage[8].clone();
        menu.select(9, LEFT);
        storage[9] = null;
        menu.click(19, LEFT);
        menu.select(8, RIGHT);
        panel.changed(ref, IWorkshopObserver.Change.UNLOADED);
        panel.changed(ref, IWorkshopObserver.Change.LOADED);
        assertFalse(buttons.containsKey(25), "重载同一修订也要撤掉旧报价");
        menu.click(19, LEFT);
        menu.select(8, RIGHT);
        revision++;
        panel.changed(ref, IWorkshopObserver.Change.UPDATED);
        assertFalse(buttons.containsKey(25));
        menu.click(19, LEFT);
        menu.select(8, RIGHT);
        revision++;
        menu.click(19, LEFT);
        menu.select(8, LEFT);
        assertTrue(menu.draw().containsKey(25));
        subscription.close();
        var closed = buttons;
        panel.onSlotChange(event);
        assertSame(closed, buttons, "关窗后不再订阅背包");
        assertTrue(stock.removable());
        assertEquals(6, storage[8].getAmount());
        verify(workshop, never()).submit(eq(ref), eq(player), any(), any());
    }

    @Test
    void lossOfAccessClosesWithoutSubmitting(@TempDir Path directory) {
        storage[9] = stacks.stack(Material.COBBLESTONE, 6, new HashMap<>());
        open(ProcessingRecipe.COBBLESTONE, directory);
        menu.select(9, LEFT);
        when(workshop.authorized(owner, ref)).thenReturn(false);
        assertThrows(CancellationException.class, () -> menu.click(19, LEFT));
        verify(owner).closeInventory();
        verify(workshop, never()).submit(eq(ref), eq(player), any(), any());
    }

    @Test
    void fullBackpackLeavesFinishedProductsInTheMachine(@TempDir Path directory) throws Exception {
        var input = stacks.stack(Material.COBBLESTONE, 64, new HashMap<>());
        Arrays.fill(storage, input);
        open(ProcessingRecipe.COBBLESTONE, directory);
        var feed = ProcessingStock.Feed.of(ProcessingRecipe.COBBLESTONE, input, null);
        stock = content.grinderProduction(items).advanceTo(EMPTY.changeInput(feed, 1, 0).start(1, 0), 8000);
        revision++;
        panel.changed(ref, IWorkshopObserver.Change.UPDATED);
        menu.click(16, LEFT);
        assertEquals(1, stock.productCount());
        storage[5] = null;
        menu.click(16, LEFT);
        assertTrue(stock.removable());
        assertEquals(Material.GRAVEL, storage[5].getType());
    }
}
