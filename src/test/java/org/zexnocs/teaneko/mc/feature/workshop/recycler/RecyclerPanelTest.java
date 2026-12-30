package org.zexnocs.teaneko.mc.feature.workshop.recycler;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import static net.kyori.adventure.text.format.NamedTextColor.GOLD;
import static net.kyori.adventure.text.format.NamedTextColor.RED;
import static net.kyori.adventure.text.format.NamedTextColor.YELLOW;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;
import static net.kyori.adventure.text.format.TextDecoration.State.FALSE;
import static org.bukkit.event.inventory.ClickType.LEFT;
import static org.bukkit.event.inventory.ClickType.RIGHT;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.recycler.RecyclerRecords.*;

/**
 * 使用真实投料页核对同窗预估、原槽实扣、失效拦截、取货与独立弃余确认。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.14.0
 */
class RecyclerPanelTest {
    private final Player owner = mock();
    private final FoliaOnlinePlayerRef player = new FoliaOnlinePlayerRef(UUID.randomUUID(), "主人", UUID.randomUUID());
    private final MachineRef ref = new MachineRef(new FoliaBlockPosition(UUID.randomUUID(), 0, 64, 0),
            MACHINE, UUID.randomUUID(), player.uuid());
    private final ItemStack[] storage = new ItemStack[36];
    private final IWorkshop workshop = mock();
    private final FoliaMenuService menus = mock();
    private final RecyclerInputs inputs = mock();
    private final FoliaItemStackFixture stacks = new FoliaItemStackFixture();
    private RecyclerContent content;
    private RecyclerPanel panel;
    private MockedStatic<ItemStack> factory;
    private MockedStatic<WorkshopIcons> icons;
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

    private void prepare(boolean resources, Path directory) throws Exception {
        var items = mock(IFoliaItemRegistry.class);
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
            Files.writeString(language.resolve("workshop-recycler.json"), """
                    {
                      "recycler.teaneko.slot": "原格 {before} 件 · 扣 {amount} 件 · 剩 {after} 件",
                      "recycler.teaneko.need": "按当前进度再投 {amount} 件",
                      "recycler.teaneko.deposit.confirm": "左键回收 {amount} 件"
                    }
                    """);
        }
        content = new RecyclerContent(directory.toString());
        panel = new RecyclerPanel(workshop, inputs, items, menus, execution, content, mock());
        when(owner.getUniqueId()).thenReturn(player.uuid());
        when(owner.getInventory()).thenReturn(inventory);
        when(owner.getGameMode()).thenReturn(GameMode.SURVIVAL);
        var cursor = mock(ItemStack.class);
        when(cursor.isEmpty()).thenReturn(true);
        when(owner.getItemOnCursor()).thenReturn(cursor);
        when(inventory.getStorageContents()).thenAnswer(call -> storage.clone());
        when(inventory.getItem(anyInt())).thenAnswer(call -> storage[call.getArgument(0, Integer.class)]);
        when(inventory.getMaxStackSize()).thenReturn(64);
        when(items.create(AMBER, 1)).thenAnswer(call -> content.createStack());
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

