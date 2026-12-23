package org.zexnocs.teaneko.mc.core.menu;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 通过菜单打开、库存事件与受控 Entity 回调验证会话隔离和异步操作生命周期。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class FoliaMenuServiceTest {
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final FoliaMenuService menus = new FoliaMenuService(execution);
    private final Player player = mock(Player.class);
    private final FoliaOnlinePlayerRef reference = new FoliaOnlinePlayerRef(UUID.randomUUID(), "玩家");
    private final AtomicReference<Inventory> displayed = new AtomicReference<>(mock(Inventory.class));
    private final List<CompletableFuture<?>> scheduled = new ArrayList<>();
    private final JavaPlugin plugin = mock(JavaPlugin.class);
    private final ArrayDeque<Runnable> entityTasks = new ArrayDeque<>();
    private final ItemStack icon = mock(ItemStack.class);
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<ItemStack> itemStacks;

    /** 原生容器类型读取注册表，须在静态 Bukkit 夹具生效前完成初始化。 */
    @BeforeAll
    static void initializeNativeMenus() {
        FoliaMenuTypeFixture.initialize();
    }

    @BeforeEach
    void prepare() {
        when(player.getUniqueId()).thenReturn(reference.uuid());
        var view = mock(InventoryView.class);
        when(view.getTopInventory()).thenAnswer(ignored -> displayed.get());
        when(player.getOpenInventory()).thenReturn(view);
        when(player.openInventory(any(Inventory.class))).thenAnswer(call -> {
            displayed.set(call.getArgument(0));
            return view;
        });
        doAnswer(call -> {
            var event = mock(InventoryCloseEvent.class);
            when(event.getInventory()).thenReturn(displayed.get());
            when(event.getPlayer()).thenReturn(player);
            menus.onClosed(event);
            displayed.set(mock(Inventory.class));
            return null;
        }).when(player).closeInventory();
        when(execution.runForPlayer(eq(reference), any())).thenAnswer(call -> {
            Consumer<Player> action = call.getArgument(1);
            var result = new CompletableFuture<Void>();
            scheduled.add(result);
            entityTasks.add(() -> {
                try {
                    action.accept(player);
                    result.complete(null);
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                }
            });
            return result;
        });
        when(execution.supplyForPlayer(eq(reference), any())).thenAnswer(call -> {
            Function<Player, ?> action = call.getArgument(1);
            var result = new CompletableFuture<Object>();
            scheduled.add(result);
            entityTasks.add(() -> {
                try {
                    result.complete(action.apply(player));
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                }
            });
            return result;
        });
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), anyInt(), any(Component.class)))
                .thenAnswer(call -> {
                    var inventory = mock(Inventory.class);
                    when(inventory.getHolder(false)).thenReturn(call.getArgument(0));
                    when(inventory.getSize()).thenReturn(call.getArgument(1));
                    return inventory;
                });
        when(icon.serializeAsBytes()).thenReturn(new byte[]{1, 2, 3});
        itemStacks = mockStatic(ItemStack.class);
        itemStacks.when(() -> ItemStack.deserializeBytes(any(byte[].class)))
                .thenAnswer(call -> mock(ItemStack.class));
        var server = mock(Server.class);
        var manager = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(server.getPluginManager()).thenReturn(manager);
        menus.initialize(plugin);
        verify(manager).registerEvents(menus, plugin);
    }

    @AfterEach
    void release() {
        menus.close();
        drain();
        itemStacks.close();
        bukkit.close();
    }

    @Test
    void shutdownNotificationDoesNotHoldTheAdmissionLock() throws Exception {
        var menu = new FoliaMenu(Component.text("窗口"), 1, Map.of());
        var opening = menus.openSession(reference, menu);
        drain();
        var handle = opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var callback = handle.closed().thenApply(ignored -> {
                try {
                    return executor.submit(() -> menus.open(reference, menu)
                            .toCompletableFuture().isCompletedExceptionally()).get(2, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new AssertionError("关闭回调阻塞了另一请求的拒绝路径。", failure);
                }
            });
            menus.close();
            assertTrue(callback.toCompletableFuture().get(1, TimeUnit.SECONDS));
        }
    }

    @Test
    void shutdownFromListenerRegistrationCannotReactivateTheMenu() {
        menus.close();
        var plugin = mock(JavaPlugin.class, RETURNS_DEEP_STUBS);
        var manager = plugin.getServer().getPluginManager();
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        doAnswer(ignored -> {
            menus.close();
            return null;
        }).doNothing().when(manager).registerEvents(menus, plugin);
        assertThrows(IllegalStateException.class, () -> menus.initialize(plugin));
        assertTrue(menus.open(reference, new FoliaMenu(Component.text("已关闭"), 1, Map.of()))
                .toCompletableFuture().isCompletedExceptionally());
        menus.initialize(plugin);
        verify(manager, times(2)).registerEvents(menus, plugin);
    }

    @Test
    void cancelsEveryTransferAndSerializesButtonActions() throws Exception {
        List<FoliaMenuClick> clicks = new ArrayList<>();
        var business = new CompletableFuture<Void>();
        var menu = new FoliaMenu(Component.text("菜单"), 1, Map.of(0, new FoliaMenuButton(icon, click -> {
            clicks.add(click);
            return business;
        })));
        var opened = menus.open(reference, menu).toCompletableFuture();
        assertFalse(opened.isDone());
        drain();
        opened.get(1, TimeUnit.SECONDS);
        Inventory inventory = displayed.get();
        for (ClickType type : List.of(ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT, ClickType.NUMBER_KEY,
                ClickType.DOUBLE_CLICK, ClickType.SWAP_OFFHAND, ClickType.DROP, ClickType.CONTROL_DROP)) {
            var event = click(inventory, type, 0);
            menus.onClick(event);
            verify(event).setCancelled(true);
        }
        var drag = mock(InventoryDragEvent.class);
        var dragView = mock(InventoryView.class);
        when(dragView.getTopInventory()).thenReturn(inventory);
        when(drag.getView()).thenReturn(dragView);
        menus.onDrag(drag);
        verify(drag).setCancelled(true);
        assertTrue(clicks.isEmpty());
        menus.onClick(click(inventory, ClickType.LEFT, 0));
        menus.onClick(click(inventory, ClickType.RIGHT, 0));
        assertTrue(clicks.isEmpty());
        drain();
        assertEquals(1, clicks.size());
        assertEquals(reference, clicks.getFirst().player());
        assertEquals(ClickType.LEFT, clicks.getFirst().click());
        menus.onClick(click(inventory, ClickType.RIGHT, 0));
        assertTrue(entityTasks.isEmpty());
        business.complete(null);
        drain();
        menus.onClick(click(inventory, ClickType.RIGHT, 0));
        drain();
        assertEquals(2, clicks.size());
    }

    @Test
    void replacedSessionAndForeignInventoriesCannotAffectNewMenu() throws Exception {
        var firstAction = new CompletableFuture<Void>();
        var menu = new FoliaMenu(Component.text("同名菜单"), 1,
                Map.of(0, new FoliaMenuButton(icon, ignored -> firstAction)));
        menus.open(reference, menu);
        drain();
        Inventory first = displayed.get();
        menus.onClick(click(first, ClickType.LEFT, 0));
        drain();
        var replacement = menus.open(reference, menu);
        drain();
        replacement.toCompletableFuture().get(1, TimeUnit.SECONDS);
        Inventory second = displayed.get();
        assertNotSame(first, second);
        var closed = mock(InventoryCloseEvent.class);
        when(closed.getPlayer()).thenReturn(player);
        when(closed.getInventory()).thenReturn(first);
        menus.onClosed(closed);
        assertEquals(0, firstAction.getNumberOfDependents(), "已替换的窗口不应继续观察扩展持有的阶段。");
        assertTrue(firstAction.completeExceptionally(new IllegalStateException("旧操作失败")));
        drain();
        verify(player, never()).sendMessage(anyString());
        assertSame(second, displayed.get());
        var foreignClick = click(mock(Inventory.class), ClickType.LEFT, 0);
        menus.onClick(foreignClick);
        verify(foreignClick, never()).setCancelled(anyBoolean());
        var completion = menus.close(reference);
        drain();
        completion.toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(player).closeInventory();
    }

    @Test
    void closeAllProtectsClosingViewsAndRejectsNewOpens() throws Exception {
        var menu = new FoliaMenu(Component.text("菜单"), 1, Map.of(0, new FoliaMenuButton(icon)));
        menus.open(reference, menu);
        drain();
        var closing = menus.closeAll().toCompletableFuture();
        assertFalse(closing.isDone());
        var event = click(displayed.get(), ClickType.LEFT, 0);
        menus.onClick(event);
        verify(event).setCancelled(true);
        assertThrows(ExecutionException.class,
                () -> menus.open(reference, menu).toCompletableFuture().get(1, TimeUnit.SECONDS));
        drain();
        closing.get(1, TimeUnit.SECONDS);
        menus.close();
        menus.close();
        verify(player, times(1)).closeInventory();
    }

    @Test
    void quittingBeforeDeferredOpenEndsTheObservableRequest() {
        var menu = new FoliaMenu(Component.text("菜单"), 1, Map.of());
        var request = menus.open(reference, menu).toCompletableFuture();
        var quit = mock(PlayerQuitEvent.class);
        when(quit.getPlayer()).thenReturn(player);
        menus.onQuit(quit);
        assertTrue(request.isCompletedExceptionally());
        assertTrue(scheduled.getFirst().isCancelled());
        drain();
        verify(player, never()).openInventory(any(Inventory.class));
    }

    @Test
    void replacementDuringOpenRetiresOnlyTheObsoleteWindow() throws Exception {
        var menu = new FoliaMenu(Component.text("菜单"), 1, Map.of());
        var replacement = new AtomicReference<CompletableFuture<Void>>();
        var originalView = player.getOpenInventory();
        when(player.openInventory(any(Inventory.class))).thenAnswer(call -> {
            displayed.set(call.getArgument(0));
            if (replacement.get() == null) {
                replacement.set(menus.open(reference, menu).toCompletableFuture());
            }
            return originalView;
        });
        var original = menus.open(reference, menu).toCompletableFuture();
        drain();
        assertTrue(original.isCompletedExceptionally());
        replacement.get().get(1, TimeUnit.SECONDS);
        verify(player, times(1)).closeInventory();
        var closing = menus.close(reference).toCompletableFuture();
        drain();
        closing.get(1, TimeUnit.SECONDS);
        verify(player, times(2)).closeInventory();
    }

    @Test
    void closeAllWaitsForTheDisplayedMenuWhenItsReplacementHasNotOpened() throws Exception {
        var menu = new FoliaMenu(Component.text("菜单"), 1, Map.of(0, new FoliaMenuButton(icon)));
        menus.open(reference, menu);
        drain();
        Inventory oldWindow = displayed.get();
        var replacement = menus.open(reference, menu).toCompletableFuture();
        var firstClose = menus.closeAll().toCompletableFuture();
        var repeatedClose = menus.closeAll().toCompletableFuture();
        assertTrue(replacement.isCompletedExceptionally());
        assertFalse(firstClose.isDone());
        assertFalse(repeatedClose.isDone());
        var event = click(oldWindow, ClickType.LEFT, 0);
        menus.onClick(event);
        verify(event).setCancelled(true);
        // 先推进已取消的新窗口请求，旧窗口尚未关闭时排空阶段仍须等待。
        entityTasks.remove().run();
        assertSame(oldWindow, displayed.get());
        assertFalse(firstClose.isDone());
        assertFalse(repeatedClose.isDone());
        drain();
        firstClose.get(1, TimeUnit.SECONDS);
        repeatedClose.get(1, TimeUnit.SECONDS);
        assertNotSame(oldWindow, displayed.get());
        verify(player, times(1)).closeInventory();
        menus.close();
        drain();
        verify(player, times(1)).closeInventory();
    }

    @Test
    void cancelledReplacementLeavesTheDisplayedMenuOwnedUntilPlayerClose() throws Exception {
        var menu = new FoliaMenu(Component.text("菜单"), 1, Map.of());
        menus.open(reference, menu);
        drain();
        Inventory oldWindow = displayed.get();
        when(player.openInventory(any(Inventory.class))).thenReturn(null);
        var cancelled = menus.open(reference, menu).toCompletableFuture();
        drain();
        assertTrue(cancelled.isCompletedExceptionally());
        assertSame(oldWindow, displayed.get());
        var firstClose = menus.close(reference).toCompletableFuture();
        var repeatedClose = menus.close(reference).toCompletableFuture();
        assertFalse(firstClose.isDone());
        assertFalse(repeatedClose.isDone());
        drain();
        firstClose.get(1, TimeUnit.SECONDS);
        repeatedClose.get(1, TimeUnit.SECONDS);
        assertNotSame(oldWindow, displayed.get());
        verify(player, times(1)).closeInventory();
    }

    @Test
    void iconFailureDoesNotAbandonThePreviousDisplayedMenu() throws Exception {
        var menu = new FoliaMenu(Component.text("菜单"), 1, Map.of(0, new FoliaMenuButton(icon)));
        menus.open(reference, menu);
        drain();
        Inventory oldWindow = displayed.get();
        itemStacks.when(() -> ItemStack.deserializeBytes(any(byte[].class)))
                .thenThrow(new IllegalArgumentException("图标数据损坏。"));
        var failed = menus.open(reference, menu).toCompletableFuture();
        drain();
        assertTrue(failed.isCompletedExceptionally());
        assertSame(oldWindow, displayed.get());
        var closed = menus.closeAll().toCompletableFuture();
        assertFalse(closed.isDone());
        drain();
        closed.get(1, TimeUnit.SECONDS);
        assertNotSame(oldWindow, displayed.get());
        verify(player, times(1)).closeInventory();
    }

    @Test
    void failedCloseKeepsTheWindowProtectedUntilAnExplicitRetrySucceeds() throws Exception {
        var menu = new FoliaMenu(Component.text("菜单"), 1, Map.of(0, new FoliaMenuButton(icon)));
        menus.open(reference, menu);
        drain();
        Inventory ownedWindow = displayed.get();
        doThrow(new IllegalStateException("暂时无法提交实体任务。"))
                .doReturn(CompletableFuture.failedFuture(new IllegalStateException("实体任务执行失败。")))
                .doAnswer(call -> {
                    Consumer<Player> action = call.getArgument(1);
                    var result = new CompletableFuture<Void>();
                    scheduled.add(result);
            entityTasks.add(() -> {
                        action.accept(player);
                        result.complete(null);
                    });
                    return result;
                }).when(execution).runForPlayer(eq(reference), any());
        var failed = menus.closeAll().toCompletableFuture();
        assertThrows(ExecutionException.class, () -> failed.get(1, TimeUnit.SECONDS));
        assertSame(ownedWindow, displayed.get());
        var event = click(ownedWindow, ClickType.LEFT, 0);
        menus.onClick(event);
        verify(event).setCancelled(true);
        assertTrue(entityTasks.isEmpty());
        var failedStage = menus.close(reference).toCompletableFuture();
        assertThrows(ExecutionException.class, () -> failedStage.get(1, TimeUnit.SECONDS));
        assertSame(ownedWindow, displayed.get());
        var retry = menus.closeAll().toCompletableFuture();
        var repeated = menus.close(reference).toCompletableFuture();
        assertFalse(retry.isDone());
        assertFalse(repeated.isDone());
        drain();
        retry.get(1, TimeUnit.SECONDS);
        repeated.get(1, TimeUnit.SECONDS);
        assertNotSame(ownedWindow, displayed.get());
        verify(player, times(1)).closeInventory();
    }

    private InventoryClickEvent click(Inventory inventory, ClickType type, int rawSlot) {
        var event = mock(InventoryClickEvent.class);
        var view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(inventory);
        when(event.getView()).thenReturn(view);
        when(event.getWhoClicked()).thenReturn(player);
        when(event.getClick()).thenReturn(type);
        when(event.getRawSlot()).thenReturn(rawSlot);
        return event;
    }

    @Test
    void replacingATemplateWithdrawsTheOwnedWriteButNotTheNewWindow() throws Exception {
        var write = new CompletableFuture<Void>();
        var template = new FoliaMenu(Component.text("窗口"), Map.of(0, new FoliaMenuButton(icon)));
        var builder = new FoliaMenuBuilder(template);
        assertThrows(IllegalArgumentException.class, () -> builder.ownedAction(1, ignored -> write));
        var menu = builder.ownedAction(0, ignored -> write).icon(0, ignored -> icon).build();
        try {
            menus.open(reference, menu);
            drain();
            menus.onClick(click(displayed.get(), ClickType.LEFT, 0));
            drain();
            assertFalse(write.isDone());
            var replacement = menus.open(reference, template).toCompletableFuture();
            assertTrue(write.isCancelled());
            drain();
            replacement.get(1, TimeUnit.SECONDS);
            verify(player, never()).sendMessage(anyString());
        } finally {
            write.cancel(false);
        }
    }

    @Test
    void aSessionOwnedButtonWithdrawsItsOperationEvenIfTheActionClosesTheMenuBeforeReturning() {
        var write = new CompletableFuture<Void>();
        var button = new FoliaMenuButton(icon).withOwnedAction(ignored -> {
            menus.close(reference);
            return write;
        }).withIcon(ignored -> icon);
        try {
            menus.open(reference, new FoliaMenu(Component.text("窗口"), Map.of(0, button)));
            drain();
            menus.onClick(click(displayed.get(), ClickType.LEFT, 0));
            drain();
            assertTrue(write.isCancelled());
            verify(player).closeInventory();
            verify(player, never()).sendMessage(anyString());
        } finally {
            write.cancel(false);
        }
    }

    @Test
    void restartWithdrawsPendingUpdatesAndClicksButStillClosesTheOldWindow() throws Exception {
        var menu = new FoliaMenu(Component.text("窗口"), Map.of(0, new FoliaMenuButton(icon)));
        var opening = menus.openSession(reference, menu).toCompletableFuture();
        drain();
        var old = opening.get(1, TimeUnit.SECONDS);
        var previous = displayed.get();
        menus.onClick(click(previous, ClickType.LEFT, 0));
        var clickTask = scheduled.getLast();
        var update = old.update(Map.of()).toCompletableFuture();
        menus.close();
        assertTrue(clickTask.isCancelled());
        assertTrue(update.isCompletedExceptionally());
        assertFalse(scheduled.getLast().isCancelled(), "实际关闭窗口的任务仍须执行。");
        menus.initialize(plugin);
        var next = menus.open(reference, menu).toCompletableFuture();
        drain();
        next.get(1, TimeUnit.SECONDS);
        assertNotSame(previous, displayed.get());
        verify(previous, never()).setContents(any(ItemStack[].class));
        verify(player).closeInventory();
    }

    @Test
    void reactiveUpdateChangesActionsAndRejectsQueuedOldLayoutClicks() throws Exception {
        var actions = new ArrayList<String>();
        var opening = menus.openSession(reference, new FoliaMenu(Component.text("菜单"), 1,
                Map.of(0, new FoliaMenuButton(icon, click -> {
                    actions.add("旧布局");
                    return CompletableFuture.completedFuture(null);
                })))).toCompletableFuture();
        drain();
        FoliaMenuSession session = opening.get(1, TimeUnit.SECONDS);
        Inventory inventory = displayed.get();
        var updated = session.update(Map.of(0, new FoliaMenuButton(icon, click -> {
            actions.add("新布局");
            return CompletableFuture.completedFuture(null);
        }))).toCompletableFuture();
        menus.onClick(click(inventory, ClickType.LEFT, 0));
        drain();
        updated.get(1, TimeUnit.SECONDS);
        assertTrue(actions.isEmpty());
        assertSame(inventory, displayed.get());
        verify(inventory).setContents(any(ItemStack[].class));
        menus.onClick(click(inventory, ClickType.LEFT, 0));
        drain();
        assertEquals(List.of("新布局"), actions);
    }

    @Test
    void oldHandleCannotUpdateCloseOrReplaceTheNewWindow() throws Exception {
        var menu = new FoliaMenu(Component.text("默认六行"), Map.of());
        assertEquals(54, menu.size());
        var first = menus.openSession(reference, menu).toCompletableFuture();
        drain();
        FoliaMenuSession old = first.get(1, TimeUnit.SECONDS);
        var second = menus.openSession(reference, menu).toCompletableFuture();
        drain();
        second.get(1, TimeUnit.SECONDS);
        Inventory current = displayed.get();
        var update = old.update(Map.of()).toCompletableFuture();
        var replacement = old.replace(menu).toCompletableFuture();
        var close = old.close().toCompletableFuture();
        drain();
        assertThrows(CancellationException.class, () -> update.get(1, TimeUnit.SECONDS));
        assertThrows(ExecutionException.class, () -> replacement.get(1, TimeUnit.SECONDS));
        close.get(1, TimeUnit.SECONDS);
        assertSame(current, displayed.get());
    }

    @Test
    void invalidReactiveIconsLeaveTheExistingActionUsable() throws Exception {
        var actions = new ArrayList<Integer>();
        var opening = menus.openSession(reference, new FoliaMenu(Component.text("菜单"), 1,
                Map.of(0, new FoliaMenuButton(icon, click -> {
                    actions.add(click.slot());
                    return CompletableFuture.completedFuture(null);
                })))).toCompletableFuture();
        drain();
        var session = opening.get(1, TimeUnit.SECONDS);
        var update = session.update(Map.of(9, new FoliaMenuButton(icon))).toCompletableFuture();
        drain();
        assertThrows(ExecutionException.class, () -> update.get(1, TimeUnit.SECONDS));
        menus.onClick(click(displayed.get(), ClickType.LEFT, 0));
        drain();
        assertEquals(List.of(0), actions);
    }

    @Test
    void nativeContainerLayoutReusesTheSameProtectedButtonSession() throws Exception {
        InventoryType type = InventoryType.HOPPER;
        bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(type),
                any(Component.class))).thenAnswer(call -> {
            var inventory = mock(Inventory.class);
            when(inventory.getHolder(false)).thenReturn(call.getArgument(0));
            when(inventory.getSize()).thenReturn(5);
            return inventory;
        });
        var actions = new ArrayList<Integer>();
        var opening = menus.open(reference, new FoliaContainerMenu(Component.text("选择"), type,
                Map.of(4, new FoliaMenuButton(icon, click -> {
                    actions.add(click.slot());
                    return CompletableFuture.completedFuture(null);
                })))).toCompletableFuture();
        drain();
        opening.get(1, TimeUnit.SECONDS);
        var click = click(displayed.get(), ClickType.LEFT, 4);
        menus.onClick(click);
        drain();
        verify(click).setCancelled(true);
        assertEquals(List.of(4), actions);
    }

    /** 在有界步数内执行已排队的实体回调。 */
    private void drain() {
        int limit = 30;
        while (!entityTasks.isEmpty()) {
            assertTrue(limit-- > 0, "菜单测试出现了无界调度。");
            entityTasks.remove().run();
        }
    }
}
