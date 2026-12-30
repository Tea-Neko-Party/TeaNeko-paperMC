package org.zexnocs.teaneko.mc.core.menu;

import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerUnregisterChannelEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.packs.ResourcePack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.framework.pair.IndependentPair;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IClassScanner;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.execution.FoliaChangeListeners;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.render.FoliaPackResources;
import org.zexnocs.teaneko.mc.core.render.FoliaRenderService;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry.RecipeIcon;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredient;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaProcessingRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaIngredientMatcher;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeProvider;
import org.zexnocs.teaneko.mc.feature.itembrowser.FoliaItemBrowser;
import org.zexnocs.teaneko.mc.feature.itembrowser.FoliaModelTutorial;
import org.zexnocs.teaneko.mc.feature.mainmenu.FoliaMainMenuService;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuLinks;
import org.zexnocs.teaneko.view.ILargeMenuPacket;
import org.zexnocs.teaneko.view.ILargeMenuPacket.*;
import org.zexnocs.teaneko.view.LargeMenuCodec;
import org.zexnocs.teaneko.view.MenuHighlights;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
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
 * 通过菜单打开、库存事件与受控 Entity 回调验证会话隔离、按钮高亮同步和异步操作生命周期。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.0.0
 * @version MC-1.14.0
 */
class FoliaMenuServiceTest {
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final FoliaPlayerDirectory players = mock(FoliaPlayerDirectory.class);
    private final IFoliaItemRegistry icons = mock(IFoliaItemRegistry.class);
    private final FoliaRenderService renderer = mock(FoliaRenderService.class);
    private FoliaMenuService menus;
    private final Player player = mock(Player.class);
    private final FoliaOnlinePlayerRef reference = new FoliaOnlinePlayerRef(UUID.randomUUID(), "玩家", UUID.randomUUID());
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
    void prepare(@TempDir Path dataDirectory) {
        menus = new FoliaMenuService(execution, players, icons, renderer, dataDirectory.toString());
        when(plugin.getDataFolder()).thenReturn(dataDirectory.toFile());
        when(player.getUniqueId()).thenReturn(reference.uuid());
        when(players.referenceOf(player)).thenReturn(reference);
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
                .thenAnswer(call -> {
                    var copy = mock(ItemStack.class);
                    when(copy.getPersistentDataContainer()).thenReturn(mock(PersistentDataContainer.class));
                    when(copy.editPersistentDataContainer(any())).thenReturn(true);
                    return copy;
                });
        var server = mock(Server.class);
        var manager = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(server.getPluginManager()).thenReturn(manager);
        when(server.getMessenger()).thenReturn(mock());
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
        when(player.hasResourcePack()).thenReturn(true);
        assertFalse(menus.hasMenuResources(player));

        var pack = mock(ResourcePack.class);
        bukkit.when(Bukkit::getServerResourcePack).thenReturn(pack);
        UUID id = UUID.randomUUID();
        when(pack.getId()).thenReturn(id);
        when(pack.getHash()).thenReturn("", "0".repeat(40), FoliaItemModelUtils.readPackDigest().toUpperCase(Locale.ROOT));
        when(players.onlinePlayers()).thenReturn(Set.of(reference));
        menus.close();
        assertFalse(menus.hasMenuResources(player));
        menus.initialize(plugin);
        assertFalse(menus.hasMenuResources(player));
        menus.close();
        menus.initialize(plugin);
        menus.onPackStatus(new PlayerResourcePackStatusEvent(player, id,
                PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED));
        assertFalse(menus.hasMenuResources(player));

        menus.close();
        menus.initialize(plugin);
        assertTrue(menus.hasMenuResources(player));
        when(player.hasResourcePack()).thenReturn(false);
        assertFalse(menus.hasMenuResources(player));
        verify(pack, times(3)).getHash();
    }

    @Test
    void bundledResourcesFollowConnectionAndOnlyRevokeTheSubscribedWindow() throws Exception {
        var pack = mock(ResourcePack.class);
        var id = UUID.randomUUID();
        when(pack.getId()).thenReturn(id);
        when(pack.getHash()).thenReturn(FoliaItemModelUtils.readPackDigest());
        bukkit.when(Bukkit::getServerResourcePack).thenReturn(pack);
        menus.close();
        menus.initialize(plugin);
        var resources = mock(FoliaPackResources.class);
        when(renderer.resources()).thenReturn(resources);
        when(resources.available(player)).thenReturn(true);
        var change = new AtomicReference<Runnable>();
        var subscription = mock(AutoCloseable.class);
        when(resources.watch(eq(reference), any())).thenAnswer(call -> {
            change.set(call.getArgument(1));
            return subscription;
        });
        assertFalse(player.hasResourcePack());
        var themed = menus.openSession(reference, "", viewer -> {
            assertTrue(menus.hasMenuResources(viewer));
            assertTrue(menus.hasMenuResources(viewer));
            return new FoliaMenu(Component.text("主题窗口"), 1, Map.of());
        });
        drain();
        var handle = themed.toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(resources).watch(eq(reference), any());
        menus.onPackStatus(new PlayerResourcePackStatusEvent(player, UUID.randomUUID(),
                PlayerResourcePackStatusEvent.Status.DECLINED));
        assertFalse(handle.closed().toCompletableFuture().isDone());
        when(resources.available(player)).thenReturn(false);
        change.get().run();
        drain();
        handle.closed().toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(subscription).close();
        assertFalse(menus.hasMenuResources(player));
        var plain = menus.openSession(reference, new FoliaMenu(Component.text("普通窗口"), 1, Map.of()));
        drain();
        change.get().run();
        drain();
        assertFalse(plain.toCompletableFuture().get(1, TimeUnit.SECONDS).closed().toCompletableFuture().isDone());
    }

