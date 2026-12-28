package org.zexnocs.teaneko.mc.feature.workshop.recycler;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.bukkit.GameMode;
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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static net.kyori.adventure.text.format.NamedTextColor.RED;
import static org.bukkit.event.inventory.ClickType.LEFT;
import static org.bukkit.event.inventory.ClickType.RIGHT;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.recycler.RecyclerRecords.*;

/**
 * 使用真实投料页核对同窗预估、原槽实扣、失效拦截、取货与独立弃余确认。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.9.0
 * @version MC-1.11.0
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
    private FoliaMenuActionFixture.Deposit menu;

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
        if (resources) {
            var language = Files.createDirectories(directory.resolve("i18n/zh_cn"));
            Files.writeString(language.resolve("breeding.json"), """
                    {
                      "seed.teaneko.stats": "三维 {growth}/{yield}/{resistance}",
                      "seed.teaneko.potential": "上限 {cap}，潜力 {potential}"
                    }
                    """);
        }
        var content = new RecyclerContent(directory.toString());
        var panel = new RecyclerPanel(workshop, inputs, items, menus, execution, content, mock());
        when(owner.getUniqueId()).thenReturn(player.uuid());
        when(owner.getInventory()).thenReturn(inventory);
        when(owner.getGameMode()).thenReturn(GameMode.SURVIVAL);
        var cursor = mock(ItemStack.class);
        when(cursor.isEmpty()).thenReturn(true);
        when(owner.getItemOnCursor()).thenReturn(cursor);
        when(inventory.getStorageContents()).thenAnswer(call -> storage.clone());
        when(inventory.getItem(anyInt())).thenAnswer(call -> storage[call.getArgument(0, Integer.class)]);
        when(inventory.getMaxStackSize()).thenReturn(64);
        when(items.create(AMBER, 1)).thenAnswer(call -> ItemStack.of(Material.PAPER));
        when(workshop.authorized(owner, ref)).thenReturn(true);
        when(workshop.revision(ref)).thenAnswer(call -> revision);
        when(workshop.read(ref, FIELD, RecyclerStock.class, RecyclerStock.empty())).thenAnswer(call -> stock);
        when(menus.hasMenuResources(owner)).thenReturn(resources);
        when(menus.openSession(eq(player), eq(""), any())).thenAnswer(call -> open(call.getArgument(2)));
        when(menus.watchDepositForViewer(eq(player), any(), isNull(), any(), any())).thenAnswer(call -> {
            assertEquals(actions.session(), call.getArgument(1, UUID.class));
            Function<Runnable, AutoCloseable> subscribe = call.getArgument(3);
            menu = actions.deposit(call.getArgument(4));
            subscription = subscribe.apply(() -> buttons = menu.draw());
            buttons = menu.draw();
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
        try (var factory = mockStatic(ItemStack.class); var icons = mockStatic(WorkshopIcons.class)) {
            icons.when(() -> WorkshopIcons.icon(anyString(), any(), anyBoolean()))
                    .thenAnswer(call -> ItemStack.of(call.getArgument(1, Material.class)));
            factory.when(() -> ItemStack.of(any(Material.class)))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
            factory.when(() -> ItemStack.deserializeBytes(any()))
                    .thenAnswer(call -> stacks.restore(call.getArgument(0)));
            storage[35] = stacks.stack(Material.PAPER, 64, new HashMap<>());
            storage[4] = stacks.stack(Material.DIRT, 4, new HashMap<>());
            var product = new RecyclerInputs.Ingredient(new RecyclerValue(3, 0, 0, 0), 0);
            storage[5] = stacks.stack(Material.PAPER, 64, new HashMap<>());
            var seed = new RecyclerInputs.Ingredient(new RecyclerValue(-1, 200, 100, 1), 21);
            when(inputs.identify(any())).thenAnswer(call -> {
                ItemStack item = call.getArgument(0);
                if (storage[5].isSimilar(item)) {
                    return seed;
                }
                return storage[35] != null && storage[35].isSimilar(item) ? product : null;
            });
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
            assertWindow(resources, "recycler_live", 3, messages.text("item.teaneko.recycler.name"));
            var home = window;
            menu.select(4, LEFT);
            verify(owner).sendMessage(Component.text(messages.text("recycler.teaneko.none"), RED));
            menu.select(5, LEFT);
            menu.click(10, LEFT);
            verify(workshop, never()).submit(eq(ref), eq(player), any(), any());
            assertEquals(64, storage[5].getAmount(), "放不下六枚时拒绝整笔，不能截断");
            stock = new RecyclerStock(1, 300_001, amber, 58);
            revision++;
            panel.changed(ref, IWorkshopObserver.Change.UPDATED);
            menu.select(5, LEFT);
            buttons = menu.draw();
            assertSame(home, window);
            var preview = actions.icon(buttons, 10).getItemMeta();
            assertEquals(name, preview.itemName());
            assertEquals(original, preview.lore().subList(0, original.size()));
            String strain = messages.format("recycler.teaneko.strain",
                    Map.of("growth", 200, "yield", 100, "resistance", 1));
            String potential = messages.format("recycler.teaneko.potential", Map.of("potential", 21));
            String need = messages.format("recycler.teaneko.need", Map.of("amount", 8));
            String empty = messages.text("recycler.teaneko.seed_empty");
            var spent = messages.format("recycler.teaneko.slot", Map.of("before", 64, "amount", 64, "after", 0));
            var confirm = messages.format("recycler.teaneko.deposit.confirm", Map.of("amount", 64));
            assertTrue(lore(10).containsAll(List.of(strain, potential, need, spent, empty, confirm)));
            assertTrue(lore(13).contains(messages.format("recycler.teaneko.yield", Map.of("amount", 6))));
            assertEquals(messages.format("recycler.teaneko.progress", Map.of("progress", 300001, "threshold", 1000000)),
                    assertInstanceOf(TextComponent.class, actions.icon(buttons, 13).getItemMeta().itemName()).content());
            assertEquals(empty, assertInstanceOf(TextComponent.class, actions.icon(buttons, 4)
                    .getItemMeta().itemName()).content(), "原格末粒风险不只放在种袋原说明之后");
            assertEquals(58, actions.icon(buttons, 16).getAmount(), "预估产出不能冒充可取实存");
            menu.click(22, LEFT);
            menu.click(10, LEFT);
            assertEquals(original, storage[5].getItemMeta().lore());
            // 同一品系换成完整种袋，首要追加的是实际扣量和末粒后果，不能再叠一份简写。
            var full = List.<Component>of(original.getLast(), Component.text(messages.format("seed.teaneko.potential",
                    Map.of("potential", 21, "cap", 200)), RED), Component.text(messages.format("seed.teaneko.stats",
                    Map.of("growth", 200, "yield", 100, "resistance", 1))));
            storage[5].editMeta(meta -> meta.lore(full));
            menu.select(5, LEFT);
            buttons = menu.draw();
            var lines = lore(10);
            assertEquals(full, actions.icon(buttons, 10).getItemMeta().lore().subList(0, full.size()));
            assertEquals(List.of(confirm, empty, messages.text("recycler.teaneko.consume"), spent,
                    messages.format("recycler.teaneko.unit", Map.of("points", seed.value().points())), need),
                    lines.subList(full.size(), lines.size()));
            menu.click(22, LEFT);
            menu.select(5, RIGHT);
            buttons = menu.draw();
            assertFalse(lore(10).contains(empty));
            assertFalse(buttons.containsKey(4));
            assertTrue(lore(10).contains(messages.format("recycler.teaneko.slot",
                    Map.of("before", 64, "amount", 1, "after", 63))));
            storage[5].editMeta(meta -> meta.lore(List.of(Component.text("刷新后的说明"))));
            menu.click(10, LEFT);
            stock = RecyclerStock.empty();
            revision++;
            panel.changed(ref, IWorkshopObserver.Change.UPDATED);
            menu.select(35, RIGHT);
            storage[35].editMeta(meta -> meta.itemName(Component.text("新版木芯标题")));
            menu.click(10, LEFT);
            menu.select(35, RIGHT);
            storage[35].setAmount(63);
            menu.click(10, LEFT);
            storage[35].setAmount(64);
            menu.select(35, LEFT);
            when(workshop.loadEpoch(ref)).thenReturn(2L);
            menu.click(10, LEFT);
            assertEquals(64, storage[35] == null ? 0 : storage[35].getAmount(), "通知到达前也不能按旧报价回收");
            assertEquals(0, stock.progress());
            menu.select(35, LEFT);
            panel.changed(ref, IWorkshopObserver.Change.UNLOADED);
            panel.changed(ref, IWorkshopObserver.Change.LOADED);
            menu.click(10, LEFT);
            menu.select(35, RIGHT);
            assertEquals(1, actions.icon(menu.draw(), 10).getAmount());
            menu.click(10, RIGHT);
            verify(workshop, never()).submit(eq(ref), eq(player), any(), any());
            menu.click(10, LEFT);
            assertEquals(63, storage[35].getAmount());
            assertEquals(40_000, stock.progress());
            menu.select(35, LEFT);
            assertEquals(63, actions.icon(menu.draw(), 10).getAmount());
            menu.click(10, LEFT);
            verify(workshop, times(2)).submit(eq(ref), eq(player), any(), any());
            menu.click(10, LEFT);
            assertNull(storage[35]);
            assertEquals(560_000, stock.progress());
            assertEquals(2, stock.productCount());
            assertFalse(buttons.containsKey(22));
            menu.select(5, RIGHT);
            menu.click(16, RIGHT);
            menu.click(10, LEFT);
            assertEquals(64, storage[5].getAmount(), "取货不确认选中的种袋，取货后须重新选择");
            assertEquals(1, stock.productCount());
            menu.click(16, LEFT);
            assertEquals(2, storage[0].getAmount());
            assertFalse(stock.removable());
            menu.click(22, RIGHT);
            assertFalse(menu.draw().containsKey(23));
            menu.click(22, LEFT);
            assertSame(home, window);
            menu.click(23, RIGHT);
            menu.select(5, LEFT);
            menu.click(10, LEFT);
            menu.click(21, LEFT);
            assertEquals(560_000, stock.progress());
            menu.click(22, LEFT);
            when(workshop.loadEpoch(ref)).thenReturn(3L);
            menu.click(23, LEFT);
            assertEquals(560_000, stock.progress(), "重载前的弃余确认不能清除进度");
            menu.click(21, LEFT);
            menu.click(22, LEFT);
            stock = new RecyclerStock(1, 570_000, null, 0);
            revision++;
            panel.changed(ref, IWorkshopObserver.Change.UPDATED);
            menu.click(23, LEFT);
            assertEquals(570_000, stock.progress());
            menu.click(21, LEFT);
            menu.click(22, LEFT);
            menu.click(23, LEFT);
            menu.click(23, LEFT);
            verify(menus, never()).replaceForViewer(any(), any(), any());
            verify(menus).openSession(eq(player), eq(""), any());
            assertTrue(stock.removable());
            assertEquals(9, revision);
            menu.select(5, RIGHT);
            when(workshop.authorized(owner, ref)).thenReturn(false);
            assertThrows(CancellationException.class, () -> menu.click(10, LEFT));
            verify(owner).closeInventory();
            assertEquals(64, storage[5].getAmount());
        } finally {
            if (subscription != null) {
                subscription.close();
            }
            panel.close();
        }
    }

    /** 资源可用时使用三行回收机背景，未加载时标题不得含有专用字体或占位字形。 */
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

    /** 在订阅首刷之前检查开窗布局，避免过早出现可点按钮。 */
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
