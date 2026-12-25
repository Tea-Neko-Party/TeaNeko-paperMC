package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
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
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Membership;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.SiloAccess.Access;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static net.kyori.adventure.text.format.NamedTextColor.GREEN;
import static org.bukkit.event.inventory.ClickType.LEFT;
import static org.bukkit.event.inventory.ClickType.RIGHT;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.HUB;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.SILO;

/**
 * 通过实际菜单动作和同一窗口的重绘入口核对仓前改品、中枢存取、失效选择与数量回执。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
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
        when(workshop.read(hub, NetworkRoutes.KEY, NetworkRoutes.Hub.class, NetworkRoutes.Hub.EMPTY))
                .thenReturn(NetworkRoutes.Hub.EMPTY);
        var items = mock(IFoliaItemRegistry.class);
        when(items.create(SILO, 1)).thenAnswer(call -> ItemStack.of(Material.BARREL));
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
            redraw = call.getArgument(4);
            Function<Runnable, AutoCloseable> subscribe = call.getArgument(3);
            subscription = subscribe.apply(() -> buttons = redraw.apply(player));
            buttons = redraw.apply(player);
            return completedFuture(null);
        });
        var current = mock(FoliaMenuSession.class);
        when(current.id()).thenReturn(actions.session());
        when(menus.replaceForViewer(any(), eq(""), any())).thenAnswer(call -> {
            Function<Player, IFoliaInventoryMenu> factory = call.getArgument(2);
            buttons = factory.apply(player).buttons();
            return completedFuture(current);
        });
        var settings = mock(LogisticsSettings.class);
        var containers = mock(ContainerTarget.class);
        logistics = new LogisticsService(workshop, execution, items, containers, settings,
                mock(FoliaBlockPersistence.class), mock(ILogger.class));
        var plugin = mock(JavaPlugin.class, RETURNS_DEEP_STUBS);
        logistics.initialize(plugin);
        verify(plugin.getServer().getPluginManager()).registerEvents(logistics, plugin);
        panel = new LogisticsDisplay.Services(workshop, settings, logistics, new LogisticsText(directory.toString()),
                items, mock(SiloAccess.class), containers, execution, menus);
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
        when(panel.storage.allowed(access)).thenReturn(true);
        when(panel.settings.stock(silo)).thenReturn(stock);
        var window = new LogisticsPage.Window(panel, entry, ref, null, entry.equals(hub));
        var page = new LogisticsPage(window, next -> new MachinePanel(next).main(), player);
        if (entry.equals(hub)) {
            new SiloPanel(page).stocks(0);
            actions.click(page.buttons, 9, LEFT);
        } else {
            new MachinePanel(page).main();
            buttons = page.buttons;
        }
        return access;
    }

    @Test
    void changeKindRequiresAnotherClickAndConsumesOneFromTheChosenSlot() throws Exception {
        inventory[35] = stacks.stack(Material.PAPER, 5, new HashMap<>());
        var access = open(silo, new SiloStock(wheat, 0, null));
        assertEquals(Set.of(4, 20, 22, 24, 40, 53), buttons.keySet());
        actions.click(buttons, 24, LEFT);
        assertEquals(Set.of(4, 44, 45, 53), buttons.keySet());
        actions.click(buttons, 44, LEFT);
        assertEquals(Set.of(4, 20, 24, 39, 41, 45, 53), buttons.keySet());
        assertEquals(Material.WHEAT, actions.icon(buttons, 20).getType());
        assertEquals(Material.PAPER, actions.icon(buttons, 24).getType());
        verify(panel.storage, never()).deposit(any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyLong());
        when(panel.storage.deposit(eq(access), eq(ref), any(UUID.class), any(), eq(true), eq(true), eq(7L)))
                .thenReturn(completedFuture(new Transfer(UUID.randomUUID(), 1, Transfer.Status.COMMITTED)));
        actions.click(buttons, 39, LEFT);
        var source = ArgumentCaptor.forClass(SiloAccess.Slot.class);
        verify(panel.storage).deposit(eq(access), eq(ref), any(UUID.class), source.capture(),
                eq(true), eq(true), eq(7L));
        assertEquals(35, source.getValue().index());
        assertEquals(5, source.getValue().count());
        assertEquals(Material.PAPER, source.getValue().sample().item(1).getType());
        assertTrue(buttons.containsKey(40));
    }

    @Test
    void storageSlotEventsRefreshOnlyTheOwnersActiveSelectionAndConfirmationPages() throws Exception {
        open(silo, new SiloStock(wheat, 0, null));
        actions.click(buttons, 24, LEFT);
        assertFalse(buttons.containsKey(12));
        var event = mock(PlayerInventorySlotChangeEvent.class);
        inventory[3] = stacks.stack(Material.PAPER, 2, new HashMap<>());
        when(event.getSlot()).thenReturn(3);
        var stranger = mock(Player.class);
        when(stranger.getUniqueId()).thenReturn(UUID.randomUUID());
        when(event.getPlayer()).thenReturn(stranger);
        logistics.onSlotChange(event);
        assertFalse(buttons.containsKey(12));
        when(event.getPlayer()).thenReturn(player);
        when(event.getSlot()).thenReturn(36);
        logistics.onSlotChange(event);
        assertFalse(buttons.containsKey(12));
        when(event.getSlot()).thenReturn(3);
        logistics.onSlotChange(event);
        assertEquals(2, actions.icon(buttons, 12).getAmount());
        actions.click(buttons, 12, LEFT);
        assertTrue(buttons.containsKey(39));
        inventory[3].setAmount(1);
        logistics.onSlotChange(event);
        assertFalse(buttons.containsKey(39));
        actions.click(buttons, 41, LEFT);
        var home = buttons;
        logistics.onSlotChange(event);
        assertSame(home, buttons);
        actions.click(buttons, 24, LEFT);
        var selected = buttons;
        subscription.close();
        inventory[3] = null;
        logistics.onSlotChange(event);
        assertSame(selected, buttons);
        logistics.close();
        logistics.onSlotChange(event);
        assertSame(selected, buttons);
        verify(panel.storage, never()).deposit(any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyLong());
    }

    @Test
    void changeKindLosesConfirmationAfterInventoryOrWarehouseChanges() throws Exception {
        inventory[3] = stacks.stack(Material.PAPER, 2, new HashMap<>());
        open(silo, new SiloStock(wheat, 0, null));
        actions.click(buttons, 24, LEFT);
        actions.click(buttons, 12, LEFT);
        inventory[3].setAmount(1);
        buttons = redraw.apply(player);
        assertFalse(buttons.containsKey(39));
        actions.click(buttons, 45, LEFT);
        actions.click(buttons, 12, RIGHT);
        assertTrue(buttons.containsKey(39));
        when(panel.workshop.revision(silo)).thenReturn(8L);
        buttons = redraw.apply(player);
        assertFalse(buttons.containsKey(39));
        actions.click(buttons, 41, LEFT);
        assertTrue(buttons.containsKey(40));
        verify(panel.storage, never()).deposit(any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyLong());
    }

    @Test
    void remoteDepositReportsWhatMovedAndPreservesChosenMembership() throws Exception {
        inventory[0] = stacks.stack(Material.WHEAT, 7, new HashMap<>());
        var access = open(hub, new SiloStock(wheat, 4093, null));
        assertEquals(Set.of(4, 20, 22, 45, 53), buttons.keySet());
        when(panel.storage.deposit(eq(access), eq(ref), any(UUID.class), any(), eq(false), eq(false), anyLong()))
                .thenReturn(completedFuture(new Transfer(UUID.randomUUID(), 3, Transfer.Status.COMMITTED)));
        actions.click(buttons, 20, LEFT);
        when(panel.settings.stock(silo)).thenReturn(new SiloStock(wheat, 4096, null));
        actions.click(buttons, 9, LEFT);
        verify(player).sendMessage(panel.labels.render("silo.teaneko.deposit.partial",
                Map.of("product", Component.text("WHEAT"), "amount", 3, "remaining", 4)).color(GREEN));
        actions.click(buttons, 20, LEFT);
        assertEquals(Set.of(4, 20, 22, 45, 53), buttons.keySet());
        actions.click(buttons, 45, LEFT);
        assertTrue(buttons.containsKey(9));
    }

    @Test
    void leftWithdrawalReportsActualDeliveryAndOnlyWarnsWhenBackpackIsFull() throws Exception {
        var access = open(hub, new SiloStock(wheat, 96, null));
        when(panel.storage.withdraw(eq(access), eq(ref), any(UUID.class), eq(wheat), eq(false)))
                .thenReturn(completedFuture(new Transfer(UUID.randomUUID(), 6, Transfer.Status.COMMITTED)));
        actions.click(buttons, 22, LEFT);
        var moved = Map.of("product", Component.text("WHEAT"), "amount", 6);
        verify(player).sendMessage(panel.labels.render("silo.teaneko.withdraw.done", moved).color(GREEN));
        Arrays.fill(inventory, stacks.stack(Material.WHEAT, 64, new HashMap<>()));
        actions.click(buttons, 22, LEFT);
        verify(player).sendMessage(panel.labels.render("silo.teaneko.withdraw.partial", moved).color(GREEN));
    }

    @Test
    void rightClickTransfersOneAndRevokedRemoteOrPendingStockCannotBeUsed() throws Exception {
        inventory[0] = stacks.stack(Material.WHEAT, 7, new HashMap<>());
        var access = open(hub, SiloStock.EMPTY);
        var single = completedFuture(new Transfer(UUID.randomUUID(), 1, Transfer.Status.COMMITTED));
        when(panel.storage.deposit(eq(access), eq(ref), any(UUID.class), any(), eq(true), eq(false), anyLong()))
                .thenReturn(single);
        actions.click(buttons, 20, LEFT);
        when(panel.settings.stock(silo)).thenReturn(new SiloStock(wheat, 2, null),
                new SiloStock(wheat, 1, null), new SiloStock(wheat, 0, null));
        actions.click(buttons, 9, RIGHT);
        verify(panel.storage).deposit(eq(access), eq(ref), any(UUID.class), any(), eq(true), eq(false), anyLong());
        when(panel.storage.withdraw(eq(access), eq(ref), any(UUID.class), eq(wheat), eq(true)))
                .thenAnswer(call -> completedFuture(new Transfer(call.getArgument(2), 1, Transfer.Status.COMMITTED)));
        actions.click(buttons, 22, RIGHT);
        actions.click(buttons, 22, RIGHT);
        var ids = ArgumentCaptor.forClass(UUID.class);
        verify(panel.storage, times(2)).withdraw(eq(access), eq(ref), ids.capture(), eq(wheat), eq(true));
        assertNotEquals(ids.getAllValues().getFirst(), ids.getAllValues().getLast());
        when(panel.workshop.pending(silo)).thenReturn(true);
        assertEquals(Set.of(4, 45, 53), redraw.apply(player).keySet());
        when(panel.workshop.pending(silo)).thenReturn(false);
        when(panel.storage.allowed(access)).thenReturn(false);
        assertEquals(Set.of(4, 45, 53), redraw.apply(player).keySet());
        when(panel.workshop.authorized(player, hub)).thenReturn(false);
        assertTrue(redraw.apply(player).isEmpty());
        verify(player).closeInventory();
    }

    @Test
    void retryUsesTheOriginalSlotComponentsAndMembershipWithoutRepricingItsIdentity() throws Exception {
        var storage = new SiloAccess(panel.workshop, panel.execution);
        var access = new Access(hub, silo, new Membership(hub.instanceId(), UUID.randomUUID()));
        var slot = new SiloAccess.Slot(7, wheat, 23);
        var id = UUID.randomUUID();
        when(panel.workshop.submit(eq(hub), any(), any(), any()))
                .thenReturn(completedFuture(new Transfer(id, 0, Transfer.Status.UNCERTAIN)));
        WorkshopFixture.await(storage.deposit(access, ref, id, slot, true, false, 7));
        var reconnected = new FoliaOnlinePlayerRef(ref.uuid(), ref.name(), UUID.randomUUID());
        WorkshopFixture.await(storage.deposit(access, reconnected, id, slot, true, false, 12));
        var other = new SiloAccess.Slot(7, new StackSample(1, "AQ==", 64), 23);
        WorkshopFixture.await(storage.deposit(access, ref, id, other, true, false, 12));
        WorkshopFixture.await(storage.deposit(access, ref, id, new SiloAccess.Slot(8, wheat, 23), true, false, 12));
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
