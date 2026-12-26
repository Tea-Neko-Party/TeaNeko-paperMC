package org.zexnocs.teaneko.mc.feature.workshop.recycler;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.bukkit.event.inventory.ClickType.LEFT;
import static org.bukkit.event.inventory.ClickType.RIGHT;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.recycler.RecyclerRecords.*;

/**
 * 核对回收机各页在订阅就绪后才显示操作，验证首次确认投料、失效拦截、另行取货和独立弃余确认。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
class RecyclerPanelTest {
    private final Player owner = mock();
    private final FoliaOnlinePlayerRef player = new FoliaOnlinePlayerRef(UUID.randomUUID(), "主人", UUID.randomUUID());
    private final MachineRef ref = new MachineRef(new FoliaBlockPosition(UUID.randomUUID(), 0, 64, 0),
            MACHINE, UUID.randomUUID(), player.uuid());
    private final ItemStack[] storage = new ItemStack[36];
    private RecyclerStock stock = RecyclerStock.empty();
    private long revision = 1;
    private Transfer.Plan plan;
    private AutoCloseable subscription;
    private FoliaMenu window;
    private Map<Integer, FoliaMenuButton> buttons;
    private FoliaMenuActionFixture actions;

    @BeforeAll
    static void registry() {
        FoliaMenuTypeFixture.initialize();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void previewIsBoundToOneStackAndDiscardRequiresAnEmptyOutputAndSeparateConfirmation(
            boolean resources, @TempDir Path directory) throws Exception {
        var workshop = mock(IWorkshop.class);
        var menus = mock(FoliaMenuService.class);
        var items = mock(IFoliaItemRegistry.class);
        var inputs = mock(RecyclerInputs.class);
        var execution = mock(FoliaExecutionService.class);
        var slots = new PlayerSlots(mock(), execution, mock());
        var inventory = mock(PlayerInventory.class);
        var content = new RecyclerContent(directory.toString());
        var panel = new RecyclerPanel(workshop, inputs, items, menus, execution, content, mock());
        when(owner.getUniqueId()).thenReturn(player.uuid());
        when(owner.getInventory()).thenReturn(inventory);
        when(inventory.getStorageContents()).thenAnswer(call -> storage.clone());
        when(inventory.getItem(anyInt())).thenAnswer(call -> storage[call.getArgument(0, Integer.class)]);
        when(inventory.getMaxStackSize()).thenReturn(64);
        when(items.create(AMBER, 1)).thenAnswer(call -> ItemStack.of(Material.PAPER));
        when(workshop.authorized(owner, ref)).thenReturn(true);
        when(workshop.revision(ref)).thenAnswer(call -> revision);
        when(workshop.read(ref, FIELD, RecyclerStock.class, RecyclerStock.empty())).thenAnswer(call -> stock);
        when(menus.hasMenuResources(owner)).thenReturn(resources);
        when(menus.openSession(eq(player), eq(""), any())).thenAnswer(call -> open(call.getArgument(2)));
        when(menus.replaceForViewer(any(), eq(""), any())).thenAnswer(call -> open(call.getArgument(2)));
        when(menus.watchForViewer(eq(player), any(), isNull(), any(), any())).thenAnswer(call -> {
            Function<Runnable, AutoCloseable> subscribe = call.getArgument(3);
            Function<Player, Map<Integer, FoliaMenuButton>> draw = call.getArgument(4);
            subscription = subscribe.apply(() -> buttons = draw.apply(owner));
            buttons = draw.apply(owner);
            return completedFuture(null);
        });
        var edit = mock(IWorkshopEdit.class);
        when(edit.require(eq(ref), anyLong(), eq(true)))
                .thenAnswer(call -> call.getArgument(1, Long.class) == revision);
        when(edit.read(ref, FIELD, RecyclerStock.class, RecyclerStock.empty())).thenAnswer(call -> stock);
        when(edit.deposit(anyInt(), any(), anyInt(), anyInt())).thenAnswer(call -> {
            plan = slots.deposit(owner, call.getArgument(0), call.getArgument(1), call.getArgument(2),
                    call.getArgument(3));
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
                    var records = new RecyclerRecords();
                    assertTrue(records.matchesSource(ref.instanceId(), ref.instanceId(), revision, request));
                    assertTrue(records.matchesTransfer(FIELD, before, stock, plan, request));
                    for (var slot : plan.slots()) {
                        storage[slot.index()] = slot.after() == null ? null : slot.after().item(slot.afterCount());
                    }
                } else {
                    assertEquals(DISCARD, request.action());
                }
                revision++;
                panel.changed(ref, IWorkshopObserver.Change.UPDATED);
                return new Transfer(request.opId(), count, Transfer.Status.COMMITTED);
            });
        });

        var stacks = new FoliaItemStackFixture();
        try (var factory = mockStatic(ItemStack.class)) {
            factory.when(() -> ItemStack.of(any(Material.class)))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
            factory.when(() -> ItemStack.deserializeBytes(any()))
                    .thenAnswer(call -> stacks.restore(call.getArgument(0)));
            storage[35] = stacks.stack(Material.PAPER, 64, new HashMap<>());
            storage[4] = stacks.stack(Material.DIRT, 4, new HashMap<>());
            var product = new RecyclerInputs.Ingredient(new RecyclerValue(3, 0, 0, 0), 0);
            when(inputs.identify(storage[35])).thenReturn(product);
            storage[5] = stacks.stack(Material.PAPER, 64, new HashMap<>());
            var seed = new RecyclerInputs.Ingredient(new RecyclerValue(-1, 200, 100, 1), 21);
            when(inputs.identify(storage[5])).thenReturn(seed);
            var name = Component.text("原有种袋标题");
            List<Component> original = List.of(Component.text("旧版说明"), Component.text("原有可见特性"));
            storage[5].editMeta(meta -> {
                meta.itemName(name);
                meta.lore(original);
            });
            var messages = content.messages;
            var amber = StackSample.of(ItemStack.of(Material.PAPER));
            stock = new RecyclerStock(1, 300_001, amber, 63);
            panel.open(ref, player);
            assertWindow(resources, "recycler", 3, messages.text("item.teaneko.recycler.name"));
            var home = window;
            actions.click(buttons, 10, LEFT);
            assertWindow(resources, "recycler_select", 5, messages.text("recycler.teaneko.select"));
            assertFalse(buttons.containsKey(4));
            var selected = actions.icon(buttons, 5).getItemMeta();
            assertEquals(name, selected.itemName());
            assertEquals(original, selected.lore().subList(0, original.size()));
            String strain = messages.format("recycler.teaneko.strain",
                    Map.of("growth", 200, "yield", 100, "resistance", 1));
            String potential = messages.format("recycler.teaneko.potential", Map.of("potential", 21));
            String need = messages.format("recycler.teaneko.need", Map.of("amount", 8));
            assertTrue(lore(5).containsAll(List.of(strain, potential, need)));
            actions.click(buttons, 5, LEFT);
            assertWindow(resources, "recycler_confirm", 3, messages.text("recycler.teaneko.preview"));
            var preview = actions.icon(buttons, 10).getItemMeta();
            assertEquals(name, preview.itemName());
            assertEquals(original, preview.lore().subList(0, original.size()));
            String empty = messages.text("recycler.teaneko.seed_empty");
            var spent = messages.format("recycler.teaneko.slot", Map.of("before", 64, "amount", 64, "after", 0));
            assertTrue(lore(10).containsAll(List.of(strain, potential, need, spent, empty)));
            assertTrue(lore(13).contains(messages.format("recycler.teaneko.yield", Map.of("amount", 6))));
            assertTrue(lore(16).contains(messages.format("recycler.teaneko.free_space", Map.of("amount", 5))));
            actions.click(buttons, 16, LEFT);
            verify(workshop, never()).submit(eq(ref), eq(player), any(), any());
            assertEquals(64, storage[5].getAmount());
            assertEquals(original, storage[5].getItemMeta().lore());
            actions.click(buttons, 22, LEFT);
            actions.click(buttons, 5, RIGHT);
            assertFalse(lore(10).contains(empty));
            assertTrue(lore(10).contains(messages.format("recycler.teaneko.slot",
                    Map.of("before", 64, "amount", 1, "after", 63))));
            storage[5].editMeta(meta -> meta.lore(List.of(Component.text("刷新后的说明"))));
            actions.click(buttons, 16, LEFT);
            verify(workshop, never()).submit(eq(ref), eq(player), any(), any());
            actions.click(buttons, 22, LEFT);
            actions.click(buttons, 44, LEFT);
            stock = RecyclerStock.empty();
            revision++;
            panel.changed(ref, IWorkshopObserver.Change.UPDATED);
            actions.click(buttons, 10, LEFT);
            actions.click(buttons, 35, RIGHT);
            assertEquals(1, actions.icon(buttons, 10).getAmount());
            storage[35].editMeta(meta -> meta.itemName(Component.text("新版木芯标题")));
            actions.click(buttons, 16, LEFT);
            verify(workshop, never()).submit(eq(ref), eq(player), any(), any());
            actions.click(buttons, 22, LEFT);
            actions.click(buttons, 35, RIGHT);
            storage[35].setAmount(63);
            actions.click(buttons, 16, LEFT);
            verify(workshop, never()).submit(eq(ref), eq(player), any(), any());
            storage[35].setAmount(64);
            actions.click(buttons, 22, LEFT);
            actions.click(buttons, 35, LEFT);
            assertEquals(64, actions.icon(buttons, 10).getAmount());
            assertTrue(stock.removable());
            actions.click(buttons, 16, LEFT);
            verify(workshop).submit(eq(ref), eq(player), any(), any());
            assertNull(storage[35]);
            assertEquals(560_000, stock.progress());
            assertEquals(2, stock.productCount());
            assertFalse(buttons.containsKey(22));
            actions.click(buttons, 16, RIGHT);
            assertEquals(1, stock.productCount());
            actions.click(buttons, 16, LEFT);
            assertEquals(2, storage[0].getAmount());
            assertFalse(stock.removable());
            actions.click(buttons, 22, LEFT);
            assertWindow(resources, "recycler_discard", 3, messages.text("recycler.teaneko.discard"));
            actions.click(buttons, 10, LEFT);
            assertEquals(home, window);
            assertEquals(560_000, stock.progress());
            actions.click(buttons, 22, LEFT);
            stock = new RecyclerStock(1, 570_000, null, 0);
            revision++;
            panel.changed(ref, IWorkshopObserver.Change.UPDATED);
            actions.click(buttons, 16, LEFT);
            assertEquals(570_000, stock.progress());
            actions.click(buttons, 10, LEFT);
            actions.click(buttons, 22, LEFT);
            actions.click(buttons, 16, LEFT);
            assertTrue(stock.removable());
            assertEquals(7, revision);
        } finally {
            if (subscription != null) {
                subscription.close();
            }
            panel.close();
        }
    }

    /** 资源可用时背景随页面切换，未加载时标题不得含有专用字体或占位字形。 */
    private void assertWindow(boolean resources, String skin, int rows, String title) {
        assertEquals(rows, window.rows());
        if (!resources) {
            assertEquals(Component.text(title), window.title());
            return;
        }
        var parts = window.title().children();
        assertFalse(parts.isEmpty(), () -> "缺少菜单背景：" + skin);
        assertEquals(Key.key("teaneko", "menu/" + skin), parts.getFirst().font());
        assertEquals(title, assertInstanceOf(TextComponent.class, parts.getLast()).content());
    }

    /** 只比较实际文案，颜色由菜单样式决定。 */
    private List<String> lore(int slot) {
        return actions.icon(buttons, slot).getItemMeta().lore().stream()
                .map(line -> assertInstanceOf(TextComponent.class, line).content()).toList();
    }

    /** 切页先撤销旧订阅，在首次刷新覆盖开窗布局之前检查玩家能看到的内容。 */
    private CompletionStage<FoliaMenuSession> open(Function<Player, ?> factory) throws Exception {
        if (subscription != null) {
            subscription.close();
        }
        var session = mock(FoliaMenuSession.class);
        actions = new FoliaMenuActionFixture(owner, player, UUID.randomUUID());
        when(session.id()).thenReturn(actions.session());
        window = assertInstanceOf(FoliaMenu.class, factory.apply(owner));
        buttons = window.buttons();
        assertTrue(buttons.isEmpty(), "回收机订阅就绪前不可显示操作");
        return completedFuture(session);
    }
}
