package org.zexnocs.teaneko.mc.core.render;

import io.papermc.paper.event.player.PlayerClientLoadedWorldEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.view.IViewPacket;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 验证首次加载、已装但停用、重登与关闭时客户端安装公告的连接隔离。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.5.0
 * @version MC-1.5.0
 */
class FoliaClientNoticeTest {
    private static final String INSTALL = "https://github.com/example/downloads/tree/main/render";
    private static final String DOWNLOAD = "https://example.org/files/client.jar";
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final FoliaPlayerDirectory players = mock(FoliaPlayerDirectory.class);
    private final ILogger logger = mock(ILogger.class);
    private final Player player = mock(Player.class);
    private final PlayerJoinEvent join = mock(PlayerJoinEvent.class);
    private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
    private final FoliaOnlinePlayerRef reference = new FoliaOnlinePlayerRef(UUID.randomUUID(), "View", UUID.randomUUID());
    @TempDir
    Path directory;

    @BeforeEach
    void prepare() {
        when(player.getUniqueId()).thenReturn(reference.uuid());
        when(join.getPlayer()).thenReturn(player);
        when(players.referenceOf(player)).thenReturn(reference);
        when(execution.supplyAsync(any())).thenAnswer(call -> {
            Supplier<?> action = call.getArgument(0);
            return CompletableFuture.completedFuture(action.get());
        });
        when(execution.runForPlayer(eq(reference), any())).thenAnswer(call -> {
            Consumer<Player> action = call.getArgument(1);
            tasks.add(() -> action.accept(player));
            return CompletableFuture.completedFuture(null);
        });
    }

    @AfterEach
    void verifyLogs() {
        verifyNoMoreInteractions(logger);
    }

    @Test
    void firstWorldGetsOnePrivateRecommendationWithConfiguredLink() {
        try (var notice = new FoliaClientNotice(directory, INSTALL, DOWNLOAD, execution, players, logger)) {
            var loaded = new PlayerClientLoadedWorldEvent(player, false);
            notice.onLoaded(loaded);
            notice.onJoin(join);
            notice.onLoaded(new PlayerClientLoadedWorldEvent(player, true));
            assertTrue(tasks.isEmpty());
            notice.onLoaded(loaded);
            notice.onLoaded(loaded);
            tasks.remove().run();
            assertTrue(tasks.isEmpty());
            var delivered = ArgumentCaptor.forClass(Component.class);
            verify(player).sendMessage(delivered.capture());
            var value = delivered.getValue();
            var content = PlainTextComponentSerializer.plainText().serialize(value);
            assertTrue(content.contains("建议安装 TeaNeko Render"));
            assertTrue(content.contains("原版也能正常游玩"));
            var buttons = value.children().stream().filter(child -> child.clickEvent() != null).toList();
            assertEquals(2, buttons.size());
            assertTrue(buttons.stream().allMatch(button -> button.hoverEvent() != null));
            assertEquals(ClickEvent.openUrl(INSTALL), buttons.getFirst().clickEvent());
            assertEquals(ClickEvent.openUrl(DOWNLOAD), buttons.getLast().clickEvent());
            verify(player, never()).sendPluginMessage(any(), anyString(), any());
        }
    }

    @Test
    void registeredEvenWhenDisabledAndLateRegistrationSkipTheMessage() {
        try (var notice = new FoliaClientNotice(directory, INSTALL, DOWNLOAD, execution, players, logger)) {
            var loaded = new PlayerClientLoadedWorldEvent(player, false);
            notice.onJoin(join);
            when(player.getListeningPluginChannels()).thenReturn(Set.of(IViewPacket.CHANNEL));
            notice.onLoaded(loaded);
            assertTrue(tasks.isEmpty());
            when(player.getListeningPluginChannels()).thenReturn(Set.of());
            notice.onJoin(join);
            notice.onLoaded(loaded);
            when(player.getListeningPluginChannels()).thenReturn(Set.of(IViewPacket.CHANNEL));
            tasks.remove().run();
            verify(player, never()).sendMessage(any(Component.class));
        }
    }

    @Test
    void quitAndShutdownRevokePendingAndDequeuedNotifications() {
        var notice = new FoliaClientNotice(directory, INSTALL, DOWNLOAD, execution, players, logger);
        try (notice) {
            var quit = mock(PlayerQuitEvent.class);
            when(quit.getPlayer()).thenReturn(player);
            notice.onJoin(join);
            notice.onQuit(quit);
            notice.onLoaded(new PlayerClientLoadedWorldEvent(player, false));
            assertTrue(tasks.isEmpty());
            notice.onJoin(join);
            notice.onLoaded(new PlayerClientLoadedWorldEvent(player, false));
        }
        tasks.remove().run();
        verify(player, never()).sendMessage(any(Component.class));
    }

    @Test
    void lateEventsFromPreviousConnectionCannotSuppressNewLoginOrChangeConfiguredPage() {
        try (var notice = new FoliaClientNotice(directory, "https://example.net/install", "",
                execution, players, logger)) {
            notice.onJoin(join);
            var old = mock(Player.class);
            when(old.getUniqueId()).thenReturn(reference.uuid());
            when(players.referenceOf(old)).thenThrow(new CancellationException());
            notice.onLoaded(new PlayerClientLoadedWorldEvent(old, false));
            var quit = mock(PlayerQuitEvent.class);
            when(quit.getPlayer()).thenReturn(old);
            notice.onQuit(quit);
            notice.onLoaded(new PlayerClientLoadedWorldEvent(player, false));
            tasks.remove().run();
            var delivered = ArgumentCaptor.forClass(Component.class);
            verify(player).sendMessage(delivered.capture());
            assertEquals(ClickEvent.openUrl("https://example.net/install"),
                    delivered.getValue().children().getLast().clickEvent());
        }
    }

    @Test
    void invalidDownloadLocationCannotBecomeAChatAction() {
        assertThrows(IllegalArgumentException.class, () -> {
            try (var ignored = new FoliaClientNotice(directory, "file:///private/path", null,
                    execution, players, logger)) {
                fail("本地路径不应成为玩家安装地址。");
            }
        });
    }
}
