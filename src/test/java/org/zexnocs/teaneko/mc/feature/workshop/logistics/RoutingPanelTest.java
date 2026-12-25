package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuSession;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class RoutingPanelTest {
    private static final Component WHEAT = Component.translatable("item.minecraft.wheat");
    private static final Component DANDELION = Component.translatable("block.minecraft.dandelion");
    private final FoliaItemStackFixture stacks = new FoliaItemStackFixture();
    private WorkshopFixture workshop;
    private MockedStatic<WorkshopIcons> icons;
    private FoliaMenuActionFixture actions;
    private Services services;
    private Map<Integer, FoliaMenuButton> buttons;
    private Function<Player, Map<Integer, FoliaMenuButton>> redraw;
    private MachineRef earPlanter;
    private MachineRef hub;
    private MachineRef fallback;
    private MachineRef specific;
    private Component ear;

    /** 使用菜单夹具保存完整图标，工坊夹具仍负责实机登记、修订与原子提交。 */
    @BeforeEach
    void prepare(@TempDir Path directory) {
        FoliaMenuTypeFixture.initialize();
        workshop = new WorkshopFixture();
        var labels = new LogisticsText(directory.toString());
        ear = Component.text(labels.messages.text("item.teaneko.cat_tail_ear.name"));
        workshop.factory.reset();
        workshop.factory.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> named(stacks.stack(call.getArgument(0), 1, new HashMap<>())));
        workshop.factory.when(() -> ItemStack.deserializeBytes(any(byte[].class)))
                .thenAnswer(call -> named(stacks.restore(call.getArgument(0))));
        icons = mockStatic(WorkshopIcons.class);
        icons.when(() -> WorkshopIcons.icon(anyString(), any(Material.class), anyBoolean()))
                .thenAnswer(call -> ItemStack.of(call.getArgument(1, Material.class)));
        var earKey = new NamespacedKey("teaneko", "cat_tail_ear");
        when(workshop.items.create(any(NamespacedKey.class), eq(1))).thenAnswer(call ->
                ItemStack.of(earKey.equals(call.getArgument(0)) ? Material.PAPER : Material.GLASS));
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
        var wheatPlanter = workshop.place(PLANTER, 1, 0);
        var collector = workshop.place(COLLECTOR, 2, 0);
        hub = workshop.place(HUB, 3, 0);
        fallback = workshop.place(SILO, 4, 0);
        specific = workshop.place(SILO, 5, 0);
        workshop.route(earPlanter, new Binding(collector));
        workshop.route(wheatPlanter, new Binding(collector));
        workshop.product(earPlanter, StackSample.of(Product.EAR.create(workshop.items)), 2);
        workshop.product(wheatPlanter, StackSample.of(Product.WHEAT.create(workshop.items)), 3);
        workshop.route(collector, new Collector(hub.instanceId(), null, null, false));
        workshop.route(hub, new Hub(true, connect(fallback), Map.of(Product.WHEAT, connect(specific))));
    }

    private Selection connect(MachineRef silo) {
        var ticket = UUID.randomUUID();
        workshop.route(silo, new Membership(hub.instanceId(), ticket));
        return new Selection(silo.instanceId(), ticket);
    }

    /** 原版物品使用可翻译组件，不能用枚举常量或载体材料名替代。 */
    private ItemStack named(ItemStack stack) {
        var type = stack.getType();
        Component name = Component.empty();
        if (type == Material.WHEAT) {
            name = WHEAT;
        } else if (type == Material.DANDELION) {
            name = DANDELION;
        } else if (type == Material.PAPER) {
            name = ear;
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
        var defaultAfter = removeDefault ? missing : page.device(fallback);
        var wheatAfter = removeDefault ? page.device(specific) : missing;
        expectLine(4, page.tr(H + "routes.entry", "product", ear, "destination", defaultAfter));
        expectLine(4, page.tr(H + "routes.entry", "product", WHEAT, "destination", wheatAfter));
        expectLine(4, page.tr(H + "routes.entry", "product", DANDELION, "destination", defaultAfter));
        expectLine(9, page.tr(L + "preview.current", "destination", page.device(fallback)));
        expectLine(10, page.tr(L + "preview.current", "destination", page.device(specific)));
        expectLine(removeDefault ? 9 : 10, page.tr(L + "preview.next", "destination", missing));
        expectLine(removeDefault ? 10 : 9, page.tr(L + "preview.unchanged", "destination",
                page.device(removeDefault ? specific : fallback)));
        actions.click(buttons, 39, LEFT);
        var routes = new NetworkRoutes(workshop, hub);
        if (slot == 40) {
            assertNull(routes.network(target));
            assertNull(routes.selected(hub, routes.hub(hub).route(removeDefault ? Product.EAR : Product.WHEAT)));
            verify(workshop.player).sendMessage(page.tr(NET + "disconnected", "machine", page.device(target))
                    .color(GREEN));
        } else {
            assertTrue(workshop.settings.removable(target));
            assertEquals(hub, routes.network(target));
            verify(workshop.player).sendMessage(page.tr(L + "preview.removable").color(GREEN));
        }
        assertEquals(removeDefault ? specific : fallback,
                routes.selected(hub, routes.hub(hub).route(removeDefault ? Product.WHEAT : Product.EAR)));
    }

    @ParameterizedTest
    @EnumSource(Product.class)
    void productPreviewAndReceiptRetainTheSameLocalizedComponent(Product product) throws Exception {
        var page = open(hub);
        actions.click(buttons, 16, LEFT);
        var label = switch (product) {
            case EAR -> ear;
            case WHEAT -> WHEAT;
            case DANDELION -> DANDELION;
        };
        actions.click(buttons, 20 + 2 * product.ordinal(), LEFT);
        var target = product == Product.WHEAT ? fallback : specific;
        actions.click(buttons, target.equals(fallback) ? 9 : 10, LEFT);
        expectLine(4, label);
        actions.click(buttons, 39, LEFT);
        verify(workshop.player).sendMessage(page.tr(H + "routes.set_product", "product", label,
                "destination", page.device(target)).color(GREEN));
        var routes = new NetworkRoutes(workshop, hub);
        assertEquals(target, routes.selected(hub, routes.hub(hub).products().get(product)));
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
        var material = mock(ItemType.class);
        doReturn(material).when(Registry.ITEM).get(Material.BARREL.getKey());
        when(material.translationKey()).thenReturn("block.minecraft.barrel");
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
        workshop.product(earPlanter, StackSample.of(Product.EAR.create(workshop.items)), 4);
        buttons = redraw.apply(workshop.player);
        assertFalse(buttons.containsKey(39));
        expectLine(4, page.tr(L + "error.changed"));
        actions.click(previous, 39, LEFT);
        verify(workshop.player).sendMessage(page.tr(L + "error.changed").color(RED));
        assertEquals(before, workshop.revision(specific));
        assertEquals(hub, new NetworkRoutes(workshop, hub).network(specific));
    }
}
