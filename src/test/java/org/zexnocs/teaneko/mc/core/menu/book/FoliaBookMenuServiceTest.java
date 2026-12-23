package org.zexnocs.teaneko.mc.core.menu.book;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.actuator.task.TaskScope;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 通过原生回调入口验证书本确认身份、替换、有限寿命和关闭后的结果收尾。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class FoliaBookMenuServiceTest {
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final Player player = mock(Player.class);
    private final FoliaOnlinePlayerRef reference = new FoliaOnlinePlayerRef(UUID.randomUUID(), "读者");
    private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
    private final List<CompletableFuture<Void>> scheduled = new ArrayList<>();
    private final List<ClickCallback<Audience>> callbacks = new ArrayList<>();
    private final JavaPlugin plugin = mock(JavaPlugin.class);
    private final FoliaBookMenuService service = new FoliaBookMenuService(execution);
    private MockedStatic<?> clickEvents;

    @BeforeEach
    void initialize() {
        when(player.getUniqueId()).thenReturn(reference.uuid());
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
        clickEvents = mockStatic(ClickEvent.class, CALLS_REAL_METHODS);
        clickEvents.when(() -> ClickEvent.callback(any(), any(ClickCallback.Options.class))).thenAnswer(call -> {
            callbacks.add(call.getArgument(0));
            return ClickEvent.runCommand("/test-book-confirm");
        });
        Server server = mock(Server.class);
        PluginManager manager = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(manager);
        service.initialize(plugin);
    }

    @AfterEach
    void release() {
        service.close();
        drain();
        clickEvents.close();
    }

    @Test
    void confirmsOnlyTheOwnerAndOnlyOnceInTheEntityDomain() throws Exception {
        var result = service.open(reference, menu(Duration.ofMinutes(2))).toCompletableFuture();
        var observed = new AtomicInteger();
        result.thenAccept(ignored -> observed.incrementAndGet());
        drain();
        var openedBook = ArgumentCaptor.forClass(Book.class);
        verify(player).openBook(openedBook.capture());
        assertEquals(2, openedBook.getValue().pages().size());
        assertNotNull(openedBook.getValue().pages().getLast().clickEvent());
        Player another = mock(Player.class);
        when(another.getUniqueId()).thenReturn(UUID.randomUUID());
        callbacks.getFirst().accept(another);
        assertTrue(tasks.isEmpty());
        assertFalse(result.isDone());
        callbacks.getFirst().accept(player);
        callbacks.getFirst().accept(player);
        assertFalse(result.isDone());
        assertEquals(1, tasks.size());
        drain();
        assertEquals(reference, result.get(1, TimeUnit.SECONDS).player());
        assertEquals(1, observed.get());
        callbacks.getFirst().accept(player);
        assertTrue(tasks.isEmpty());
    }

    @Test
    void confirmationAndCancellationResumeTheOpeningBranch() throws Exception {
        var branch = new TaskScope<String>();
        var success = branch.where("书本请求").call(() -> service.open(reference, menu(Duration.ofMinutes(2))))
                .thenApply(submit -> branch.orElse("空"));
        drain();
        callbacks.getFirst().accept(player);
        branch.where("平台确认").run(this::drain);
        assertEquals("书本请求", success.toCompletableFuture().get(2, TimeUnit.SECONDS));

        var cancelled = branch.where("后续书本").call(() -> service.open(reference, menu(Duration.ofMinutes(2))))
                .exceptionallyCompose(failure -> CompletableFuture.failedStage(
                        new IllegalStateException(branch.orElse("空"), failure)));
        drain();
        branch.where("平台关闭").run(() -> service.cancel(reference));
        var failure = assertThrows(ExecutionException.class,
                () -> cancelled.toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertEquals("后续书本", failure.getCause().getMessage());
    }

    @Test
    void replacementRejectsEarlierCallbacksAndCancellationEndsTheSameResult() {
        var first = service.open(reference, menu(Duration.ofMinutes(2))).toCompletableFuture();
        drain();
        var second = service.open(reference, menu(Duration.ofMinutes(2))).toCompletableFuture();
        drain();
        assertTrue(first.isCompletedExceptionally());
        callbacks.getFirst().accept(player);
        assertTrue(tasks.isEmpty());
        assertFalse(second.isDone());
        service.cancel(reference);
        assertTrue(second.isCompletedExceptionally());
        callbacks.getLast().accept(player);
        assertTrue(tasks.isEmpty());
    }

    @Test
    void aCallbackFromThePreviousLifecycleStopsBeforeReadingThePlayer() throws Exception {
        var first = service.open(reference, menu(Duration.ofMinutes(2))).toCompletableFuture();
        drain();
        var obsolete = callbacks.getFirst();
        service.close();
        assertTrue(first.isCompletedExceptionally());
        service.initialize(plugin);
        var second = service.open(reference, menu(Duration.ofMinutes(2))).toCompletableFuture();
        drain();
        clearInvocations(player);
        obsolete.accept(player);
        verifyNoInteractions(player);
        assertTrue(tasks.isEmpty());
        callbacks.getLast().accept(player);
        drain();
        assertEquals(reference, second.get(1, TimeUnit.SECONDS).player());
    }

    @Test
    void expiryCompletesTheResultWithoutPollingOrAPlayerCallback() {
        var result = service.open(reference, menu(Duration.ofMillis(10))).toCompletableFuture();
        ExecutionException failure = assertThrows(ExecutionException.class, () -> result.get(1, TimeUnit.SECONDS));
        assertInstanceOf(TimeoutException.class, failure.getCause());
        drain();
        verify(player, never()).openBook(any(Book.class));
    }

    @Test
    void quitShutdownAndEntityDispatchFailureEndPendingResults() {
        var quit = service.open(reference, menu(Duration.ofMinutes(2))).toCompletableFuture();
        drain();
        var event = mock(PlayerQuitEvent.class);
        when(event.getPlayer()).thenReturn(player);
        service.onQuit(event);
        assertTrue(quit.isCompletedExceptionally());
        var stopped = service.open(reference, menu(Duration.ofMinutes(2))).toCompletableFuture();
        service.close();
        assertTrue(stopped.isCompletedExceptionally());
        drain();
        assertTrue(service.open(reference, menu(Duration.ofMinutes(2))).toCompletableFuture()
                .isCompletedExceptionally());
    }

    @Test
    void replacementAndShutdownWithdrawPendingEntityActionsButNotSharedObservers() {
        var first = service.open(reference, menu(Duration.ofMinutes(1)));
        assertTrue(first.toCompletableFuture().cancel(false));
        assertFalse(scheduled.getFirst().isDone());
        var next = service.open(reference, menu(Duration.ofMinutes(1)));
        assertTrue(scheduled.getFirst().isCancelled());
        drain();
        assertEquals(1, callbacks.size());
        callbacks.getFirst().accept(player);
        var confirmation = scheduled.getLast();
        assertFalse(confirmation.isDone());
        service.close();
        assertTrue(confirmation.isCancelled());
        assertTrue(next.toCompletableFuture().isCompletedExceptionally());
    }

    @Test
    void entityDispatchFailureIsVisibleToTheCaller() {
        when(execution.runForPlayer(eq(reference), any())).thenReturn(
                CompletableFuture.failedFuture(new IllegalStateException("玩家实体已退休。")));
        var result = service.open(reference, menu(Duration.ofMinutes(2))).toCompletableFuture();
        assertTrue(result.isCompletedExceptionally());
    }

    private FoliaBookMenu menu(Duration lifetime) {
        return new FoliaBookMenu(Component.text("确认"), Component.text("服务器"),
                List.of(Component.text("请确认操作")), Component.text("确认"), lifetime);
    }

    private void drain() {
        while (!tasks.isEmpty()) {
            tasks.removeFirst().run();
        }
    }
}