    @Test
    void loginAndLivePackChangesAreScopedToTheOriginalConnectionAndThemedWindow() throws Exception {
        var pack = mock(ResourcePack.class);
        UUID id = UUID.randomUUID();
        when(pack.getId()).thenReturn(id);
        when(pack.getHash()).thenReturn(FoliaItemModelUtils.readPackDigest());
        bukkit.when(Bukkit::getServerResourcePack).thenReturn(pack);
        menus.close();
        menus.initialize(plugin);
        var actual = new FoliaOnlinePlayerRef(reference.uuid(), reference.name(), UUID.randomUUID());
        when(players.referenceOf(player)).thenReturn(actual);
        when(player.hasResourcePack()).thenReturn(true);
        assertFalse(menus.hasMenuResources(player));
        var login = mock(PlayerJoinEvent.class);
        when(login.getPlayer()).thenReturn(player);
        menus.onJoin(login);
        assertTrue(menus.hasMenuResources(player));
        var success = new PlayerResourcePackStatusEvent(player, id,
                PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED);
        var unknown = new PlayerResourcePackStatusEvent(player, UUID.randomUUID(),
                PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED);
        menus.onPackStatus(unknown);
        assertFalse(menus.hasMenuResources(player));
        var menu = new FoliaMenu(Component.text("普通标题"), 1, Map.of());
        var plain = menus.openSession(reference, menu);
        drain();
        menus.onPackStatus(success);
        assertTrue(menus.hasMenuResources(player));
        for (var status : PlayerResourcePackStatusEvent.Status.values()) {
            if (status != PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED) {
                menus.onPackStatus(new PlayerResourcePackStatusEvent(player, id, status));
                assertFalse(menus.hasMenuResources(player));
                menus.onPackStatus(success);
            }
        }
        drain();
        verify(player, never()).closeInventory();
        plain.toCompletableFuture().get(1, TimeUnit.SECONDS).close();
        drain();
        var themed = menus.openSession(reference, "", viewer -> {
            assertTrue(menus.hasMenuResources(viewer));
            return menu;
        });
        drain();
        var handle = themed.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var old = mock(Player.class);
        when(old.getUniqueId()).thenReturn(reference.uuid());
        when(players.referenceOf(old)).thenThrow(new CancellationException("旧连接"));
        menus.onPackStatus(new PlayerResourcePackStatusEvent(old, id, PlayerResourcePackStatusEvent.Status.DECLINED));
        var quit = mock(PlayerQuitEvent.class);
        when(quit.getPlayer()).thenReturn(old);
        menus.onQuit(quit);
        assertFalse(handle.closed().toCompletableFuture().isDone());
        assertTrue(menus.hasMenuResources(player));
        menus.onPackStatus(unknown);
        drain();
        handle.closed().toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertFalse(menus.hasMenuResources(player));
        menus.onPackStatus(success);
        when(quit.getPlayer()).thenReturn(player);
        menus.onQuit(quit);
        assertFalse(menus.hasMenuResources(player));
        when(players.referenceOf(player)).thenReturn(new FoliaOnlinePlayerRef(reference.uuid(), reference.name(),
                UUID.randomUUID()));
        assertFalse(menus.hasMenuResources(player));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void unavailablePackOnlyChangesOurDisplayedIconOnOpenNavigationAndRefresh(boolean registered) throws Exception {
        preserveMenuIcons();
        var resource = new NamespacedKey("teaneko", "food/cat_tail_ear");
        var external = new NamespacedKey("another", "fruit");
        var replacement = registered ? NamespacedKey.minecraft("wheat") : null;
        when(icons.menuFallback(any())).thenReturn(Optional.ofNullable(replacement));
        var name = Component.text("猫尾穗");
        var hints = List.of(Component.text("右键取一件"));
        var source = ItemStack.of(Material.PAPER).asQuantity(7);
        source.editMeta(meta -> {
            meta.setItemModel(resource);
            meta.itemName(name);
            meta.lore(hints);
        });
        var next = new FoliaMenuButton(source);
        var first = next.withAction(click -> menus.update(click.player(), click.sessionId(), Map.of(6, next)));
        var other = ItemStack.of(Material.APPLE);
        other.editMeta(meta -> meta.setItemModel(external));
        var open = menus.openSession(reference, new FoliaMenu(Component.text("出货"), 1,
                Map.of(2, first, 3, new FoliaMenuButton(other))));
        drain();
        var session = open.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var window = displayed.get();
        var icon = ArgumentCaptor.forClass(ItemStack.class);
        verify(window).setItem(eq(2), icon.capture());
        var fallback = icon.getValue();
        assertEquals(replacement, fallback.getItemMeta().getItemModel());
        assertEquals(Material.PAPER, fallback.getType());
        assertEquals(7, fallback.getAmount());
        assertEquals(name, fallback.getItemMeta().itemName());
        assertEquals(hints, fallback.getItemMeta().lore());
        verify(window).setItem(eq(3), icon.capture());
        assertEquals(external, icon.getValue().getItemMeta().getItemModel());
        var contents = observeContents(window);
        navigate(window, 2);
        assertEquals(replacement, contents.get()[6].getItemMeta().getItemModel());
        var refresh = menus.watchForViewer(reference, session.id(), null, signal -> () -> {},
                viewer -> Map.of(7, next));
        drain();
        refresh.toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(window).setItem(eq(7), icon.capture());
        assertEquals(replacement, icon.getValue().getItemMeta().getItemModel());
        assertEquals(resource, source.getItemMeta().getItemModel());
        assertEquals(resource, next.createIcon().getItemMeta().getItemModel());
    }

    @Test
    void modelWithoutCustomTitleAlsoBelongsToTheLoadedConnection() throws Exception {
        preserveMenuIcons();
        var pack = mock(ResourcePack.class);
        var id = UUID.randomUUID();
        when(pack.getId()).thenReturn(id);
        when(pack.getHash()).thenReturn(FoliaItemModelUtils.readPackDigest());
        bukkit.when(Bukkit::getServerResourcePack).thenReturn(pack);
        menus.close();
        menus.initialize(plugin);
        when(player.hasResourcePack()).thenReturn(true);
        menus.onPackStatus(new PlayerResourcePackStatusEvent(player, id,
                PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED));
        var source = ItemStack.of(Material.PAPER);
        var resource = new NamespacedKey("teaneko", "workshop/planter");
        source.editMeta(meta -> meta.setItemModel(resource));
        var open = menus.openSession(reference, new FoliaMenu(Component.text("普通标题"), 1,
                Map.of(0, new FoliaMenuButton(source))));
        drain();
        var session = open.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var icon = ArgumentCaptor.forClass(ItemStack.class);
        verify(displayed.get()).setItem(eq(0), icon.capture());
        assertEquals(resource, icon.getValue().getItemMeta().getItemModel());
        verifyNoInteractions(icons);
        menus.onPackStatus(new PlayerResourcePackStatusEvent(player, id,
                PlayerResourcePackStatusEvent.Status.DISCARDED));
        drain();
        assertTrue(session.closed().toCompletableFuture().isDone());
        verify(player).closeInventory();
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
        // 完成后客户端可能已看到下一页，此时发来的第一次点击必须受理。
        menus.onClick(click(inventory, ClickType.RIGHT, 0));
        drain();
        assertEquals(2, clicks.size());
    }

    @Test
    void shiftOnTheCurrentUpperActionKeepsItsDirectionAndStillCancelsMovement() throws Exception {
        var clicks = new ArrayList<ClickType>();
        var adjust = new FoliaMenuButton(icon, click -> {
            clicks.add(click.click());
            return CompletableFuture.completedFuture(null);
        }).withShiftClicks().withIcon(ignored -> icon);
        var cursor = mock(ItemStack.class);
        when(cursor.isEmpty()).thenReturn(true);
        when(player.getItemOnCursor()).thenReturn(cursor);
        var opened = menus.openSession(reference, new FoliaMenu(Component.text("调量"), 1, Map.of(0, adjust)));
        drain();
        var session = opened.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var top = displayed.get();
        var left = shiftClick(top, ClickType.SHIFT_LEFT, 0);
        menus.onClick(left);
        verify(left).setCancelled(true);
        verify(left, never()).setCancelled(false);
        assertTrue(clicks.isEmpty());
        drain();
        assertEquals(List.of(ClickType.SHIFT_LEFT), clicks);

        when(player.hasPermission("test.adjust")).thenReturn(true);
        var watched = adjust.withPlayerAction((click, viewer) -> clicks.add(click.click())).withShiftClicks();
        menus.watchForViewer(reference, session.id(), "test.adjust", signal -> () -> {}, viewer -> Map.of(0, watched));
        menus.onClick(shiftClick(top, ClickType.SHIFT_RIGHT, 0));
        drain();
        assertEquals(List.of(ClickType.SHIFT_LEFT), clicks, "首帧前不能借用旧按钮");
        var right = shiftClick(top, ClickType.SHIFT_RIGHT, 0);
        menus.onClick(right);
        verify(right).setCancelled(true);
        verify(right, never()).setCancelled(false);
        drain();
        assertEquals(List.of(ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT), clicks);
        menus.onClick(shiftClick(top, ClickType.SHIFT_LEFT, 0));
        when(player.hasPermission("test.adjust")).thenReturn(false);
        drain();
        assertEquals(2, clicks.size());
        verify(player).closeInventory();
        verify(player, never()).setItemOnCursor(any());
    }

    @Test
    void shiftRejectsUnarmedButtonsAndMismatchedInventoryActionsBeforeDispatch() {
        var clicks = new ArrayList<ClickType>();
        var button = new FoliaMenuButton(icon);
        var plain = button.withPlayerAction((click, viewer) -> clicks.add(click.click()));
        var adjust = plain.withShiftClicks();
        var rebound = adjust.withPlayerAction((click, viewer) -> clicks.add(click.click()));
        var cursor = mock(ItemStack.class);
        when(player.getItemOnCursor()).thenReturn(cursor);
        when(cursor.isEmpty()).thenReturn(true);
        var bottom = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(bottom);
        menus.open(reference, new FoliaMenu(Component.text("调量"), 1,
                Map.of(0, adjust, 1, plain, 2, button, 3, rebound)));
        drain();
        var top = displayed.get();
        var foreign = shiftClick(top, ClickType.SHIFT_LEFT, 0);
        when(foreign.getClickedInventory()).thenReturn(bottom);
        var pickup = shiftClick(top, ClickType.SHIFT_RIGHT, 0);
        when(pickup.getAction()).thenReturn(InventoryAction.PICKUP_HALF);
        var denied = shiftClick(top, ClickType.SHIFT_LEFT, 0);
        when(denied.isCancelled()).thenReturn(true);
        for (var event : List.of(foreign, pickup, denied, shiftClick(top, ClickType.SHIFT_LEFT, 1),
                shiftClick(top, ClickType.SHIFT_RIGHT, 2), shiftClick(top, ClickType.SHIFT_RIGHT, 3),
                shiftClick(top, ClickType.SHIFT_LEFT, 9))) {
            menus.onClick(event);
            verify(event).setCancelled(true);
            assertTrue(entityTasks.isEmpty());
        }
        when(player.getItemOnCursor()).thenReturn(icon);
        var carrying = shiftClick(top, ClickType.SHIFT_LEFT, 0);
        menus.onClick(carrying);
        verify(carrying).setCancelled(true);
        drain();
        assertTrue(clicks.isEmpty());
    }

    @Test
    void firstClickAfterTheNewPageAppearsIsNotLost() throws Exception {
        var selected = new ArrayList<Integer>();
        var next = new FoliaMenuButton(icon).withPlayerAction((click, viewer) -> selected.add(click.slot()));
        var first = new FoliaMenuButton(icon).withAction(click ->
                menus.update(click.player(), click.sessionId(), Map.of(5, next)));
        var open = menus.open(reference, new FoliaMenu(Component.text("翻页"), 1, Map.of(1, first)));
        drain();
        open.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var window = displayed.get();
        var visible = observeContents(window);
        menus.onClick(click(window, ClickType.LEFT, 1));
        for (int step = 0; step < 30 && visible.get() == null && !entityTasks.isEmpty(); step++) {
            entityTasks.remove().run();
        }
        assertNotNull(visible.get());
        assertNotNull(visible.get()[5]);
        menus.onClick(click(window, ClickType.LEFT, 5));
        drain();
        assertEquals(List.of(5), selected);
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

    /** 模拟原版从有物品的槽位向另一栏快速移动，保留原始按键和点击库存。 */
    private InventoryClickEvent shiftClick(Inventory top, ClickType type, int rawSlot) {
        var event = click(top, type, rawSlot);
        var inventory = rawSlot < top.getSize() ? top : player.getInventory();
        when(event.getClickedInventory()).thenReturn(inventory);
        when(event.getAction()).thenReturn(InventoryAction.MOVE_TO_OTHER_INVENTORY);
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
    void observerFailuresDoNotBreakOtherViewersOrPermitRegistrationsAfterShutdown() throws Exception {
        var source = new FoliaChangeListeners<Integer>();
        var delivered = new ArrayList<String>();
        try (source; var broken = source.watch(2, () -> {
            throw new IllegalStateException("模拟单个订阅者失效");
        }); var healthy = source.watch(2, () -> delivered.add("已收到"))) {
            source.changed(2);
            source.changedAll();
            assertEquals(List.of("已收到", "已收到"), delivered);
        }
        assertThrows(CancellationException.class, () -> source.watch(2, () -> fail()));
    }

    @Test
    void partialInventoryFailureStopsTheWindowAndUnsubscribes() throws Exception {
        var original = new FoliaMenu(Component.text("操作"), 1, Map.of(0, new FoliaMenuButton(icon)));
        var opening = menus.openSession(reference, original);
        drain();
        var session = opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var window = displayed.get();
        var unsubscribed = mock(AutoCloseable.class);
        doThrow(new IllegalStateException("模拟库存写入失败")).when(window).setItem(eq(2), any(ItemStack.class));
        var updating = menus.watchForViewer(reference, session.id(), null, signal -> unsubscribed,
                ignored -> Map.of(1, new FoliaMenuButton(icon), 2, new FoliaMenuButton(icon)));
        drain();
        assertThrows(ExecutionException.class, () -> updating.toCompletableFuture().get(1, TimeUnit.SECONDS));
        verify(window).setItem(eq(1), any(ItemStack.class));
        verify(unsubscribed).close();
        verify(player).closeInventory();
        session.closed().toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    @Test
    void replacingAWatchWithAFailedQueryCannotLeaveItsOldActionsActive() throws Exception {
        var opening = menus.openSession(reference, new FoliaMenu(Component.text("目录"), 1, Map.of()));
        drain();
        var session = opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var old = mock(AutoCloseable.class);
        var replacement = mock(AutoCloseable.class);
        var initial = menus.watchForViewer(reference, session.id(), null, signal -> old,
                ignored -> Map.of(0, new FoliaMenuButton(icon)));
        drain();
        initial.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var changing = menus.watchForViewer(reference, session.id(), null, signal -> replacement,
                () -> CompletableFuture.failedStage(new IllegalStateException("模拟读取失败")),
                (ignored, data) -> fail());
        drain();
        assertThrows(ExecutionException.class, () -> changing.toCompletableFuture().get(1, TimeUnit.SECONDS));
        verify(old).close();
        verify(replacement).close();
        verify(player).closeInventory();
        session.closed().toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    @Test
    void sharedChangesReachOnlyBoundViewersAndStopWhenTheyLeave() throws Exception {
        var other = new FoliaOnlinePlayerRef(UUID.randomUUID(), "另一个观察者");
        var second = mock(Player.class);
        when(players.referenceOf(second)).thenReturn(other);
        var view = mock(InventoryView.class);
        when(second.getOpenInventory()).thenReturn(view);
        when(second.openInventory(any(Inventory.class))).thenAnswer(call -> {
            var inventory = call.getArgument(0, Inventory.class);
            when(view.getTopInventory()).thenReturn(inventory);
            return view;
        });
        when(execution.runForPlayer(eq(other), any())).thenAnswer(call -> {
            Consumer<Player> action = call.getArgument(1);
            action.accept(second);
            return CompletableFuture.completedFuture(null);
        });
        var menu = new FoliaMenu(Component.text("共享目录"), 1, Map.of());
        var first = menus.openSession(reference, "", ignored -> menu);
        var next = menus.openSession(other, "", ignored -> menu);
        drain();
        var one = first.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var two = next.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var source = new FoliaChangeListeners<Integer>();
        var deliveries = new ArrayList<UUID>();
        var content = new AtomicReference<>(Map.of(0, new FoliaMenuButton(icon)));
        for (var handle : List.of(one, two)) {
            var initial = menus.watchForViewer(handle.player(), handle.id(), null, signal -> source.watch(1, signal),
                    viewer -> {
                        deliveries.add(handle.player().uuid());
                        return content.get();
                    });
            drain();
            initial.toCompletableFuture().get(1, TimeUnit.SECONDS);
        }
        deliveries.clear();
        source.changed(2);
        drain();
        assertTrue(deliveries.isEmpty());
        content.set(Map.of(1, new FoliaMenuButton(icon)));
        source.changed(1);
        drain();
        assertEquals(Set.of(reference.uuid(), other.uuid()), Set.copyOf(deliveries));
        for (var inventory : List.of(displayed.get(), view.getTopInventory())) {
            verify(inventory).setItem(0, null);
            verify(inventory).setItem(eq(1), any(ItemStack.class));
            verify(inventory, never()).setContents(any());
        }
        verify(player).openInventory(any(Inventory.class));
        verify(second).openInventory(any(Inventory.class));
        player.closeInventory();
        deliveries.clear();
        source.changed(1);
        drain();
        assertEquals(List.of(other.uuid()), deliveries);
        var quit = mock(PlayerQuitEvent.class);
        when(second.getUniqueId()).thenReturn(other.uuid());
        when(quit.getPlayer()).thenReturn(second);
        menus.onQuit(quit);
        source.changed(1);
        assertTrue(entityTasks.isEmpty());
        assertEquals(List.of(other.uuid()), deliveries);
    }

    @Test
    void passiveRefreshSyncsActionChangesOnIdenticalIconsWithoutMarkingRealItems() throws Exception {
        preserveMenuIcons();
        var key = Objects.requireNonNull(NamespacedKey.fromString(MenuHighlights.ACTION_KEY));
        var source = ItemStack.of(Material.WHEAT);
        var still = new FoliaMenuButton(source);
        var title = Component.text("操作").append(Component.text("页"));
        var opening = menus.openSession(reference, new FoliaMenu(title, 1, Map.of(0, still)));
        drain();
        var session = opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
        bukkit.verify(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(9),
                eq(title.insertion(MenuHighlights.TITLE_INSERTION))));
        var window = displayed.get();
        var signals = new FoliaChangeListeners<Integer>();
        var actions = new ArrayList<Integer>();
        var current = new AtomicReference<>(still.withPlayerAction((click, viewer) -> actions.add(click.slot())));
        var watching = menus.watchForViewer(reference, session.id(), null, signal -> signals.watch(1, signal),
                viewer -> Map.of(0, current.get()));
        drain();
        watching.toCompletableFuture().get(1, TimeUnit.SECONDS);
        navigate(window, 0);
        assertEquals(List.of(0), actions);
        current.set(still);
        signals.changed(1);
        drain();
        navigate(window, 0);
        assertEquals(List.of(0), actions);
        var writes = ArgumentCaptor.forClass(ItemStack.class);
        verify(window, times(3)).setItem(eq(0), writes.capture());
        var shown = writes.getAllValues();
        assertFalse(shown.getFirst().getPersistentDataContainer().has(key));
        assertEquals(MenuHighlights.ACTION, shown.get(1).getPersistentDataContainer().get(key, PersistentDataType.BYTE));
        assertFalse(shown.getLast().getPersistentDataContainer().has(key));
        assertFalse(source.getPersistentDataContainer().has(key));
        assertFalse(still.createIcon().getPersistentDataContainer().has(key));
        verify(player).openInventory(any(Inventory.class));
    }

    @Test
    void passiveNotificationsKeepAcceptedClicksAndRebindIdenticalIconsWithoutResending() throws Exception {
        var opening = menus.openSession(reference, new FoliaMenu(Component.text("观察"), 1, Map.of()));
        drain();
        var session = opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var window = displayed.get();
        var signals = new FoliaChangeListeners<Integer>();
        var actions = new ArrayList<String>();
        var state = new AtomicReference<>("原数据");
        var renders = new ArrayList<String>();
        var initial = menus.watchForViewer(reference, session.id(), null, signal -> signals.watch(1, signal),
                viewer -> {
                    String snapshot = state.get();
                    renders.add(snapshot);
                    return Map.of(0, new FoliaMenuButton(icon).withPlayerAction((ignored, actor) -> actions.add(snapshot)));
                });
        drain();
        initial.toCompletableFuture().get(1, TimeUnit.SECONDS);
        state.set("新数据");
        signals.changed(1);
        signals.changed(1);
        assertEquals(1, entityTasks.size());
        navigate(window, 0);
        assertEquals(List.of("原数据"), actions);
        assertEquals(List.of("原数据", "新数据"), renders);
        navigate(window, 0);
        assertEquals(List.of("原数据", "新数据"), actions);
        verify(window).setItem(eq(0), any(ItemStack.class));
        menus.close();
        drain();
        signals.changed(1);
        assertTrue(entityTasks.isEmpty());
    }

    @Test
    void queuedNavigationCannotExecuteWhileItsReplacementIsStillReading() throws Exception {
        var attempts = new ArrayList<String>();
        var old = new FoliaMenuButton(icon).withPlayerAction((click, viewer) -> attempts.add("旧动作"));
        var opening = menus.openSession(reference, new FoliaMenu(Component.text("导航"), 1, Map.of(0, old)));
        drain();
        var session = opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
        menus.onClick(click(displayed.get(), ClickType.LEFT, 0));
        var query = new CompletableFuture<String>();
        var listener = mock(AutoCloseable.class);
        var replacement = menus.watchForViewer(reference, session.id(), null, signal -> listener, () -> query,
                (viewer, result) -> Map.of(0, old.withPlayerAction((click, actor) -> attempts.add(result))));
        drain();
        navigate(displayed.get(), 0);
        assertTrue(attempts.isEmpty());
        query.complete("新动作");
        drain();
        replacement.toCompletableFuture().get(1, TimeUnit.SECONDS);
        navigate(displayed.get(), 0);
        assertEquals(List.of("新动作"), attempts);
        player.closeInventory();
        verify(listener).close();
    }

    @Test
    void invalidatedAndReplacedQueriesCannotPaintOverANewerPage() throws Exception {
        preserveMenuIcons();
        var opening = menus.openSession(reference, new FoliaMenu(Component.text("异步目录"), 1, Map.of()));
        drain();
        var session = opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var signals = new FoliaChangeListeners<Integer>();
        var queries = new ArrayDeque<CompletableFuture<Integer>>();
        var results = new ArrayList<Integer>();
        var initial = menus.watchForViewer(reference, session.id(), null, signal -> signals.watch(1, signal), () -> {
            var query = new CompletableFuture<Integer>();
            queries.add(query);
            return query;
        }, (viewer, result) -> {
            results.add(result);
            return Map.of(0, FoliaMenuButton.named(Material.PAPER, Component.text("有效数据")));
        });
        signals.changed(1);
        signals.changed(1);
        queries.remove().complete(1);
        drain();
        initial.toCompletableFuture().get(1, TimeUnit.SECONDS);
        for (int stale = -3; stale < 0; stale++) {
            signals.changed(1);
            queries.remove().complete(stale);
            drain();
        }
        assertEquals(1, queries.size());
        assertTrue(results.isEmpty());
        var loading = ArgumentCaptor.forClass(ItemStack.class);
        verify(displayed.get()).setItem(eq(4), loading.capture());
        assertEquals(Material.CLOCK, loading.getValue().getType());
        assertEquals(Component.text("正在读取最新内容…"), loading.getValue().getItemMeta().itemName());
        queries.remove().complete(2);
        drain();
        verify(displayed.get()).setItem(4, null);
        signals.changed(1);
        var pending = queries.remove();
        var replacing = session.update(Map.of(1, FoliaMenuButton.named(Material.BOOK, Component.text("新页面"))));
        drain();
        replacing.toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertTrue(pending.complete(3));
        signals.changed(1);
        drain();
        assertTrue(queries.isEmpty());
        assertEquals(List.of(2), results);
        verify(displayed.get()).setContents(any());
    }

    @Test
    void invalidationWhileRenderingWithdrawsTheStaleIconsAndFailedRereadClosesTheLoader() throws Exception {
        preserveMenuIcons();
        var opening = menus.openSession(reference, new FoliaMenu(Component.text("异步目录"), 1, Map.of()));
        drain();
        var session = opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var window = displayed.get();
        var signals = new FoliaChangeListeners<Integer>();
        var queries = new ArrayDeque<CompletableFuture<String>>();
        var first = menus.watchForViewer(reference, session.id(), null, signal -> signals.watch(1, signal), () -> {
            var read = new CompletableFuture<String>();
            queries.add(read);
            return read;
        }, (viewer, value) -> {
            signals.changed(1);
            return Map.of(0, FoliaMenuButton.named(Material.PAPER, Component.text(value)));
        });
        queries.remove().complete("已撤回");
        drain();
        first.toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(window, never()).setItem(eq(0), any());
        verify(window).setItem(eq(4), any(ItemStack.class));
        queries.remove().completeExceptionally(new IllegalStateException("补读失败"));
        drain();
        session.closed().toCompletableFuture().get(1, TimeUnit.SECONDS);
        signals.changed(1);
        assertTrue(queries.isEmpty());
        verify(player).closeInventory();
    }

    @Test
    void closingBeforeFirstResultStopsWatchingWithoutCancellingTheSharedRead() throws Exception {
        var opening = menus.openSession(reference, new FoliaMenu(Component.text("异步目录"), 1, Map.of()));
        drain();
        var session = opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var listener = mock(AutoCloseable.class);
        var query = new CompletableFuture<String>();
        var first = menus.watchForViewer(reference, session.id(), null, signal -> listener, () -> query,
                (viewer, result) -> fail("已关闭窗口不应再调用布局工厂。"));
        player.closeInventory();
        verify(listener).close();
        var failure = assertThrows(ExecutionException.class, () -> first.toCompletableFuture().get(1, TimeUnit.SECONDS));
        assertInstanceOf(CancellationException.class, failure.getCause());
        assertTrue(query.complete("共享结果"));
        assertTrue(entityTasks.isEmpty());
    }

    @Test
    void navigationRetiresOnlyTheOldObservationAndKeepsTheNewWindowWatching() throws Exception {
        var source = new AtomicReference<FoliaMenuClick>();
        var signals = new FoliaChangeListeners<Integer>();
        var draws = new ArrayList<UUID>();
        var navigation = new FoliaMenuButton(icon, click -> {
            source.set(click);
            return menus.replaceForViewer(click, "menu.target", viewer ->
                    new FoliaMenu(Component.text("选物"), 6, Map.of())).thenCompose(next ->
                    menus.watchForViewer(next.player(), next.id(), null, signal -> signals.watch(1, signal), viewer -> {
                        draws.add(next.id());
                        return Map.of(0, new FoliaMenuButton(icon));
                    }));
        });
        when(player.hasPermission("menu.target")).thenReturn(true);
        var opening = menus.openSession(reference, new FoliaMenu(Component.text("主机"), 5, Map.of()));
        drain();
        var original = opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var listener = mock(AutoCloseable.class);
        menus.watchForViewer(reference, original.id(), null, signal -> listener, viewer -> Map.of(0, navigation));
        drain();
        var old = displayed.get();
        var view = player.getOpenInventory();
        when(player.openInventory(any(Inventory.class))).thenAnswer(call -> {
            player.closeInventory();
            displayed.set(call.getArgument(0));
            return view;
        });
        navigate(old, 0);
        verify(listener).close();
        original.closed().toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals(54, displayed.get().getSize());
        assertEquals(1, draws.size());
        assertNotEquals(original.id(), draws.getFirst());
        var late = menus.replaceForViewer(source.get(), "", viewer -> fail("旧请求不能抢占选物窗口。"));
        assertTrue(late.toCompletableFuture().isCompletedExceptionally());
        signals.changed(1);
        drain();
        assertEquals(List.of(draws.getFirst(), draws.getFirst()), draws);
        verify(player, times(2)).openInventory(any(Inventory.class));
    }

    @ParameterizedTest
    @CsvSource({"false, true", "true, false"})
    void replacementChecksTheSourceConnectionAndBothPermissionsUntilDispatch(boolean sourceAllowed,
                                                                              boolean targetAllowed) throws Exception {
        when(player.hasPermission("menu.source")).thenReturn(true);
        var opening = menus.openSession(reference, "menu.source", viewer ->
                new FoliaMenu(Component.text("导航"), 1, Map.of()));
        drain();
        var session = opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var other = new FoliaOnlinePlayerRef(reference.uuid(), reference.name(), UUID.randomUUID());
        var wrong = new FoliaMenuClick(other, session.id(), 0, ClickType.LEFT);
        assertTrue(menus.replaceForViewer(wrong, "", viewer -> fail("不同连接不能替换。"))
                .toCompletableFuture().isCompletedExceptionally());
        var source = new FoliaMenuClick(reference, session.id(), 0, ClickType.LEFT);
        var denied = menus.replaceForViewer(source, "menu.target", viewer -> fail("原窗口与目标窗口都需要权限。"));
        when(player.hasPermission("menu.source")).thenReturn(sourceAllowed);
        when(player.hasPermission("menu.target")).thenReturn(targetAllowed);
        drain();
        assertTrue(denied.toCompletableFuture().isCompletedExceptionally());
        verify(player).closeInventory();
        verify(player, times(1)).openInventory(any(Inventory.class));
    }

    @Test
    void closingSourceBeforeReplacementDispatchDoesNotReopenIt() throws Exception {
        var opening = menus.openSession(reference, new FoliaMenu(Component.text("目录"), 1, Map.of()));
        drain();
        var session = opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
        var click = new FoliaMenuClick(reference, session.id(), 0, ClickType.LEFT);
        var pending = menus.replaceForViewer(click, "", viewer -> fail("来源窗口已关闭。"));
        player.closeInventory();
        drain();
        assertTrue(pending.toCompletableFuture().isCompletedExceptionally());
        verify(player, times(1)).openInventory(any(Inventory.class));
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
        bukkit.verify(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(type),
                eq(Component.text("选择").insertion(MenuHighlights.TITLE_INSERTION))));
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
        var preview = new NamespacedKey("test", "preview");
        var items = mock(IFoliaItemRegistry.class);
        when(items.keys()).thenReturn(Set.of(subject, preview));
        when(items.modelCategories()).thenReturn(Map.of(subject, "tech", preview, "preview"));
        when(items.recipeCategories()).thenReturn(Map.of(subject, "materials"));
        when(items.recipeIcons()).thenReturn(Map.of(subject, paperIcon(subject)));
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
            assertNotNull(visible.get()[0]);
            assertNull(visible.get()[1]);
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
            assertNotNull(visible.get()[25]);
            navigate(window, 19);
            assertNotNull(visible.get()[0]);
            assertNotNull(visible.get()[1]);
            navigate(window, 47);
            assertNotNull(visible.get()[19]);
            navigate(window, 47);
            navigate(window, 47);
            assertNotNull(visible.get()[1]);
            assertNull(visible.get()[2]);
            navigate(window, 1);
            assertNotNull(visible.get()[0]);
            assertNull(visible.get()[1]);
            navigate(window, 0);
            assertNotNull(visible.get()[53]);
            assertNotNull(visible.get()[19]);
            assertNotNull(visible.get()[34]);
            verify(items, never()).create(eq(preview), anyInt());
            verify(player, never()).getInventory();
            verify(player, never()).hasPermission(FoliaItemBrowser.GIVE_PERMISSION);
            verify(player, times(1)).openInventory(any(Inventory.class));
        } finally {
            browser.close();
            recipes.close();
        }
    }

    private static RecipeIcon paperIcon(NamespacedKey key) {
        return new RecipeIcon(1, Material.PAPER.getKey(), key.getKey(), null, null);
    }

    /** 同一载体上只认原样品的身份。图标改数量、附加提示后均不再拿来解析配方键。 */
    private static IFoliaItemRegistry recipeItems(List<NamespacedKey> published) {
        var items = mock(IFoliaItemRegistry.class);
        var marker = new NamespacedKey("test", "identity");
        var categories = new HashMap<NamespacedKey, String>();
        var icons = new HashMap<NamespacedKey, RecipeIcon>();
        for (var key : published) {
            categories.put(key, "materials");
            icons.put(key, paperIcon(key));
        }
        when(items.recipeCategories()).thenReturn(Map.copyOf(categories));
        when(items.recipeIcons()).thenReturn(Map.copyOf(icons));
        when(items.keys()).thenReturn(Set.copyOf(published));
        when(items.create(any(), eq(1))).thenAnswer(call -> {
            NamespacedKey key = call.getArgument(0);
            var item = ItemStack.of(Material.PAPER);
            item.editMeta(meta -> meta.itemName(Component.text(key.getKey())));
            item.editPersistentDataContainer(data -> data.set(marker, PersistentDataType.STRING, key.asString()));
            return item;
        });
        when(items.keyOf(any())).thenAnswer(call -> {
            ItemStack item = call.getArgument(0);
            assertNull(item.getItemMeta().lore());
            return Optional.ofNullable(item.getPersistentDataContainer().get(marker, PersistentDataType.STRING))
                    .map(NamespacedKey::fromString);
        });
        return items;
    }

    @Test
    void recipeCountsAndBothDetailPagesExcludePrivateIdsAndPrivateMachines() throws Exception {
        preserveMenuIcons();
        var machine = new NamespacedKey("example", "processing");
        var hidden = new NamespacedKey("example", "hidden");
        var items = recipeItems(List.of(machine));
        when(items.keys()).thenReturn(Set.of(machine, hidden));
        when(items.recipeCategories()).thenReturn(Map.of(machine, "machines"));
        when(items.recipeNames()).thenReturn(Map.of(machine, "碾磨机"));
        var grinder = items.create(machine, 1);
        grinder.editMeta(meta -> meta.setItemModel(new NamespacedKey("teaneko", "machines/grinder")));
        when(items.create(machine, 1)).thenAnswer(call -> grinder.clone());
        var fallback = NamespacedKey.minecraft("grindstone");
        when(icons.menuFallback(any())).thenReturn(Optional.of(fallback));
        when(player.hasPermission(FoliaItemBrowser.RECIPE_PERMISSION)).thenReturn(true);
        var catalyst = new FoliaIngredient(FoliaIngredientMatchers.custom(hidden), 5, false);
        var secret = items.create(hidden, 1);
        IFoliaRecipeProvider declarations = ignored -> List.of(
                new FoliaProcessingRecipe(new NamespacedKey("example", "process"), machine,
                        List.of(catalyst), List.of(secret)),
                new FoliaProcessingRecipe(new NamespacedKey("example", "internal"), hidden,
                        List.of(catalyst), List.of(items.create(machine, 1))),
                FoliaStationRecipe.shapeless(hidden, secret, FoliaIngredientMatchers.custom(machine)));
        var recipes = new FoliaRecipeService(catalog(declarations), items);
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
            var lore = visible.get()[0].getItemMeta().lore();
            assertNotNull(lore);
            assertTrue(lore.contains(Component.text("左键 · 合成方式（0）", NamedTextColor.GREEN)));
            assertTrue(lore.contains(Component.text("右键 · 用途（1）", NamedTextColor.AQUA)));
            navigate(window, 0);
            assertEquals(Material.BARRIER, visible.get()[22].getType());
            navigate(window, 47);
            menus.onClick(click(window, ClickType.RIGHT, 0));
            drain();
            var uses = visible.get();
            var station = uses[22].getItemMeta();
            assertEquals(Component.text("机器加工 · 碾磨机", NamedTextColor.GOLD), station.itemName());
            assertEquals(List.of(Component.text("example:process", NamedTextColor.DARK_GRAY)), station.lore());
            assertEquals(fallback, station.getItemModel());
            navigate(window, 22);
            menus.onClick(click(window, ClickType.RIGHT, 22));
            drain();
            assertSame(uses, visible.get());
            assertNull(uses[53]);
            var unlisted = Component.text("图鉴未收录的物品", NamedTextColor.GRAY);
            assertEquals(unlisted, uses[19].getItemMeta().itemName());
            assertEquals(unlisted, uses[25].getItemMeta().itemName());
        } finally {
            browser.close();
            recipes.close();
        }
    }

    @Test
    void followsProductsAndAlternativesBackToTheExactUsageGroupWithoutLoopsOrPreview() throws Exception {
        preserveMenuIcons();
        var source = new NamespacedKey("test", "a");
        var product = new NamespacedKey("test", "b");
        var part = new NamespacedKey("test", "c");
        var preview = new NamespacedKey("test", "preview");
        var items = recipeItems(List.of(source, product, part));
        when(items.modelCategories()).thenReturn(Map.of(preview, "preview"));
        when(player.hasPermission(anyString())).thenReturn(true);
        var paper = ItemStack.of(Material.PAPER);
        var material = FoliaIngredientMatchers.custom(source);
        var component = FoliaIngredientMatchers.custom(part);
        var options = new ArrayList<>(Collections.nCopies(45, FoliaIngredientMatchers.exact(paper)));
        options.add(component);
        options.add(FoliaIngredientMatchers.custom(preview));
        var inputs = new ArrayList<>(Collections.nCopies(9, new FoliaIngredient(material, 1, true)));
        var candidates = FoliaIngredientMatchers.anyOf(options.toArray(IFoliaIngredientMatcher[]::new));
        inputs.add(new FoliaIngredient(candidates, 128, false));
        var outputs = new ArrayList<>(Collections.nCopies(9, paper));
        outputs.add(items.create(product, 1));
        outputs.add(items.create(preview, 1));
        IFoliaRecipeProvider provider = ignored -> List.of(
                FoliaStationRecipe.shaped(product, items.create(product, 1), Map.of('C', component), "C"),
                FoliaStationRecipe.shapeless(part, items.create(part, 1), FoliaIngredientMatchers.custom(product)),
                FoliaStationRecipe.shapeless(new NamespacedKey("test", "first"), paper, material),
                new FoliaProcessingRecipe(new NamespacedKey("test", "second"), product, inputs, outputs));
        var recipes = new FoliaRecipeService(catalog(provider), items);
        var browser = new FoliaItemBrowser(items, mock(), menus, recipes);
        try {
            recipes.initialize(plugin);
            browser.initialize(plugin);
            clearInvocations(items);
            var opening = browser.openRecipes(reference);
            drain();
            opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
            var window = displayed.get();
            var visible = observeContents(window);
            navigate(window, 0);
            menus.onClick(click(window, ClickType.RIGHT, 0));
            drain();
            assertEquals(Component.text("a"), visible.get()[0].getItemMeta().itemName());
            navigate(window, 53);
            navigate(window, 44);
            var group = Component.text("用途 · 2 / 2 · 第 2 / 2 组", NamedTextColor.GOLD);
            assertEquals(Material.PISTON, visible.get()[22].getType());
            assertEquals(Component.text("机器加工", NamedTextColor.GOLD), visible.get()[22].getItemMeta().itemName());
            assertEquals(group, visible.get()[49].getItemMeta().itemName());
            var unlisted = Component.text("图鉴未收录的物品", NamedTextColor.GRAY);
            assertEquals(unlisted, visible.get()[16].getItemMeta().itemName());
            var original = visible.get();
            navigate(window, 16);
            assertSame(original, visible.get());
            navigate(window, 15);
            assertEquals(Component.text("b"), visible.get()[34].getItemMeta().itemName());
            navigate(window, 19);
            assertEquals(Component.text("c"), visible.get()[34].getItemMeta().itemName());
            var nested = visible.get();
            navigate(window, 29);
            navigate(window, 34);
            assertSame(nested, visible.get());
            navigate(window, 50);
            assertEquals(Component.text("b"), visible.get()[34].getItemMeta().itemName());
            navigate(window, 50);
            assertEquals(group, visible.get()[49].getItemMeta().itemName());

            navigate(window, 9);
            var choices = visible.get();
            navigate(window, 0);
            assertSame(choices, visible.get());
            navigate(window, 53);
            assertEquals(Component.text("c"), visible.get()[0].getItemMeta().itemName());
            assertEquals(64, visible.get()[0].getAmount());
            assertEquals(unlisted, visible.get()[1].getItemMeta().itemName());
            navigate(window, 0);
            assertEquals(Component.text("c"), visible.get()[34].getItemMeta().itemName());
            navigate(window, 50);
            assertEquals(Component.text("c"), visible.get()[0].getItemMeta().itemName());
            assertNotNull(visible.get()[45]);
            assertNull(visible.get()[53]);
            navigate(window, 47);
            assertEquals(group, visible.get()[49].getItemMeta().itemName());
            navigate(window, 4);
            assertEquals(Material.BARRIER, visible.get()[22].getType());
            navigate(window, 47);
            assertEquals(group, visible.get()[49].getItemMeta().itemName());
            navigate(window, 47);
            assertEquals(Component.text("a"), visible.get()[0].getItemMeta().itemName());
            assertNull(visible.get()[3]);
            verify(items, never()).create(eq(preview), anyInt());
            verify(player, never()).getInventory();
            verify(player, never()).hasPermission(FoliaItemBrowser.GIVE_PERMISSION);
            verify(player, times(1)).openInventory(any(Inventory.class));
        } finally {
            browser.close();
            recipes.close();
        }
    }

    @Test
    void stopsAtSixteenQueriesAndRestoresTheSecondItemPage() throws Exception {
        preserveMenuIcons();
        var keys = IntStream.range(100, 146).mapToObj(index -> new NamespacedKey("test", "item_" + index)).toList();
        var items = recipeItems(keys);
        var chain = new ArrayList<IFoliaRecipe>();
        for (int i = 45; i > 29; i--) {
            var current = keys.get(i);
            var input = new FoliaIngredient(FoliaIngredientMatchers.custom(keys.get(i - 1)), 1, true);
            chain.add(new FoliaProcessingRecipe(current, current, List.of(input), List.of(items.create(current, 1))));
        }
        IFoliaRecipeProvider provider = ignored -> chain;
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
            navigate(window, 1);
            navigate(window, 53);
            navigate(window, 0);
            for (int i = 0; i < 15; i++) {
                navigate(window, 19);
            }
            var last = visible.get();
            assertEquals(Component.text("item_130"), last[4].getItemMeta().itemName());
            navigate(window, 19);
            assertSame(last, visible.get());
            for (int i = 0; i < 16; i++) {
                navigate(window, 47);
            }
            assertEquals(Component.text("item_145"), visible.get()[0].getItemMeta().itemName());
            assertNotNull(visible.get()[45]);
            assertNull(visible.get()[53]);
            navigate(window, 0);
            menus.onClick(click(window, ClickType.LEFT, 19));
            when(player.hasPermission(FoliaItemBrowser.RECIPE_PERMISSION)).thenReturn(false);
            drain();
            verify(player).closeInventory();
            verify(player, never()).getInventory();
        } finally {
            browser.close();
            recipes.close();
        }
    }

