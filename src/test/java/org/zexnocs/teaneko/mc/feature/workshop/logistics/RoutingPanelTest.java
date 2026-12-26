package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.stubbing.Answer;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuSession;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.PlanterCropFixture;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterProduct;

import java.nio.file.Path;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;
import static org.bukkit.event.inventory.ClickType.LEFT;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsDisplay.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.*;

/**
 * 从仓前和中枢的真实菜单进入预览，核对两条分仓路线的影响范围、提交结果与本地化产品组件。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.9.0
 */
final class RoutingPanelTest {
    private static final NamespacedKey ID = new NamespacedKey("teaneko", "test_product");
    private static final List<Integer> PRODUCT_SLOTS = List.of(19, 21, 23, 25, 28, 30, 32, 34);
    private final FoliaItemStackFixture stacks = new FoliaItemStackFixture();
    private WorkshopFixture workshop;
    private MockedStatic<WorkshopIcons> icons;
    private FoliaMenuActionFixture actions;
    private Services services;
    private Map<Integer, FoliaMenuButton> buttons;
    private Function<Player, Map<Integer, FoliaMenuButton>> redraw;
    private MachineRef earPlanter;
    private MachineRef wheatPlanter;
    private MachineRef hub;
    private MachineRef fallback;
    private MachineRef specific;

    /** 使用菜单夹具保存完整图标，工坊夹具仍负责实机登记、修订与原子提交。 */
    @BeforeEach
    void prepare(@TempDir Path directory) {
        FoliaMenuTypeFixture.initialize();
        workshop = new WorkshopFixture();
        var labels = new LogisticsText(directory.toString());
        workshop.factory.reset();
        workshop.factory.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> named(stacks.stack(call.getArgument(0), 1, new HashMap<>())));
        workshop.factory.when(() -> ItemStack.deserializeBytes(any(byte[].class)))
                .thenAnswer(call -> named(stacks.restore(call.getArgument(0))));
        icons = mockStatic(WorkshopIcons.class);
        icons.when(() -> WorkshopIcons.icon(anyString(), any(Material.class), anyBoolean()))
                .thenAnswer(call -> ItemStack.of(call.getArgument(1, Material.class)));
        when(workshop.items.create(any(NamespacedKey.class), eq(1))).thenAnswer(call -> {
            NamespacedKey key = call.getArgument(0);
            var harvest = PlanterCropFixture.HARVESTS.get(key);
            if (harvest != null) {
                var stack = harvest.createStack();
                stack.editPersistentDataContainer(data -> data.set(ID, PersistentDataType.STRING, key.asString()));
                return named(stack);
            }
            return ItemStack.of(Material.GLASS);
        });
        doAnswer(call -> Optional.ofNullable(call.<ItemStack>getArgument(0).getPersistentDataContainer()
                .get(ID, PersistentDataType.STRING)).map(NamespacedKey::fromString)).when(workshop.items).keyOf(any());
        var world = mock(World.class);
        when(world.getName()).thenReturn("world");
        when(workshop.player.getWorld()).thenReturn(world);
        when(workshop.execution.runForPlayer(eq(workshop.actor), any())).thenAnswer(call -> {
            Consumer<Player> send = call.getArgument(1);
            send.accept(workshop.player);
            return completedFuture(null);
        });
        actions = new FoliaMenuActionFixture(workshop.player, workshop.actor, UUID.randomUUID());
        var menus = mock(FoliaMenuService.class);
        var session = mock(FoliaMenuSession.class);
        when(session.id()).thenReturn(actions.session());
        when(menus.replaceForViewer(any(), eq(""), any())).thenReturn(completedFuture(session));
        when(menus.watchForViewer(eq(workshop.actor), eq(actions.session()), isNull(), any(), any()))
                .thenAnswer(call -> {
                    redraw = call.getArgument(4);
                    buttons = redraw.apply(workshop.player);
                    return completedFuture(null);
                });
        services = new Services(workshop, workshop.settings, mock(LogisticsService.class), labels,
                workshop.items, workshop.access, workshop.containers, workshop.execution, menus);

