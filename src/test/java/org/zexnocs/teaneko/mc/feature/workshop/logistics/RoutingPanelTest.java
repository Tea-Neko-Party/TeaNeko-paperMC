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
import org.junit.jupiter.params.provider.ValueSource;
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
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterProduct;
import org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingInput;
import tools.jackson.databind.json.JsonMapper;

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
import static org.bukkit.event.inventory.ClickType.RIGHT;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.itembrowser.FoliaItemBrowser.RECIPE_PERMISSION;
import static org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status.COMMITTED;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsDisplay.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.WorkshopFixture.await;

/**
 * 从各端真实菜单进入预览，核对加工收货与补料、分仓影响、拆除许可、提交结果与本地化产品组件。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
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
    private LocalCollection collection;
    private ProcessingInput input;
    private LocalSupply supply;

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
        when(menus.openSession(eq(workshop.actor), eq(""), any())).thenReturn(completedFuture(session));
        when(menus.replaceForViewer(any(), eq(""), any())).thenReturn(completedFuture(session));
        when(menus.watchForViewer(eq(workshop.actor), eq(actions.session()), isNull(), any(), any()))
                .thenAnswer(call -> {
                    redraw = call.getArgument(4);
                    buttons = redraw.apply(workshop.player);
                    return completedFuture(null);
                });
        services = new Services(workshop, workshop.settings, mock(LogisticsService.class), labels,
                workshop.items, workshop.access, workshop.containers, workshop.execution, menus, mock(HubCraft.class));
        collection = new LocalCollection(workshop, workshop.execution, workshop.round);
        when(services.service.collection()).thenReturn(collection);
        input = new ProcessingInput(workshop, workshop.items);
        supply = new LocalSupply(workshop, workshop.execution, input, ignored -> {});
        when(services.service.supply()).thenReturn(supply);

        // 两盆按坐标排在受影响列表前两格。穗和蒲公英使用默认仓，只有小麦另行指定。
        earPlanter = workshop.place(PlanterTier.POWERED.key(), 0, 0);
        wheatPlanter = workshop.place(PlanterTier.AUTO.key(), 1, 0);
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
        if (supply != null) {
            supply.close();
        }
        if (collection != null) {
            collection.close();
        }
        if (icons != null) {
            icons.close();
        }
        if (workshop != null) {
            workshop.close();
        }
    }

    private LogisticsPage open(MachineRef entry) {
        var window = new LogisticsPage.Window(services, entry, workshop.actor, null, false);
        var page = new LogisticsPage(window, LogisticsPanel::main, workshop.player);
        LogisticsPanel.main(page);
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
        assertEquals(Key.key("teaneko", "menu/hub_live"), home.children().getFirst().font());
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 8, LEFT);
        assertEquals(home, opening.get().title());
        assertTrue(buttons.containsKey(9));
        assertFalse(buttons.containsKey(45));
        actions.click(buttons, 49, LEFT);
        actions.click(buttons, 49, LEFT);
        assertTrue(buttons.containsKey(42));
        verify(menus, never()).replaceForViewer(any(), any(), any());
    }

    /** 比较完整组件，保留翻译键、物品名与缺仓警示色。 */
    private void expectLine(int slot, Component expected) {
        List<Component> lines = actions.icon(buttons, slot).getItemMeta().lore();
        assertNotNull(lines);
        assertTrue(lines.contains(expected.colorIfAbsent(WHITE).decoration(ITALIC, false)),
                () -> "槽位 " + slot + " 未显示 " + expected + "，实际为 " + lines);
    }

    /** 独立于原中枢的单机线路，只预置贴面朝向和真实成品，不预授持续许可。 */
    private Route gravelRoute(int amount) {
        var grinder = workshop.place(new NamespacedKey("teaneko", "grinder"), 28, 0);
        var collector = workshop.place(COLLECTOR, 30, 0);
        var silo = workshop.place(SILO, 31, 0);
        workshop.route(collector, new Collector(null, silo.instanceId(), null, false));
        var sample = StackSample.of(ItemStack.of(Material.GRAVEL));
        workshop.product(grinder, sample, amount);
        return new Route(grinder, collector, silo, sample);
    }

    private void previewTrial(Route route) throws Exception {
        open(route.collector());
        actions.click(buttons, 9, LEFT);
        actions.click(buttons, 37, LEFT);
    }

    /** 试送清空也要保留原品样；原号再按不多搬，另行启用只保存许可。 */
    @ParameterizedTest
    @CsvSource({"1,false", "8,true"})
    void tryingOneProductAndEnablingCollectionRequireSeparateConfirmations(int count, boolean textured)
            throws Exception {
        when(services.menus.hasMenuResources(workshop.player)).thenReturn(textured);
        var route = gravelRoute(count);
        previewTrial(route);
        actions.click(buttons, 39, LEFT);
        assertEquals(count, workshop.count(route.source()));
        previewTrial(route);
        var trial = buttons;
        actions.click(trial, 41, RIGHT);
        assertEquals(SiloStock.EMPTY, workshop.settings.stock(route.silo()));
        actions.click(trial, 41, LEFT);
        workshop.beforeSubmit = () -> fail("重击同一预览不应另起一笔试送。");
        actions.click(trial, 41, LEFT);
        workshop.beforeSubmit = () -> {};
        assertEquals(count - 1, workshop.count(route.source()));
        var received = workshop.settings.stock(route.silo());
        assertEquals(1, received.amount());
        assertEquals(route.sample(), received.sample());
        assertFalse(new NetworkRoutes(workshop, route.source()).occupied(route.source()));
        actions.click(buttons, 43, LEFT);
        actions.click(buttons, 41, LEFT);
        var active = new NetworkRoutes(workshop, route.source()).collections(route.source()).getFirst();
        assertTrue(active.enabled());
        assertEquals(route, active.route());
        assertEquals(received, workshop.settings.stock(route.silo()));
        await(workshop.round.deliver(route.silo()));
        buttons = redraw.apply(workshop.player);
        assertEquals(count, workshop.settings.stock(route.silo()).amount());
        assertEquals(0, workshop.count(route.source()));
        var expected = count == 1 ? Component.text(services.labels.messages.text(OUTPUT + "no_record"))
                : services.labels.render(OUTPUT + "sent", Map.of("amount", count - 1));
        expectLine(9, expected);
    }

    /** 同一台磨机等料又待收货。来源缺口、许可数量与满仓必须各占一行，取空后只说明等出货。 */
    @Test
    void machineHoverSeparatesSharedReserveFromTheReceivingSilo() throws Exception {
        var output = gravelRoute(1);
        var enable = collection.preview(output.collector(), output, LocalCollection.Action.ENABLE);
        assertEquals(COMMITTED, await(collection.confirm(enable, workshop.actor)).status());
        var full = new SiloStock(output.sample(), output.sample().maxStackSize() * SILO_STACKS, null);
        workshop.data.get(output.silo()).put(SiloStock.KEY, full);
        var silo = workshop.place(SILO, 26, 0);
        var transporter = workshop.place(TRANSPORTER, 27, 0);
        var stone = StackSample.of(ItemStack.of(Material.COBBLESTONE));
        var stock = workshop.data.get(silo);
        stock.put(SiloStock.KEY, new SiloStock(stone, 0, null));
        stock.put(Reserve.KEY, new Reserve(1, 2));
        var permit = new SupplyPermit(UUID.randomUUID(), supply.choices(transporter).getFirst(), true);
        workshop.data.get(transporter).put(SupplySetting.KEY, SupplySetting.of(permit));
        var panel = new LogisticsPanel(services, mock());
        var page = open(transporter);
        var shortage = page.tr(SUPPLY + "silo_short", "amount", 3);
        expectLine(11, shortage);
        buttons = Map.of(22, panel.button(output.source(), workshop.actor, false, mock()));
        expectLine(22, shortage);
        expectLine(22, page.tr(SUPPLY + "manage", "count", 1));
        expectLine(22, page.tr(OUTPUT + "silo_full").color(RED));

        stock.put(SiloStock.KEY, new SiloStock(stone, 2, null));
        workshop.products.remove(output.source());
        buttons = Map.of(22, panel.button(output.source(), workshop.actor, false, mock()));
        expectLine(22, page.tr(SUPPLY + "silo_short", "amount", 1));
        expectLine(22, page.tr(OUTPUT + "outlet_empty"));
        actions.click(buttons, 22, LEFT);
        expectLine(9, page.tr(OUTPUT + "outlet_empty"));
        actions.click(buttons, 40, LEFT);
        expectLine(9, page.tr(SUPPLY + "silo_short", "amount", 1));
        stock.put(Reserve.KEY, new Reserve(1, stone.maxStackSize() * SILO_STACKS));
        buttons = redraw.apply(workshop.player);
        expectLine(9, page.tr(SUPPLY + "silo_reserved_full").color(RED));
        stock.put(Reserve.KEY, Reserve.EMPTY);
        stock.put(SiloStock.KEY, new SiloStock(stone, 0, null));
        buttons = redraw.apply(workshop.player);
        expectLine(9, page.tr(SUPPLY + "silo_empty"));
    }

    /** 主料空时仍能授权。出口腾够整份后才轮到来源留量，读提示不应动货。 */
    @ParameterizedTest
    @ValueSource(ints = {3, 2})
    void emptyExtractorShowsTheWholeOutputShortageBeforeTheSiloReserve(int available) throws Exception {
        var silo = workshop.place(SILO, 29, 0);
        var transporter = workshop.place(TRANSPORTER, 30, 0);
        var extractor = workshop.place(new NamespacedKey("teaneko", "extractor"), 31, 0);
        var brine = StackSample.of(PlanterProduct.BRINE_REED.create(workshop.items));
        var source = workshop.data.get(silo);
        source.put(SiloStock.KEY, new SiloStock(brine, available + 1, null));
        source.put(Reserve.KEY, new Reserve(1, 2));

        // 由实际试送取得本机的库存类型，再按存档装入空主料、已做完 21 份的出口。
        var trial = supply.preview(transporter, supply.choices(transporter).getFirst(), LocalCollection.Action.TRY_ONE);
        assertEquals(1, await(supply.confirm(trial, workshop.actor)).amount());
        var machine = workshop.data.get(extractor);
        var type = machine.get("processing").getClass();
        var mapper = JsonMapper.builder().build();
        var sugar = StackSample.of(ItemStack.of(Material.SUGAR));
        var outlet = new HashMap<String, Object>(Map.of("version", 2, "at", 0, "inputCount", 0,
                "product", sugar, "productCount", 63, "batch", 0, "remaining", 0, "nextAt", Long.MAX_VALUE));
        machine.put("processing", mapper.convertValue(outlet, type));
        var page = open(transporter);
        expectLine(15, page.reason("blocked").color(RED));
        actions.click(buttons, 44, LEFT);
        actions.click(buttons, 22, LEFT);
        for (int fill = 8; fill > 1; fill--) {
            actions.click(buttons, 21, LEFT);
        }
        actions.click(buttons, 44, LEFT);
        actions.click(buttons, 13, LEFT);
        assertFalse(buttons.containsKey(37));
        actions.click(buttons, 43, LEFT);
        actions.click(buttons, 41, LEFT);
        var two = page.tr("processing.teaneko.output.short", "missing", 2).color(RED);
        expectLine(15, page.tr(SUPPLY + "gap", "amount", 1));
        expectLine(15, two);
        assertEquals(available, workshop.settings.stock(silo).amount());
        assertEquals(0, input.inspect(extractor, brine).stored());

        outlet.put("productCount", 62);
        machine.put("processing", mapper.convertValue(outlet, type));
        workshop.revisions.merge(extractor, 1L, Long::sum);
        buttons = redraw.apply(workshop.player);
        var one = page.tr("processing.teaneko.output.short", "missing", 1).color(RED);
        expectLine(15, one);
        await(supply.deliver(transporter));
        assertEquals(available, workshop.settings.stock(silo).amount());
        assertEquals(0, input.inspect(extractor, brine).stored());
        if (available == 3) {
            var panel = new LogisticsPanel(services, mock());
            buttons = Map.of(22, panel.button(extractor, workshop.actor, false, mock()));
            expectLine(22, one);
            actions.click(buttons, 22, LEFT);
            actions.click(buttons, 40, LEFT);
            var details = actions.icon(buttons, 9).getItemMeta().lore();
            var target = page.tr(SUPPLY + "target", "machine", page.device(extractor)).colorIfAbsent(WHITE)
                    .decoration(ITALIC, false);
            assertTrue(details.contains(target));
            assertEquals(one.decoration(ITALIC, false), details.get(details.indexOf(target) + 1));
            workshop.held.add(silo);
            buttons = redraw.apply(workshop.player);
            assertFalse(actions.icon(buttons, 9).getItemMeta().lore().contains(one.decoration(ITALIC, false)));
            workshop.held.remove(silo);
        }
        outlet.put("productCount", 61);
        machine.put("processing", mapper.convertValue(outlet, type));
        workshop.revisions.merge(extractor, 1L, Long::sum);
        if (available == 2) {
            buttons = redraw.apply(workshop.player);
            expectLine(11, page.tr(SUPPLY + "silo_short", "amount", 1));
        }
        await(supply.deliver(transporter));
        assertEquals(2, workshop.settings.stock(silo).amount());
        assertEquals(available - 2, input.inspect(extractor, brine).stored());
    }

    /** 直送用出口单组堆限。暂停保留管理和计数，不能再提示补货。 */
    @Test
    void directReserveUsesTheOutletLimitAndStopsPromptingWhenPaused() {
        var grinder = new NamespacedKey("teaneko", "grinder");
        var source = workshop.place(grinder, 29, 0);
        var transporter = workshop.place(TRANSPORTER, 30, 0);
        var target = workshop.place(grinder, 31, 0);
        var gravel = StackSample.of(ItemStack.of(Material.GRAVEL));
        workshop.product(source, gravel, 1);
        var recipe = supply.choices(transporter).getFirst().recipe();
        var line = workshop.data.get(transporter);
        var route = new SupplyRoute(source, transporter, target, gravel, recipe, 8, 1);
        line.put(SupplySetting.KEY, SupplySetting.of(new SupplyPermit(UUID.randomUUID(), route, true)));
        var page = open(transporter);
        expectLine(11, page.tr(SUPPLY + "upstream_short", "amount", 1));
        var full = new SupplyRoute(source, transporter, target, gravel, recipe, 8, gravel.maxStackSize());
        var id = UUID.randomUUID();
        line.put(SupplySetting.KEY, SupplySetting.of(new SupplyPermit(id, full, true)));
        var panel = new LogisticsPanel(services, mock());
        buttons = Map.of(22, panel.button(source, workshop.actor, false, mock()));
        expectLine(22, page.tr(SUPPLY + "upstream_reserved_full").color(RED));
        line.put(SupplySetting.KEY, SupplySetting.of(new SupplyPermit(id, full, false)));
        buttons = Map.of(22, panel.button(source, workshop.actor, false, mock()));
        expectLine(22, page.tr(SUPPLY + "manual"));
        expectLine(22, page.tr(SUPPLY + "manage", "count", 1));
    }

    /** 远端卸载又恢复但库存相同，重绘须撤下原试送，不能以新加载代次自动重报。 */
    @Test
    void reloadedOutletDoesNotRenewAnOpenTrial() throws Exception {
        var route = gravelRoute(3);
        previewTrial(route);
        var original = buttons;
        workshop.epochs.merge(route.source(), 1L, Long::sum);
        assertFalse(redraw.apply(workshop.player).containsKey(41));
        actions.click(original, 41, LEFT);
        assertEquals(3, workshop.count(route.source()));
        assertEquals(SiloStock.EMPTY, workshop.settings.stock(route.silo()));
    }

    /** 离线仓只减少在线数。候选、成员和满额拒绝页均按所选设备的类型计数。 */
    @Test
    void hubAndApplicantsSeeIndependentLimitsIncludingOfflineMembers() throws Exception {
        for (int x = 6; x <= 12; x++) {
            connect(workshop.place(SILO, x, 0));
            workshop.route(workshop.place(COLLECTOR, x, 1), new Collector(hub.instanceId(), null, null, false));
        }
        workshop.offline.add(fallback);
        var page = open(hub);
        var silos = page.tr(H + "members.silos", "amount", 9, "limit", 9, "online", 8);
        var collectors = page.tr(H + "members.collectors", "amount", 8, "limit", 8, "online", 8);
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 8, LEFT);
        expectLine(4, silos);
        assertTrue(buttons.containsKey(17));
        for (var type : List.of(SILO, COLLECTOR)) {
            open(workshop.place(type, 13, type.equals(SILO) ? 0 : 1));
            actions.click(buttons, type.equals(SILO) ? 34 : 44, LEFT);
            actions.click(buttons, type.equals(SILO) ? 40 : 14, LEFT);
            expectLine(9, silos);
            expectLine(9, collectors);
            actions.click(buttons, 9, LEFT);
            if (type.equals(COLLECTOR)) {
                actions.click(buttons, 40, LEFT);
            }
            int limit = type.equals(SILO) ? 9 : 8;
            var full = page.tr(NET + "slots_full", "machine", page.tr("item.teaneko." + type.value() + ".name"),
                    "amount", limit, "limit", limit);
            assertEquals(full.color(RED).decoration(ITALIC, false), actions.icon(buttons, 4).getItemMeta().itemName());
            assertFalse(buttons.containsKey(50));
        }
    }

    /** 同一行末格可分别选为默认仓和专仓，确认绑定的是第九仓原有的入网票。 */
    @Test
    void lastSlotRoutesBothDefaultAndSpecificProductsToTheNinthSilo() throws Exception {
        for (int x = 6; x < 12; x++) {
            connect(workshop.place(SILO, x, 0));
        }
        var ninth = connect(workshop.place(SILO, 12, 0));
        open(hub);
        for (int choice : List.of(13, 19)) {
            actions.click(buttons, 42, LEFT);
            actions.click(buttons, 24, LEFT);
            actions.click(buttons, choice, LEFT);
            actions.click(buttons, 17, LEFT);
            actions.click(buttons, 43, LEFT);
            actions.click(buttons, 50, LEFT);
        }
        var rules = new NetworkRoutes(workshop, hub).hub(hub);
        assertEquals(ninth, rules.fallback());
        assertEquals(ninth, rules.products().get(PlanterProduct.values()[0]));
    }

    /** 旧许可的堆叠上限失效时，正常候选、拆除影响和按原号减权仍可用。 */
    @Test
    void staleProductCanBePausedAndRevokedWithoutHidingOtherChoices() throws Exception {
        var route = gravelRoute(8);
        var invalid = new StackSample(1, route.sample().encoded(), 32);
        var old = new Route(route.source(), route.collector(), route.silo(), invalid);
        var permit = new Permit(UUID.randomUUID(), old, true);
        workshop.data.get(route.collector()).put(CollectionPermits.KEY, CollectionPermits.EMPTY.with(permit));
        var other = workshop.place(route.source().type(), 29, 1);
        workshop.product(other, route.sample(), 2);
        var page = open(route.collector());
        actions.click(buttons, 44, LEFT);
        actions.click(buttons, 4, LEFT);
        expectLine(50, page.tr(OUTPUT + "dismantle", "count", 1).color(YELLOW));
        actions.click(buttons, 48, LEFT);
        actions.click(buttons, 4, LEFT);
        assertEquals(Material.BARRIER, actions.icon(buttons, 9).getType());
        assertEquals(Material.GRAVEL, actions.icon(buttons, 10).getType());
        actions.click(buttons, 9, LEFT);
        actions.click(buttons, 43, LEFT);
        actions.click(buttons, 41, LEFT);
        assertEquals(List.of(new Permit(permit.id(), old, false)),
                new NetworkRoutes(workshop, route.source()).collections(route.source()));
        actions.click(buttons, 9, LEFT);
        assertFalse(buttons.containsKey(43), "失效品样不能恢复收货");
        actions.click(buttons, 44, LEFT);
        actions.click(buttons, 37, LEFT);
        actions.click(buttons, 41, LEFT);
        assertFalse(new NetworkRoutes(workshop, route.source()).occupied(route.source()));
        assertEquals(8, workshop.count(route.source()));
        assertEquals(SiloStock.EMPTY, workshop.settings.stock(route.silo()));
    }

    /** 只替换结案回执。原连接应收到这次试送的操作号，不得另起一笔。 */
    @Test
    void anUncertainTrialReportsOnlyItsOriginalOperation() throws Exception {
        var route = gravelRoute(8);
        var uncertain = spy(collection);
        when(services.service.collection()).thenReturn(uncertain);
        doAnswer(call -> {
            LocalCollection.Preview preview = call.getArgument(0);
            return completedFuture(new Transfer(preview.opId(), 0, Transfer.Status.UNCERTAIN));
        }).when(uncertain).confirm(any(), eq(workshop.actor));
        previewTrial(route);
        actions.click(buttons, 41, LEFT);
        var preview = ArgumentCaptor.forClass(LocalCollection.Preview.class);
        verify(uncertain).confirm(preview.capture(), eq(workshop.actor));
        verify(workshop.player).sendMessage(services.labels.render(OUTPUT + "uncertain",
                Map.of("operation", preview.getValue().opId())).color(RED));
    }

    /** 仓前暂停再恢复会换许可。加工机原详情和已画出的解除按钮均不得替换成新许可。 */
    @Test
    void restoringAtTheSiloInvalidatesOldRevocationFromTheMachine() throws Exception {
        var route = gravelRoute(8);
        var enable = collection.preview(route.collector(), route, LocalCollection.Action.ENABLE);
        assertEquals(COMMITTED, await(collection.confirm(enable, workshop.actor)).status());
        var panel = new LogisticsPanel(services, mock());
        var source = route.source();
        var button = panel.button(source, workshop.actor, false, mock(Runnable.class));
        actions.click(Map.of(22, button), 22, LEFT);
        actions.click(buttons, 9, LEFT);
        var detail = buttons;
        actions.click(buttons, 24, LEFT);
        var revoke = buttons;
        var refresh = redraw;
        assertTrue(revoke.containsKey(50));

        for (boolean enabled : List.of(false, true)) {
            open(route.silo());
            actions.click(buttons, 28, LEFT);
            actions.click(buttons, 9, LEFT);
            actions.click(buttons, 20, LEFT);
            actions.click(buttons, 50, LEFT);
            var current = new NetworkRoutes(workshop, source).collections(source).getFirst();
            assertEquals(enabled, current.enabled());
        }
        var resumed = new NetworkRoutes(workshop, source).collections(source);
        assertNotEquals(enable.opId(), resumed.getFirst().id());
        buttons = refresh.apply(workshop.player);
        assertFalse(buttons.containsKey(50));
        actions.click(detail, 24, LEFT);
        assertFalse(buttons.containsKey(50));
        actions.click(revoke, 50, LEFT);
        assertEquals(resumed, new NetworkRoutes(workshop, source).collections(source));

        var fresh = panel.button(source, workshop.actor, false, mock(Runnable.class));
        actions.click(Map.of(22, fresh), 22, LEFT);
        actions.click(buttons, 9, LEFT);
        actions.click(buttons, 24, LEFT);
        actions.click(buttons, 50, LEFT);
        assertFalse(new NetworkRoutes(workshop, source).occupied(source));
        assertEquals(8, workshop.count(source));
    }

    /** 两台磨机同高直排。试送只加工一件砂砾，持续许可须另认原方向、工艺和留量。 */
    @Test
    void directSupplyNeedsAnExplicitRecipeAndSeparateTrialAndEnableClicks() throws Exception {
        var grinder = new NamespacedKey("teaneko", "grinder");
        var source = workshop.place(grinder, 29, 0);
        var transporter = workshop.place(TRANSPORTER, 30, 0);
        var target = workshop.place(grinder, 31, 0);
        workshop.place(grinder, 30, -1);
        var gravel = StackSample.of(ItemStack.of(Material.GRAVEL));
        workshop.product(source, gravel, 8);
        open(transporter);
        assertEquals(List.of(11, 13, 15, 44), buttons.keySet().stream().sorted().toList());
        assertEquals(Material.GRAVEL, actions.icon(buttons, 11).getType());
        assertEquals(Material.SAND, actions.icon(buttons, 13).getType());
        actions.click(buttons, 44, LEFT);
        actions.click(buttons, 4, LEFT);
        assertEquals(Material.BARRIER, actions.icon(buttons, 1).getType(), "北向缺少来源。");
        actions.click(buttons, 5, LEFT);
        assertFalse(buttons.containsKey(37));
        actions.click(buttons, 13, LEFT);
        actions.click(buttons, 44, LEFT);
        actions.click(buttons, 22, LEFT);
        actions.click(buttons, 21, LEFT);
        actions.click(buttons, 21, LEFT);
        actions.click(buttons, 22, LEFT);
        actions.click(buttons, 20, LEFT);
        actions.click(buttons, 21, LEFT);
        actions.click(buttons, 21, LEFT);
        actions.click(buttons, 44, LEFT);
        actions.click(buttons, 37, LEFT);
        actions.click(buttons, 39, LEFT);
        assertEquals(8, workshop.count(source));
        actions.click(buttons, 37, LEFT);
        var trial = buttons;
        expectLine(41, Component.text(services.labels.messages.text(SUPPLY + "try_cost")));
        expectLine(41, services.labels.render(SUPPLY + "after", Map.of("source", 7, "target", 1)));
        actions.click(trial, 41, RIGHT);
        assertEquals(8, workshop.count(source));
        actions.click(trial, 41, LEFT);
        actions.click(trial, 41, LEFT);
        assertEquals(7, workshop.count(source));
        assertEquals(1, input.inspect(target, gravel).stored());
        assertTrue(new NetworkRoutes(workshop, source).supplies(source).isEmpty());
        assertFalse(buttons.containsKey(37));
        actions.click(buttons, 43, LEFT);
        for (var warning : List.of("enable_only", "enable_hint", "manual", "limit_hint")) {
            expectLine(41, Component.text(services.labels.messages.text(SUPPLY + warning)));
        }
        actions.click(buttons, 41, LEFT);
        var permit = new NetworkRoutes(workshop, transporter).supplies(transporter).getFirst();
        assertEquals(new SupplyRoute(source, transporter, target, gravel,
                new NamespacedKey("teaneko", "grinder/gravel"), 6, 2), permit.route());
        assertTrue(permit.enabled());
        assertEquals(1, input.inspect(target, gravel).stored(), "授权本身不能记作实送。");
        await(supply.deliver(transporter));
        assertEquals(7, workshop.count(source));
        assertEquals("busy", input.inspect(target, gravel).problem(), "试送入机即加工，忙时不得补料。");
    }

    /** 旧备料许可只能重新授权。取消不迁权，换号后首送按留量扣仓并自动加工。 */
    @Test
    void legacySupplyRequiresOwnerConfirmationBeforeAutomaticProcessing() throws Exception {
        var silo = workshop.place(SILO, 29, 0);
        var transporter = workshop.place(TRANSPORTER, 30, 0);
        var target = workshop.place(new NamespacedKey("teaneko", "grinder"), 31, 0);
        var gravel = StackSample.of(ItemStack.of(Material.GRAVEL));
        workshop.data.get(silo).put(SiloStock.KEY, new SiloStock(gravel, 8, null));
        workshop.data.get(silo).put(Reserve.KEY, new Reserve(1, 2));
        var permit = new SupplyPermit(UUID.randomUUID(), supply.choices(transporter).getFirst(), true);
        var legacy = new SupplySetting(1, SupplySetting.of(permit).line());
        workshop.data.get(transporter).put(SupplySetting.KEY, legacy);
        new LogisticsPanel(services, mock()).open(transporter, workshop.actor, null);
        var labels = services.labels.messages;
        expectLine(43, Component.text(labels.text(SUPPLY + "legacy")).color(YELLOW));
        assertFalse(buttons.containsKey(37));
        actions.click(buttons, 43, LEFT);
        expectLine(13, Component.text(labels.text(SUPPLY + "legacy_hint")));
        expectLine(41, Component.text(labels.text(SUPPLY + "manual")));
        expectLine(41, Component.text(labels.text(SUPPLY + "enable_only")));
        expectLine(41, Component.text(labels.text(SUPPLY + "enable_hint")));
        expectLine(41, services.labels.render(SUPPLY + "stock", Map.of("source", 8, "target", 0)));
        expectLine(41, Component.text(labels.text(SUPPLY + "limit_hint")));
        actions.click(buttons, 39, LEFT);
        await(supply.deliver(transporter));
        assertEquals(legacy, workshop.data.get(transporter).get(SupplySetting.KEY));
        assertEquals(8, workshop.settings.stock(silo).amount());
        actions.click(buttons, 43, LEFT);
        actions.click(buttons, 41, LEFT);
        var current = new NetworkRoutes(workshop, transporter).supplies(transporter).getFirst();
        assertNotEquals(permit.id(), current.id());
        assertTrue(current.enabled());
        await(supply.deliver(transporter));
        assertEquals(2, workshop.settings.stock(silo).amount());
        var inputQuote = input.inspect(target, gravel);
        assertEquals(6, inputQuote.stored());
        assertEquals("busy", inputQuote.problem());
        buttons = redraw.apply(workshop.player);
        expectLine(15, services.labels.render(OUTPUT + "sent", Map.of("amount", 6)));
    }

    /** 拒包时从仓前重认旧线、从加工机恢复暂停线都须看见持续消耗后果，取消应回原线路。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void plainEndpointReviewWarnsBeforeRestoringSupply(boolean fromSilo) throws Exception {
        var silo = workshop.place(SILO, 29, 0);
        var transporter = workshop.place(TRANSPORTER, 30, 0);
        var target = workshop.place(new NamespacedKey("teaneko", "grinder"), 31, 0);
        var gravel = StackSample.of(ItemStack.of(Material.GRAVEL));
        workshop.data.get(silo).put(SiloStock.KEY, new SiloStock(gravel, 8, null));
        var permit = new SupplyPermit(UUID.randomUUID(), supply.choices(transporter).getFirst(), fromSilo);
        var setting = SupplySetting.of(permit);
        var saved = fromSilo ? new SupplySetting(1, setting.line()) : setting;
        workshop.data.get(transporter).put(SupplySetting.KEY, saved);
        var session = mock(FoliaMenuSession.class);
        when(session.id()).thenReturn(actions.session());
        var title = new AtomicReference<Component>();
        when(services.menus.hasMenuResources(workshop.player)).thenReturn(false);
        when(services.menus.replaceForViewer(any(), eq(""), any())).thenAnswer(call -> {
            Function<Player, FoliaMenu> layout = call.getArgument(2);
            var opened = layout.apply(workshop.player);
            assertEquals(6, opened.rows());
            title.set(opened.title());
            return completedFuture(session);
        });
        if (fromSilo) {
            open(silo);
            actions.click(buttons, 28, LEFT);
        } else {
            new LogisticsPanel(services, mock()).open(target, workshop.actor, mock(Runnable.class));
        }
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 9, LEFT);
        actions.click(buttons, 20, LEFT);
        var labels = services.labels.messages;
        assertEquals(Component.text(labels.text(SUPPLY + "confirm.enable")), title.get());
        if (fromSilo) {
            expectLine(4, Component.text(labels.text(SUPPLY + "legacy_hint")));
        }
        expectLine(50, Component.text(labels.text(SUPPLY + "manual")));
        expectLine(50, Component.text(labels.text(SUPPLY + "enable_only")));
        expectLine(50, Component.text(labels.text(SUPPLY + "enable_hint")));
        expectLine(50, Component.text(labels.text(SUPPLY + "limit_hint")));
        actions.click(buttons, 48, LEFT);
        var normal = fromSilo ? "item.teaneko.silo.name" : SUPPLY + "logistics";
        assertEquals(Component.text(labels.text(normal)), title.get());
        assertEquals(saved, workshop.data.get(transporter).get(SupplySetting.KEY));
        actions.click(buttons, 20, LEFT);
        actions.click(buttons, 50, LEFT);
        assertEquals(Component.text(labels.text(normal)), title.get());
        var resumed = new NetworkRoutes(workshop, target).supplies(target).getFirst();
        assertTrue(resumed.enabled());
        assertNotEquals(permit.id(), resumed.id());
    }

    /** 仓在南、提取机在北。恢复后旧按钮不得解除新许可，解除当前线路也保留仓共用留量。 */
    @Test
    void restoringSupplyFromTheControllerInvalidatesAnOldMachineRevocation() throws Exception {
        var silo = workshop.place(SILO, 30, 1);
        var transporter = workshop.place(TRANSPORTER, 30, 0);
        var extractor = workshop.place(new NamespacedKey("teaneko", "extractor"), 30, -1);
        var ear = StackSample.of(PlanterProduct.EAR.create(workshop.items));
        workshop.data.get(silo).put(SiloStock.KEY, new SiloStock(ear, 8, null));
        open(silo);
        actions.click(buttons, 22, LEFT);
        actions.click(buttons, 32, LEFT);
        actions.click(buttons, 32, LEFT);
        actions.click(buttons, 39, LEFT);
        actions.click(buttons, 50, LEFT);
        assertEquals(2, new NetworkRoutes(workshop, silo).reserve(silo));

        open(transporter);
        actions.click(buttons, 13, LEFT);
        assertEquals(Material.WHEAT, actions.icon(buttons, 13).getType());
        actions.click(buttons, 43, LEFT);
        actions.click(buttons, 41, LEFT);
        var first = new NetworkRoutes(workshop, silo).supplies(silo).getFirst();
        assertEquals(new NamespacedKey("teaneko", "extractor/cat_tail_ear"), first.route().recipe());

        var panel = new LogisticsPanel(services, mock());
        var machine = panel.button(extractor, workshop.actor, false, mock(Runnable.class));
        actions.click(Map.of(22, machine), 22, LEFT);
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 9, LEFT);
        actions.click(buttons, 24, LEFT);
        var old = buttons;
        var refresh = redraw;
        assertTrue(old.containsKey(50));

        open(silo);
        actions.click(buttons, 28, LEFT);
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 9, LEFT);
        actions.click(buttons, 20, LEFT);
        actions.click(buttons, 50, LEFT);
        assertFalse(new NetworkRoutes(workshop, silo).supplies(silo).getFirst().enabled());
        open(transporter);
        actions.click(buttons, 43, LEFT);
        actions.click(buttons, 41, LEFT);
        var resumed = new NetworkRoutes(workshop, extractor).supplies(extractor).getFirst();
        assertNotEquals(first.id(), resumed.id());
        assertTrue(resumed.enabled());
        assertFalse(refresh.apply(workshop.player).containsKey(50));
        actions.click(old, 50, LEFT);
        assertEquals(List.of(resumed), new NetworkRoutes(workshop, silo).supplies(silo));
        open(transporter);
        actions.click(buttons, 44, LEFT);
        actions.click(buttons, 37, LEFT);
        actions.click(buttons, 41, LEFT);
        var detached = new NetworkRoutes(workshop, silo);
        assertTrue(detached.supplies(silo).isEmpty());
        assertEquals(2, detached.reserve(silo));
        assertEquals(8, workshop.settings.stock(silo).amount());
    }

    /** 减权保留原许可。读数完整时显示仓的真实留量，远端卸载后不能把缺省零值作为库存。 */
    @ParameterizedTest
    @ValueSource(ints = {43, 37})
    void reducingSupplyShowsTheSharedReserveUntilTheRemoteSiloUnloads(int slot) throws Exception {
        var silo = workshop.place(SILO, 29, 0);
        var transporter = workshop.place(TRANSPORTER, 30, 0);
        var target = workshop.place(new NamespacedKey("teaneko", "grinder"), 31, 0);
        var gravel = StackSample.of(ItemStack.of(Material.GRAVEL));
        workshop.data.get(silo).put(SiloStock.KEY, new SiloStock(gravel, 8, null));
        workshop.data.get(silo).put(Reserve.KEY, new Reserve(1, 2));
        var route = supply.choices(transporter).getFirst();
        var permit = new SupplyPermit(UUID.randomUUID(), route, true);
        workshop.data.get(transporter).put(SupplySetting.KEY, SupplySetting.of(permit));
        var page = open(transporter);
        actions.click(buttons, 44, LEFT);
        actions.click(buttons, slot, LEFT);
        var recipe = page.tr("processing.teaneko.recipe", "input", page.name(gravel),
                "output", ItemStack.of(Material.SAND).effectiveName().hoverEvent(null), "amount", 1);
        for (int display : List.of(13, 41)) {
            expectLine(display, page.tr(SUPPLY + "shared", "amount", 2));
            expectLine(display, page.tr(SUPPLY + "stock", "source", 8, "target", 0));
            expectLine(display, recipe);
        }
        workshop.offline.add(silo);
        buttons = redraw.apply(workshop.player);
        expectLine(41, page.tr(SUPPLY + "source", "machine", page.device(silo)));
        expectLine(41, page.tr(SUPPLY + "target", "machine", page.device(target)));
        var lines = actions.icon(buttons, 41).getItemMeta().lore();
        assertNotNull(lines);
        for (var hidden : List.of(page.tr(SUPPLY + "shared", "amount", 0),
                page.tr(SUPPLY + "stock", "source", 0, "target", 0), recipe)) {
            assertFalse(lines.contains(hidden.colorIfAbsent(WHITE).decoration(ITALIC, false)));
        }
        actions.click(buttons, 41, LEFT);
        var current = new NetworkRoutes(workshop, transporter);
        assertEquals(slot == 43 ? List.of(new SupplyPermit(permit.id(), route, false)) : List.of(),
                current.supplies(transporter));
        assertEquals(2, current.reserve(silo));
        assertEquals(8, workshop.settings.stock(silo).amount());
    }

    /** 旧样品的堆叠上限已失效，仍可从转运器按原许可减权，不能恢复或代换原料。 */
    @Test
    void anInvalidSupplySampleCanOnlyBePausedOrRevoked() throws Exception {
        var source = workshop.place(SILO, 29, 0);
        var transporter = workshop.place(TRANSPORTER, 30, 0);
        var target = workshop.place(new NamespacedKey("teaneko", "grinder"), 31, 0);
        var gravel = StackSample.of(ItemStack.of(Material.GRAVEL));
        workshop.data.get(source).put(SiloStock.KEY, new SiloStock(gravel, 8, null));
        var route = new SupplyRoute(source, transporter, target, new StackSample(1, gravel.encoded(), 32),
                new NamespacedKey("teaneko", "grinder/gravel"), 6, 0);
        var permit = new SupplyPermit(UUID.randomUUID(), route, true);
        workshop.data.get(transporter).put(SupplySetting.KEY, SupplySetting.of(permit));
        open(transporter);
        assertEquals(Material.BARRIER, actions.icon(buttons, 13).getType());
        actions.click(buttons, 43, LEFT);
        actions.click(buttons, 41, LEFT);
        assertEquals(List.of(new SupplyPermit(permit.id(), route, false)),
                new NetworkRoutes(workshop, source).supplies(source));
        actions.click(buttons, 44, LEFT);
        assertFalse(buttons.containsKey(43));
        actions.click(buttons, 37, LEFT);
        actions.click(buttons, 41, LEFT);
        assertFalse(new NetworkRoutes(workshop, transporter).occupied(transporter));
    }

    /** 没有成员的中枢也可能留着失效样板。拆机只提示注销，不依赖图鉴权限或样品解码。 */
    @Test
    void removalWarnsOnlyAboutActualPatternLossWithoutDisclosingTheRecipe() throws Exception {
        var empty = workshop.place(HUB, 10, 0);
        var warning = open(empty).tr(H + "pattern.dismantle").color(YELLOW);
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 4, LEFT);
        for (int slot : List.of(4, 50)) {
            assertFalse(actions.icon(buttons, slot).getItemMeta().lore().contains(warning.decoration(ITALIC, false)));
        }
        assertTrue(workshop.settings.removable(empty));

        var standalone = workshop.place(HUB, 12, 0);
        var lost = new StackSample(1, "?", 64);
        var retired = new HubPatterns.Pattern("private:retired", 1, List.of(lost), lost, 1);
        workshop.data.get(standalone).put(LogisticsRecords.PATTERNS,
                new HubPatterns(Map.of(UUID.randomUUID(), retired)));
        when(workshop.player.hasPermission(RECIPE_PERMISSION)).thenReturn(true);
        var page = open(standalone);
        when(workshop.player.hasPermission(RECIPE_PERMISSION)).thenReturn(false);
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 4, LEFT);
        expectLine(4, warning);
        assertEquals(List.of(page.tr(H + "remove").color(WHITE).decoration(ITALIC, false),
                warning.decoration(ITALIC, false)), actions.icon(buttons, 50).getItemMeta().lore());
        assertFalse(workshop.settings.removable(standalone));
        actions.click(buttons, 50, LEFT);
        assertTrue(workshop.settings.removable(standalone));
    }

    /** 先改登记表再点旧按钮，以及获准后再改表，都必须重新核对拆除影响。 */
    @Test
    void aBookChangeInvalidatesPendingAndApprovedRemovalEvenWhenPatternsRemain() throws Exception {
        var standalone = workshop.place(HUB, 10, 0);
        var recipes = mock(HubRecipes.class);
        var craft = new HubCraft(workshop, workshop.access, recipes, workshop.execution);
        when(workshop.player.hasPermission(RECIPE_PERMISSION)).thenReturn(true);
        var powder = StackSample.of(ItemStack.of(Material.GUNPOWDER));
        var meal = StackSample.of(ItemStack.of(Material.BONE_MEAL));
        var fertilizer = new HubPatterns.Pattern("teaneko:nitrophosphate", 1, List.of(powder, meal),
                StackSample.of(ItemStack.of(Material.SUGAR)), 3);
        var rack = new HubPatterns.Pattern("teaneko:crop_rack", 1, List.of(
                StackSample.of(ItemStack.of(Material.OAK_FENCE_GATE)), fertilizer.output()),
                StackSample.of(ItemStack.of(Material.SCAFFOLDING)), 1);
        when(recipes.permits(any(), anyList())).thenReturn(true);
        long epoch = workshop.loadEpoch(standalone);
        assertEquals(COMMITTED, await(craft.register(standalone, workshop.actor, UUID.randomUUID(),
                workshop.revision(standalone), epoch, fertilizer)).status());
        // 已获拆除许可，再打开一次预览。新登记必须同时作废原许可和未确认的页面。
        approveRemoval(standalone);
        open(standalone);
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 4, LEFT);
        var stale = buttons;
        var second = UUID.randomUUID();
        assertEquals(COMMITTED, await(craft.register(standalone, workshop.actor, second,
                workshop.revision(standalone), epoch, rack)).status());
        assertFalse(workshop.settings.removable(standalone));
        assertFalse(redraw.apply(workshop.player).containsKey(50));
        actions.click(stale, 50, LEFT);
        assertFalse(workshop.settings.removable(standalone));

        approveRemoval(standalone);
        assertEquals(COMMITTED, await(craft.revoke(standalone, workshop.actor, UUID.randomUUID(),
                workshop.revision(standalone), epoch, second)).status());
        assertFalse(workshop.settings.removable(standalone));
        approveRemoval(standalone);
    }

    private void approveRemoval(MachineRef standalone) throws Exception {
        open(standalone);
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 4, LEFT);
        actions.click(buttons, 50, LEFT);
        assertTrue(workshop.settings.removable(standalone));
    }

    @ParameterizedTest
    @CsvSource({"true,40", "false,40", "true,4", "false,4"})
    void onlyProductsUsingTheDepartingSiloLoseTheirDestination(boolean removeDefault, int slot) throws Exception {
        var target = removeDefault ? fallback : specific;
        var page = open(target);
        actions.click(buttons, 34, LEFT);
        actions.click(buttons, slot, LEFT);
        assertTrue(buttons.containsKey(43));
        var missing = page.reason("no_silo").color(RED);
        int lost = removeDefault ? PlanterProduct.values().length - 1 : 1;
        expectLine(4, page.tr(H + "routes.affected", "count", lost));
        expectLine(4, page.tr(H + "routes.check_loss").color(AQUA));
        actions.click(buttons, 40, LEFT);
        assertFalse(buttons.containsKey(43));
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
        assertTrue(buttons.containsKey(43));
        expectLine(9, page.tr(L + "preview.current", "destination", page.device(fallback)));
        expectLine(10, page.tr(L + "preview.current", "destination", page.device(specific)));
        expectLine(removeDefault ? 9 : 10, page.tr(L + "preview.next", "destination", missing));
        expectLine(removeDefault ? 10 : 9, page.tr(L + "preview.unchanged", "destination",
                page.device(removeDefault ? specific : fallback)));
        actions.click(buttons, 43, LEFT);
        actions.click(buttons, 50, LEFT);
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
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 24, LEFT);
        assertTrue(buttons.keySet().containsAll(PRODUCT_SLOTS));
        for (int i = 0; i < product.ordinal() / PRODUCT_SLOTS.size(); i++) {
            actions.click(buttons, 50, LEFT);
        }
        assertTrue(buttons.keySet().containsAll(List.of(4, 13, 46, 49)));
        var item = product.create(workshop.items);
        var label = item.effectiveName();
        int slot = PRODUCT_SLOTS.get(product.ordinal() % PRODUCT_SLOTS.size());
        assertEquals(label.colorIfAbsent(GOLD).decoration(ITALIC, false),
                actions.icon(buttons, slot).getItemMeta().itemName());
        actions.click(buttons, slot, LEFT);
        var target = product == PlanterProduct.WHEAT ? fallback : specific;
        actions.click(buttons, target.equals(fallback) ? 9 : 10, LEFT);
        actions.click(buttons, 43, LEFT);
        expectLine(4, label);
        actions.click(buttons, 50, LEFT);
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
        actions.click(buttons, 42, LEFT);
        expectLine(24, page.tr(H + "routes.assigned", "count", 0));
        var initial = actions.icon(buttons, 24).getItemMeta().lore().size();
        actions.click(buttons, 24, LEFT);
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
        actions.click(buttons, 49, LEFT);
        assertEquals(initial, actions.icon(buttons, 24).getItemMeta().lore().size());
        expectLine(24, page.tr(H + "routes.entry", "product", page.tr(H + "routes.default"),
                "destination", page.device(fallback)));
        actions.click(buttons, 8, LEFT);
        actions.click(buttons, 9, LEFT);
        expectLine(4, page.tr(H + "routes.default_lost").color(YELLOW));
        expectLine(4, page.tr(H + "routes.affected", "count", 0));
        assertFalse(buttons.containsKey(40));
        assertTrue(buttons.containsKey(50));
        actions.click(buttons, 48, LEFT);
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 8, LEFT);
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
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 24, LEFT);
        int pages = Math.ceilDiv(PlanterProduct.values().length, PRODUCT_SLOTS.size());
        for (int i = 1; i < pages; i++) {
            actions.click(buttons, 50, LEFT);
        }
        assertFalse(buttons.containsKey(50));
        assertTrue(buttons.containsKey(48));
        assertFalse(buttons.containsKey(45));
        assertEquals(page.tr(L + "page", "page", pages, "pages", pages),
                actions.icon(buttons, 46).getItemMeta().itemName());
        actions.click(buttons, 48, LEFT);
        assertEquals(page.tr(L + "page", "page", pages - 1, "pages", pages),
                actions.icon(buttons, 46).getItemMeta().itemName());
        actions.click(buttons, 50, LEFT);
        int slot = PRODUCT_SLOTS.get(last.ordinal() % PRODUCT_SLOTS.size());
        var missing = page.tr(H + "routes.direct", "destination", page.tr(H + "routes.missing").color(RED));
        expectLine(slot, missing);
        actions.click(buttons, 13, LEFT);
        expectLine(20, page.device(fallback));
        actions.click(buttons, 49, LEFT);
        expectLine(slot, missing);
        actions.click(buttons, 48, LEFT);
        actions.click(buttons, 50, LEFT);
        actions.click(buttons, slot, LEFT);
        expectLine(24, missing);
        expectLine(37, page.tr(H + "routes.after_clear", "destination", page.device(fallback)));
        actions.click(buttons, 49, LEFT);
        expectLine(slot, missing);
        actions.click(buttons, slot, LEFT);
        actions.click(buttons, 37, LEFT);
        expectLine(4, page.tr(L + "preview.next", "destination", page.device(fallback)));
        actions.click(buttons, 50, LEFT);
        var updated = new NetworkRoutes(workshop, hub);
        assertFalse(updated.hub(hub).products().containsKey(last));
        assertEquals(fallback, updated.selected(hub, updated.hub(hub).route(last)));
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 24, LEFT);
        for (int i = 1; i < pages; i++) {
            actions.click(buttons, 50, LEFT);
        }
        expectLine(slot, page.tr(H + "routes.via_default", "destination", page.device(fallback)));
    }

    @Test
    void replacingTheWarehouseAtTheSamePositionInvalidatesTheSelection() throws Exception {
        var page = open(hub);
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 24, LEFT);
        actions.click(buttons, 50, LEFT);
        actions.click(buttons, 25, LEFT);
        actions.click(buttons, 10, LEFT);
        actions.click(buttons, 43, LEFT);
        var original = buttons;
        assertTrue(original.containsKey(50));
        workshop.data.remove(specific);
        var replacement = workshop.place(SILO, specific.position().x(), specific.position().z());
        connect(replacement);
        buttons = redraw.apply(workshop.player);
        assertFalse(buttons.containsKey(50));
        expectLine(4, page.tr(L + "error.changed"));
        actions.click(original, 50, LEFT);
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
                workshop.route(workshop.place(PlanterTier.BASIC.key(), x, z), new Binding(collector));
            }
        }
        var page = open(fallback);
        actions.click(buttons, 34, LEFT);
        actions.click(buttons, 40, LEFT);
        assertEquals(page.tr(L + "page", "page", 1, "pages", 2),
                actions.icon(buttons, 46).getItemMeta().itemName());
        actions.click(buttons, 50, LEFT);
        var second = page.tr(L + "page", "page", 2, "pages", 2);
        assertEquals(second, actions.icon(buttons, 46).getItemMeta().itemName());
        actions.click(buttons, 40, LEFT);
        int pages = Math.ceilDiv(PlanterProduct.values().length - 1, PRODUCT_SLOTS.size());
        for (int i = 1; i <= pages; i++) {
            if (i > 1) {
                actions.click(buttons, 50, LEFT);
            }
            assertEquals(page.tr(L + "page", "page", i, "pages", pages),
                    actions.icon(buttons, 46).getItemMeta().itemName());
            assertFalse(buttons.containsKey(43));
        }
        actions.click(buttons, 45, LEFT);
        assertEquals(second, actions.icon(buttons, 46).getItemMeta().itemName());
        assertTrue(buttons.containsKey(48));
        assertFalse(buttons.containsKey(50));
        actions.click(buttons, 43, LEFT);
        actions.click(buttons, 50, LEFT);
        assertNull(new NetworkRoutes(workshop, hub).network(fallback));
    }

    @Test
    void reviewingLossesCannotRenewAStaleRemovalConfirmation() throws Exception {
        var page = open(fallback);
        actions.click(buttons, 34, LEFT);
        actions.click(buttons, 4, LEFT);
        var confirmation = buttons;
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 50, LEFT);
        var details = buttons;
        workshop.product(earPlanter, StackSample.of(PlanterProduct.EAR.create(workshop.items)), 5);
        buttons = redraw.apply(workshop.player);
        expectLine(4, page.tr(L + "error.changed"));
        assertFalse(buttons.containsKey(43));
        actions.click(details, 45, LEFT);
        assertFalse(buttons.containsKey(43));
        actions.click(confirmation, 43, LEFT);
        expectLine(4, page.tr(L + "error.changed"));
        assertFalse(buttons.containsKey(50));
        assertFalse(workshop.settings.removable(fallback));
    }

    @Test
    void anEmptyPlanterWaitsForItsProductWhenOnlyAProductSpecificRouteExists() throws Exception {
        var network = new NetworkRoutes(workshop, hub).hub(hub);
        workshop.route(hub, new Hub(true, null, network.products()));
        workshop.products.remove(wheatPlanter);
        var page = open(wheatPlanter);
        expectLine(4, page.tr(ALL + "no_stock"));
        expectLine(9, page.tr(H + "routes.no_offer"));
        open(hub);
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 2, LEFT);
        expectLine(10, page.device(hub));
        var result = WorkshopFixture.await(workshop.round.collect(hub, workshop.actor, UUID.randomUUID(), hub));
        assertEquals("unassigned", result.getFirst().reason());
        assertNull(result.getLast().reason());
        workshop.product(wheatPlanter, StackSample.of(PlanterProduct.WHEAT.create(workshop.items)), 3);
        result = WorkshopFixture.await(workshop.round.collect(hub, workshop.actor, UUID.randomUUID(), hub));
        assertEquals(3, result.getLast().sent());
        assertEquals(3, workshop.settings.stock(specific).amount());
        assertEquals(SiloStock.EMPTY, workshop.settings.stock(fallback));
    }

    @Test
    void pendingAndCollectorHeadersStayShortWhileEachPlanterKeepsItsQuantityAndKindTotals() throws Exception {
        var collector = new NetworkRoutes(workshop, hub).members(hub, COLLECTOR).getFirst();
        var page = open(hub);
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 40, LEFT);
        var size = actions.icon(buttons, 40).getItemMeta().lore().size();
        var products = PlanterProduct.values();
        for (int i = 0; i < products.length; i++) {
            var planter = workshop.place(PlanterTier.BASIC.key(), 6, i);
            workshop.route(planter, new Binding(collector));
            workshop.product(planter, StackSample.of(products[i].create(workshop.items)), 1);
        }
        buttons = redraw.apply(workshop.player);
        expectLine(40, page.tr(ALL + "total_pending", "amount", 5 + products.length));
        assertEquals(size, actions.icon(buttons, 40).getItemMeta().lore().size());
        actions.click(buttons, 40, LEFT);
        assertEquals(3, workshop.count(wheatPlanter), "点只读合计不能触发汇收");
        actions.click(buttons, 49, LEFT);
        actions.click(buttons, 2, LEFT);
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
        expectLine(2, page.tr(C + "sources.bound", "count", products.length + 2));
        assertEquals(2, actions.icon(buttons, 2).getItemMeta().lore().size());
        actions.click(buttons, 2, LEFT);
        expectLine(10, page.tr(C + "sources.product", "product", PlanterProduct.WHEAT.create(workshop.items)
                .effectiveName(), "amount", 3));
        actions.click(buttons, 10, LEFT);
        expectLine(20, page.location(wheatPlanter, page.world));
        expectLine(24, page.location(specific, page.world));
        expectLine(31, page.tr(C + "sources.product", "product", PlanterProduct.WHEAT.create(workshop.items)
                .effectiveName(), "amount", 3));
        for (int turn = 0; turn < lastIndex / 8; turn++) {
            actions.click(buttons, 42, LEFT);
        }
        assertFalse(buttons.containsKey(20), "翻页不沿用前页的盆");
        assertFalse(buttons.containsKey(42));
        actions.click(buttons, 9 + lastIndex % 8, LEFT);
        expectLine(20, page.tr(C + "sources.product", "product",
                products[products.length - 1].create(workshop.items).effectiveName(), "amount", 1));
        expectLine(24, page.location(fallback, page.world));
        expectLine(31, page.tr(L + "help.out_of_range"));
        actions.click(buttons, 38, LEFT);
        assertTrue(buttons.containsKey(42));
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
        assertFalse(buttons.containsKey(29));
        assertFalse(buttons.containsKey(31));
        var cursor = stacks.stack(Material.AIR, 0, new HashMap<>());
        when(workshop.player.getItemOnCursor()).thenReturn(cursor);
        var selected = new AtomicReference<FoliaMenuActionFixture.Deposit>();
        when(services.menus.watchDepositForViewer(eq(workshop.actor), eq(actions.session()), isNull(), any(), any()))
                .thenAnswer(call -> {
                    selected.set(actions.deposit(call.getArgument(4)));
                    buttons = selected.get().draw();
                    return completedFuture(null);
                });
        actions.click(buttons, 11, LEFT);
        expectLine(31, page.tr(H + "stock.group_balance", "amount", 7, "excess", 7));
        selected.get().click(10, LEFT);
        expectLine(31, page.tr(H + "stock.group_balance", "amount", 9, "excess", 9));
        selected.get().click(31, LEFT);
        assertEquals(0, workshop.carried);
        assertEquals(4, workshop.settings.stock(fallback).amount());
        assertEquals(5, workshop.settings.stock(specific).amount());
        selected.get().click(38, LEFT);
        actions.click(buttons, 40, LEFT);
        assertTrue(buttons.containsKey(9));
        assertTrue(buttons.containsKey(10));
        assertFalse(buttons.containsKey(11), "自定义名称不同的仓不应命中同品筛选");
        actions.click(buttons, 49, LEFT);
        workshop.offline.add(extra);
        workshop.held.add(fallback);
        buttons = selected.get().draw();
        expectLine(31, page.tr(H + "stock.group_balance", "amount", 5, "excess", 5));
        selected.get().click(33, LEFT);
        assertEquals(5, workshop.carried);
        assertEquals(0, workshop.settings.stock(specific).amount());
        assertEquals(4, workshop.settings.stock(fallback).amount());
        assertEquals(7, workshop.settings.stock(extra).amount());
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
        var slot = new SiloAccess.Slot(0, bead, 1, 0, 0);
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

        // 满仓时同品只需腾位，异品必须改仓。两种界面和真实汇收均须给出相同原因。
        var page = open(hub);
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 2, LEFT);
        expectLine(9, page.reason("sink_full").color(YELLOW));
        expectLine(10, page.reason("mismatch").color(YELLOW));
        open(wheatPlanter);
        expectLine(4, page.tr(P + "blocked", "reason", page.reason("mismatch")).color(RED));
        var report = WorkshopFixture.await(workshop.round.collect(hub, workshop.actor, UUID.randomUUID(), hub));
        assertEquals(List.of("sink_full", "mismatch"), report.stream().map(DeliveryRound.Line::reason).toList());
        assertEquals(66, report.stream().mapToInt(DeliveryRound.Line::remaining).sum());
        assertEquals(0, report.stream().mapToInt(DeliveryRound.Line::sent).sum());
    }

    /** 从控制页启用后仍停在汇收页。两层返回和首页停收必须分别回到正确位置。 */
    @Test
    void automaticCollectionReturnsThroughSettingsButHomeStopStaysHome() throws Exception {
        var current = new NetworkRoutes(workshop, hub).hub(hub);
        workshop.route(hub, new Hub(false, current.fallback(), current.products()));
        open(hub);
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 44, LEFT);
        actions.click(buttons, 50, LEFT);
        assertTrue(new NetworkRoutes(workshop, hub).hub(hub).automatic());
        assertTrue(buttons.containsKey(44));
        actions.click(buttons, 49, LEFT);
        assertTrue(buttons.containsKey(24));
        actions.click(buttons, 49, LEFT);
        assertTrue(buttons.containsKey(38));
        actions.click(buttons, 4, LEFT);
        actions.click(buttons, 50, LEFT);
        assertFalse(new NetworkRoutes(workshop, hub).hub(hub).automatic());
        assertTrue(buttons.containsKey(38));
        assertFalse(buttons.containsKey(4));
        assertFalse(buttons.containsKey(49));
    }

    @Test
    void eachManualCollectionStartsItsOwnBatchAfterReturningToTheHub() throws Exception {
        when(services.service.collect(eq(hub), eq(workshop.actor), any(UUID.class), eq(hub)))
                .thenReturn(completedFuture(List.of()));
        open(hub);
        for (int batch = 0; batch < 2; batch++) {
            actions.click(buttons, 42, LEFT);
            actions.click(buttons, 40, LEFT);
            actions.click(buttons, 36, LEFT);
            actions.click(buttons, 50, LEFT);
            actions.click(buttons, 49, LEFT);
        }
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
            actions.click(buttons, 36, LEFT);
            actions.click(buttons, 23, LEFT);
            assertTrue(buttons.containsKey(40));
            actions.click(buttons, 40, LEFT);
            verify(first).close();
            assertTrue(buttons.containsKey(50));
            var stale = buttons;
            var changed = new ContainerTarget.Result<ContainerSeal.Ref>(null, "replaced");
            when(workshop.containers.confirm(collector, box)).thenReturn(completedFuture(changed));
            refresh.get().run();
            assertFalse(buttons.containsKey(50));
            actions.click(stale, 50, LEFT);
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
        when(services.menus.watchDepositForViewer(eq(workshop.actor), eq(actions.session()), isNull(), any(), any()))
                .thenAnswer(call -> {
                    var menu = actions.deposit(call.getArgument(4));
                    buttons = menu.draw();
                    return completedFuture(null);
                });
        var page = open(specific);
        var before = workshop.revision(specific);
        actions.click(buttons, 34, LEFT);
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 48, LEFT);
        assertTrue(buttons.containsKey(34));
        assertEquals(before, workshop.revision(specific));
        actions.click(buttons, 34, LEFT);
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 43, LEFT);
        var previous = buttons;
        workshop.product(earPlanter, StackSample.of(PlanterProduct.EAR.create(workshop.items)), 4);
        buttons = redraw.apply(workshop.player);
        assertFalse(buttons.containsKey(50));
        expectLine(4, page.tr(L + "error.changed"));
        actions.click(previous, 50, LEFT);
        verify(workshop.player).sendMessage(page.tr(L + "error.changed").color(RED));
        assertEquals(before, workshop.revision(specific));
        assertEquals(hub, new NetworkRoutes(workshop, hub).network(specific));
    }
}