        factory = mockStatic(ItemStack.class);
        icons = mockStatic(WorkshopIcons.class);
        icons.when(() -> WorkshopIcons.icon(anyString(), any(), anyBoolean()))
                .thenAnswer(call -> ItemStack.of(call.getArgument(1, Material.class)));
        factory.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
        factory.when(() -> ItemStack.deserializeBytes(any()))
                .thenAnswer(call -> stacks.restore(call.getArgument(0)));
    }

    @AfterEach
    void close() throws Exception {
        try (var ignored = factory; var ignoredIcons = icons) {
            if (subscription != null) {
                subscription.close();
            }
            if (panel != null) {
                panel.close();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void receiptUsesTheOriginalSlotAndTheBalanceAfterEachDeposit(boolean resources, @TempDir Path directory)
            throws Exception {
        prepare(resources, directory);
        var cane = new RecyclerInputs.Ingredient(new RecyclerValue(0, 0, 0, 0), 0);
        var seed = new RecyclerInputs.Ingredient(new RecyclerValue(-1, 4, 4, 3), 1);
        when(inputs.identify(any())).thenAnswer(call -> {
            ItemStack item = call.getArgument(0);
            if (item.getType() == Material.SUGAR_CANE) {
                return cane;
            }
            return storage[9].isSimilar(item) ? seed : null;
        });
        storage[1] = stacks.stack(Material.SUGAR_CANE, 64, new HashMap<>());
        storage[35] = stacks.stack(Material.SUGAR_CANE, 36, new HashMap<>());
        storage[9] = stacks.stack(Material.PAPER, 1, new HashMap<>());
        storage[9].editMeta(meta -> meta.itemName(Component.text("待选种袋")));
        panel.open(ref, player);
        menu.select(9, LEFT);
        buttons = menu.draw();
        assertEquals(List.of("背包第 1 行第 1 格 · 原有 1 · 扣 1 · 剩 0", "本格最后一粒也将回收",
                "预计得 0 枚芽珀 · 余 24370 点", "投后距下一枚还差 41 粒同分种子"), lore(10).subList(0, 4));
        assertTrue(buttons.containsKey(4));
        menu.click(22, LEFT);
        menu.select(1, RIGHT);
        buttons = menu.draw();
        assertEquals(List.of("快捷栏 2 · 原有 64 · 扣 1 · 剩 63", "预计得 0 枚芽珀 · 余 10000 点",
                "投后距下一枚还差 99 件同料", "左键回收 1 件，无法撤回", "换料请先撤选"), lore(10));
        menu.click(22, LEFT);
        assertEquals(64, storage[1].getAmount());
        assertEquals(1, storage[9].getAmount());
        assertEquals(RecyclerStock.empty(), stock);

        menu.select(1, LEFT);
        menu.select(35, LEFT);
        buttons = menu.draw();
        assertEquals(List.of("快捷栏 2 · 原有 64 · 扣 64 · 剩 0", "预计得 0 枚芽珀 · 余 640000 点",
                "投后距下一枚还差 36 件同料", "左键回收 64 件，无法撤回", "换料请先撤选"), lore(10));
        assertTrue(actions.icon(buttons, 10).getItemMeta().lore().stream()
                .allMatch(line -> line.color() != null && line.decoration(ITALIC) == FALSE));
        assertTrue(lore(13).containsAll(List.of("作物阶位 0", "每件增加 10000 点进度", "增加 640000 点")));
        menu.click(10, LEFT);
        assertNull(storage[1]);
        assertEquals(36, storage[35].getAmount());
        assertEquals(640_000, stock.progress());
        assertEquals(0, stock.productCount());

        menu.select(35, LEFT);
        buttons = menu.draw();
        assertEquals(List.of("背包第 3 行第 9 格 · 原有 36 · 扣 36 · 剩 0", "预计得 1 枚芽珀 · 余 0 点",
                "投后距下一枚还差 100 件同料"), lore(10).subList(0, 3));
        assertEquals(Material.CHEST, actions.icon(buttons, 16).getType());
        menu.click(10, LEFT);
        assertNull(storage[35]);
        assertEquals(0, stock.progress());
        assertEquals(1, stock.productCount());
        menu.click(16, LEFT);
        assertTrue(content.createStack().isSimilar(storage[0]));
        assertEquals(1, storage[0].getAmount());
        assertEquals(1, storage[9].getAmount(), "取芽珀不能补进同为纸材的种袋");
        assertEquals(RecyclerStock.empty(), stock);

        stock = new RecyclerStock(1, 990_000, StackSample.of(storage[0]), 63);
        revision++;
        panel.changed(ref, IWorkshopObserver.Change.UPDATED);
        storage[1] = stacks.stack(Material.SUGAR_CANE, 2, new HashMap<>());
        menu.select(1, RIGHT);
        buttons = menu.draw();
        assertEquals("回收后满仓，先取芽珀再投", lore(10).get(2));
        menu.click(10, LEFT);
        assertEquals(64, stock.productCount());
        assertEquals(1, storage[1].getAmount());
        menu.select(1, LEFT);
        buttons = menu.draw();
        assertEquals(List.of("需先取出 1 枚芽珀"), lore(10));
        menu.click(10, LEFT);
        assertEquals(1, storage[1].getAmount());
        assertEquals(0, stock.progress());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void targetingOneAmberUsesOneStackAndRequiresSeparateCollection(boolean resources, @TempDir Path directory)
            throws Exception {
        prepare(resources, directory);
        var ear = new RecyclerInputs.Ingredient(new RecyclerValue(1, 0, 0, 0), 0);
        when(inputs.identify(any())).thenReturn(ear);
        storage[1] = stacks.stack(Material.PAPER, 64, new HashMap<>());
        storage[1].editMeta(meta -> meta.itemName(Component.text("猫尾穗")));
        storage[9] = storage[1].asQuantity(10);
        panel.open(ref, player);
        var home = window;
        assertEquals(Material.TARGET, actions.icon(buttons, 20).getType());
        menu.click(20, LEFT);
        menu.select(9, LEFT);
        verify(owner).sendMessage(Component.text("本格 10 件，需 40 件\n还差 30 件，请另选一格", RED));
        menu.click(10, LEFT);
        menu.select(1, LEFT);
        buttons = menu.draw();
        var preview = actions.icon(buttons, 10);
        assertEquals(40, preview.getAmount());
        assertEquals(Component.text("交 40 件", GOLD), preview.getItemMeta().itemName());
        assertEquals(List.of("快捷栏 2 · 原有 64 · 扣 40 · 剩 24", "待领芽珀 +1 枚 · 余 0 点",
                "投后距下一枚还差 40 件同料", "左键回收 40 件，无法撤回", "换料请先撤选"), lore(10));
        verify(owner).sendMessage(Component.text(content.messages.format("recycler.teaneko.exact.before",
                Map.of("before", 64, "amount", 40, "after", 24, "current", 0, "yield", 1, "progress", 0)), YELLOW));
        menu.click(20, LEFT);
        menu.click(10, RIGHT);
        assertEquals(64, storage[1].getAmount());
        assertSame(home, window);
        verify(workshop, never()).submit(eq(ref), eq(player), any(), any());
        menu.click(10, LEFT);
        menu.click(10, LEFT);
        verify(workshop).submit(eq(ref), eq(player), any(), any());
        assertEquals(24, storage[1].getAmount());
        assertEquals(10, storage[9].getAmount());
        assertEquals(0, stock.progress());
        assertEquals(1, stock.productCount());
        assertNull(storage[0]);
        menu.click(20, LEFT);
        menu.click(16, LEFT);
        assertTrue(content.createStack().isSimilar(storage[0]));
        assertEquals(1, storage[0].getAmount());
        assertEquals(RecyclerStock.empty(), stock);
        menu.select(1, LEFT);
        assertEquals(24, actions.icon(menu.draw(), 10).getAmount(), "领取旧货后恢复整叠选择");
    }

    @Test
    void insufficientOrStaleTargetNeverFallsBackToAFullStack(@TempDir Path directory) throws Exception {
        prepare(false, directory);
        var ear = new RecyclerInputs.Ingredient(new RecyclerValue(1, 0, 0, 0), 0);
        var seed = new RecyclerInputs.Ingredient(new RecyclerValue(-1, 4, 4, 3), 0);
        when(inputs.identify(any())).thenAnswer(call ->
                call.getArgument(0, ItemStack.class).getType() == Material.PAPER ? ear : seed);
        storage[1] = stacks.stack(Material.PAPER, 39, new HashMap<>());
        storage[2] = stacks.stack(Material.PAPER, 64, new HashMap<>());
        storage[3] = stacks.stack(Material.WHEAT_SEEDS, 64, new HashMap<>());
        panel.open(ref, player);
        menu.click(20, LEFT);
        menu.select(1, LEFT);
        verify(owner).sendMessage(Component.text("本格 39 件，需 40 件\n还差 1 件，请另选一格", RED));
        menu.select(2, RIGHT);
        menu.click(10, LEFT);
        menu.select(3, LEFT);
        menu.click(10, LEFT);
        menu.select(2, LEFT);
        assertEquals(40, actions.icon(menu.draw(), 10).getAmount());
        menu.click(22, LEFT);
        menu.select(2, LEFT);
        assertEquals(64, actions.icon(menu.draw(), 10).getAmount());
        menu.click(22, LEFT);
        menu.click(20, LEFT);
        menu.select(2, LEFT);
        storage[2].setAmount(63);
        menu.click(10, LEFT);
        storage[2].setAmount(64);
        menu.click(20, LEFT);
        menu.select(2, LEFT);
        stock = new RecyclerStock(1, 610_000, null, 0);
        revision++;
        panel.changed(ref, IWorkshopObserver.Change.UPDATED);
        menu.click(10, LEFT);
        verify(workshop, never()).submit(eq(ref), eq(player), any(), any());
        menu.click(20, LEFT);
        menu.select(2, LEFT);
        buttons = menu.draw();
        assertEquals(16, actions.icon(buttons, 10).getAmount());
        assertEquals("投后距下一枚还差 40 件同料", lore(10).get(2));
        menu.click(10, LEFT);
        assertEquals(48, storage[2].getAmount());
        assertEquals(39, storage[1].getAmount());
        assertEquals(1, stock.productCount());
        assertEquals(10_000, stock.progress());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void previewIsBoundToOneStackAndDiscardRequiresAnEmptyOutputAndSeparateConfirmation(
            boolean resources, @TempDir Path directory) throws Exception {
        prepare(resources, directory);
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
        assertWindow(resources, "recycler_live", 3, messages.format("recycler.teaneko.exact.title",
                Map.of("name", messages.text("item.teaneko.recycler.name"))));
        var home = window;
        menu.select(4, LEFT);
        verify(owner).sendMessage(Component.text(messages.text("recycler.teaneko.none"), RED));
        menu.select(5, LEFT);
        verify(owner).sendMessage(Component.text("需先取出 5 枚芽珀", RED));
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
        String fullAfter = messages.text("recycler.teaneko.after_full");
        String empty = messages.text("recycler.teaneko.seed_empty");
        var spent = "快捷栏 6 · 原有 64 · 扣 64 · 剩 0";
        var confirm = messages.format("recycler.teaneko.preview.confirm", Map.of("amount", 64));
        assertTrue(lore(10).containsAll(List.of(strain, potential, fullAfter, spent, empty, confirm)));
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
        assertEquals(List.of(spent, empty, "预计得 6 枚芽珀 · 余 104801 点", fullAfter, confirm,
                messages.text("recycler.teaneko.change.hint")), lines.subList(full.size(), lines.size()));
        assertTrue(lore(13).contains(messages.format("recycler.teaneko.unit",
                Map.of("points", seed.value().points()))));
        assertEquals(List.of(messages.text("recycler.teaneko.consume")), lore(4));
        menu.click(22, LEFT);
        menu.select(5, RIGHT);
        buttons = menu.draw();
        assertFalse(lore(10).contains(empty));
        assertFalse(buttons.containsKey(4));
        assertTrue(lore(10).contains("快捷栏 6 · 原有 64 · 扣 1 · 剩 63"));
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