        // 两盆按坐标排在受影响列表前两格。穗和蒲公英使用默认仓，只有小麦另行指定。
        earPlanter = workshop.place(PLANTER, 0, 0);
        wheatPlanter = workshop.place(PLANTER, 1, 0);
        var collector = workshop.place(COLLECTOR, 2, 0);
        hub = workshop.place(HUB, 3, 0);
        fallback = workshop.place(SILO, 4, 0);
        specific = workshop.place(SILO, 5, 0);
        workshop.route(earPlanter, new Binding(collector));
        workshop.route(wheatPlanter, new Binding(collector));
        workshop.product(earPlanter, StackSample.of(PlanterProduct.EAR.create(workshop.items)), 2);
        workshop.product(wheatPlanter, StackSample.of(PlanterProduct.WHEAT.create(workshop.items)), 3);
        workshop.route(collector, new Collector(hub.instanceId(), null, null, false));
        workshop.route(hub, new Hub(true, connect(fallback), Map.of(PlanterProduct.WHEAT, connect(specific))));
    }

    private Selection connect(MachineRef silo) {
        var ticket = UUID.randomUUID();
        workshop.route(silo, new Membership(hub.instanceId(), ticket));
        return new Selection(silo.instanceId(), ticket);
    }

    /** 原版物品使用可翻译组件，不能用枚举常量或载体材料名替代。 */
    private ItemStack named(ItemStack stack) {
        var type = stack.getType();
        Component name = stack.getItemMeta().itemName();
        if (name == null) {
            String prefix = type == Material.DANDELION || type == Material.PUMPKIN ? "block." : "item.";
            name = Component.translatable(prefix + "minecraft." + type.getKey().getKey());
        }
        when(stack.effectiveName()).thenReturn(name);
        return stack;
    }

    @AfterEach
    void close() {
        if (icons != null) {
            icons.close();
        }
        if (workshop != null) {
            workshop.close();
        }
    }

    private LogisticsPage open(MachineRef entry) {
        var window = new LogisticsPage.Window(services, entry, workshop.actor, null, false);
        var page = new LogisticsPage(window, next -> new MachinePanel(next).main(), workshop.player);
        new MachinePanel(page).main();
        buttons = page.buttons;
        return page;
    }

    /** 在开窗工厂返回时截取首帧，避免订阅立即绘制后掩盖提前出现的按钮。 */
    @Test
    void hubAndListExposeActionsOnlyAfterTheFirstRefresh() throws Exception {
        var menus = services.menus;
        when(menus.hasMenuResources(workshop.player)).thenReturn(true);
        var session = mock(FoliaMenuSession.class);
        when(session.id()).thenReturn(actions.session());
        var opening = new AtomicReference<FoliaMenu>();
        Answer<CompletionStage<FoliaMenuSession>> capture = call -> {
            Function<Player, ?> layout = call.getArgument(2);
            var menu = assertInstanceOf(FoliaMenu.class, layout.apply(workshop.player));
            assertEquals(6, menu.rows());
            assertTrue(menu.buttons().isEmpty(), () -> "首次订阅刷新前已出现物流操作：" + menu.buttons().keySet());
            opening.set(menu);
            return completedFuture(session);
        };
        when(menus.openSession(eq(workshop.actor), eq(""), any())).thenAnswer(capture);
        when(menus.replaceForViewer(any(), eq(""), any())).thenAnswer(capture);

        new LogisticsPanel(services, mock()).open(hub, workshop.actor, null);
        var home = opening.get().title();
        assertEquals(Key.key("teaneko", "menu/workshop_hub"), home.children().getFirst().font());
        actions.click(buttons, 12, LEFT);
        assertEquals(Key.key("teaneko", "menu/workshop_list"), opening.get().title().children().getFirst().font());
        assertTrue(buttons.containsKey(9));
        actions.click(buttons, 45, LEFT);
        assertEquals(home, opening.get().title());
        assertTrue(buttons.containsKey(12));
    }

    /** 比较完整组件，保留翻译键、物品名与缺仓警示色。 */
    private void expectLine(int slot, Component expected) {
        List<Component> lines = actions.icon(buttons, slot).getItemMeta().lore();
        assertNotNull(lines);
        assertTrue(lines.contains(expected.colorIfAbsent(WHITE).decoration(ITALIC, false)),
                () -> "槽位 " + slot + " 未显示 " + expected + "，实际为 " + lines);
    }

    @ParameterizedTest
    @CsvSource({"true,40", "false,40", "true,4", "false,4"})
    void onlyProductsUsingTheDepartingSiloLoseTheirDestination(boolean removeDefault, int slot) throws Exception {
        var target = removeDefault ? fallback : specific;
        var page = open(target);
        actions.click(buttons, slot, LEFT);
        assertTrue(buttons.containsKey(39));
        var missing = page.reason("no_silo").color(RED);
        int lost = removeDefault ? PlanterProduct.values().length - 1 : 1;
        expectLine(4, page.tr(H + "routes.affected", "count", lost));
        expectLine(4, page.tr(H + "routes.check_loss").color(AQUA));
        actions.click(buttons, 40, LEFT);
        assertFalse(buttons.containsKey(39));
        int shown = 0;
        for (var product : PlanterProduct.values()) {
            if (removeDefault == (product == PlanterProduct.WHEAT)) {
                continue;
            }
            if (shown > 0 && shown % PRODUCT_SLOTS.size() == 0) {
                actions.click(buttons, 50, LEFT);
            }
            int row = 9 + shown++ % PRODUCT_SLOTS.size();
            var item = product.create(workshop.items);
            assertEquals(item.effectiveName().colorIfAbsent(GOLD).decoration(ITALIC, false),
                    actions.icon(buttons, row).getItemMeta().itemName());
            expectLine(row, page.tr(H + (removeDefault ? "routes.via_default" : "routes.direct"),
                    "destination", page.device(target)));
            expectLine(row, page.tr(L + "preview.next", "destination", missing));
        }
        assertEquals(lost, shown);
        assertFalse(buttons.containsKey(50));
        actions.click(buttons, 45, LEFT);
        assertTrue(buttons.containsKey(39));
        expectLine(9, page.tr(L + "preview.current", "destination", page.device(fallback)));
        expectLine(10, page.tr(L + "preview.current", "destination", page.device(specific)));
        expectLine(removeDefault ? 9 : 10, page.tr(L + "preview.next", "destination", missing));
        expectLine(removeDefault ? 10 : 9, page.tr(L + "preview.unchanged", "destination",
                page.device(removeDefault ? specific : fallback)));
        actions.click(buttons, 39, LEFT);
        var routes = new NetworkRoutes(workshop, hub);
        if (slot == 40) {
            assertNull(routes.network(target));
            var affected = removeDefault ? PlanterProduct.EAR : PlanterProduct.WHEAT;
            assertNull(routes.selected(hub, routes.hub(hub).route(affected)));
            verify(workshop.player).sendMessage(page.tr(NET + "disconnected", "machine", page.device(target))
                    .color(GREEN));
        } else {
            assertTrue(workshop.settings.removable(target));
            assertEquals(hub, routes.network(target));
            verify(workshop.player).sendMessage(page.tr(L + "preview.removable").color(GREEN));
        }
        assertEquals(removeDefault ? specific : fallback,
                routes.selected(hub, routes.hub(hub).route(removeDefault ? PlanterProduct.WHEAT : PlanterProduct.EAR)));
    }

    @ParameterizedTest
    @EnumSource(PlanterProduct.class)
    void productPreviewAndReceiptRetainTheSameLocalizedComponent(PlanterProduct product) throws Exception {
        var page = open(hub);
        actions.click(buttons, 16, LEFT);
        assertTrue(buttons.keySet().containsAll(PRODUCT_SLOTS));
        for (int i = 0; i < product.ordinal() / PRODUCT_SLOTS.size(); i++) {
            actions.click(buttons, 50, LEFT);
        }
        assertTrue(buttons.keySet().containsAll(List.of(4, 13, 45, 49, 53)));
        var item = product.create(workshop.items);
        var label = item.effectiveName();
        int slot = PRODUCT_SLOTS.get(product.ordinal() % PRODUCT_SLOTS.size());
        assertEquals(label.colorIfAbsent(GOLD).decoration(ITALIC, false),
                actions.icon(buttons, slot).getItemMeta().itemName());
        actions.click(buttons, slot, LEFT);
        var target = product == PlanterProduct.WHEAT ? fallback : specific;
        actions.click(buttons, target.equals(fallback) ? 9 : 10, LEFT);
        expectLine(4, label);
        actions.click(buttons, 39, LEFT);
        verify(workshop.player).sendMessage(page.tr(H + "routes.set_product", "product", label,
                "destination", page.device(target)).color(GREEN));
        var routes = new NetworkRoutes(workshop, hub);
        assertEquals(target, routes.selected(hub, routes.hub(hub).products().get(product)));

        var sample = StackSample.of(item);
        assertEquals(product, PlanterProduct.identify(workshop.items, sample));
        workshop.product(earPlanter, sample, 2);
        workshop.products.remove(wheatPlanter);
        WorkshopFixture.await(workshop.round.deliver(target));
        var stock = workshop.settings.stock(target);
        assertEquals(2, stock.amount());
        assertTrue(sample.similar(stock.sample()));
        item.editMeta(meta -> meta.displayName(Component.text("另一批")));
        workshop.product(earPlanter, StackSample.of(item), 1);
        WorkshopFixture.await(workshop.round.deliver(target));
        assertEquals(stock, workshop.settings.stock(target));
        assertEquals(1, workshop.count(earPlanter));
    }

    @Test
    void everyProductCanOverrideTheDefaultWithoutGrowingTheSummaryOrClaimingFalseLosses() throws Exception {
        var routes = new NetworkRoutes(workshop, hub);
        var destination = routes.hub(hub).products().get(PlanterProduct.WHEAT);
        var fallbackSelection = routes.hub(hub).fallback();
        workshop.route(hub, new Hub(false, fallbackSelection, Map.of()));
        var page = open(hub);
        expectLine(16, page.tr(H + "routes.assigned", "count", 0));
        var initial = actions.icon(buttons, 16).getItemMeta().lore().size();
        actions.click(buttons, 16, LEFT);
        expectLine(19, page.tr(H + "routes.via_default", "destination", page.device(fallback)));
        var assignments = new EnumMap<PlanterProduct, Selection>(PlanterProduct.class);
        for (var product : PlanterProduct.values()) {
            assignments.put(product, destination);
        }
        workshop.route(hub, new Hub(false, fallbackSelection, assignments));
        buttons = redraw.apply(workshop.player);
        expectLine(4, page.tr(H + "routes.assigned", "count", assignments.size()));
        expectLine(19, page.tr(H + "routes.direct", "destination", page.device(specific)));
        assertEquals(initial, actions.icon(buttons, 4).getItemMeta().lore().size());
        actions.click(buttons, 45, LEFT);
        assertEquals(initial, actions.icon(buttons, 16).getItemMeta().lore().size());
        expectLine(16, page.tr(H + "routes.entry", "product", page.tr(H + "routes.default"),
                "destination", page.device(fallback)));
        actions.click(buttons, 12, LEFT);
        actions.click(buttons, 9, LEFT);
        expectLine(4, page.tr(H + "routes.default_lost").color(YELLOW));
        expectLine(4, page.tr(H + "routes.affected", "count", 0));
        assertFalse(buttons.containsKey(40));
        assertTrue(buttons.containsKey(39));
        actions.click(buttons, 41, LEFT);
        actions.click(buttons, 12, LEFT);
        actions.click(buttons, 10, LEFT);
        expectLine(4, page.tr(H + "routes.affected", "count", assignments.size()));
        assertTrue(actions.icon(buttons, 4).getItemMeta().lore().size() < assignments.size());
    }

    @Test
    void lostLastPageAssignmentOnlyFallsBackAfterExplicitClearAndNavigationKeepsThePage() throws Exception {
        var routes = new NetworkRoutes(workshop, hub);
        var current = routes.hub(hub);
        var last = PlanterProduct.values()[PlanterProduct.values().length - 1];
        workshop.route(hub, current.assign(last, current.products().get(PlanterProduct.WHEAT)));
        connect(specific);
        var page = open(hub);
        actions.click(buttons, 16, LEFT);
        int pages = Math.ceilDiv(PlanterProduct.values().length, PRODUCT_SLOTS.size());
        for (int i = 1; i < pages; i++) {
            actions.click(buttons, 50, LEFT);
        }
        assertFalse(buttons.containsKey(50));
        assertTrue(buttons.containsKey(48));
        assertTrue(buttons.containsKey(53));
        assertEquals(page.tr(L + "page", "page", pages, "pages", pages),
                actions.icon(buttons, 49).getItemMeta().itemName());
        actions.click(buttons, 48, LEFT);
        assertEquals(page.tr(L + "page", "page", pages - 1, "pages", pages),
                actions.icon(buttons, 49).getItemMeta().itemName());
        actions.click(buttons, 50, LEFT);
        int slot = PRODUCT_SLOTS.get(last.ordinal() % PRODUCT_SLOTS.size());
        var missing = page.tr(H + "routes.direct", "destination", page.tr(H + "routes.missing").color(RED));
        expectLine(slot, missing);
        actions.click(buttons, 13, LEFT);
        expectLine(4, page.device(fallback));
        actions.click(buttons, 45, LEFT);
        expectLine(slot, missing);
        actions.click(buttons, 48, LEFT);
        actions.click(buttons, 50, LEFT);
        actions.click(buttons, slot, LEFT);
        expectLine(4, missing);
        expectLine(40, page.tr(H + "routes.after_clear", "destination", page.device(fallback)));
        actions.click(buttons, 45, LEFT);
        expectLine(slot, missing);
        actions.click(buttons, slot, LEFT);
        actions.click(buttons, 40, LEFT);
        expectLine(4, page.tr(L + "preview.next", "destination", page.device(fallback)));
        actions.click(buttons, 39, LEFT);
        var updated = new NetworkRoutes(workshop, hub);
        assertFalse(updated.hub(hub).products().containsKey(last));
        assertEquals(fallback, updated.selected(hub, updated.hub(hub).route(last)));
        actions.click(buttons, 16, LEFT);
        for (int i = 1; i < pages; i++) {
            actions.click(buttons, 50, LEFT);
        }
        expectLine(slot, page.tr(H + "routes.via_default", "destination", page.device(fallback)));
    }

    @Test
    void replacingTheWarehouseAtTheSamePositionInvalidatesTheSelection() throws Exception {
        var page = open(hub);
        actions.click(buttons, 16, LEFT);
        actions.click(buttons, 50, LEFT);
        actions.click(buttons, 25, LEFT);
        actions.click(buttons, 10, LEFT);
        var original = buttons;
        assertTrue(original.containsKey(39));
        workshop.data.remove(specific);
        var replacement = workshop.place(SILO, specific.position().x(), specific.position().z());
        connect(replacement);
        buttons = redraw.apply(workshop.player);
        assertFalse(buttons.containsKey(39));
        expectLine(4, page.tr(L + "error.changed"));
        actions.click(original, 39, LEFT);
        var routes = new NetworkRoutes(workshop, hub);
        assertEquals(fallback, routes.selected(hub, routes.hub(hub).route(PlanterProduct.GEL_BEAD)));
        verify(workshop.player).sendMessage(page.tr(L + "error.changed").color(RED));
    }

    /** 机器影响和失去去向的产品分别翻页，查完产品仍须从原机器页确认。 */
    @Test
    void lossDetailsReturnToTheSameMachinePageForConfirmation() throws Exception {
        for (int z = 1; z <= 3; z++) {
            var collector = workshop.place(COLLECTOR, 2, z);
            workshop.route(collector, new Collector(hub.instanceId(), null, null, false));
            for (int x = 6; x < 14; x++) {
                workshop.route(workshop.place(PLANTER, x, z), new Binding(collector));
            }
        }
        var page = open(fallback);
        actions.click(buttons, 40, LEFT);
        assertEquals(page.tr(L + "page", "page", 1, "pages", 2),
                actions.icon(buttons, 49).getItemMeta().itemName());
        actions.click(buttons, 50, LEFT);
        var second = page.tr(L + "page", "page", 2, "pages", 2);
        assertEquals(second, actions.icon(buttons, 49).getItemMeta().itemName());
        actions.click(buttons, 40, LEFT);
        int pages = Math.ceilDiv(PlanterProduct.values().length - 1, PRODUCT_SLOTS.size());
        for (int i = 1; i <= pages; i++) {
            if (i > 1) {
                actions.click(buttons, 50, LEFT);
            }
            assertEquals(page.tr(L + "page", "page", i, "pages", pages),
                    actions.icon(buttons, 49).getItemMeta().itemName());
            assertFalse(buttons.containsKey(39));
        }
        actions.click(buttons, 45, LEFT);
        assertEquals(second, actions.icon(buttons, 49).getItemMeta().itemName());
        assertTrue(buttons.containsKey(48));
        assertFalse(buttons.containsKey(50));
        actions.click(buttons, 39, LEFT);
        assertNull(new NetworkRoutes(workshop, hub).network(fallback));
    }

    @Test
    void reviewingLossesCannotRenewAStaleRemovalConfirmation() throws Exception {
        var page = open(fallback);
        actions.click(buttons, 4, LEFT);
        var confirmation = buttons;
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 50, LEFT);
        var details = buttons;
        workshop.product(earPlanter, StackSample.of(PlanterProduct.EAR.create(workshop.items)), 5);
        buttons = redraw.apply(workshop.player);
        expectLine(4, page.tr(L + "error.changed"));
        assertFalse(buttons.containsKey(39));
        actions.click(details, 45, LEFT);
        assertFalse(buttons.containsKey(39));
        actions.click(confirmation, 39, LEFT);
        verify(workshop.player).sendMessage(page.tr(L + "error.changed").color(RED));
        assertFalse(workshop.settings.removable(fallback));
    }

    @Test
    void pendingAndCollectorHeadersStayShortWhileEachPlanterKeepsItsQuantityAndKindTotals() throws Exception {
        var collector = new NetworkRoutes(workshop, hub).members(hub, COLLECTOR).getFirst();
        var page = open(hub);
        var size = actions.icon(buttons, 28).getItemMeta().lore().size();
        var products = PlanterProduct.values();
        for (int i = 0; i < products.length; i++) {
            var planter = workshop.place(PLANTER, 6, i);
            workshop.route(planter, new Binding(collector));
            workshop.product(planter, StackSample.of(products[i].create(workshop.items)), 1);
        }
        open(hub);
        expectLine(28, page.tr(ALL + "total_pending", "amount", 5 + products.length));
        assertEquals(size, actions.icon(buttons, 28).getItemMeta().lore().size());
        actions.click(buttons, 28, LEFT);
        assertEquals(size, actions.icon(buttons, 4).getItemMeta().lore().size());
        expectLine(9, page.tr(ALL + "same_kind", "planters", 2, "amount", 3));
        expectLine(10, page.tr(ALL + "same_kind", "planters", 2, "amount", 4));
        // 原有两盆排在新增产品前面，每页只用中间四排。
        int lastIndex = products.length + 1;
        for (int turn = 0; turn < lastIndex / 36; turn++) {
            actions.click(buttons, 50, LEFT);
        }
        int lastSlot = 9 + lastIndex % 36;
        expectLine(lastSlot, page.tr(C + "sources.product", "product",
                products[products.length - 1].create(workshop.items).effectiveName(), "amount", 1));
        expectLine(lastSlot, page.tr(ALL + "same_kind", "planters", 1, "amount", 1));
        workshop.held.add(earPlanter);
        buttons = redraw.apply(workshop.player);
        expectLine(4, page.tr(ALL + "total_pending", "amount", 3 + products.length));
        expectLine(4, page.tr(ALL + "waiting", "count", 1).color(RED));
        open(collector);
        expectLine(12, page.tr(C + "sources.bound", "count", products.length + 2));
        assertEquals(2, actions.icon(buttons, 12).getItemMeta().lore().size());
        actions.click(buttons, 12, LEFT);
        expectLine(10, page.tr(C + "sources.product", "product", PlanterProduct.WHEAT.create(workshop.items)
                .effectiveName(), "amount", 3));
    }

    @Test
    void onlineStocksShowOnlyTheSelectedKindWithFullComponentMatching() throws Exception {
        var extra = workshop.place(SILO, 6, 0);
        connect(extra);
        var item = PlanterProduct.GEL_BEAD.create(workshop.items);
        workshop.data.get(fallback).put(SiloStock.KEY, new SiloStock(StackSample.of(item), 4, null));
        workshop.data.get(specific).put(SiloStock.KEY, new SiloStock(StackSample.of(item), 5, null));
        item.editMeta(meta -> meta.displayName(Component.text("特殊标记")));
        workshop.data.get(extra).put(SiloStock.KEY, new SiloStock(StackSample.of(item), 7, null));
        var page = open(hub);
        expectLine(14, page.tr(H + "routes.total", "amount", 16));
        assertEquals(2, actions.icon(buttons, 14).getItemMeta().lore().size());
        actions.click(buttons, 14, LEFT);
        expectLine(9, page.tr(H + "stock.same_kind", "amount", 9));
        expectLine(10, page.tr(H + "stock.same_kind", "amount", 9));
        expectLine(11, page.tr(H + "stock.same_kind", "amount", 7));
        workshop.offline.add(extra);
        workshop.held.add(fallback);
        buttons = redraw.apply(workshop.player);
        expectLine(4, page.tr(H + "routes.total", "amount", 5));
        expectLine(10, page.tr(H + "stock.same_kind", "amount", 5));
    }

    @Test
    void sharedPaperCarrierDoesNotTypeAnEmptySiloAndFullSiloLeavesExcessInThePlanter() throws Exception {
        var routes = new NetworkRoutes(workshop, hub);
        workshop.route(hub, new Hub(true, routes.hub(hub).fallback(), Map.of()));
        var bead = StackSample.of(PlanterProduct.GEL_BEAD.create(workshop.items));
        var dew = StackSample.of(PlanterProduct.NIGHT_DEW.create(workshop.items));
        workshop.product(earPlanter, bead, 64);
        workshop.product(wheatPlanter, dew, 3);
        WorkshopFixture.await(workshop.round.deliver(fallback));
        assertEquals(SiloStock.EMPTY, workshop.settings.stock(fallback));
        var access = new SiloAccess.Access(hub, fallback, routes.membership(fallback));
        var slot = new SiloAccess.Slot(0, bead, 1);
        var held = bead.item(1);
        when(workshop.inventory.getItem(0)).thenReturn(held);
        workshop.carried = 1;
        assertEquals(1, WorkshopFixture.await(workshop.access.deposit(access, workshop.actor, UUID.randomUUID(),
                slot, true, false, workshop.revision(fallback))).amount());
        WorkshopFixture.await(workshop.round.collect(hub, workshop.actor, UUID.randomUUID(), hub));
        assertEquals(65, workshop.settings.stock(fallback).amount());
        assertEquals(3, workshop.count(wheatPlanter));
        workshop.data.get(fallback).put(SiloStock.KEY, new SiloStock(bead, 4095, null));
        workshop.product(earPlanter, bead, 64);
        WorkshopFixture.await(workshop.round.deliver(fallback));
        assertEquals(4096, workshop.settings.stock(fallback).amount());
        assertEquals(63, workshop.count(earPlanter));
        assertEquals(3, workshop.count(wheatPlanter));
    }

    @Test
    void eachManualCollectionStartsItsOwnBatchAfterReturningToTheHub() throws Exception {
        when(services.service.collect(eq(hub), eq(workshop.actor), any(UUID.class), eq(hub)))
                .thenReturn(completedFuture(List.of()));
        open(hub);
        actions.click(buttons, 30, LEFT);
        actions.click(buttons, 45, LEFT);
        actions.click(buttons, 30, LEFT);
        var ids = ArgumentCaptor.forClass(UUID.class);
        verify(services.service, times(2)).collect(eq(hub), eq(workshop.actor), ids.capture(), eq(hub));
        assertNotEquals(ids.getAllValues().getFirst(), ids.getAllValues().getLast());
    }

    @Test
    void temporaryBoxWatchRevokesAnUnboundSelectionAndItsOldConfirmation() throws Exception {
        doReturn(mock(ItemType.class)).when(Registry.ITEM).get(Material.BARREL.getKey());
        // Material 缓存首次解析的类型，其他测试可能已先访问过木桶。
        when(Material.BARREL.asItemType().translationKey()).thenReturn("block.minecraft.barrel");
        var collector = workshop.place(COLLECTOR, 30, 0);
        var position = new FoliaBlockPosition(workshop.world, 31, 65, 0);
        var box = new ContainerSeal.Ref(position, Material.BARREL, UUID.randomUUID());
        var ok = new ContainerTarget.Result<>(box, null);
        var first = mock(AutoCloseable.class);
        var second = mock(AutoCloseable.class);
        when(workshop.containers.preview(collector, position)).thenReturn(completedFuture(ok));
        when(workshop.containers.confirm(collector, box)).thenReturn(completedFuture(ok));
        when(workshop.containers.observe(eq(position), any())).thenReturn(first, second);
        when(services.service.watch(eq(collector), any(), any())).thenReturn(() -> {});
        var refresh = new AtomicReference<Runnable>();
        var subscription = new AtomicReference<AutoCloseable>();
        when(services.menus.watchForViewer(eq(workshop.actor), eq(actions.session()), isNull(), any(), any(), any()))
                .thenAnswer(call -> {
                    var previous = subscription.getAndSet(null);
                    if (previous != null) {
                        previous.close();
                    }
                    Function<Runnable, AutoCloseable> subscribe = call.getArgument(3);
                    Supplier<CompletionStage<ContainerTarget.Result<ContainerSeal.Ref>>> query = call.getArgument(4);
                    BiFunction<Player, ContainerTarget.Result<ContainerSeal.Ref>,
                            Map<Integer, FoliaMenuButton>> draw = call.getArgument(5);
                    refresh.set(() -> query.get().thenAccept(value -> buttons = draw.apply(workshop.player, value)));
                    subscription.set(subscribe.apply(refresh.get()));
                    return query.get().thenAccept(value -> buttons = draw.apply(workshop.player, value));
                });
        open(collector);
        try {
            actions.click(buttons, 10, LEFT);
            actions.click(buttons, 23, LEFT);
            assertTrue(buttons.containsKey(40));
            actions.click(buttons, 40, LEFT);
            verify(first).close();
            assertTrue(buttons.containsKey(39));
            var stale = buttons;
            var changed = new ContainerTarget.Result<ContainerSeal.Ref>(null, "replaced");
            when(workshop.containers.confirm(collector, box)).thenReturn(completedFuture(changed));
            refresh.get().run();
            assertFalse(buttons.containsKey(39));
            actions.click(stale, 39, LEFT);
            assertEquals(Collector.EMPTY, new NetworkRoutes(workshop, collector).collector(collector));
        } finally {
            if (subscription.get() != null) {
                subscription.get().close();
            }
        }
        verify(second).close();
    }

    @Test
    void cancellationAndChangedPlanterLeaveTheOriginalRouteIntact() throws Exception {
        var page = open(specific);
        var before = workshop.revision(specific);
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 41, LEFT);
        assertTrue(buttons.containsKey(40));
        assertEquals(before, workshop.revision(specific));
        actions.click(buttons, 40, LEFT);
        var previous = buttons;
        workshop.product(earPlanter, StackSample.of(PlanterProduct.EAR.create(workshop.items)), 4);
        buttons = redraw.apply(workshop.player);
        assertFalse(buttons.containsKey(39));
        expectLine(4, page.tr(L + "error.changed"));
        actions.click(previous, 39, LEFT);
        verify(workshop.player).sendMessage(page.tr(L + "error.changed").color(RED));
        assertEquals(before, workshop.revision(specific));
        assertEquals(hub, new NetworkRoutes(workshop, hub).network(specific));
    }
}
