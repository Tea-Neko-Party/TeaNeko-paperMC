package org.zexnocs.teaneko.mc.feature.workshop.processing;

import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.bukkit.event.inventory.ClickType.LEFT;
import static org.bukkit.event.inventory.ClickType.RIGHT;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecords.FIELD;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingStock.EMPTY;

/**
 * 核对加工机在订阅就绪后才显示按钮，覆盖投料返回直接开工、调量、取余料和关窗释放预约。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
class ProcessingPanelTest {
    private final Player owner = mock();
    private final FoliaOnlinePlayerRef player = new FoliaOnlinePlayerRef(UUID.randomUUID(), "主人", UUID.randomUUID());
    private ProcessingStock stock = EMPTY;
    private long revision = 1;
    private Transfer.Plan plan;
    private AutoCloseable subscription;
    private Map<Integer, FoliaMenuButton> buttons;
    private FoliaMenuActionFixture actions;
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

    @ParameterizedTest
    @CsvSource({"BRINE_SUGAR, RIGHT, 1, 1", "COBBLESTONE, LEFT, 10, 7"})
    void inputPreviewAndPickupFollowTheSameCommittedMachine(ProcessingRecipe recipe, ClickType deposit,
            int input, int batch, @TempDir Path directory) throws Exception {
        var ref = new MachineRef(new FoliaBlockPosition(UUID.randomUUID(), 0, 64, 0),
                recipe.machine, UUID.randomUUID(), player.uuid());
        var stacks = new FoliaItemStackFixture();
        var items = mock(IFoliaItemRegistry.class);
        var workshop = mock(IWorkshop.class);
        var menus = mock(FoliaMenuService.class);
        var execution = mock(FoliaExecutionService.class);
        var slots = new PlayerSlots(mock(), execution, mock());
        var inventory = mock(PlayerInventory.class);
        var storage = new ItemStack[36];
        var edit = mock(IWorkshopEdit.class);
        var records = new ProcessingRecords();
        var content = new ProcessingContent(directory.toString());
        var panel = new ProcessingPanel(workshop, items, menus, execution, content, mock());
        when(owner.getUniqueId()).thenReturn(player.uuid());
        when(owner.getInventory()).thenReturn(inventory);
        when(inventory.getStorageContents()).thenAnswer(call -> storage.clone());
        when(inventory.getMaxStackSize()).thenReturn(64);
        when(workshop.authorized(owner, ref)).thenReturn(true);
        when(workshop.revision(ref)).thenAnswer(call -> revision);
        when(workshop.read(ref, FIELD, ProcessingStock.class, EMPTY)).thenAnswer(call -> stock);
        when(execution.runForPlayerLater(eq(player), anyLong(), any())).thenAnswer(call -> {
            timer = new CompletableFuture<>();
            return timer;
        });
        when(menus.openSession(eq(player), eq(""), any())).thenAnswer(call -> open(call.getArgument(2)));
        when(menus.replaceForViewer(any(), eq(""), any())).thenAnswer(call -> open(call.getArgument(2)));
        when(menus.watchForViewer(eq(player), any(), isNull(), any(), any())).thenAnswer(call -> {
            Function<Runnable, AutoCloseable> subscribe = call.getArgument(3);
            Function<Player, Map<Integer, FoliaMenuButton>> draw = call.getArgument(4);
            subscription = subscribe.apply(() -> buttons = draw.apply(owner));
            buttons = draw.apply(owner);
            return completedFuture(null);
        });
        when(edit.require(eq(ref), anyLong(), eq(true))).thenAnswer(call -> call.getArgument(1, Long.class) == revision);
        when(edit.read(ref, FIELD, ProcessingStock.class, EMPTY)).thenAnswer(call -> stock);
        when(edit.deposit(anyInt(), any(), anyInt(), anyInt())).thenAnswer(call -> {
            plan = slots.deposit(owner, call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3));
            return completedFuture(plan.amount());
        });
        when(edit.withdraw(any(), anyInt())).thenAnswer(call -> {
            plan = slots.withdraw(owner, call.getArgument(0), call.getArgument(1));
            return completedFuture(plan.amount());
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
                assertTrue(count > 0);
                if (plan != null) {
                    plan.validateExternal();
                    assertTrue(records.matchesSource(ref.instanceId(), ref.instanceId(), revision, request));
                    assertTrue(records.matchesTransfer(FIELD, before == EMPTY ? null : before, stock, plan, request));
                }
                revision++;
                panel.changed(ref, IWorkshopObserver.Change.UPDATED);
                return new Transfer(request.opId(), count, Transfer.Status.COMMITTED);
            });
        });
        try (var factory = mockStatic(ItemStack.class); var icons = mockStatic(WorkshopIcons.class)) {
            factory.when(() -> ItemStack.of(any(Material.class)))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
            factory.when(() -> ItemStack.deserializeBytes(any())).thenAnswer(call -> stacks.restore(call.getArgument(0)));
            icons.when(() -> WorkshopIcons.icon(anyString(), any(), anyBoolean()))
                    .thenAnswer(call -> ItemStack.of(call.getArgument(1, Material.class)));
            if (recipe == ProcessingRecipe.BRINE_SUGAR) {
                storage[35] = stacks.stack(Material.PAPER, 2, new HashMap<>());
                when(items.keyOf(storage[35])).thenReturn(Optional.of(recipe.ingredient));
            } else {
                storage[35] = stacks.stack(Material.COBBLESTONE, 10, new HashMap<>());
            }
            storage[4] = stacks.stack(Material.PAPER, 10, new HashMap<>());
            panel.open(ref, player);
            actions.click(buttons, 10, LEFT);
            assertFalse(buttons.containsKey(4));
            actions.click(buttons, 35, deposit);
            assertEquals(input, stock.inputCount());
            assertFalse(buttons.containsKey(14));
            if (input > batch) {
                actions.click(buttons, 12, LEFT);
                assertTrue(buttons.containsKey(14));
            }
            actions.click(buttons, 13, LEFT);
            assertEquals(3, revision, "投料和开工应各提交一次");
            assertEquals(batch, stock.remaining());
            assertNotNull(timer);
            var next = stock.nextAt();
            if (input > batch) {
                actions.click(buttons, 10, RIGHT);
                assertEquals(9, stock.inputCount());
                assertEquals(2, stock.available());
                assertEquals(next, stock.nextAt());
            }
            subscription.close();
            assertTrue(timer.isCancelled());
            var cycle = recipe == ProcessingRecipe.BRINE_SUGAR
                    ? content.extractorProduction(items) : content.grinderProduction(items);
            assertEquals(batch * recipe.amount, cycle.advanceTo(stock, next + 48000).productCount());
        } finally {
            panel.close();
            if (subscription != null) {
                subscription.close();
            }
        }
    }

    /** 在首次订阅绘制前检查实际开窗布局，避免同步的刷新替身掩盖提前显示的按钮。 */
    private CompletionStage<FoliaMenuSession> open(Function<Player, ?> factory) throws Exception {
        if (subscription != null) {
            subscription.close();
        }
        var session = mock(FoliaMenuSession.class);
        actions = new FoliaMenuActionFixture(owner, player, UUID.randomUUID());
        when(session.id()).thenReturn(actions.session());
        buttons = assertInstanceOf(FoliaMenu.class, factory.apply(owner)).buttons();
        assertTrue(buttons.isEmpty(), "加工机订阅就绪前不可显示操作");
        return completedFuture(session);
    }
}
