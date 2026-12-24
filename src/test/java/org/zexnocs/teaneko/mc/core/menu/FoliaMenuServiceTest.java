package org.zexnocs.teaneko.mc.core.menu;

import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.packs.ResourcePack;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.framework.pair.IndependentPair;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IClassScanner;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredient;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaProcessingRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeProvider;
import org.zexnocs.teaneko.mc.feature.itembrowser.FoliaItemBrowser;
import org.zexnocs.teaneko.mc.feature.itembrowser.FoliaModelTutorial;
import org.zexnocs.teaneko.mc.feature.mainmenu.FoliaMainMenuService;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuLinks;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture.catalog;

/**
 * 通过菜单打开、库存事件与受控 Entity 回调验证会话隔离和异步操作生命周期。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.0.0
 * @version MC-1.7.0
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
    void loadedPackIsCheckedForTheCurrentConnectionAndAnOldServerPackFallsBack() {
        var other = mock(Player.class);
        when(player.hasResourcePack()).thenReturn(true);
        assertTrue(menus.hasMenuResources(player));
        assertFalse(menus.hasMenuResources(other));

        var pack = mock(ResourcePack.class);
        bukkit.when(Bukkit::getServerResourcePack).thenReturn(pack);
        when(pack.getHash()).thenReturn("0".repeat(40), FoliaItemModelUtils.readPackDigest().toUpperCase(Locale.ROOT));
        menus.close();
        assertFalse(menus.hasMenuResources(player));
        menus.initialize(plugin);
        assertFalse(menus.hasMenuResources(player));

        menus.close();
        menus.initialize(plugin);
        assertTrue(menus.hasMenuResources(player));
        when(player.hasResourcePack()).thenReturn(false);
        assertFalse(menus.hasMenuResources(player));
        verify(pack, times(2)).getHash();
    }

    @ParameterizedTest
    @CsvSource({
            "0,0,-1,-1", "1,1,-1,-1", "10,0,1,-1", "64,4,6,-1", "65,5,6,-1", "99,9,9,-1",
            "100,0,0,1", "101,1,0,1", "127,7,2,1", "200,0,0,2", "999,9,9,9"
    })
    void numberedIconsExposeOnlySignificantDigits(int value, float units, float tens, float hundreds) {
        preserveMenuIcons();
        var key = new NamespacedKey("icons", "shared/test");
        var button = FoliaMenuButton.numbered(key, Material.DIAMOND, true, value, Component.text(value), List.of());
        var icon = button.createIcon();
        assertEquals(Material.PAPER, icon.getType());
        assertEquals(1, icon.getAmount());
        assertEquals(new NamespacedKey("icons", "menu/shared/test/number"), icon.getItemMeta().getItemModel());
        assertEquals(List.of(units, tens, hundreds), icon.getItemMeta().getCustomModelDataComponent().getFloats());
    }

    @Test
    void numberedButtonsKeepActionsAndSnapshotsWhenUpdatedToFewerDigits() throws Exception {
        preserveMenuIcons();
        var key = new NamespacedKey("icons", "counter");
        var original = FoliaMenuButton.numbered(key, Material.CLOCK, true, 200, Component.text(200), List.of());
        var shortValue = FoliaMenuButton.numbered(key, Material.CLOCK, true, 1, Component.text(1), List.of());
        var pressed = new ArrayList<Integer>();
        var action = original.withPlayerAction((click, viewer) -> pressed.add(click.slot()));
        var changed = action.withIcon(ignored -> shortValue.createIcon());
        var shown = changed.createIcon();
        assertEquals(List.of(1f, -1f, -1f), shown.getItemMeta().getCustomModelDataComponent().getFloats());
        assertEquals(List.of(0f, 0f, 2f), original.createIcon().getItemMeta().getCustomModelDataComponent().getFloats());
        new FoliaMenuActionFixture(player, reference, UUID.randomUUID()).click(Map.of(4, changed), 4, ClickType.LEFT);
        assertEquals(List.of(4), pressed);
        for (var value : List.of(-1, 1000)) {
            for (boolean loaded : List.of(true, false)) {
                assertThrows(IllegalArgumentException.class, () -> FoliaMenuButton.numbered(
                        key, Material.CLOCK, loaded, value, Component.text(value), List.of()));
            }
        }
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

    @Test
    void pagesReserveNavigationAndOnlyRenderTheRequestedSlice() {
        itemStacks.when(() -> ItemStack.of(any(Material.class))).thenReturn(icon);
        when(icon.editMeta(any())).thenReturn(true);
        var rendered = new ArrayList<Integer>();
        var source = new ArrayList<>(IntStream.range(0, 10).boxed().toList());
        var pages = new FoliaPagedMenu<>(menus, 2, Component.text("目录"), source, (entry, page) -> {
            rendered.add(entry);
            return new FoliaMenuButton(icon);
        }, null);
        source.clear();
        assertEquals(9, pages.pageSize());
        assertEquals(2, pages.pageCount());
        assertThrows(IllegalArgumentException.class, () -> pages.page(0));
        assertThrows(IllegalArgumentException.class, () -> pages.page(3));
        assertTrue(rendered.isEmpty());
        assertEquals(Set.of(0, 9, 13), pages.page(2).keySet());
        assertEquals(List.of(9), rendered);
        assertEquals(Set.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 13, 17), pages.page(1).keySet());
        assertEquals(List.of(9, 0, 1, 2, 3, 4, 5, 6, 7, 8), rendered);

        var empty = new FoliaPagedMenu<>(menus, 2, pages.label(), List.of(), (entry, page) -> {
            throw new AssertionError("空目录不应调用条目工厂。");
        }, new FoliaMenuButton(icon));
        assertEquals(1, empty.pageCount());
        assertEquals(Set.of(4, 11, 13), empty.page(1).keySet());
    }

    @Test
    void itemBrowserNavigatesBothLevelsReturnsToTheSourcePageAndRevokesAccess() throws Exception {
        var keys = IntStream.range(0, 46).mapToObj(index -> new NamespacedKey("test", "entry_" + (index + 100)))
                .toList();
        Map<NamespacedKey, String> categories = new HashMap<>();
        for (int index = keys.size() - 1; index >= 0; index--) {
            categories.put(keys.get(index), "分类" + Math.min(144, index + 100));
        }
        var items = mock(IFoliaItemRegistry.class);
        when(items.modelCategories()).thenReturn(categories);
        var rendered = new ArrayList<NamespacedKey>();
        when(items.create(any(), eq(1))).thenAnswer(call -> {
            rendered.add(call.getArgument(0));
            return icon;
        });
        var classes = mock(IClassScanner.class);
        itemStacks.when(() -> ItemStack.of(any(Material.class))).thenReturn(icon);
        when(icon.editMeta(any())).thenReturn(true);
        when(icon.clone()).thenReturn(icon);
        when(player.hasPermission(FoliaItemBrowser.PERMISSION)).thenReturn(true);
        var browser = new FoliaItemBrowser(items, classes, menus, mock(FoliaRecipeService.class));
        try {
            browser.initialize(plugin);
            var opening = browser.open(reference);
            drain();
            opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
            var window = displayed.get();
            assertTrue(rendered.isEmpty());
            itemStacks.verify(() -> ItemStack.of(Material.CHEST));
            itemStacks.verify(() -> ItemStack.of(Material.STONE), times(44));

            navigate(window, 0);
            assertEquals(keys.subList(0, 45), rendered);
            navigate(window, 53);
            assertEquals(keys, rendered);
            navigate(window, 0);
            assertEquals(keys, rendered);
            navigate(window, 45);
            assertEquals(keys.subList(0, 45), rendered.subList(46, rendered.size()));
            navigate(window, 47);
            rendered.clear();
            navigate(window, 53);
            assertTrue(rendered.isEmpty());
            navigate(window, 0);
            assertEquals(keys.subList(44, 46), rendered);
            navigate(window, 47);
            rendered.clear();
            navigate(window, 0);
            assertEquals(keys.subList(44, 46), rendered);
            assertSame(window, displayed.get());
            verify(player, times(1)).openInventory(any(Inventory.class));
            verify(classes, times(1)).getClassesWithAnnotation(FoliaItemCategory.class);
            verify(items, times(1)).modelCategories();

            menus.onClick(click(window, ClickType.LEFT, 47));
            when(player.hasPermission(FoliaItemBrowser.PERMISSION)).thenReturn(false);
            drain();
            verify(player).closeInventory();
            verify(player).sendMessage("你已没有查看此菜单的权限。");
            assertNotSame(window, displayed.get());
        } finally {
            browser.close();
        }
    }

    @Test
    void modelPreviewGivesOnlyAFreshSingleItemOnAuthorizedOrdinaryLeftClick() throws Exception {
        var key = new NamespacedKey("test", "preview");
        var items = mock(IFoliaItemRegistry.class);
        var inventory = mock(PlayerInventory.class);
        var source = mock(ItemStack.class);
        var issued = mock(ItemStack.class);
        var full = mock(ItemStack.class);
        when(player.getInventory()).thenReturn(inventory);
        when(player.hasPermission(FoliaItemBrowser.PERMISSION)).thenReturn(true);
        when(items.modelCategories()).thenReturn(Map.of(key, "材料"));
        when(items.keys()).thenReturn(Set.of(key));
        when(items.create(key, 1)).thenReturn(source, issued, full);
        when(source.clone()).thenReturn(icon);
        when(icon.editMeta(any())).thenReturn(true);
        itemStacks.when(() -> ItemStack.of(any(Material.class))).thenReturn(icon);
        when(inventory.addItem(issued)).thenReturn(new HashMap<>());
        when(inventory.addItem(full)).thenReturn(new HashMap<>(Map.of(0, full)));
        var browser = new FoliaItemBrowser(items, mock(), menus, mock());
        try {
            browser.initialize(plugin);
            var opening = browser.open(reference);
            drain();
            opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
            var window = displayed.get();
            navigate(window, 0);
            when(player.hasPermission(FoliaItemBrowser.GIVE_PERMISSION)).thenReturn(true);
            menus.onClick(click(window, ClickType.LEFT, 0));
            when(player.hasPermission(FoliaItemBrowser.GIVE_PERMISSION)).thenReturn(false);
            drain();
            verify(player).sendMessage("你没有领取模型物品的权限。");
            when(player.hasPermission(FoliaItemBrowser.GIVE_PERMISSION)).thenReturn(true);
            for (var type : List.of(ClickType.RIGHT, ClickType.SHIFT_LEFT, ClickType.NUMBER_KEY, ClickType.DOUBLE_CLICK)) {
                menus.onClick(click(window, type, 0));
                drain();
            }
            verifyNoInteractions(inventory);
            verify(items).create(key, 1);
            menus.onClick(click(window, ClickType.LEFT, 0));
            menus.onClick(click(window, ClickType.LEFT, 0));
            drain();
            verify(inventory).addItem(issued);
            verify(issued, never()).editMeta(any());
            verify(player).sendMessage("已领取 1 件物品。");
            navigate(window, 0);
            verify(inventory).addItem(full);
            verify(player).sendMessage("背包已满，未领取物品。");
            verifyNoMoreInteractions(inventory);
            verify(items, times(3)).create(key, 1);
            assertSame(window, displayed.get());
        } finally {
            browser.close();
        }
    }

    @Test
    void playerBrowserShowsShapeUsesAlternativesAndOverflowWithoutGivingEvenToAdmins() throws Exception {
        var subject = new NamespacedKey("test", "sample");
        var items = mock(IFoliaItemRegistry.class);
        when(items.keys()).thenReturn(Set.of(subject));
        when(items.create(subject, 1)).thenReturn(icon);
        when(items.keyOf(icon)).thenReturn(Optional.of(subject));
        when(items.hasIdentity(icon)).thenReturn(true);
        when(icon.getMaxStackSize()).thenReturn(64);
        when(icon.getAmount()).thenReturn(1);
        when(icon.clone()).thenReturn(icon);
        when(icon.asQuantity(anyInt())).thenReturn(icon);
        when(icon.editMeta(any())).thenReturn(true);
        var paper = mock(ItemStack.class);
        when(paper.getType()).thenReturn(Material.PAPER);
        when(paper.getAmount()).thenReturn(1);
        when(paper.getMaxStackSize()).thenReturn(64);
        when(paper.clone()).thenReturn(paper);
        when(paper.asQuantity(anyInt())).thenReturn(icon);
        when(paper.isSimilar(paper)).thenReturn(true);
        itemStacks.when(() -> ItemStack.of(any(Material.class))).thenReturn(icon);
        when(player.hasPermission(anyString())).thenReturn(true);
        var custom = FoliaIngredientMatchers.custom(subject);
        var normal = FoliaIngredientMatchers.exact(paper);
        var scope = new NamespacedKey("test", "machine");
        IFoliaRecipeProvider provider = ignored -> List.of(
                FoliaStationRecipe.shaped(new NamespacedKey("test", "a"), icon, Map.of('P', normal),
                        "P  ", "PP ", "  P"),
                new FoliaProcessingRecipe(new NamespacedKey("test", "b"), scope,
                        Collections.nCopies(10, new FoliaIngredient(normal, 128, true)), Collections.nCopies(10, icon)),
                new FoliaProcessingRecipe(new NamespacedKey("test", "c"), scope,
                        List.of(new FoliaIngredient(FoliaIngredientMatchers.anyOf(normal, custom), 2, false)),
                        List.of(paper)));
        var recipes = new FoliaRecipeService(catalog(provider), items);
        var browser = new FoliaItemBrowser(items, mock(), menus, recipes);
        try {
            recipes.initialize(plugin);
            browser.initialize(plugin);
            var opening = browser.openRecipes(reference);
            drain();
            opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
            var window = displayed.get();
            var visible = observeContents(window);
            navigate(window, 0);
            navigate(window, 0);
            var pattern = visible.get();
            assertNotNull(pattern[4]);
            assertNull(pattern[5]);
            assertNotNull(pattern[19]);
            assertNull(pattern[20]);
            assertNotNull(pattern[28]);
            assertNotNull(pattern[29]);
            assertNull(pattern[38]);
            assertNotNull(pattern[39]);
            assertNotNull(pattern[34]);
            assertNotNull(pattern[53]);
            navigate(window, 53);
            assertNotNull(visible.get()[44]);
            assertNotNull(visible.get()[35]);
            assertNull(visible.get()[40]);
            navigate(window, 45);
            assertNotNull(visible.get()[40]);
            assertNull(visible.get()[35]);
            assertNull(visible.get()[44]);
            navigate(window, 53);
            navigate(window, 44);
            assertNotNull(visible.get()[36]);
            assertNotNull(visible.get()[9]);
            assertNotNull(visible.get()[15]);
            assertNull(visible.get()[10]);
            navigate(window, 47);
            menus.onClick(click(window, ClickType.RIGHT, 0));
            drain();
            assertNull(visible.get()[53]);
            assertNotNull(visible.get()[19]);
            navigate(window, 19);
            assertNotNull(visible.get()[0]);
            assertNotNull(visible.get()[1]);
            navigate(window, 47);
            assertNotNull(visible.get()[19]);
            navigate(window, 47);
            navigate(window, 47);
            assertNotNull(visible.get()[1]);
            assertNotNull(visible.get()[2]);
            navigate(window, 2);
            assertNotNull(visible.get()[0]);
            assertNull(visible.get()[1]);
            menus.onClick(click(window, ClickType.RIGHT, 0));
            drain();
            assertNotNull(visible.get()[53]);
            assertNotNull(visible.get()[19]);
            assertNotNull(visible.get()[34]);
            navigate(window, 50);
            navigate(window, 0);
            assertNull(visible.get()[53]);
            assertNotNull(visible.get()[19]);
            verify(player, never()).getInventory();
            verify(player, never()).hasPermission(FoliaItemBrowser.GIVE_PERMISSION);
            verify(player, times(1)).openInventory(any(Inventory.class));
        } finally {
            browser.close();
            recipes.close();
        }
    }

    @Test
    void shapelessRecipesFrameTheGridAndExplainWhereTheMaterialsFit() throws Exception {
        var items = mock(IFoliaItemRegistry.class);
        preserveMenuIcons();
        var powder = FoliaIngredientMatchers.exact(ItemStack.of(Material.GUNPOWDER));
        var bone = FoliaIngredientMatchers.exact(ItemStack.of(Material.BONE_MEAL));
        var result = ItemStack.of(Material.PAPER);
        result.setAmount(3);
        IFoliaRecipeProvider provider = ignored -> List.of(
                FoliaStationRecipe.shapeless(new NamespacedKey("test", "a"), result, powder, bone),
                FoliaStationRecipe.shapeless(new NamespacedKey("test", "b"), result,
                        FoliaIngredientMatchers.anyOf(powder, bone), bone, powder, bone, powder, bone,
                        powder, bone, powder));
        var recipes = new FoliaRecipeService(catalog(provider), items);
        var browser = new FoliaItemBrowser(items, mock(), menus, recipes);
        when(player.hasPermission(FoliaItemBrowser.RECIPE_PERMISSION)).thenReturn(true);
        try {
            recipes.initialize(plugin);
            browser.initialize(plugin);
            var opening = browser.openRecipes(reference);
            drain();
            opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
            var window = displayed.get();
            var visible = observeContents(window);
            navigate(window, 0);
            navigate(window, 2);
            var first = visible.get();
            assertNull(first[0]);
            assertEquals(Material.CRAFTING_TABLE, first[4].getType());
            assertEquals(Material.KNOWLEDGE_BOOK, first[5].getType());
            assertEquals(Component.text("无序合成", NamedTextColor.GREEN), first[5].getItemMeta().itemName());
            assertEquals(List.of(
                    Component.text("每份材料各占一格，位置不限。", NamedTextColor.GRAY),
                    Component.text("背包的 2×2 合成栏也能制作。", NamedTextColor.AQUA)), first[5].getItemMeta().lore());
            for (int slot : List.of(9, 10, 11, 12, 13, 18, 22, 27, 31, 36, 40, 45, 46, 47, 48, 49)) {
                assertEquals(Material.WHITE_STAINED_GLASS_PANE, first[slot].getType());
            }
            assertTrue(first[9].getItemMeta().isHideTooltip());
            assertEquals(Material.GUNPOWDER, first[19].getType());
            assertEquals(Material.BONE_MEAL, first[20].getType());
            for (int slot : List.of(21, 28, 29, 30, 37, 38, 39)) {
                assertNull(first[slot]);
            }
            assertEquals(Material.PAPER, first[34].getType());
            assertEquals(3, first[34].getAmount());
            assertEquals(Material.COMPASS, first[50].getType());
            navigate(window, 5);
            navigate(window, 45);
            assertSame(first, visible.get());
            navigate(window, 53);
            var full = visible.get();
            assertTrue(full[5].getItemMeta().lore().contains(Component.text("需要工作台的 3×3 合成栏。", NamedTextColor.AQUA)));
            assertEquals(Material.GUNPOWDER, full[39].getType());
            assertNull(full[53]);
            navigate(window, 19);
            assertEquals(Material.GUNPOWDER, visible.get()[0].getType());
            assertEquals(Material.BONE_MEAL, visible.get()[1].getType());
            navigate(window, 47);
            assertEquals(Material.GUNPOWDER, visible.get()[39].getType());
            navigate(window, 51);
            assertNull(visible.get()[39]);
            navigate(window, 50);
            menus.onClick(click(window, ClickType.RIGHT, 1));
            drain();
            assertEquals(Material.GUNPOWDER, visible.get()[0].getType());
            assertEquals(Material.KNOWLEDGE_BOOK, visible.get()[5].getType());
            assertEquals(3, visible.get()[34].getAmount());
            verify(player, never()).getInventory();
        } finally {
            browser.close();
            recipes.close();
        }
    }

    @Test
    void emptyRecipeAndUsagePagesKeepTheWayBackToTheRegisteredItem() throws Exception {
        var key = new NamespacedKey("test", "model_only");
        var items = mock(IFoliaItemRegistry.class);
        when(items.keys()).thenReturn(Set.of(key));
        when(items.modelCategories()).thenReturn(Map.of(key, "材料"));
        when(items.create(key, 1)).thenReturn(icon);
        when(icon.clone()).thenReturn(icon);
        when(icon.editMeta(any())).thenReturn(true);
        itemStacks.when(() -> ItemStack.of(any(Material.class))).thenReturn(icon);
        when(player.hasPermission(FoliaItemBrowser.RECIPE_PERMISSION)).thenReturn(true);
        var browser = new FoliaItemBrowser(items, mock(), menus, mock());
        try {
            browser.initialize(plugin);
            var opening = browser.openRecipes(reference);
            drain();
            opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
            var window = displayed.get();
            navigate(window, 0);
            for (var type : List.of(ClickType.LEFT, ClickType.RIGHT)) {
                menus.onClick(click(window, type, 0));
                drain();
                navigate(window, 47);
            }
            itemStacks.verify(() -> ItemStack.of(Material.BARRIER), times(2));
            verify(player, never()).getInventory();
            verify(player, times(1)).openInventory(any(Inventory.class));
        } finally {
            browser.close();
        }
    }

    @Test
    void revokingAdminAccessAfterClickStopsBothToolAndBookBeforeEntityCallback() throws Exception {
        var declaration = FoliaModelTutorial.class.getAnnotation(FoliaMainMenuEntry.class);
        var entry = mock(FoliaMainMenuEntry.class, delegatesTo(declaration));
        var material = mock(Material.class);
        when(material.isItem()).thenReturn(true);
        doReturn(material).when(entry).icon();
        var scanner = mock(IBeanScanner.class);
        when(scanner.getBeansWithAnnotation(FoliaMainMenuEntry.class))
                .thenReturn(Map.of("模型预览", IndependentPair.of(entry, new FoliaModelTutorial())));
        var actor = mock(FoliaCommandActor.class);
        when(actor.player()).thenReturn(Optional.of(reference));
        itemStacks.when(() -> ItemStack.of(any(Material.class))).thenReturn(icon);
        when(icon.editMeta(any())).thenReturn(true);
        when(player.hasPermission(FoliaMenuLinks.GUIDE_PERMISSION)).thenReturn(true);
        when(player.hasPermission(FoliaItemBrowser.PERMISSION)).thenReturn(true);
        var directory = new FoliaMainMenuService(scanner, menus);
        try {
            directory.initialize(plugin);
            for (var type : List.of(ClickType.LEFT, ClickType.RIGHT)) {
                when(player.hasPermission(FoliaMenuLinks.ADMIN_PERMISSION)).thenReturn(true);
                var opening = directory.openAdmin(actor);
                drain();
                opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
                var event = click(displayed.get(), type, declaration.slot());
                menus.onClick(event);
                verify(event).setCancelled(true);
                // 按钮仍有功能权限，只有管理员窗口的权限在事件与实体回调之间撤回。
                when(player.hasPermission(FoliaMenuLinks.ADMIN_PERMISSION)).thenReturn(false);
                drain();
            }
            verify(player, times(2)).closeInventory();
            verify(player, times(2)).sendMessage("你已没有查看此菜单的权限。");
            verify(player, never()).performCommand(anyString());
            verify(player, never()).openBook(any(Book.class));
        } finally {
            directory.close();
        }
    }

    @Test
    void checksChildPermissionAgainAfterOrdinaryPagingAndBeforeDeferredClick() throws Exception {
        when(player.hasPermission("test.menu")).thenReturn(true);
        when(player.hasPermission("test.child")).thenReturn(true);
        var last = new FoliaMenuButton(icon).withPlayerAction((click, viewer) -> fail("撤权后不能执行动作。"));
        var first = new FoliaMenuButton(icon).withAction(click ->
                menus.update(click.player(), click.sessionId(), Map.of(2, last)));
        var open = menus.openForViewer(reference, "test.menu", viewer -> {
            assertSame(player, viewer);
            return new FoliaMenu(Component.text("主菜单"), Map.of(0, new FoliaMenuButton(icon)
                    .withPlayerStage((click, borrowed) -> {
                        assertSame(player, borrowed);
                        return menus.updateForViewer(click.player(), click.sessionId(), "test.child", target -> {
                            assertSame(player, target);
                            return Map.of(1, first);
                        });
                    })));
        });
        drain();
        open.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var window = displayed.get();
        navigate(window, 0);
        navigate(window, 1);
        verify(window, times(2)).setContents(any(ItemStack[].class));
        menus.onClick(click(window, ClickType.LEFT, 2));
        when(player.hasPermission("test.child")).thenReturn(false);
        drain();
        verify(player).sendMessage("你已没有查看此菜单的权限。");
        verify(player).closeInventory();
    }

    @Test
    void doesNotRenderChildAfterParentClosedOrAccessWasRevoked() throws Exception {
        var opening = menus.openSession(reference, new FoliaMenu(Component.text("菜单"), Map.of()));
        drain();
        var session = opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var update = menus.updateForViewer(reference, session.id(), "test.child",
                viewer -> fail("无权限时不能创建子页面。"));
        drain();
        assertTrue(update.toCompletableFuture().isCompletedExceptionally());
        verify(player).closeInventory();
        when(player.hasPermission("test.child")).thenReturn(true);
        var late = menus.updateForViewer(reference, session.id(), "test.child",
                viewer -> fail("旧窗口不能接受迟到的查询结果。"));
        drain();
        assertTrue(late.toCompletableFuture().isCompletedExceptionally());
        verify(player, times(1)).openInventory(any(Inventory.class));
    }

    @Test
    void deniedOpenDoesNotBuildIconsOrCloseAnUnrelatedWindow() {
        var previous = displayed.get();
        var denied = menus.open(reference, "test.private", () -> {
            throw new AssertionError("权限不足时不应构建菜单。");
        });
        drain();
        var failure = assertThrows(ExecutionException.class,
                () -> denied.toCompletableFuture().get(1, TimeUnit.SECONDS));
        assertInstanceOf(SecurityException.class, failure.getCause());
        assertSame(previous, displayed.get());
        verify(player, never()).closeInventory();
    }

    /** 保留菜单写入的材料、数量和物品提示，让测试能核对会话更新后玩家实际看到的槽位。 */
    private void preserveMenuIcons() {
        var stacks = new FoliaItemStackFixture();
        itemStacks.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
        itemStacks.when(() -> ItemStack.deserializeBytes(any(byte[].class)))
                .thenAnswer(call -> stacks.restore(call.getArgument(0)));
    }

    /** 同一窗口翻页只替换内容，记录最后一次完整的槽位快照。 */
    private static AtomicReference<ItemStack[]> observeContents(Inventory window) {
        var visible = new AtomicReference<ItemStack[]>();
        doAnswer(call -> {
            visible.set(call.getArgument(0));
            return null;
        }).when(window).setContents(any(ItemStack[].class));
        return visible;
    }

    /** 完成一次受保护的真实点击和所有后续调度。 */
    private void navigate(Inventory inventory, int slot) {
        var event = click(inventory, ClickType.LEFT, slot);
        menus.onClick(event);
        drain();
        verify(event).setCancelled(true);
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