    @Test
    void recipeArtworkChangesOnlyWhenCrossingTheTableAndKeepsTheOriginalList() throws Exception {
        var pack = mock(ResourcePack.class);
        var id = UUID.randomUUID();
        when(pack.getId()).thenReturn(id);
        when(pack.getHash()).thenReturn(FoliaItemModelUtils.readPackDigest());
        bukkit.when(Bukkit::getServerResourcePack).thenReturn(pack);
        menus.close();
        menus.initialize(plugin);
        when(player.hasResourcePack()).thenReturn(true);
        menus.onPackStatus(new PlayerResourcePackStatusEvent(player, id,
                PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED));
        when(player.hasPermission(FoliaItemBrowser.RECIPE_PERMISSION)).thenReturn(true);
        preserveMenuIcons();
        var product = new NamespacedKey("test", "a");
        var source = new NamespacedKey("test", "b");
        var items = recipeItems(List.of(product, source));
        var powder = FoliaIngredientMatchers.exact(ItemStack.of(Material.GUNPOWDER));
        var bone = FoliaIngredientMatchers.exact(ItemStack.of(Material.BONE_MEAL));
        var result = items.create(product, 1);
        IFoliaRecipeProvider provider = ignored -> List.of(
                FoliaStationRecipe.shapeless(new NamespacedKey("test", "a"), result, powder, bone),
                FoliaStationRecipe.shapeless(new NamespacedKey("test", "b"), result,
                        FoliaIngredientMatchers.anyOf(powder, bone), FoliaIngredientMatchers.custom(source)));
        var recipes = new FoliaRecipeService(catalog(provider), items);
        var browser = new FoliaItemBrowser(items, mock(), menus, recipes);
        try {
            recipes.initialize(plugin);
            browser.initialize(plugin);
            var opening = browser.openRecipes(reference);
            drain();
            opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
            var listing = displayed.get();
            navigate(listing, 0);
            assertSame(listing, displayed.get());
            navigate(listing, 0);
            var table = displayed.get();
            assertNotSame(listing, table);
            verify(table, never()).setItem(eq(9), any());
            verify(table).setItem(eq(34), argThat(item -> item.getType() == Material.PAPER));
            var visible = observeContents(table);
            navigate(table, 53);
            assertSame(table, displayed.get());
            assertNull(visible.get()[9]);
            assertNotNull(visible.get()[19]);
            navigate(table, 19);
            var choices = displayed.get();
            assertNotSame(table, choices);
            verify(choices).setItem(eq(0), argThat(item -> item.getType() == Material.GUNPOWDER));
            navigate(choices, 47);
            var restored = displayed.get();
            assertNotSame(choices, restored);
            verify(restored).setItem(eq(51), argThat(item -> item.getType() == Material.ARROW));
            navigate(restored, 20);
            var empty = displayed.get();
            assertNotSame(restored, empty);
            verify(empty).setItem(eq(22), argThat(item -> item.getType() == Material.BARRIER));
            navigate(empty, 47);
            var second = displayed.get();
            assertNotSame(empty, second);
            verify(second).setItem(eq(51), argThat(item -> item.getType() == Material.ARROW));
            verify(second, never()).setItem(eq(9), any());
            navigate(second, 50);
            assertNotSame(second, displayed.get());
            var list = ArgumentCaptor.forClass(ItemStack[].class);
            verify(displayed.get()).setContents(list.capture());
            assertEquals(Material.PAPER, list.getValue()[0].getType());
            assertEquals(Material.PAPER, list.getValue()[1].getType());
            assertNull(list.getValue()[2]);
            verify(player, never()).getInventory();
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
        var result = registerRecipeProduct(items);
        result.setAmount(3);
        var recovered = ItemStack.of(Material.BONE_MEAL);
        recovered.setAmount(3);
        IFoliaRecipeProvider provider = ignored -> List.of(
                FoliaStationRecipe.shapeless(new NamespacedKey("test", "a"), result, powder, bone),
                FoliaStationRecipe.shapeless(new NamespacedKey("test", "b"), result,
                        FoliaIngredientMatchers.anyOf(powder, bone), bone, powder, bone, powder, bone,
                        powder, bone, powder),
                FoliaStationRecipe.shapeless(new NamespacedKey("test", "c"), recovered,
                        FoliaIngredientMatchers.exact(result)));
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
            assertEquals(Material.PAPER, visible.get()[0].getType());
            assertNull(visible.get()[1]);
            navigate(window, 0);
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
            menus.onClick(click(window, ClickType.RIGHT, 0));
            drain();
            assertEquals(Material.PAPER, visible.get()[0].getType());
            assertEquals(Material.KNOWLEDGE_BOOK, visible.get()[5].getType());
            assertEquals(Material.BONE_MEAL, visible.get()[34].getType());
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
        when(items.recipeCategories()).thenReturn(Map.of(key, "材料"));
        when(items.recipeIcons()).thenReturn(Map.of(key, paperIcon(key)));
        when(items.create(key, 1)).thenReturn(icon);
        when(icon.clone()).thenReturn(icon);
        when(icon.editMeta(any())).thenReturn(true);
        itemStacks.when(() -> ItemStack.of(any(Material.class))).thenReturn(icon);
        when(player.hasPermission(FoliaItemBrowser.RECIPE_PERMISSION)).thenReturn(true);
        var recipes = new FoliaRecipeService(List::of, items);
        var browser = new FoliaItemBrowser(items, mock(), menus, recipes);
        try {
            recipes.initialize(plugin);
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
            recipes.close();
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
        var tutorial = new FoliaModelTutorial(plugin.getDataFolder().getPath());
        when(scanner.getBeansWithAnnotation(FoliaMainMenuEntry.class))
                .thenReturn(Map.of("模型预览", IndependentPair.of(entry, tutorial)));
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

    /**
     * 从原始点击事件驱动投料，不用工坊类即可验证上下栏映射、会话隔离和提交边界。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.9.0
     * @version MC-1.14.0
     */
    @Nested
    class Deposit {
        private final PlayerInventory storage = mock();
        private final List<FoliaDepositMenu.Selection> selected = new ArrayList<>();
        private final List<FoliaDepositMenu.Selection> committed = new ArrayList<>();
        private final AtomicInteger unsubscribed = new AtomicInteger();
        private final CompletableFuture<Void> receipt = new CompletableFuture<>();
        private FoliaMenuSession session;
        private ItemStack item;
        private Inventory window;
        private Runnable changed;

        @BeforeEach
        void open() throws Exception {
            preserveMenuIcons();
            item = ItemStack.of(Material.PAPER);
            item.setAmount(9);
            var empty = ItemStack.of(Material.AIR).asQuantity(0);
            when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
            when(player.getItemOnCursor()).thenReturn(empty);
            when(player.getInventory()).thenReturn(storage);
            when(storage.getItem(anyInt())).thenAnswer(call -> item);
            when(player.hasPermission("test.deposit")).thenReturn(true);
            var opened = menus.openSession(reference, new FoliaMenu(Component.text("测试"), 3, Map.of()));
            drain();
            session = opened.toCompletableFuture().get(1, TimeUnit.SECONDS);
            window = displayed.get();
            var menu = new FoliaDepositMenu<FoliaDepositMenu.Selection>(Set.of(19), (viewer, source) -> {
                selected.add(source);
                return source;
            }, (viewer, quote) -> {
                var button = FoliaMenuButton.named(Material.BOOK, Component.text("上栏"));
                return quote == null ? Map.of(19, button)
                        : Map.of(19, button.withAction(action -> {
                            assertEquals(19, action.slot());
                            committed.add(quote);
                            return receipt;
                        }).withShiftClicks(), 25, button.withPlayerAction((click, owner) -> {}));
            });
            menus.watchDepositForViewer(reference, session.id(), "test.deposit", signal -> {
                changed = signal;
                return unsubscribed::incrementAndGet;
            }, menu);
        }

        @AfterEach
        void finish() {
            receipt.complete(null);
        }

        private InventoryClickEvent event(int raw, ClickType click) {
            var event = click(window, click, raw);
            var view = event.getView();
            int slot = raw < 27 ? raw : raw < 54 ? raw - 18 : raw - 54;
            when(view.getBottomInventory()).thenReturn(storage);
            when(view.convertSlot(raw)).thenReturn(slot);
            when(event.getClickedInventory()).thenReturn(raw < 27 ? window : storage);
            when(event.getSlot()).thenReturn(slot);
            when(event.getAction()).thenReturn(click == ClickType.LEFT
                    ? InventoryAction.PICKUP_ALL : InventoryAction.PICKUP_HALF);
            return event;
        }

        private void press(InventoryClickEvent event) {
            menus.onClick(event);
            verify(event).setCancelled(true);
            drain();
        }

        @ParameterizedTest
        @CsvSource({"27,9,LEFT,9", "53,35,RIGHT,1", "54,0,LEFT,9", "62,8,RIGHT,1"})
        void realStorageIndexNeedsASeparateArmedTargetAndSurvivesCloseAfterSubmit(
                int raw, int slot, ClickType click, int amount) throws Exception {
            menus.onClick(event(raw, click));
            drain();
            assertTrue(selected.isEmpty(), "首屏以前不能选料");
            press(event(19, ClickType.LEFT));
            press(event(raw, click));
            assertEquals(1, selected.size());
            var source = selected.getFirst();
            assertEquals(raw, source.rawSlot());
            assertEquals(slot, source.slot());
            assertEquals(9, source.count());
            assertEquals(amount, source.amount());
            source.stack().setAmount(3);
            assertEquals(9, item.getAmount());
            press(event(raw, ClickType.LEFT));
            press(event(19, ClickType.RIGHT));
            press(event(20, ClickType.LEFT));
            assertTrue(committed.isEmpty());
            menus.onClick(event(19, ClickType.LEFT));
            press(event(19, ClickType.LEFT));
            press(event(19, ClickType.LEFT));
            assertEquals(List.of(source), committed);
            session.close();
            drain();
            assertEquals(1, unsubscribed.get());
            assertFalse(receipt.isDone(), "关窗只释放观察，不撤销已受理的外部事务");
            receipt.complete(null);
            changed.run();
            drain();
            verify(player, times(1)).openInventory(any(Inventory.class));
            verify(storage, never()).setItem(anyInt(), any());
            verify(player, never()).setItemOnCursor(any());
        }

        @Test
        void shiftCannotSelectOrSubmitEvenWhenTheDepositButtonOptsIn() {
            drain();
            press(shiftClick(window, ClickType.SHIFT_LEFT, 27));
            assertTrue(selected.isEmpty());
            press(event(27, ClickType.LEFT));
            press(shiftClick(window, ClickType.SHIFT_RIGHT, 19));
            assertTrue(committed.isEmpty());
            press(event(19, ClickType.LEFT));
            assertEquals(selected, committed);
            assertEquals(1, committed.size());
            verify(storage, never()).setItem(anyInt(), any());
            verify(player, never()).setItemOnCursor(any());
        }

        @Test
        void rejectsOtherInventoryCursorModesAndNativeTransfers() {
            drain();
            for (var key : List.of(ClickType.SHIFT_LEFT, ClickType.DOUBLE_CLICK, ClickType.NUMBER_KEY,
                    ClickType.MIDDLE, ClickType.DROP, ClickType.SWAP_OFFHAND)) {
                press(event(27, key));
            }
            var denied = event(27, ClickType.LEFT);
            when(denied.isCancelled()).thenReturn(true);
            press(denied);
            var opposite = event(27, ClickType.LEFT);
            when(opposite.getClickedInventory()).thenReturn(mock(Inventory.class));
            press(opposite);
            var wrong = event(27, ClickType.LEFT);
            when(wrong.getSlot()).thenReturn(0);
            press(wrong);
            var bundle = event(27, ClickType.RIGHT);
            when(bundle.getAction()).thenReturn(InventoryAction.PICKUP_FROM_BUNDLE);
            press(bundle);
            press(event(63, ClickType.LEFT));
            press(event(-999, ClickType.LEFT));
            when(player.getGameMode()).thenReturn(GameMode.CREATIVE, GameMode.SPECTATOR, GameMode.SURVIVAL);
            press(event(27, ClickType.LEFT));
            press(event(27, ClickType.LEFT));
            when(player.getItemOnCursor()).thenReturn(item);
            press(event(27, ClickType.LEFT));
            assertTrue(selected.isEmpty());
            assertTrue(committed.isEmpty());
            verify(storage, never()).getItem(anyInt());
        }

        @Test
        void rechecksPhysicalComponentsQuantityCancellationAndPageAtDispatch() {
            drain();
            menus.onClick(event(27, ClickType.LEFT));
            item.setAmount(8);
            drain();
            assertTrue(selected.isEmpty());
            press(event(27, ClickType.RIGHT));
            press(event(25, ClickType.LEFT));
            press(event(19, ClickType.LEFT));
            press(event(27, ClickType.LEFT));
            menus.onClick(event(19, ClickType.LEFT));
            item.editMeta(meta -> meta.itemName(Component.text("已更换")));
            drain();
            press(event(27, ClickType.LEFT));
            menus.onClick(event(19, ClickType.LEFT));
            session.update(Map.of());
            drain();
            press(event(27, ClickType.LEFT));
            assertEquals(1, unsubscribed.get());
            assertEquals(3, selected.size());
            assertTrue(committed.isEmpty());
        }

        @Test
        void revokingPermissionBetweenSelectionAndDispatchClosesWithoutDebiting() {
            drain();
            press(event(54, ClickType.LEFT));
            menus.onClick(event(19, ClickType.LEFT));
            when(player.hasPermission("test.deposit")).thenReturn(false);
            drain();
            assertEquals(1, unsubscribed.get());
            verify(player).closeInventory();
            assertTrue(committed.isEmpty());
            assertEquals(9, item.getAmount());
        }
    }

    /**
     * 用已登记的实际通道和原版箱子同测两种入口，手动到期避免依赖调度时间。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @Nested
    class LargeChest {
        private final List<ILargeMenuPacket> responses = new ArrayList<>();
        private final List<String> actions = new ArrayList<>();
        private final AtomicInteger reads = new AtomicInteger();
        private PluginMessageListener listener;
        private FoliaMenuSession session;
        private AtomicReference<ItemStack[]> contents;
        private Runnable expire;
        private CompletableFuture<Void> timer;
        private UUID capability;

        @BeforeEach
        void listen() throws Exception {
            preserveMenuIcons();
            var registration = ArgumentCaptor.forClass(PluginMessageListener.class);
            verify(plugin.getServer().getMessenger()).registerIncomingPluginChannel(
                    eq(plugin), eq(ILargeMenuPacket.CHANNEL), registration.capture());
            listener = registration.getValue();
            doAnswer(call -> {
                byte[] data = call.getArgument(2);
                assertTrue(data.length <= ILargeMenuPacket.MAX_BYTES);
                responses.add(LargeMenuCodec.decodeServer(data));
                return null;
            }).when(player).sendPluginMessage(eq(plugin), eq(ILargeMenuPacket.CHANNEL), any(byte[].class));
            when(execution.runForPlayerLater(eq(reference), anyLong(), any())).thenAnswer(call -> {
                Consumer<Player> callback = call.getArgument(2);
                var pending = new CompletableFuture<Void>();
                expire = () -> {
                    callback.accept(player);
                    pending.complete(null);
                };
                timer = pending;
                return pending;
            });
            when(player.hasPermission("test.list")).thenReturn(true);
            openWindow();
        }

        private void openWindow() throws Exception {
            var opening = menus.openSession(reference, "test.list", ignored ->
                    new FoliaMenu(Component.text("图鉴"), Map.of()));
            drain();
            session = opening.toCompletableFuture().get(1, TimeUnit.SECONDS);
            var inventory = displayed.get();
            contents = observeContents(inventory);
            var visible = contents;
            when(inventory.getItem(anyInt())).thenAnswer(call -> visible.get()[call.getArgument(0, Integer.class)]);
        }

        private void post(ILargeMenuPacket packet) {
            listener.onPluginMessageReceived(ILargeMenuPacket.CHANNEL, player, LargeMenuCodec.encode(packet));
        }

        private void send(ILargeMenuPacket packet) {
            post(packet);
            drain();
        }

        private void handshake() {
            var nonce = UUID.randomUUID();
            send(new Hello(nonce));
            var challenge = assertInstanceOf(Challenge.class, responses.getLast());
            assertEquals(nonce, challenge.nonce());
            capability = challenge.capability();
            send(new Ready(capability));
        }

        /** 每个回调记录原条目、普通页码和原页内槽号，验证过滤后仍指向同一条目。 */
        private FoliaLargeChestMenu<Integer> listing(int count, boolean search) {
            var button = FoliaMenuButton.named(Material.PAPER, Component.text("物品"));
            var back = FoliaMenuButton.named(Material.ARROW, Component.text("返回"))
                    .withAction(click -> menus.update(click.player(), click.sessionId(), Map.of()));
            var pages = new FoliaPagedMenu<>(menus, 6, Component.text("公开"),
                    IntStream.rangeClosed(1, count).boxed().toList(),
                    (entry, page) -> button.withPlayerAction((click, viewer) ->
                            actions.add(entry + "/" + page + "/" + click.slot() + "/" + click.click())), back);
            return search ? new FoliaLargeChestMenu<>(pages, index -> {
                reads.incrementAndGet();
                return "小麦 TEA" + index;
            }) : new FoliaLargeChestMenu<>(pages);
        }

        private Offer offer(FoliaLargeChestMenu<Integer> menu) throws Exception {
            var shown = menu.show(session, 1);
            drain();
            shown.toCompletableFuture().get(1, TimeUnit.SECONDS);
            var offer = assertInstanceOf(Offer.class, responses.getLast());
            assertEquals(session.id(), offer.session());
            assertEquals(capability, offer.capability());
            var book = contents.get()[offer.markerSlot()];
            assertEquals(offer.marker(), book.getPersistentDataContainer().get(
                    NamespacedKey.fromString(ILargeMenuPacket.MARKER_KEY), PersistentDataType.STRING));
            assertEquals(1, Arrays.stream(contents.get()).filter(Objects::nonNull).count());
            return offer;
        }

        private Frame attach(Offer offer) {
            var binding = new Binding(offer.capability(), offer.session(), offer.revision(), 8);
            send(new Attach(offer.capability(), offer.session(), offer.revision(), binding.window()));
            var frame = assertInstanceOf(Frame.class, responses.getLast());
            assertEquals(binding, frame.binding());
            return frame;
        }

        @Test
        void enhancedRecipesSearchOnlyPublishedItemsAndReturnFromCraftAndUsage() throws Exception {
            handshake();
            when(player.hasPermission(anyString())).thenReturn(true);
            var crop = new NamespacedKey("test", "cat_tail_ear");
            var flour = new NamespacedKey("test", "flour");
            var preview = new NamespacedKey("test", "preview");
            var items = recipeItems(List.of(crop, flour));
            when(items.modelCategories()).thenReturn(Map.of(preview, "preview"));
            when(items.recipeNames()).thenReturn(Map.of(crop, "猫尾穗", flour, "面粉"));
            IFoliaRecipeProvider provider = ignored -> List.of(
                    FoliaStationRecipe.shapeless(crop, items.create(crop, 1),
                            FoliaIngredientMatchers.exact(ItemStack.of(Material.WHEAT))),
                    FoliaStationRecipe.shapeless(flour, items.create(flour, 1), FoliaIngredientMatchers.custom(crop)));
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
                when(window.getItem(anyInt())).thenAnswer(call -> visible.get()[call.getArgument(0, Integer.class)]);
                navigate(window, 0);
                var all = attach(assertInstanceOf(Offer.class, responses.getLast()));
                assertTrue(all.searchable());
                assertEquals(2, all.total());
                send(new Seen(all.binding()));
                send(new Search(all.binding(), "test:preview"));
                var empty = assertInstanceOf(Frame.class, responses.getLast());
                assertEquals(0, empty.total());
                assertTrue(empty.icons().isEmpty());
                send(new Seen(empty.binding()));
                send(new Search(empty.binding(), "尾穗"));
                var found = assertInstanceOf(Frame.class, responses.getLast());
                assertEquals(1, found.total());
                assertTrue(found.icons().getFirst().lore().contains(crop.asString()));
                send(new Seen(found.binding()));
                send(new Click(found.binding(), 0, false));
                assertInstanceOf(End.class, responses.getLast());
                assertEquals(Material.WHEAT, visible.get()[29].getType());
                assertEquals(Component.text(crop.getKey()), visible.get()[34].getItemMeta().itemName());
                navigate(window, 50);
                var restored = attach(assertInstanceOf(Offer.class, responses.getLast()));
                assertEquals("尾穗", restored.query());
                assertEquals(found.icons(), restored.icons());
                send(new Seen(restored.binding()));
                send(new Search(restored.binding(), "TEST:CAT_TAIL"));
                var byKey = assertInstanceOf(Frame.class, responses.getLast());
                assertEquals(found.icons(), byKey.icons());
                send(new Seen(byKey.binding()));
                send(new Click(byKey.binding(), 0, true));
                assertInstanceOf(End.class, responses.getLast());
                assertEquals(Component.text(flour.getKey()), visible.get()[34].getItemMeta().itemName());
                navigate(window, 50);
                var uses = attach(assertInstanceOf(Offer.class, responses.getLast()));
                assertEquals(byKey.query(), uses.query());
                send(new Seen(uses.binding()));
                send(new Search(uses.binding(), ""));
                var cleared = assertInstanceOf(Frame.class, responses.getLast());
                assertEquals(all.icons(), cleared.icons());
                send(new Seen(cleared.binding()));
                send(new Click(cleared.binding(), -1, false));
                assertInstanceOf(End.class, responses.getLast());
                verify(items, never()).create(eq(preview), anyInt());
                verify(player, never()).getInventory();
            } finally {
                browser.close();
                recipes.close();
            }
        }

        @Test
        void clientNeedsConnectionChallengeMatchingWindowAndCompleteVisibleFrame() throws Exception {
            var menu = listing(71, false);
            send(new Hello(UUID.randomUUID()));
            var challenge = assertInstanceOf(Challenge.class, responses.getLast());
            send(new Ready(UUID.randomUUID()));
            menu.show(session, 1);
            drain();
            assertEquals(Material.PAPER, contents.get()[0].getType());
            assertEquals(54, contents.get().length);
            capability = challenge.capability();
            send(new Ready(capability));
            assertEquals(1, responses.size(), "迟到的握手不能接管已经显示的普通分页");
            var offer = offer(menu);
            var waiting = contents.get()[offer.markerSlot()];
            contents.get()[offer.markerSlot()] = null;
            send(new Attach(capability, session.id(), offer.revision(), 8));
            assertSame(offer, responses.getLast());
            contents.get()[offer.markerSlot()] = waiting;
            send(new Attach(UUID.randomUUID(), session.id(), offer.revision(), 8));
            send(new Attach(capability, UUID.randomUUID(), offer.revision(), 8));
            assertSame(offer, responses.getLast());
            var frame = attach(offer);
            assertFalse(frame.searchable());
            assertEquals(71, frame.icons().size());
            var first = frame.binding();
            send(new Click(first, 53, false));
            navigate(displayed.get(), 0);
            assertTrue(actions.isEmpty(), "首帧不完整时不能由任一入口触发动作");
            send(new Seen(first));
            assertTrue(timer.isCancelled());
            send(new Search(first, "小麦"));
            send(new Search(first, ""));
            send(new Click(new Binding(capability, first.session(), first.revision(), 9), 53, false));
            send(new Click(first, 71, false));
            assertSame(frame, responses.getLast());
            assertTrue(actions.isEmpty());
            post(new Click(first, 53, false));
            post(new Click(first, 53, false));
            drain();
            assertEquals(List.of("54/2/8/LEFT"), actions);
            var next = assertInstanceOf(Frame.class, responses.getLast()).binding();
            assertTrue(next.revision() > first.revision());
            send(new Seen(next));
            send(new Click(first, 53, false));
            send(new Click(next, 54, true));
            assertEquals(List.of("54/2/8/LEFT", "55/2/9/RIGHT"), actions);
            next = assertInstanceOf(Frame.class, responses.getLast()).binding();
            send(new Seen(next));
            send(new Browse(next, 12));
            var bottom = assertInstanceOf(Frame.class, responses.getLast());
            assertEquals(12, bottom.offset());
            assertEquals(59, bottom.icons().size());
            send(new Seen(bottom.binding()));
            send(new Click(bottom.binding(), 58, false));
            assertEquals("71/2/25/LEFT", actions.getLast());
            verify(player, never()).getInventory();
        }

        @Test
        void filteredScrollResumesOnlyAfterSeenAndCannotOperateAfterOrdinaryNavigation() throws Exception {
            handshake();
            var menu = listing(145, true);
            var initial = attach(offer(menu));
            assertTrue(initial.searchable());
            assertEquals(84, initial.icons().size());
            assertEquals(0, reads.get());
            send(new Seen(initial.binding()));
            send(new Search(initial.binding(), " 小麦 tea "));
            var filtered = assertInstanceOf(Frame.class, responses.getLast());
            send(new Seen(filtered.binding()));
            send(new Browse(filtered.binding(), 60));
            var scrolled = assertInstanceOf(Frame.class, responses.getLast());
            assertEquals(60, scrolled.offset());
            assertEquals(145, reads.get(), "滚动复用原过滤结果");
            send(new Seen(scrolled.binding()));
            send(new Click(scrolled.binding(), -1, false));
            assertInstanceOf(End.class, responses.getLast());
            assertTrue(Arrays.stream(contents.get()).allMatch(Objects::isNull));
            openWindow();
            var restored = attach(offer(menu));
            assertEquals(scrolled.query(), restored.query());
            assertEquals(scrolled.offset(), restored.offset());
            send(new Seen(restored.binding()));
            send(new Click(scrolled.binding(), 0, false));
            assertTrue(actions.isEmpty());
            send(new Search(restored.binding(), "tea145"));
            var one = assertInstanceOf(Frame.class, responses.getLast());
            assertEquals(0, one.offset());
            assertEquals(1, one.total());
            send(new Seen(one.binding()));
            send(new Click(one.binding(), 0, true));
            assertEquals(List.of("145/4/9/RIGHT"), actions);
            var renewed = assertInstanceOf(Frame.class, responses.getLast()).binding();
            send(new Seen(renewed));
            send(new Search(renewed, "没有这个"));
            var empty = assertInstanceOf(Frame.class, responses.getLast());
            assertTrue(empty.icons().isEmpty());
            send(new Seen(empty.binding()));
            send(new Click(empty.binding(), 0, true));
            assertEquals(1, actions.size());
            send(new Release(empty.binding()));
            assertInstanceOf(End.class, responses.getLast());
            assertEquals(Material.PAPER, contents.get()[0].getType());
            navigate(displayed.get(), 0);
            assertEquals("1/1/0/LEFT", actions.getLast());
        }

        @Test
        void lostOfferOrFragmentsRevokeTheOverlayAndLateTrafficCannotReopenIt() throws Exception {
            handshake();
            var menu = listing(4, true);
            var pending = offer(menu);
            var late = expire;
            expire.run();
            drain();
            assertInstanceOf(End.class, responses.getLast());
            assertEquals(Material.PAPER, contents.get()[0].getType());
            send(new Attach(capability, pending.session(), pending.revision(), 9));
            assertInstanceOf(End.class, responses.getLast());
            var next = offer(menu);
            var oldOfferDeadline = expire;
            var frame = attach(next);
            late.run();
            oldOfferDeadline.run();
            drain();
            assertSame(frame, responses.getLast());
            expire.run();
            drain();
            assertInstanceOf(End.class, responses.getLast());
            send(new Seen(frame.binding()));
            send(new Click(frame.binding(), 0, false));
            assertTrue(actions.isEmpty());
            var open = attach(offer(menu));
            send(new Seen(open.binding()));
            var removed = mock(PlayerUnregisterChannelEvent.class);
            when(removed.getChannel()).thenReturn(ILargeMenuPacket.CHANNEL);
            when(removed.getPlayer()).thenReturn(player);
            menus.onMenuChannelRemoved(removed);
            drain();
            assertEquals(Material.PAPER, contents.get()[0].getType());
            send(new Click(open.binding(), 0, false));
            assertTrue(actions.isEmpty());
            assertEquals(0, reads.get());
        }

        @Test
        void longTooltipsSplitOnlyAtIconBoundariesAndUnsupportedTextFallsBack() throws Exception {
            handshake();
            var line = Component.text("麦".repeat(124));
            var button = FoliaMenuButton.named(Material.PAPER, Component.text("物品"),
                    Collections.nCopies(12, line)).withPlayerAction((click, viewer) -> actions.add("确认"));
            var pages = new FoliaPagedMenu<>(menus, 6, Component.text("图鉴"),
                    IntStream.range(0, 18).boxed().toList(), (entry, page) -> button, null);
            var invitation = offer(new FoliaLargeChestMenu<>(pages));
            int start = responses.size();
            var last = attach(invitation);
            int next = 0;
            for (var part : responses.subList(start, responses.size())) {
                var frame = assertInstanceOf(Frame.class, part);
                assertEquals(last.binding(), frame.binding());
                assertEquals(next, frame.start());
                next += frame.icons().size();
            }
            assertTrue(responses.size() > start + 1);
            assertEquals(18, next);
            send(new Click(last.binding(), 0, false));
            assertTrue(actions.isEmpty());
            send(new Seen(last.binding()));
            send(new Click(last.binding(), 0, false));
            assertEquals(List.of("确认"), actions);

            var oversized = new FoliaPagedMenu<>(menus, 6, Component.text("图鉴"), List.of(1),
                    (entry, page) -> FoliaMenuButton.named(Material.PAPER, Component.text("词".repeat(129))), null);
            var pending = offer(new FoliaLargeChestMenu<>(oversized));
            send(new Attach(capability, pending.session(), pending.revision(), 8));
            assertInstanceOf(End.class, responses.getLast());
            assertEquals(Material.PAPER, contents.get()[0].getType(), "超出增强协议时仍能查看普通分页");
        }

        @Test
        void closingDisconnectingAndRestartingRetireOldCallbacksAndCapabilities() throws Exception {
            handshake();
            var menu = listing(3, true);
            var first = attach(offer(menu));
            var oldTimer = expire;
            session.close();
            drain();
            assertTrue(timer.isCancelled());
            oldTimer.run();
            send(new Seen(first.binding()));
            send(new Search(first.binding(), "tea"));
            assertEquals(0, reads.get());
            verify(player, times(1)).openInventory(any(Inventory.class));

            openWindow();
            var next = attach(offer(menu));
            send(new Seen(next.binding()));
            post(new Click(next.binding(), 0, false));
            var quit = mock(PlayerQuitEvent.class);
            when(quit.getPlayer()).thenReturn(player);
            menus.onQuit(quit);
            drain();
            assertTrue(session.closed().toCompletableFuture().isDone());
            assertTrue(actions.isEmpty());
            openWindow();
            int before = responses.size();
            send(new Ready(capability));
            menu.show(session, 1);
            drain();
            assertEquals(before, responses.size());
            assertEquals(Material.PAPER, contents.get()[0].getType());
            var oldCapability = capability;
            handshake();
            assertNotEquals(oldCapability, capability);
            var restored = attach(offer(menu));
            send(new Seen(restored.binding()));
            send(new Click(next.binding(), 0, false));
            menus.close();
            drain();
            verify(plugin.getServer().getMessenger()).unregisterIncomingPluginChannel(
                    plugin, ILargeMenuPacket.CHANNEL, listener);
            menus.initialize(plugin);
            int count = responses.size();
            send(new Hello(UUID.randomUUID()));
            send(new Click(restored.binding(), 0, false));
            assertEquals(count, responses.size());
            assertTrue(actions.isEmpty());
        }

        @Test
        void queuedClickAndSearchAreRevokedBeforePermissionOrWindowChanges() throws Exception {
            handshake();
            var menu = listing(3, true);
            var frame = attach(offer(menu));
            send(new Seen(frame.binding()));
            post(new Click(frame.binding(), 1, false));
            entityTasks.remove().run();
            session.update(Map.of());
            drain();
            assertTrue(actions.isEmpty());
            assertInstanceOf(End.class, responses.getLast());
            frame = attach(offer(menu));
            send(new Seen(frame.binding()));
            post(new Search(frame.binding(), "tea"));
            when(player.hasPermission("test.list")).thenReturn(false);
            drain();
            verify(player).closeInventory();
            assertEquals(0, reads.get());
            assertTrue(session.closed().toCompletableFuture().isDone());
            send(new Click(frame.binding(), 1, false));
            verify(player, times(1)).openInventory(any(Inventory.class));
        }
    }

    /** 使用带名称的图鉴物品作为配方查询目标，普通原料和产物仍保留各自的原版身份。 */
    private static ItemStack registerRecipeProduct(IFoliaItemRegistry items) {
        var key = new NamespacedKey("test", "fertilizer");
        var prototype = ItemStack.of(Material.PAPER);
        prototype.editMeta(meta -> meta.itemName(Component.text("测试肥料")));
        when(items.recipeCategories()).thenReturn(Map.of(key, "supplies"));
        when(items.recipeIcons()).thenReturn(Map.of(key, paperIcon(key)));
        when(items.keys()).thenReturn(Set.of(key));
        when(items.create(key, 1)).thenAnswer(call -> prototype.asQuantity(1));
        when(items.keyOf(any())).thenAnswer(call -> prototype.isSimilar(call.getArgument(0))
                ? Optional.of(key) : Optional.empty());
        return prototype;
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
