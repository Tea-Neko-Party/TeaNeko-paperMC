package org.zexnocs.teaneko.mc.core.menu.anvil;

import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.inventory.view.builder.LocationInventoryViewBuilder;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 通过原生库存事件入口验证虚拟物品清理、一次性输入和窗口所有权。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class FoliaAnvilMenuServiceTest {
    private static FoliaMenuTypeFixture.AnvilType anvil;
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final FoliaAnvilMenuService service = new FoliaAnvilMenuService(execution);
    private final Player player = mock(Player.class);
    private final FoliaOnlinePlayerRef reference = new FoliaOnlinePlayerRef(UUID.randomUUID(), "输入者");
    private final ArrayDeque<CompletableFuture<Void>> scheduled = new ArrayDeque<>();
    private final JavaPlugin plugin = mock(JavaPlugin.class);
    private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
    private final AtomicReference<InventoryView> displayed = new AtomicReference<>();
    private final ItemStack icon = mock(ItemStack.class);
    private MockedStatic<ItemStack> itemStacks;
    private LocationInventoryViewBuilder<AnvilView> builder;

    @BeforeAll
    static void initializeNativeMenuRegistry() {
        anvil = FoliaMenuTypeFixture.initialize();
    }

    @BeforeEach
    void initialize() {
        builder = mock(IAnvilBuilder.class);
        anvil.builder(builder);
        when(builder.title(any(Component.class))).thenReturn(builder);
        when(builder.checkReachable(false)).thenReturn(builder);
        when(builder.build(player)).thenAnswer(ignored -> newView());
        when(player.getUniqueId()).thenReturn(reference.uuid());
        displayed.set(mock(InventoryView.class, RETURNS_DEEP_STUBS));
        when(player.getOpenInventory()).thenAnswer(ignored -> displayed.get());
        doAnswer(call -> {
            closeDisplayed();
            displayed.set(call.getArgument(0));
            return null;
        }).when(player).openInventory(any(InventoryView.class));
        doAnswer(ignored -> {
            closeDisplayed();
            displayed.set(mock(InventoryView.class, RETURNS_DEEP_STUBS));
            return null;
        }).when(player).closeInventory();
        when(execution.runForPlayer(eq(reference), any())).thenAnswer(call -> {
            Consumer<Player> action = call.getArgument(1);
            var result = new CompletableFuture<Void>();
            scheduled.add(result);
            tasks.add(() -> {
                try {
                    action.accept(player);
                    result.complete(null);
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                }
            });
            return result;
        });
        when(icon.serializeAsBytes()).thenReturn(new byte[]{1});
        itemStacks = mockStatic(ItemStack.class);
        itemStacks.when(() -> ItemStack.deserializeBytes(any(byte[].class))).thenAnswer(ignored -> newIcon());
        Server server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        service.initialize(plugin);
    }

    @AfterEach
    void release() {
        service.close();
        drain();
        itemStacks.close();
    }

    @Test
    void confirmationCapturesTextOnceAndClearsAllVirtualItems() throws Exception {
        var result = service.open(reference, menu()).toCompletableFuture();
        drain();
        assertFalse(result.isCompletedExceptionally(), () -> result.exceptionNow().toString());
        AnvilView view = assertInstanceOf(AnvilView.class, displayed.get());
        when(view.getRenameText()).thenReturn("输入的名称");
        service.onClick(click(view, ClickType.LEFT, 2));
        service.onClick(click(view, ClickType.RIGHT, 2));
        assertFalse(result.isDone());
        assertEquals(1, tasks.size());
        drain();
        assertEquals("输入的名称", result.get(1, TimeUnit.SECONDS).text());
        assertNull(view.getTopInventory().getItem(0));
        assertNull(view.getTopInventory().getItem(2));
        verify(player, times(1)).closeInventory();
    }

    @Test
    void restartWithdrawsEarlierConfirmationsAndOnlyCleansTheOwnedInventory() throws Exception {
        var first = service.open(reference, menu()).toCompletableFuture();
        drain();
        var old = assertInstanceOf(AnvilView.class, displayed.get());
        when(old.getRenameText()).thenReturn("过期输入");
        service.onClick(click(old, ClickType.LEFT, 2));
        var previous = scheduled.getLast();
        service.close();
        assertTrue(previous.isCancelled());
        assertTrue(first.isCompletedExceptionally());
        assertFalse(scheduled.getLast().isCancelled());
        service.initialize(plugin);
        var active = service.open(reference, menu()).toCompletableFuture();
        drain();
        assertNull(old.getTopInventory().getItem(0));
        var current = assertInstanceOf(AnvilView.class, displayed.get());
        assertNotSame(old, current);
        assertFalse(active.isDone());
        when(current.getRenameText()).thenReturn("当前输入");
        service.onClick(click(current, ClickType.LEFT, 2));
        drain();
        assertEquals("当前输入", active.get(1, TimeUnit.SECONDS).text());
    }

    @Test
    void replacementCancelsTheEarlierOpenBeforeItCanBuildAnInventory() {
        var first = service.open(reference, menu()).toCompletableFuture();
        var second = service.open(reference, menu()).toCompletableFuture();
        assertTrue(scheduled.getFirst().isCancelled());
        drain();
        verify(builder).build(player);
        assertTrue(first.isCompletedExceptionally());
        assertFalse(second.isDone());
    }

    @Test
    void transferAndDragCannotMoveVirtualOrPlayerItems() {
        var result = service.open(reference, menu()).toCompletableFuture();
        drain();
        AnvilView view = assertInstanceOf(AnvilView.class, displayed.get());
        for (ClickType type : List.of(ClickType.SHIFT_LEFT, ClickType.NUMBER_KEY, ClickType.DOUBLE_CLICK,
                ClickType.SWAP_OFFHAND, ClickType.DROP, ClickType.CONTROL_DROP)) {
            var click = click(view, type, 2);
            service.onClick(click);
            verify(click).setCancelled(true);
        }
        var playerInventory = click(view, ClickType.LEFT, 10);
        service.onClick(playerInventory);
        verify(playerInventory).setCancelled(true);
        var drag = mock(InventoryDragEvent.class);
        var top = view.getTopInventory();
        when(drag.getView()).thenReturn(view);
        when(drag.getInventory()).thenReturn(top);
        when(drag.getWhoClicked()).thenReturn(player);
        service.onDrag(drag);
        verify(drag).setCancelled(true);
        assertFalse(result.isDone());
        assertTrue(tasks.isEmpty());
    }

    @Test
    void closeAndQuitClearVirtualInputBeforeItCanBeReturned() {
        var closed = service.open(reference, menu()).toCompletableFuture();
        drain();
        AnvilView view = assertInstanceOf(AnvilView.class, displayed.get());
        closeDisplayed();
        assertTrue(closed.isCompletedExceptionally());
        assertNull(view.getTopInventory().getItem(0));
        var quit = service.open(reference, menu()).toCompletableFuture();
        drain();
        AnvilView next = assertInstanceOf(AnvilView.class, displayed.get());
        var event = mock(PlayerQuitEvent.class);
        when(event.getPlayer()).thenReturn(player);
        service.onQuit(event);
        assertTrue(quit.isCompletedExceptionally());
        assertNull(next.getTopInventory().getItem(0));
    }

    @Test
    void failedReplacementKeepsTheOldWindowProtectedAndCancellable() throws Exception {
        var previous = service.open(reference, menu()).toCompletableFuture();
        drain();
        AnvilView old = assertInstanceOf(AnvilView.class, displayed.get());
        when(builder.build(player)).thenThrow(new IllegalStateException("原生窗口创建失败。"));
        var failed = service.open(reference, menu()).toCompletableFuture();
        drain();
        assertTrue(previous.isCompletedExceptionally());
        assertTrue(failed.isCompletedExceptionally());
        assertSame(old, displayed.get());
        var click = click(old, ClickType.LEFT, 2);
        service.onClick(click);
        verify(click).setCancelled(true);
        assertTrue(tasks.isEmpty());
        var cancellation = service.cancel(reference).toCompletableFuture();
        drain();
        cancellation.get(1, TimeUnit.SECONDS);
        assertNull(old.getTopInventory().getItem(0));
    }

    @Test
    void inputChangesRefreshTheConfirmationWithoutExperienceCost() {
        service.open(reference, menu());
        drain();
        AnvilView view = assertInstanceOf(AnvilView.class, displayed.get());
        var event = mock(PrepareAnvilEvent.class);
        var top = view.getTopInventory();
        when(event.getInventory()).thenReturn(top);
        when(event.getView()).thenReturn(view);
        service.onPrepare(event);
        verify(event).setResult(any(ItemStack.class));
        verify(view, atLeastOnce()).setRepairCost(0);
        verify(view, atLeastOnce()).setRepairItemCountCost(0);
    }

    private FoliaAnvilMenu menu() {
        return new FoliaAnvilMenu(Component.text("输入"), icon, "初始名称", icon);
    }

    private AnvilView newView() {
        AnvilView view = mock(AnvilView.class);
        AnvilInventory inventory = mock(AnvilInventory.class);
        var contents = new HashMap<Integer, ItemStack>();
        when(view.getTopInventory()).thenReturn(inventory);
        when(view.getPlayer()).thenReturn(player);
        when(view.getRenameText()).thenReturn("初始名称");
        when(inventory.getItem(anyInt())).thenAnswer(call -> contents.get(call.<Integer>getArgument(0)));
        doAnswer(call -> {
            contents.put(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(inventory).setItem(anyInt(), any());
        doAnswer(ignored -> {
            contents.clear();
            return null;
        }).when(inventory).clear();
        return view;
    }

    private ItemStack newIcon() {
        ItemStack stack = mock(ItemStack.class);
        PersistentDataContainer data = mock(PersistentDataContainer.class);
        var token = new AtomicReference<String>();
        when(stack.getPersistentDataContainer()).thenReturn(data);
        when(data.get(any(NamespacedKey.class), eq(PersistentDataType.STRING))).thenAnswer(ignored -> token.get());
        doAnswer(call -> {
            token.set(call.getArgument(2));
            return null;
        }).when(data).set(any(NamespacedKey.class), eq(PersistentDataType.STRING), anyString());
        when(stack.editPersistentDataContainer(any())).thenAnswer(call -> {
            Consumer<PersistentDataContainer> edit = call.getArgument(0);
            edit.accept(data);
            return true;
        });
        return stack;
    }

    private InventoryClickEvent click(AnvilView view, ClickType type, int rawSlot) {
        InventoryClickEvent event = mock(InventoryClickEvent.class);
        when(event.getView()).thenReturn(view);
        when(event.getWhoClicked()).thenReturn(player);
        when(event.getClick()).thenReturn(type);
        when(event.getRawSlot()).thenReturn(rawSlot);
        return event;
    }

    private void closeDisplayed() {
        var event = mock(InventoryCloseEvent.class);
        var top = displayed.get().getTopInventory();
        when(event.getInventory()).thenReturn(top);
        when(event.getPlayer()).thenReturn(player);
        service.onClosed(event);
    }

    private void drain() {
        while (!tasks.isEmpty()) {
            tasks.removeFirst().run();
        }
    }

    /**
     * 保留构建器类型参数，避免测试使用原始类型或未经检查的转换。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private interface IAnvilBuilder extends LocationInventoryViewBuilder<AnvilView> {
    }

}
