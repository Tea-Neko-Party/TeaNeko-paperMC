package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.stubbing.Answer;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuSession;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.menu.IFoliaInventoryMenu;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver.Change;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.CollectionPermits;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Collector;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Membership;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Reserve;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.SiloAccess.Access;
import org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingInput;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static net.kyori.adventure.text.format.NamedTextColor.GREEN;
import static net.kyori.adventure.text.format.NamedTextColor.WHITE;
import static net.kyori.adventure.text.format.NamedTextColor.YELLOW;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;
import static org.bukkit.event.inventory.ClickType.LEFT;
import static org.bukkit.event.inventory.ClickType.RIGHT;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.itembrowser.FoliaItemBrowser.RECIPE_PERMISSION;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.COLLECTOR;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.HUB;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.SILO;

/**
 * 从首页通过真实投料页核对仓前改品、中枢存取、失效选择与数量回执。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
final class SiloPanelTest {
    private final FoliaOnlinePlayerRef ref = new FoliaOnlinePlayerRef(UUID.randomUUID(), "Felix", UUID.randomUUID());
    private final UUID worldId = UUID.randomUUID();
    private final MachineRef silo = new MachineRef(new FoliaBlockPosition(worldId, 2, 65, 3), SILO,
            UUID.randomUUID(), ref.uuid());
    private final MachineRef hub = new MachineRef(new FoliaBlockPosition(worldId, 5, 65, 3), HUB,
            UUID.randomUUID(), ref.uuid());
    private final FoliaItemStackFixture stacks = new FoliaItemStackFixture();
    private final ItemStack[] inventory = new ItemStack[36];
    private MockedStatic<ItemStack> factory;
    private MockedStatic<WorkshopIcons> icons;
    private LogisticsDisplay.Services panel;
    private Player player;
    private FoliaMenuActionFixture actions;
    private FoliaMenuActionFixture.Deposit menu;
    private Map<Integer, FoliaMenuButton> buttons;
    private Function<Player, Map<Integer, FoliaMenuButton>> redraw;
    private StackSample wheat;
    private AutoCloseable subscription;
    private LogisticsService logistics;

    /** 替代实体调度和物品序列化，保留真实的页面、语言文件、菜单按钮与物品组件比较。 */
    @BeforeEach
    void prepare(@TempDir Path directory) {
        FoliaMenuTypeFixture.initialize();
        factory = mockStatic(ItemStack.class);
        factory.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
        factory.when(() -> ItemStack.deserializeBytes(any(byte[].class))).thenAnswer(call -> {
            var stack = stacks.restore(call.getArgument(0));
            var name = Component.text(stack.getType().name());
            when(stack.effectiveName()).thenReturn(name);
            return stack;
        });
        icons = mockStatic(WorkshopIcons.class);
        icons.when(() -> WorkshopIcons.icon(anyString(), any(Material.class), anyBoolean()))
                .thenAnswer(call -> ItemStack.of(call.getArgument(1, Material.class)));
        wheat = StackSample.of(ItemStack.of(Material.WHEAT));
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(ref.uuid());
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        var cursor = stacks.stack(Material.AIR, 0, new HashMap<>());
        when(player.getItemOnCursor()).thenReturn(cursor);
        var world = mock(World.class);
        when(world.getName()).thenReturn("world");
        when(player.getWorld()).thenReturn(world);
        var bag = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(bag);
        when(bag.getStorageContents()).thenAnswer(call -> inventory.clone());
        when(bag.getItem(anyInt())).thenAnswer(call -> inventory[call.getArgument(0, Integer.class)]);
        when(bag.getMaxStackSize()).thenReturn(64);
        var workshop = mock(IWorkshop.class);
        when(workshop.authorized(eq(player), any())).thenReturn(true);
        when(workshop.machines(ref.uuid())).thenReturn(List.of(silo, hub));
        when(workshop.online(any())).thenReturn(true);
        when(workshop.revision(silo)).thenReturn(7L);
        when(workshop.read(any(), eq(Reserve.KEY), eq(Reserve.class), eq(Reserve.EMPTY))).thenReturn(Reserve.EMPTY);
        when(workshop.read(hub, NetworkRoutes.KEY, NetworkRoutes.Hub.class, NetworkRoutes.Hub.EMPTY))
                .thenReturn(NetworkRoutes.Hub.EMPTY);
        var items = mock(IFoliaItemRegistry.class);
        when(items.create(SILO, 1)).thenAnswer(call -> ItemStack.of(Material.BARREL));
        when(items.create(HUB, 1)).thenAnswer(call -> ItemStack.of(Material.COMPARATOR));
        when(items.create(COLLECTOR, 1)).thenAnswer(call -> ItemStack.of(Material.HOPPER));
        var execution = mock(FoliaExecutionService.class);
        when(execution.runForPlayer(eq(ref), any())).thenAnswer(call -> {
            Consumer<Player> send = call.getArgument(1);
            send.accept(player);
            return completedFuture(null);
        });
        actions = new FoliaMenuActionFixture(player, ref, UUID.randomUUID());
        var menus = mock(FoliaMenuService.class);
        when(menus.watchForViewer(eq(ref), eq(actions.session()), isNull(), any(), any())).thenAnswer(call -> {
            if (subscription != null) {
                subscription.close();
            }
            menu = null;
            redraw = call.getArgument(4);
            Function<Runnable, AutoCloseable> subscribe = call.getArgument(3);
            subscription = subscribe.apply(() -> buttons = redraw.apply(player));
            buttons = redraw.apply(player);
            return completedFuture(null);
        });
        when(menus.watchDepositForViewer(eq(ref), eq(actions.session()), isNull(), any(), any())).thenAnswer(call -> {
            if (subscription != null) {
                subscription.close();
            }
            menu = actions.deposit(call.getArgument(4));
            Function<Runnable, AutoCloseable> subscribe = call.getArgument(3);
            subscription = subscribe.apply(() -> buttons = menu.draw());
            buttons = menu.draw();
            return completedFuture(null);
        });
        var current = mock(FoliaMenuSession.class);
        when(current.id()).thenReturn(actions.session());
        Answer<CompletionStage<FoliaMenuSession>> open = call -> {
            Function<Player, IFoliaInventoryMenu> factory = call.getArgument(2);
            buttons = factory.apply(player).buttons();
            assertTrue(buttons.isEmpty(), "订阅绑定前不能发布可点击的仓内操作");
            return completedFuture(current);
        };
        when(menus.openSession(eq(ref), eq(""), any())).thenAnswer(open);
        when(menus.replaceForViewer(any(), eq(""), any())).thenAnswer(open);
        var settings = mock(LogisticsSettings.class);
        when(workshop.read(any(), eq(SiloStock.KEY), eq(SiloStock.class), eq(SiloStock.EMPTY)))
                .thenAnswer(call -> settings.stock(call.getArgument(0)));
        when(workshop.read(hub, LogisticsRecords.PATTERNS, HubPatterns.class, HubPatterns.EMPTY))
                .thenReturn(HubPatterns.EMPTY);
        var containers = mock(ContainerTarget.class);
        logistics = new LogisticsService(workshop, execution, items, containers, settings,
                mock(FoliaBlockPersistence.class), mock(ILogger.class), new ProcessingInput(workshop, items));
        var plugin = mock(JavaPlugin.class, RETURNS_DEEP_STUBS);
        logistics.initialize(plugin);
        verify(plugin.getServer().getPluginManager()).registerEvents(logistics, plugin);
        panel = new LogisticsDisplay.Services(workshop, settings, logistics, new LogisticsText(directory.toString()),
                items, mock(SiloAccess.class), containers, execution, menus, mock(HubCraft.class));
    }

    @AfterEach
    void close() throws Exception {
        if (subscription != null) {
            subscription.close();
        }
        if (logistics != null) {
            logistics.close();
        }
        if (icons != null) {
            icons.close();
        }
        if (factory != null) {
            factory.close();
        }
    }

    /** 远程从中枢选仓页进入，后续每次动作都必须指向所选实仓和原入网凭证。 */
    private Access open(MachineRef entry, SiloStock stock) throws Exception {
        var membership = entry.equals(hub) ? new Membership(hub.instanceId(), UUID.randomUUID()) : Membership.NONE;
        var access = new Access(entry, silo, membership);
        when(panel.workshop.read(silo, NetworkRoutes.KEY, Membership.class, Membership.NONE)).thenReturn(membership);
        when(panel.storage.allowed(access)).thenAnswer(call -> !panel.workshop.pending(silo));
        when(panel.settings.stock(silo)).thenReturn(stock);
        var window = new LogisticsPage.Window(panel, entry, ref, null, false);
        WorkshopFixture.await(LogisticsPage.open(window, LogisticsPanel::main));
        if (entry.equals(hub)) {
            assertNull(menu);
            assertFalse(buttons.containsKey(29), "选定实仓前不能提供存入口");
            actions.click(buttons, 9, LEFT);
        }
        assertNotNull(menu);
        return access;
    }

    /** 经中枢首页打开原有选仓窗口，单品仓按正式取货入口的身份、范围和凭证参与统计。 */
    private void openStocks(List<MachineRef> silos) throws Exception {
        var workshop = panel.workshop;
        var members = new ArrayList<>(silos);
        members.add(hub);
        when(workshop.machines(ref.uuid())).thenReturn(members);
        when(workshop.find(hub.instanceId())).thenReturn(hub);
        for (var member : silos) {
            when(workshop.find(member.instanceId())).thenReturn(member);
            when(workshop.read(member, NetworkRoutes.KEY, Membership.class, Membership.NONE))
                    .thenReturn(new Membership(hub.instanceId(), UUID.randomUUID()));
        }
        var storage = new SiloAccess(workshop, panel.execution);
        when(panel.storage.allowed(any())).thenAnswer(call -> storage.allowed(call.getArgument(0)));
        when(panel.execution.supplyAsync(any())).thenAnswer(call ->
                completedFuture(call.<Supplier<?>>getArgument(0).get()));
        var window = new LogisticsPage.Window(panel, hub, ref, null, false);
        WorkshopFixture.await(LogisticsPage.open(window, LogisticsPanel::main));
    }

    private void expectStockLine(int slot, String key, Map<String, ?> args) {
        var icon = actions.icon(buttons, slot);
        var expected = panel.labels.render("hub.teaneko.stock." + key, args).colorIfAbsent(WHITE)
                .decoration(ITALIC, false);
        assertTrue(icon.getItemMeta().lore().contains(expected), () -> "查货槽位 " + slot + " 应显示 " + expected);
    }

    @Test
    void hubWarnsBeforeRemovingPatternsAndOnlyShowsTheirEntryWithBrowsePermission() throws Exception {
        when(panel.workshop.machines(ref.uuid())).thenReturn(List.of(hub));
        var window = new LogisticsPage.Window(panel, hub, ref, null, false);
        WorkshopFixture.await(LogisticsPage.open(window, LogisticsPanel::main));
        actions.click(buttons, 42, LEFT);
        var warning = Component.text(panel.labels.messages.text("hub.teaneko.pattern.dismantle"), YELLOW);
        assertFalse(actions.icon(buttons, 4).getItemMeta().lore().contains(warning));
        var pattern = new HubPatterns.Pattern("teaneko:nitrophosphate", 1, List.of(
                StackSample.of(ItemStack.of(Material.GUNPOWDER)), StackSample.of(ItemStack.of(Material.BONE_MEAL))),
                StackSample.of(ItemStack.of(Material.SUGAR)), 3);
        when(panel.workshop.read(hub, LogisticsRecords.PATTERNS, HubPatterns.class, HubPatterns.EMPTY))
                .thenReturn(new HubPatterns(Map.of(UUID.randomUUID(), pattern)));
        buttons = redraw.apply(player);
        assertTrue(actions.icon(buttons, 4).getItemMeta().lore().contains(warning));
        actions.click(buttons, 49, LEFT);
        assertFalse(buttons.containsKey(40));
        when(player.hasPermission(RECIPE_PERMISSION)).thenReturn(true);
        buttons = redraw.apply(player);
        assertEquals(Material.KNOWLEDGE_BOOK, actions.icon(buttons, 40).getType());
        when(player.hasPermission(RECIPE_PERMISSION)).thenReturn(false);
        assertFalse(redraw.apply(player).containsKey(40));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void sameKindTotalsFollowTheCurrentWindowAndOnlyCountAvailableInstances(boolean textured) throws Exception {
        when(panel.menus.hasMenuResources(player)).thenReturn(textured);
        var second = new MachineRef(new FoliaBlockPosition(worldId, 3, 65, 3), SILO, UUID.randomUUID(), ref.uuid());
        var otherSample = StackSample.of(ItemStack.of(Material.WHEAT));
        when(panel.settings.stock(silo)).thenReturn(new SiloStock(wheat, 20, null));
        when(panel.settings.stock(second)).thenReturn(new SiloStock(otherSample, 30, null));
        openStocks(List.of(second, silo, silo));
        assertEquals(Set.of(9, 10, 38, 42), buttons.keySet());
        actions.click(buttons, 10, LEFT);
        assertEquals(50, actions.icon(buttons, 31).getAmount());
        expectStockLine(31, "group_balance", Map.of("amount", 50, "excess", 50));
        expectStockLine(31, "group_room", Map.of("room", 8142));
        var location = panel.labels.render("logistics.teaneko.location", Map.of("world", "world", "x", 2,
                "y", 65, "z", 3));
        expectStockLine(31, "group_source", Map.of("location", location, "amount", 20, "room", 4076));
        menu.click(31, LEFT);
        menu.click(31, RIGHT);
        verify(panel.storage, never()).withdraw(any(), any(), any(), any(), anyBoolean());
        verify(panel.storage, never()).deposit(any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyLong());

        when(panel.workshop.online(silo)).thenReturn(false);
        logistics.changed(silo, Change.UNLOADED);
        expectStockLine(31, "group_balance", Map.of("amount", 30, "excess", 30));
        expectStockLine(31, "group_room", Map.of("room", 4066));
        when(panel.workshop.online(silo)).thenReturn(true);
        logistics.changed(silo, Change.LOADED);
        expectStockLine(31, "group_balance", Map.of("amount", 50, "excess", 50));
        menu.click(9, LEFT);
        when(panel.workshop.pending(second)).thenReturn(true);
        logistics.changed(second, Change.UPDATED);
        expectStockLine(31, "group_balance", Map.of("amount", 20, "excess", 20));
        expectStockLine(31, "group_room", Map.of("room", 4076));
        when(panel.workshop.find(silo.instanceId())).thenReturn(null);
        logistics.changed(silo, Change.REMOVED);
        assertFalse(buttons.containsKey(31));
        when(panel.workshop.authorized(player, hub)).thenReturn(false);
        logistics.changed(hub, Change.UPDATED);
        assertTrue(buttons.isEmpty());
        verify(player).closeInventory();
    }

    @Test
    void excessIsCountedPerSiloAndHandWithdrawalCanReachTheReserve() throws Exception {
        var second = new MachineRef(new FoliaBlockPosition(worldId, 3, 65, 3), SILO, UUID.randomUUID(), ref.uuid());
        var third = new MachineRef(new FoliaBlockPosition(worldId, 4, 65, 3), SILO, UUID.randomUUID(), ref.uuid());
        var original = new SiloStock(wheat, 96, null);
        when(panel.settings.stock(silo)).thenReturn(original);
        when(panel.settings.stock(second)).thenReturn(new SiloStock(wheat, 8, null));
        when(panel.settings.stock(third)).thenReturn(new SiloStock(wheat, 24, null));
        var workshop = panel.workshop;
        when(workshop.read(silo, Reserve.KEY, Reserve.class, Reserve.EMPTY)).thenReturn(new Reserve(1, 64));
        when(workshop.read(second, Reserve.KEY, Reserve.class, Reserve.EMPTY)).thenReturn(new Reserve(1, 16));
        when(workshop.read(third, Reserve.KEY, Reserve.class, Reserve.EMPTY)).thenReturn(new Reserve(1, 4));
        openStocks(List.of(silo, second, third));
        actions.click(buttons, 10, LEFT);
        expectStockLine(31, "group_balance", Map.of("amount", 128, "excess", 52));
        expectStockLine(31, "group_room", Map.of("room", 12160));
        expectStockLine(33, "selected_balance", Map.of("reserve", 16, "excess", 0));
        when(workshop.pending(third)).thenReturn(true);
        logistics.changed(third, Change.UPDATED);
        expectStockLine(31, "group_balance", Map.of("amount", 104, "excess", 32));
        when(workshop.pending(third)).thenReturn(false);
        menu.click(9, LEFT);
        expectStockLine(33, "selected_balance", Map.of("reserve", 64, "excess", 32));

        // 从真实按钮进入取货，背包交付由夹具模拟，刷新使用取货事务写回的仓而非预设余量。
        var access = new Access(hub, silo, workshop.read(silo, NetworkRoutes.KEY, Membership.class, Membership.NONE));
        var storage = new SiloAccess(workshop, panel.execution);
        when(panel.storage.withdraw(eq(access), eq(ref), any(), eq(wheat), eq(false)))
                .thenAnswer(call -> storage.withdraw(access, ref, call.getArgument(2), wheat, false));
        when(panel.execution.supplyForPlayer(eq(ref), any())).thenAnswer(call ->
                completedFuture(call.<Function<Player, ?>>getArgument(1).apply(player)));
        var edit = mock(IWorkshopEdit.class);
        when(edit.require(silo, 7, true)).thenReturn(true);
        when(edit.read(silo, SiloStock.KEY, SiloStock.class, SiloStock.EMPTY)).thenReturn(original);
        when(edit.withdraw(wheat, 64)).thenReturn(completedFuture(64));
        when(workshop.submit(eq(hub), eq(ref), any(), any())).thenAnswer(call -> {
            WorkshopRequest request = call.getArgument(2);
            Function<IWorkshopEdit, CompletionStage<Integer>> work = call.getArgument(3);
            return work.apply(edit).thenApply(moved -> new Transfer(request.opId(), moved, Transfer.Status.COMMITTED));
        });
        menu.click(33, LEFT);
        var after = ArgumentCaptor.forClass(SiloStock.class);
        verify(edit).write(eq(silo), eq(SiloStock.KEY), after.capture());
        assertEquals(32, after.getValue().amount());
        when(panel.settings.stock(silo)).thenReturn(after.getValue());
        when(workshop.revision(silo)).thenReturn(8L);
        logistics.changed(silo, Change.UPDATED);
        expectStockLine(31, "group_balance", Map.of("amount", 64, "excess", 20));
        expectStockLine(33, "selected_balance", Map.of("reserve", 64, "excess", 0));
    }

    @Test
    void reloadBetweenStockAndReserveCannotMixTwoGenerations() throws Exception {
        when(panel.settings.stock(silo)).thenReturn(new SiloStock(wheat, 20, null));
        openStocks(List.of(silo));
        actions.click(buttons, 9, LEFT);
        expectStockLine(31, "group_balance", Map.of("amount", 20, "excess", 20));

        // 目录仍见旧仓，实存读取后同修订重载。新共留不得套到旧实存，原选仓也不能继续取货。
        var epoch = new AtomicLong();
        when(panel.workshop.loadEpoch(silo)).thenAnswer(call -> epoch.get());
        when(panel.workshop.read(silo, Reserve.KEY, Reserve.class, Reserve.EMPTY))
                .thenReturn(Reserve.EMPTY).thenAnswer(call -> {
                    epoch.incrementAndGet();
                    return new Reserve(1, 8);
                });
        buttons = menu.draw();
        assertFalse(buttons.containsKey(31));
        assertFalse(buttons.containsKey(33));
        assertFalse(buttons.containsKey(29));
        assertEquals(Material.BARREL, actions.icon(buttons, 9).getType());
    }

    @Test
    void emptyTypedSilosContributeRoomUntilDisconnectedAndOldTicketsCannotBeReused() throws Exception {
        var untyped = new MachineRef(new FoliaBlockPosition(worldId, 3, 65, 3), SILO, UUID.randomUUID(), ref.uuid());
        var far = new MachineRef(new FoliaBlockPosition(worldId, 22, 65, 3), SILO, UUID.randomUUID(), ref.uuid());
        when(panel.settings.stock(silo)).thenReturn(new SiloStock(wheat, 0, null));
        when(panel.settings.stock(untyped)).thenReturn(SiloStock.EMPTY);
        when(panel.settings.stock(far)).thenReturn(new SiloStock(wheat, 7, null));
        openStocks(List.of(untyped, silo, far));
        var previous = buttons;
        actions.click(buttons, 9, LEFT);
        expectStockLine(31, "group_balance", Map.of("amount", 0, "excess", 0));
        expectStockLine(31, "group_room", Map.of("room", 4096));
        assertTrue(buttons.containsKey(29));
        when(panel.workshop.read(silo, NetworkRoutes.KEY, Membership.class, Membership.NONE))
                .thenReturn(Membership.NONE);
        logistics.changed(silo, Change.UPDATED);
        assertFalse(buttons.containsKey(31));
        when(panel.workshop.read(silo, NetworkRoutes.KEY, Membership.class, Membership.NONE))
                .thenReturn(new Membership(hub.instanceId(), UUID.randomUUID()));
        when(panel.settings.stock(silo)).thenReturn(new SiloStock(wheat, 12, null));
        logistics.changed(silo, Change.UPDATED);
        assertFalse(buttons.containsKey(29), "新票不能继承旧仓选择");
        actions.click(previous, 9, LEFT);
        assertFalse(menu.draw().containsKey(29));
        menu.click(9, LEFT);
        expectStockLine(31, "group_balance", Map.of("amount", 12, "excess", 12));
        assertTrue(menu.draw().containsKey(33));
    }

    @Test
    void changeKindRequiresAnotherClickAndConsumesOneFromTheChosenSlot() throws Exception {
        inventory[35] = stacks.stack(Material.PAPER, 5, new HashMap<>());
        var access = open(silo, new SiloStock(wheat, 0, null));
        assertEquals(Set.of(4, 11, 13, 15, 22, 28, 34), buttons.keySet());
        menu.select(35, LEFT);
        assertFalse(menu.draw().containsKey(28));
        assertEquals(1, actions.icon(menu.draw(), 11).getAmount());
        menu.click(11, RIGHT);
        verify(panel.menus, never()).replaceForViewer(any(), any(), any());
        menu.click(11, LEFT);
        assertNull(menu);
        assertEquals(Set.of(4, 20, 24, 30, 32), buttons.keySet());
        assertEquals(Material.WHEAT, actions.icon(buttons, 20).getType());
        assertEquals(Material.PAPER, actions.icon(buttons, 24).getType());
        actions.click(buttons, 32, RIGHT);
        verify(panel.storage, never()).deposit(any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyLong());
        when(panel.storage.deposit(eq(access), eq(ref), any(UUID.class), any(), eq(true), eq(true), eq(7L)))
                .thenReturn(completedFuture(new Transfer(UUID.randomUUID(), 1, Transfer.Status.COMMITTED)));
        actions.click(buttons, 32, LEFT);
        var source = ArgumentCaptor.forClass(SiloAccess.Slot.class);
        verify(panel.storage).deposit(eq(access), eq(ref), any(UUID.class), source.capture(),
                eq(true), eq(true), eq(7L));
        assertEquals(35, source.getValue().index());
        assertEquals(5, source.getValue().count());
        assertEquals(Material.PAPER, source.getValue().sample().item(1).getType());
        assertTrue(buttons.containsKey(34));
        assertNotNull(menu);
    }

    @Test
    void storageSlotEventsRefreshOnlyTheOwnersActiveSelectionAndConfirmationPages() throws Exception {
        inventory[3] = stacks.stack(Material.PAPER, 2, new HashMap<>());
        open(silo, new SiloStock(wheat, 0, null));
        menu.select(3, LEFT);
        buttons = menu.draw();
        var active = buttons;
        assertTrue(active.containsKey(31));
        var event = mock(PlayerInventorySlotChangeEvent.class);
        inventory[3].setAmount(1);
        when(event.getSlot()).thenReturn(3);
        var stranger = mock(Player.class);
        when(stranger.getUniqueId()).thenReturn(UUID.randomUUID());
        when(event.getPlayer()).thenReturn(stranger);
        logistics.onSlotChange(event);
        assertSame(active, buttons);
        when(event.getPlayer()).thenReturn(player);
        when(event.getSlot()).thenReturn(36);
        logistics.onSlotChange(event);
        assertSame(active, buttons);
        when(event.getSlot()).thenReturn(3);
        logistics.onSlotChange(event);
        assertFalse(buttons.containsKey(31));
        menu.select(3, RIGHT);
        menu.click(11, LEFT);
        assertTrue(buttons.containsKey(32));
        inventory[3] = null;
        logistics.onSlotChange(event);
        assertFalse(buttons.containsKey(32));
        actions.click(buttons, 30, LEFT);
        var home = buttons;
        subscription.close();
        logistics.onSlotChange(event);
        assertSame(home, buttons);
        logistics.close();
        logistics.onSlotChange(event);
        assertSame(home, buttons);
        verify(panel.storage, never()).deposit(any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyLong());
    }

    @Test
    void changeKindLosesConfirmationAfterInventoryOrWarehouseChanges() throws Exception {
        inventory[3] = stacks.stack(Material.PAPER, 2, new HashMap<>());
        open(silo, new SiloStock(wheat, 0, null));
        menu.select(3, LEFT);
        menu.click(11, LEFT);
        inventory[3].editMeta(meta -> meta.itemName(Component.text("更名后的物品")));
        buttons = redraw.apply(player);
        assertFalse(buttons.containsKey(32));
        actions.click(buttons, 30, LEFT);
        menu.select(3, RIGHT);
        menu.click(11, LEFT);
        assertTrue(buttons.containsKey(32));
        when(panel.workshop.revision(silo)).thenReturn(8L);
        buttons = redraw.apply(player);
        assertFalse(buttons.containsKey(32));
        actions.click(buttons, 30, LEFT);
        assertTrue(buttons.containsKey(34));
        verify(panel.storage, never()).deposit(any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyLong());
    }

    /** 共用留量须在已定品实仓前设置，旧数量不能沿用重载后的同修订授权。 */
    @Test
    void reserveRequiresAnOriginalTypedLocalSiloAndBlocksChangingKind() throws Exception {
        when(panel.workshop.find(silo.instanceId())).thenReturn(silo);
        open(silo, SiloStock.EMPTY);
        assertEquals(Material.BARRIER, actions.icon(buttons, 22).getType());
        when(panel.settings.stock(silo)).thenReturn(new SiloStock(wheat, 0, null));
        menu.draw();
        menu.click(22, LEFT);
        actions.click(buttons, 33, LEFT);
        actions.click(buttons, 39, LEFT);
        assertTrue(buttons.containsKey(50));
        when(panel.workshop.loadEpoch(silo)).thenReturn(1L);
        buttons = redraw.apply(player);
        assertFalse(buttons.containsKey(50));
        when(panel.workshop.read(silo, Reserve.KEY, Reserve.class, Reserve.EMPTY)).thenReturn(new Reserve(1, 8));
        actions.click(buttons, 48, LEFT);
        inventory[2] = stacks.stack(Material.PAPER, 1, new HashMap<>());
        menu.select(2, LEFT);
        assertTrue(menu.draw().containsKey(28));
        verify(panel.storage, never()).deposit(any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyLong());
    }

    /** 许可保存在收集器，仓的修订不变也须撤下已显示的改品确认。暂停后仍占用该仓。 */
    @Test
    void newlyBoundCollectionBlocksChangingKindWithoutChangingSiloRevision() throws Exception {
        inventory[3] = stacks.stack(Material.PAPER, 2, new HashMap<>());
        open(silo, new SiloStock(wheat, 0, null));
        menu.select(3, LEFT);
        menu.click(11, LEFT);
        assertTrue(buttons.containsKey(32));
        var source = new MachineRef(new FoliaBlockPosition(worldId, 0, 65, 3),
                new NamespacedKey("teaneko", "extractor"), UUID.randomUUID(), ref.uuid());
        var collector = new MachineRef(new FoliaBlockPosition(worldId, 1, 65, 3),
                COLLECTOR, UUID.randomUUID(), ref.uuid());
        var route = new NetworkRoutes.Route(source, collector, silo, wheat);
        var paused = new NetworkRoutes.Permit(UUID.randomUUID(), route, false);
        when(panel.workshop.machines(ref.uuid())).thenReturn(List.of(silo, source, collector));
        // 新绑定的提取机尚未写入工艺字段，读取时沿用工坊提供的初始值。
        when(panel.workshop.read(eq(source), anyString(), any(), any())).thenAnswer(call -> call.getArgument(3));
        when(panel.workshop.read(collector, NetworkRoutes.KEY, Collector.class, Collector.EMPTY))
                .thenReturn(new Collector(null, silo.instanceId(), null, false));
        when(panel.workshop.read(collector, CollectionPermits.KEY, CollectionPermits.class, CollectionPermits.EMPTY))
                .thenReturn(CollectionPermits.EMPTY.with(paused));
        buttons = redraw.apply(player);
        assertFalse(buttons.containsKey(32));
        actions.click(buttons, 30, LEFT);
        menu.select(3, LEFT);
        assertFalse(menu.draw().containsKey(31));
        assertTrue(menu.draw().containsKey(28));
        verify(panel.storage, never()).deposit(any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyLong());
    }

    @Test
    void changeKindCannotBypassTheDepositGuardAfterLeavingTheMainPage() throws Exception {
        inventory[10] = stacks.stack(Material.PAPER, 3, new HashMap<>());
        open(silo, new SiloStock(wheat, 0, null));
        menu.select(10, LEFT);
        menu.click(11, LEFT);
        assertTrue(buttons.containsKey(32));
        when(player.getGameMode()).thenReturn(GameMode.CREATIVE);
        assertFalse(redraw.apply(player).containsKey(32), "切到创造模式后不能保留改品扣料动作");
        when(player.getGameMode()).thenReturn(GameMode.ADVENTURE);
        buttons = redraw.apply(player);
        assertTrue(buttons.containsKey(32));
        when(player.getItemOnCursor()).thenReturn(inventory[10]);
        actions.click(buttons, 32, LEFT);
        verify(panel.storage, never()).deposit(any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyLong());
    }

    @Test
    void localDepositNeedsTheOriginalSelectionAndStopsAtThePreviewedRevision() throws Exception {
        inventory[8] = stacks.stack(Material.WHEAT, 7, new HashMap<>());
        var access = open(silo, new SiloStock(wheat, 10, null));
        menu.click(11, LEFT);
        menu.select(8, LEFT);
        menu.click(31, LEFT);
        menu.click(11, LEFT);
        menu.select(8, RIGHT);
        inventory[8].setAmount(6);
        menu.click(11, LEFT);
        menu.select(8, LEFT);
        when(panel.workshop.revision(silo)).thenReturn(8L);
        menu.click(11, LEFT);
        verify(panel.storage, never()).deposit(any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyLong());
        when(panel.storage.deposit(eq(access), eq(ref), any(), any(), eq(false), eq(false), eq(8L)))
                .thenReturn(completedFuture(new Transfer(UUID.randomUUID(), 6, Transfer.Status.COMMITTED)));
        menu.select(8, LEFT);
        menu.click(11, LEFT);
        var source = ArgumentCaptor.forClass(SiloAccess.Slot.class);
        verify(panel.storage).deposit(eq(access), eq(ref), any(), source.capture(), eq(false), eq(false), eq(8L));
        assertEquals(8, source.getValue().index());
        assertEquals(6, source.getValue().count());
        verify(panel.menus, never()).replaceForViewer(any(), any(), any());
    }

    /** 末仓离线保留位置。选仓后按数量重排，存取和撤选仍使用同一张票。 */
    @Test
    void ninthSiloKeepsItsSlotAndMembershipForRemoteTransfers() throws Exception {
        var kinds = List.of(Material.CARROT, Material.POTATO, Material.BEETROOT, Material.APPLE,
                Material.MELON_SLICE, Material.PUMPKIN, Material.SUGAR_CANE, Material.BAMBOO, Material.WHEAT);
        var silos = new ArrayList<MachineRef>();
        for (int index = 0; index < kinds.size(); index++) {
            var member = new MachineRef(new FoliaBlockPosition(worldId, 6 + index, 65, 3),
                    SILO, UUID.randomUUID(), ref.uuid());
            silos.add(member);
            var sample = StackSample.of(ItemStack.of(kinds.get(index)));
            when(panel.settings.stock(member)).thenReturn(new SiloStock(sample, index + 1, null));
        }
        var ninth = silos.getLast();
        when(panel.workshop.revision(ninth)).thenReturn(7L);
        when(player.hasPermission(RECIPE_PERMISSION)).thenReturn(true);
        openStocks(silos);
        for (int index = 0; index < kinds.size(); index++) {
            assertEquals(kinds.get(index), actions.icon(buttons, 9 + index).getType());
        }
        assertEquals(Material.KNOWLEDGE_BOOK, actions.icon(buttons, 40).getType());
        when(panel.workshop.online(ninth)).thenReturn(false);
        logistics.changed(ninth, Change.UNLOADED);
        assertFalse(buttons.containsKey(31));
        assertEquals(Material.BARREL, actions.icon(buttons, 17).getType());
        actions.click(buttons, 17, LEFT);
        assertNull(menu);

        when(panel.workshop.online(ninth)).thenReturn(true);
        logistics.changed(ninth, Change.LOADED);
        var membership = panel.workshop.read(ninth, NetworkRoutes.KEY, Membership.class, Membership.NONE);
        var access = new Access(hub, ninth, membership);
        var sample = panel.settings.stock(ninth).sample();
        actions.click(buttons, 17, LEFT);
        assertNotNull(menu);
        inventory[0] = stacks.stack(Material.WHEAT, 1, new HashMap<>());
        when(panel.storage.deposit(eq(access), eq(ref), any(), any(), eq(false), eq(false), eq(7L)))
                .thenAnswer(call -> completedFuture(new Transfer(call.getArgument(2), 1, Transfer.Status.COMMITTED)));
        when(panel.storage.withdraw(eq(access), eq(ref), any(), eq(sample), eq(true)))
                .thenAnswer(call -> completedFuture(new Transfer(call.getArgument(2), 1, Transfer.Status.COMMITTED)));
        menu.select(0, LEFT);
        assertEquals(Set.of(17, 29, 49), menu.draw().keySet());
        menu.click(49, LEFT);
        verify(panel.storage, never()).deposit(any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyLong());
        menu.select(0, LEFT);
        menu.click(29, LEFT);
        menu.click(38, LEFT);
        assertFalse(buttons.containsKey(29));
        actions.click(buttons, 42, LEFT);
        actions.click(buttons, 49, LEFT);
        assertEquals(Material.WHEAT, actions.icon(buttons, 9).getType());
        // 进入管理和样板时必须解绑投料。返回只恢复仓票和手动顺序，不沿用旧的背包选择。
        var book = new HubCraft.View(hub, 0, 0, HubPatterns.EMPTY, List.of(), Set.of(), mock(HubStock.class));
        when(panel.craft.view(eq(hub), any())).thenReturn(book);
        for (int child : List.of(42, 40)) {
            menu.click(child, LEFT);
            assertNull(menu);
            actions.click(buttons, 49, LEFT);
            assertNotNull(menu);
            assertEquals(Material.WHEAT, actions.icon(buttons, 9).getType());
            assertTrue(buttons.containsKey(33));
            assertFalse(buttons.containsKey(49));
        }
        when(panel.settings.stock(ninth)).thenReturn(new SiloStock(sample, 1, null));
        logistics.changed(ninth, Change.UPDATED);
        assertEquals(Material.WHEAT, actions.icon(buttons, 9).getType());
        menu.click(33, RIGHT);
        verify(panel.menus, never()).replaceForViewer(any(), any(), any());
        verify(panel.storage).deposit(eq(access), eq(ref), any(), any(), eq(false), eq(false), eq(7L));
        verify(panel.storage).withdraw(eq(access), eq(ref), any(), eq(sample), eq(true));
    }

    /** 筛选时保留仓位，原仓不再命中即撤选。无命中也能清筛，不能把邻仓变成存取目标。 */
    @Test
    void filteringClearsTheSelectionWhenStockRunsOutAndKeepsSiloPositions() throws Exception {
        var other = new MachineRef(new FoliaBlockPosition(worldId, 3, 65, 3), SILO, UUID.randomUUID(), ref.uuid());
        when(panel.settings.stock(silo)).thenReturn(new SiloStock(wheat, 2, null));
        when(panel.settings.stock(other)).thenReturn(SiloStock.EMPTY);
        openStocks(List.of(silo, other));
        actions.click(buttons, 9, LEFT);
        menu.click(38, LEFT);
        actions.click(buttons, 38, LEFT);
        assertEquals(Set.of(9, 38, 40, 42, 49), buttons.keySet());
        actions.click(buttons, 49, LEFT);
        assertTrue(buttons.containsKey(33));
        menu.click(42, LEFT);
        actions.click(buttons, 49, LEFT);
        assertFalse(buttons.containsKey(10));
        assertTrue(buttons.containsKey(33));
        menu.click(42, LEFT);
        when(panel.settings.stock(silo)).thenReturn(new SiloStock(wheat, 0, null));
        logistics.changed(silo, Change.UPDATED);
        actions.click(buttons, 49, LEFT);
        assertEquals(Set.of(38, 42), buttons.keySet());
        menu.click(38, LEFT);
        actions.click(buttons, 40, LEFT);
        actions.click(buttons, 49, LEFT);
        assertEquals(Set.of(9, 10, 38, 42), buttons.keySet());
        assertNull(menu);
    }

    /** 远仓已经重载而更新通知尚未到达。旧帧不能再提交，重绘保留原仓但撤销下栏选择。 */
    @Test
    void sameRevisionReloadRevokesTheSelectedStackBeforeTheInventoryNotification() throws Exception {
        inventory[0] = stacks.stack(Material.WHEAT, 7, new HashMap<>());
        open(hub, new SiloStock(wheat, 2, null));
        menu.select(0, LEFT);
        var previous = menu.draw();
        assertTrue(previous.containsKey(49));
        when(panel.workshop.loadEpoch(silo)).thenReturn(1L);
        actions.click(previous, 29, LEFT);
        verify(panel.storage, never()).deposit(any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyLong());
        var current = menu.draw();
        assertFalse(current.containsKey(49));
        assertTrue(current.containsKey(33));
    }

    @Test
    void remoteDepositReportsWhatMovedAndPreservesChosenMembership() throws Exception {
        inventory[0] = stacks.stack(Material.WHEAT, 7, new HashMap<>());
        var access = open(hub, new SiloStock(wheat, 4093, null));
        assertEquals(Set.of(9, 29, 31, 33, 38, 42), buttons.keySet());
        when(panel.storage.deposit(eq(access), eq(ref), any(UUID.class), any(), eq(false), eq(false), eq(7L)))
                .thenReturn(completedFuture(new Transfer(UUID.randomUUID(), 3, Transfer.Status.COMMITTED)));
        menu.select(0, LEFT);
        assertEquals(3, actions.icon(menu.draw(), 29).getAmount());
        menu.click(29, LEFT);
        when(panel.settings.stock(silo)).thenReturn(new SiloStock(wheat, 4096, null));
        verify(player).sendMessage(panel.labels.render("silo.teaneko.deposit.partial",
                Map.of("product", Component.text("WHEAT"), "amount", 3, "remaining", 4)).color(GREEN));
        menu.select(0, LEFT);
        menu.click(29, LEFT);
        verify(panel.storage).deposit(eq(access), eq(ref), any(), any(), eq(false), eq(false), eq(7L));
        assertEquals(Set.of(9, 29, 31, 33, 38, 42), menu.draw().keySet());
        menu.click(9, LEFT);
        assertNull(menu);
        assertTrue(buttons.containsKey(9));
    }

    @Test
    void leftWithdrawalReportsActualDeliveryAndOnlyWarnsWhenBackpackIsFull() throws Exception {
        var access = open(hub, new SiloStock(wheat, 96, null));
        when(panel.storage.withdraw(eq(access), eq(ref), any(UUID.class), eq(wheat), eq(false)))
                .thenReturn(completedFuture(new Transfer(UUID.randomUUID(), 6, Transfer.Status.COMMITTED)));
        menu.click(33, LEFT);
        var moved = Map.of("product", Component.text("WHEAT"), "amount", 6);
        verify(player).sendMessage(panel.labels.render("silo.teaneko.withdraw.done", moved).color(GREEN));
        Arrays.fill(inventory, stacks.stack(Material.WHEAT, 64, new HashMap<>()));
        menu.click(33, LEFT);
        verify(player).sendMessage(panel.labels.render("silo.teaneko.withdraw.partial", moved).color(GREEN));
    }

    @Test
    void rightClickTransfersOneAndRevokedRemoteOrPendingStockCannotBeUsed() throws Exception {
        inventory[0] = stacks.stack(Material.WHEAT, 7, new HashMap<>());
        var access = open(hub, SiloStock.EMPTY);
        var single = completedFuture(new Transfer(UUID.randomUUID(), 1, Transfer.Status.COMMITTED));
        when(panel.storage.deposit(eq(access), eq(ref), any(UUID.class), any(), eq(true), eq(false), eq(7L)))
                .thenReturn(single);
        menu.select(0, RIGHT);
        assertEquals(1, actions.icon(menu.draw(), 29).getAmount());
        menu.click(29, RIGHT);
        verify(panel.storage, never()).deposit(any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyLong());
        menu.click(29, LEFT);
        verify(panel.storage).deposit(eq(access), eq(ref), any(UUID.class), any(), eq(true), eq(false), eq(7L));
        when(panel.settings.stock(silo)).thenReturn(new SiloStock(wheat, 2, null));
        menu.draw();
        when(panel.storage.withdraw(eq(access), eq(ref), any(UUID.class), eq(wheat), eq(true)))
                .thenAnswer(call -> completedFuture(new Transfer(call.getArgument(2), 1, Transfer.Status.COMMITTED)));
        menu.select(0, LEFT);
        assertFalse(menu.draw().containsKey(33));
        menu.click(49, LEFT);
        menu.click(33, RIGHT);
        menu.click(33, RIGHT);
        var ids = ArgumentCaptor.forClass(UUID.class);
        verify(panel.storage, times(2)).withdraw(eq(access), eq(ref), ids.capture(), eq(wheat), eq(true));
        assertNotEquals(ids.getAllValues().getFirst(), ids.getAllValues().getLast());
        when(panel.settings.stock(silo)).thenReturn(new SiloStock(wheat, 0, null));
        inventory[1] = stacks.stack(Material.PAPER, 5, new HashMap<>());
        menu.select(1, LEFT);
        assertFalse(menu.draw().containsKey(24), "中枢不能代办改品");
        menu.select(0, LEFT);
        when(panel.workshop.pending(silo)).thenReturn(true);
        assertEquals(Set.of(9, 38, 42), menu.draw().keySet());
        when(panel.workshop.pending(silo)).thenReturn(false);
        menu.draw();
        menu.click(9, LEFT);
        menu.select(0, LEFT);
        when(panel.storage.allowed(access)).thenReturn(false);
        menu.click(29, LEFT);
        assertEquals(Set.of(9, 38, 42), menu.draw().keySet());
        verify(panel.storage, never()).deposit(any(), any(), any(), any(), eq(false), anyBoolean(), anyLong());
        when(panel.workshop.authorized(player, hub)).thenReturn(false);
        assertTrue(menu.draw().isEmpty());
        verify(player).closeInventory();
    }

    @Test
    void retryUsesTheOriginalSlotComponentsAndMembershipWithoutRepricingItsIdentity() throws Exception {
        var storage = new SiloAccess(panel.workshop, panel.execution);
        var access = new Access(hub, silo, new Membership(hub.instanceId(), UUID.randomUUID()));
        var slot = new SiloAccess.Slot(7, wheat, 23, 0, 0);
        var id = UUID.randomUUID();
        when(panel.workshop.submit(eq(hub), any(), any(), any()))
                .thenReturn(completedFuture(new Transfer(id, 0, Transfer.Status.UNCERTAIN)));
        WorkshopFixture.await(storage.deposit(access, ref, id, slot, true, false, 7));
        var reconnected = new FoliaOnlinePlayerRef(ref.uuid(), ref.name(), UUID.randomUUID());
        WorkshopFixture.await(storage.deposit(access, reconnected, id, slot, true, false, 12));
        var other = new SiloAccess.Slot(7, new StackSample(1, "AQ==", 64), 23, 0, 0);
        WorkshopFixture.await(storage.deposit(access, ref, id, other, true, false, 12));
        WorkshopFixture.await(storage.deposit(access, ref, id, new SiloAccess.Slot(8, wheat, 23, 0, 0), true, false, 12));
        WorkshopFixture.await(storage.withdraw(access, ref, id, wheat, true));
        var joined = new Access(hub, silo, new Membership(hub.instanceId(), UUID.randomUUID()));
        WorkshopFixture.await(storage.withdraw(joined, ref, id, wheat, true));
        var captured = ArgumentCaptor.forClass(WorkshopRequest.class);
        verify(panel.workshop, times(6)).submit(eq(hub), any(), captured.capture(), any());
        var requests = captured.getAllValues();
        assertTrue(requests.stream().allMatch(request -> id.equals(request.opId())));
        assertEquals(requests.getFirst(), requests.get(1));
        assertEquals(5, requests.stream().distinct().count());
    }
}
