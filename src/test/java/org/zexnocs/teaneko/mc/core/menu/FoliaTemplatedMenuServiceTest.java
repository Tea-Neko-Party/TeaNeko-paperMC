package org.zexnocs.teaneko.mc.core.menu;

import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.framework.pair.IndependentPair;
import org.zexnocs.teaneko.core.framework.pair.Pair;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.menu.api.FoliaMenuTemplateBinding;
import org.zexnocs.teaneko.mc.core.menu.api.IFoliaTemplatedMenu;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplate;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateService;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaTemplatedMenuService;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 验证模板声明缓存、响应式行为重新绑定和异步请求所属生命周期。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
class FoliaTemplatedMenuServiceTest {
    private IBeanScanner scanner;
    private FoliaExecutionService execution;
    private FoliaMenuService menus;
    private FoliaMenuTemplateService templates;
    private FoliaTemplatedMenuService service;
    private FoliaOnlinePlayerRef player;
    private FoliaMenuSession handle;
    private JavaPlugin plugin;
    private ActionMenu customizer;
    private CompletableFuture<Void> closed;
    private final AtomicReference<Consumer<Set<String>>> changes = new AtomicReference<>();
    private final AtomicReference<FoliaMenuTemplate> template = new AtomicReference<>();
    private final AtomicReference<FoliaMenu> opened = new AtomicReference<>();
    private final AtomicReference<Map<Integer, FoliaMenuButton>> updated = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        scanner = mock(IBeanScanner.class);
        execution = mock(FoliaExecutionService.class);
        menus = mock(FoliaMenuService.class);
        templates = mock(FoliaMenuTemplateService.class);
        player = new FoliaOnlinePlayerRef(UUID.randomUUID(), "模板测试玩家");
        ItemStack icon = mock(ItemStack.class);
        when(icon.serializeAsBytes()).thenReturn(new byte[]{1, 2, 3});
        customizer = new ActionMenu(icon);
        Map<String, Pair<FoliaMenuTemplateBinding, IFoliaTemplatedMenu>> bindings = Map.of("actionMenu",
                IndependentPair.of(ActionMenu.class.getAnnotation(FoliaMenuTemplateBinding.class), customizer));
        when(scanner.getBeansWithAnnotationAndInterface(FoliaMenuTemplateBinding.class, IFoliaTemplatedMenu.class))
                .thenReturn(bindings);
        doReturn(ActionMenu.class).when(scanner).getBeanClass(customizer, IFoliaTemplatedMenu.class);
        Player borrowed = mock(Player.class);
        doAnswer(call -> {
            Function<Player, ?> action = call.getArgument(1);
            try {
                return CompletableFuture.completedFuture(action.apply(borrowed));
            } catch (RuntimeException exception) {
                return CompletableFuture.failedFuture(exception);
            }
        }).when(execution).supplyForPlayer(eq(player), any());
        template.set(new FoliaMenuTemplate("actions", "操作", 2, Map.of()));
        when(templates.find("actions")).thenAnswer(ignored -> Optional.ofNullable(template.get()));
        when(templates.ready()).thenReturn(CompletableFuture.completedStage(null));
        doAnswer(call -> {
            Consumer<Set<String>> callback = call.getArgument(0);
            changes.set(callback);
            return (AutoCloseable) () -> changes.compareAndSet(callback, null);
        }).when(templates).onReload(any());
        handle = mock(FoliaMenuSession.class);
        when(handle.id()).thenReturn(UUID.randomUUID());
        when(handle.player()).thenReturn(player);
        closed = new CompletableFuture<>();
        when(handle.closed()).thenReturn(closed.minimalCompletionStage());
        when(handle.close()).thenAnswer(ignored -> {
            closed.complete(null);
            return CompletableFuture.completedStage(null);
        });
        doAnswer(call -> {
            opened.set(call.getArgument(1));
            return CompletableFuture.completedStage(handle);
        }).when(menus).openSession(eq(player), any(IFoliaInventoryMenu.class));
        doAnswer(call -> {
            updated.set(call.getArgument(0));
            return CompletableFuture.completedStage(null);
        }).when(handle).update(any());
        plugin = mock(JavaPlugin.class);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("模板绑定测试"));
        service = new FoliaTemplatedMenuService(scanner, execution, menus, templates);
        service.initialize(plugin);
    }

    @AfterEach
    void tearDown() {
        if (service != null) {
            service.close();
        }
    }

    @Test
    void refreshRebindsActionsWithoutRuntimeScanning() throws Exception {
        assertSame(handle, service.open(player, ActionMenu.class).toCompletableFuture().get(1, TimeUnit.SECONDS));
        var click = new FoliaMenuClick(player, handle.id(), 0, ClickType.LEFT);
        try (var work = new StageScope()) {
            var viewer = mock(Player.class);
            opened.get().buttons().get(0).execute(click, viewer, work).toCompletableFuture().get(1, TimeUnit.SECONDS);
            assertEquals(1, customizer.actions.get());
            service.refresh(handle).toCompletableFuture().get(1, TimeUnit.SECONDS);
            updated.get().get(0).execute(click, viewer, work).toCompletableFuture().get(1, TimeUnit.SECONDS);
            assertEquals(3, customizer.actions.get());
        }
        changes.get().accept(Set.of("actions"));
        changes.get().accept(Set.of("actions"));
        assertEquals(4, customizer.renders.get());
        verify(scanner, times(1)).getBeansWithAnnotationAndInterface(
                FoliaMenuTemplateBinding.class, IFoliaTemplatedMenu.class);
        verify(scanner, times(1)).getBeanClass(customizer, IFoliaTemplatedMenu.class);
        verify(menus, times(1)).openSession(eq(player), any(IFoliaInventoryMenu.class));
        verify(handle, times(3)).update(any());
    }

    @Test
    void customizerCannotOpenOrRefreshItsOwnRenderingBranch() throws Exception {
        var opening = new AtomicReference<CompletableFuture<FoliaMenuSession>>();
        customizer.duringRender = () -> {
            if (customizer.renders.get() == 1) {
                opening.set(service.open(player, ActionMenu.class).toCompletableFuture());
            }
        };
        service.open(player, ActionMenu.class).toCompletableFuture().get(1, TimeUnit.SECONDS);
        var openFailure = assertThrows(ExecutionException.class, () -> opening.get().get(1, TimeUnit.SECONDS));
        assertInstanceOf(IllegalStateException.class, openFailure.getCause());
        verify(menus).openSession(eq(player), any(IFoliaInventoryMenu.class));

        var nested = new AtomicReference<CompletableFuture<Void>>();
        customizer.duringRender = () -> {
            if (customizer.renders.get() == 2) {
                nested.set(service.refresh(handle).toCompletableFuture());
            }
        };
        service.refresh(handle).toCompletableFuture().get(1, TimeUnit.SECONDS);
        var refreshFailure = assertThrows(ExecutionException.class, () -> nested.get().get(1, TimeUnit.SECONDS));
        assertInstanceOf(IllegalStateException.class, refreshFailure.getCause());
        assertEquals(2, customizer.renders.get());
        service.refresh(handle).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals(3, customizer.renders.get());
    }

    @Test
    void refreshDuringAnUpdateWaitsForExactlyOneFollowUp() throws Exception {
        service.open(player, ActionMenu.class).toCompletableFuture().get(1, TimeUnit.SECONDS);
        var firstUpdate = new CompletableFuture<Void>();
        var lastUpdate = new CompletableFuture<Void>();
        when(handle.update(any())).thenReturn(firstUpdate).thenReturn(lastUpdate);
        var first = service.refresh(handle).toCompletableFuture();
        changes.get().accept(Set.of("actions"));
        var next = service.refresh(handle).toCompletableFuture();
        firstUpdate.complete(null);
        assertFalse(first.isDone());
        assertFalse(next.isDone());
        lastUpdate.complete(null);
        CompletableFuture.allOf(first, next).get(1, TimeUnit.SECONDS);
        assertEquals(3, customizer.renders.get());
        verify(handle, times(2)).update(any());
    }

    @Test
    void retiredSessionCannotBeRefreshed() throws Exception {
        service.open(player, ActionMenu.class).toCompletableFuture().get(1, TimeUnit.SECONDS);
        closed.complete(null);
        assertThrows(ExecutionException.class,
                () -> service.refresh(handle).toCompletableFuture().get(1, TimeUnit.SECONDS));
        changes.get().accept(Set.of("actions"));
        verify(handle, never()).update(any());
    }

    @Test
    void aRescanCannotReenterOrBlockOpeningThePublishedMenu() throws Exception {
        try (var readers = Executors.newVirtualThreadPerTaskExecutor()) {
            var calls = new AtomicInteger();
            doAnswer(invocation -> {
                if (calls.incrementAndGet() == 1) {
                    assertSame(handle, readers.submit(() -> service.open(player, ActionMenu.class))
                            .get(2, TimeUnit.SECONDS).toCompletableFuture().get(2, TimeUnit.SECONDS));
                    assertThrows(IllegalStateException.class, service::reload);
                }
                return Map.of();
            }).when(scanner).getBeansWithAnnotationAndInterface(
                    FoliaMenuTemplateBinding.class, IFoliaTemplatedMenu.class);
            service.reload();
            assertEquals(1, calls.get());
            var removed = service.open(player, ActionMenu.class).toCompletableFuture();
            assertThrows(ExecutionException.class, () -> removed.get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void closingWhileResolvingDeclarationsCannotPublishANewSubscription() {
        service.close();
        doAnswer(invocation -> {
            service.close();
            return Map.of();
        }).when(scanner).getBeansWithAnnotationAndInterface(
                FoliaMenuTemplateBinding.class, IFoliaTemplatedMenu.class);
        assertThrows(IllegalStateException.class, () -> service.initialize(plugin));
        assertNull(changes.get());
    }

    @Test
    void failedDeclarationRescanKeepsThePublishedBindings() throws Exception {
        when(scanner.getBeansWithAnnotationAndInterface(FoliaMenuTemplateBinding.class, IFoliaTemplatedMenu.class))
                .thenThrow(new IllegalArgumentException("声明扫描失败。"));
        assertThrows(IllegalArgumentException.class, service::reload);
        assertSame(handle, service.open(player, ActionMenu.class).toCompletableFuture().get(1, TimeUnit.SECONDS));
    }

    @Test
    void closeCancelsPendingEntityRequestAndReenableDoesNotReviveTheOldOpen() {
        var entityResult = new CompletableFuture<Object>();
        var task = new AtomicReference<Runnable>();
        doAnswer(call -> {
            Function<Player, ?> action = call.getArgument(1);
            task.set(() -> {
                try {
                    entityResult.complete(action.apply(mock(Player.class)));
                } catch (RuntimeException exception) {
                    entityResult.completeExceptionally(exception);
                }
            });
            return entityResult;
        }).when(execution).supplyForPlayer(eq(player), any());
        var pending = service.open(player, ActionMenu.class).toCompletableFuture();
        assertFalse(pending.isDone());
        service.close();
        assertTrue(pending.isCompletedExceptionally());
        assertTrue(entityResult.isCancelled());
        service.initialize(plugin);
        task.get().run();
        verify(menus, never()).openSession(eq(player), any(IFoliaInventoryMenu.class));
        assertEquals(0, customizer.renders.get());
    }

    @Test
    void firstLoadDoesNotKeepPlayerRequestsWaitingOnTheSharedFileStage() {
        when(templates.ready()).thenReturn(new CompletableFuture<>());
        when(templates.find("actions")).thenThrow(new IllegalStateException("菜单模板正在加载，请稍后重试。"));
        var result = service.open(player, ActionMenu.class).toCompletableFuture();
        assertTrue(result.isCompletedExceptionally());
        verify(templates, never()).ready();
        verify(menus, never()).openSession(eq(player), any(IFoliaInventoryMenu.class));
    }

    @Test
    void lateOpenedWindowIsClosedInsteadOfJoiningTheNewLifecycle() {
        var delayed = new CompletableFuture<FoliaMenuSession>();
        when(menus.openSession(eq(player), any(IFoliaInventoryMenu.class))).thenReturn(delayed);
        var pending = service.open(player, ActionMenu.class).toCompletableFuture();
        assertFalse(pending.isDone());
        service.close();
        assertTrue(pending.isCompletedExceptionally());
        service.initialize(plugin);
        assertTrue(delayed.complete(handle));
        verify(handle, times(1)).close();
        changes.get().accept(Set.of("actions"));
        verify(handle, never()).update(any());
    }

    @Test
    void closeCancelsEveryCoalescedRefreshObserver() throws Exception {
        service.open(player, ActionMenu.class).toCompletableFuture().get(1, TimeUnit.SECONDS);
        var delayed = new CompletableFuture<Void>();
        when(handle.update(any())).thenReturn(delayed);
        var first = service.refresh(handle).toCompletableFuture();
        var second = service.refresh(handle).toCompletableFuture();
        assertFalse(first.isDone());
        assertFalse(second.isDone());
        service.close();
        assertTrue(first.isCompletedExceptionally());
        assertTrue(second.isCompletedExceptionally());
        delayed.complete(null);
        verify(handle, times(1)).update(any());
    }

    @Test
    void previousSubscriptionCannotRefreshANewLifecycle() throws Exception {
        Consumer<Set<String>> oldSubscription = changes.get();
        service.close();
        service.initialize(plugin);
        service.open(player, ActionMenu.class).toCompletableFuture().get(1, TimeUnit.SECONDS);
        oldSubscription.accept(Set.of("actions"));
        verify(handle, never()).update(any());
    }

    /**
     * 使用每次渲染的业务版本生成动作，便于验证刷新仍重新接入代码行为。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @FoliaMenuTemplateBinding(template = "actions")
    private static final class ActionMenu implements IFoliaTemplatedMenu {
        private final ItemStack icon;
        private Runnable duringRender = () -> {};
        private final AtomicInteger renders = new AtomicInteger();
        private final AtomicInteger actions = new AtomicInteger();

        private ActionMenu(ItemStack icon) {
            this.icon = icon;
        }

        /** 在测试实体回调中为当前模板添加代码按钮。 */
        @Override
        public void customize(FoliaOnlinePlayerRef player, FoliaMenuBuilder menu) {
            int version = renders.incrementAndGet();
            duringRender.run();
            menu.button(0, new FoliaMenuButton(icon, ignored -> {
                actions.addAndGet(version);
                return CompletableFuture.completedStage(null);
            }));
        }
    }
}
