package org.zexnocs.teaneko.mc.core.render;

import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.ViaAPI;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import io.papermc.paper.event.player.PlayerClientLoadedWorldEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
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

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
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
 * 验证客户端版本与安装地址的匹配、旧配置兼容，以及首次加载、停用、重登与关闭时的连接隔离。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.5.0
 * @version MC-1.12.0
 */
class FoliaClientNoticeTest {
    private static final String INSTALL = "https://github.com/example/downloads/tree/main/render";
    private static final String DOWNLOAD = "https://example.org/files/client.jar";
    private static final String RELEASES = "https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/";
    private final YamlConfiguration config = new YamlConfiguration();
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
    void prepare() throws IOException {
        try (var input = getClass().getResourceAsStream("/config.yml")) {
            assertNotNull(input);
            config.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(input, StandardCharsets.UTF_8)));
        }
        when(player.getProtocolVersion()).thenReturn(777);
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

    private FoliaClientNotice notice() {
        return new FoliaClientNotice(directory, FoliaClientRelease.load(config, logger), false,
                execution, players, logger);
    }

    @AfterEach
    void verifyLogs() {
        verifyNoMoreInteractions(logger);
    }

    @Test
    void firstWorldGetsOnePrivateRecommendationWithConfiguredLink() {
        config.set("render.install-url", INSTALL);
        config.set("render.download-url", DOWNLOAD);
        try (var notice = notice()) {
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
        try (var notice = notice()) {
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
        var notice = notice();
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
        config.set("render.install-url", "https://example.net/install");
        config.set("render.download-url", "");
        try (var notice = notice()) {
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
    void eachLoginReceivesOnlyItsOwnReleaseAndHoverText() {
        try (var notice = notice()) {
            var loaded = new PlayerClientLoadedWorldEvent(player, false);
            when(player.getProtocolVersion()).thenReturn(776, 777);
            for (int login = 0; login < 2; login++) {
                notice.onJoin(join);
                notice.onLoaded(loaded);
                tasks.remove().run();
            }
            var delivered = ArgumentCaptor.forClass(Component.class);
            verify(player, times(2)).sendMessage(delivered.capture());
            assertRelease(delivered.getAllValues().getFirst(), "26.2", "1.6.0-beta.1", true);
            assertRelease(delivered.getAllValues().getLast(), "26.3", "1.6.0", false);
        }
    }

    private static void assertRelease(Component notice, String game, String version, boolean preview) {
        var plain = PlainTextComponentSerializer.plainText();
        var text = plain.serialize(notice);
        assertTrue(text.contains(game));
        assertEquals(preview, text.contains("测试版"));
        var buttons = notice.children().stream().filter(child -> child.clickEvent() != null).toList();
        assertEquals(2, buttons.size());
        assertEquals(ClickEvent.openUrl(RELEASES + "tag/v" + version), buttons.getFirst().clickEvent());
        assertEquals(ClickEvent.openUrl(RELEASES + "download/v" + version + "/TeaNeko-Render-" + game
                + "-" + version + ".jar"), buttons.getLast().clickEvent());
        for (var button : buttons) {
            var details = button.hoverEvent();
            assertNotNull(details);
            assertTrue(plain.serialize(assertInstanceOf(Component.class, details.value())).contains(game));
        }
    }

    @Test
    void viaVersionUsesTheOriginalConnectionEvenWhenFoliaReportsTheServerProtocol() {
        ViaAPI<?> api = mock(ViaAPI.class);
        when(api.getPlayerProtocolVersion(reference.uuid())).thenReturn(ProtocolVersion.v26_2, ProtocolVersion.unknown);
        try (var via = mockStatic(Via.class);
             var notice = new FoliaClientNotice(directory, FoliaClientRelease.load(config, logger), true,
                     execution, players, logger)) {
            via.when(Via::getAPI).thenReturn(api);
            var loaded = new PlayerClientLoadedWorldEvent(player, false);
            notice.onJoin(join);
            notice.onLoaded(loaded);
            tasks.remove().run();
            var delivered = ArgumentCaptor.forClass(Component.class);
            verify(player).sendMessage(delivered.capture());
            assertRelease(delivered.getValue(), "26.2", "1.6.0-beta.1", true);
            notice.onJoin(join);
            notice.onLoaded(loaded);
            assertTrue(tasks.isEmpty());
            verify(player, never()).getProtocolVersion();
        }
    }

    @Test
    void unsupportedClientsNeverReceiveAnotherVersionsJar() {
        when(player.getProtocolVersion()).thenReturn(-1, 778);
        try (var notice = notice()) {
            for (int login = 0; login < 2; login++) {
                notice.onJoin(join);
                notice.onLoaded(new PlayerClientLoadedWorldEvent(player, false));
            }
            assertTrue(tasks.isEmpty());
            verify(player, never()).sendMessage(any(Component.class));
        }
    }

    @Test
    void legacyOverridesAndOptOutsDoNotRedirectOtherVersions() {
        config.set("render.install-url", INSTALL);
        config.set("render.download-url", DOWNLOAD);
        when(player.getProtocolVersion()).thenReturn(776);
        try (var notice = notice()) {
            notice.onJoin(join);
            notice.onLoaded(new PlayerClientLoadedWorldEvent(player, false));
            tasks.remove().run();
            var delivered = ArgumentCaptor.forClass(Component.class);
            verify(player).sendMessage(delivered.capture());
            assertRelease(delivered.getValue(), "26.2", "1.6.0-beta.1", true);
        }
        config.set("render.download-url", "");
        var releases = FoliaClientRelease.load(config, logger);
        assertEquals(Set.of(776, 777), releases.keySet());
        assertTrue(releases.values().stream().allMatch(release -> release.download() == null));
        config.set("render.install-url", " ");
        assertTrue(FoliaClientRelease.load(config, logger).isEmpty());
    }

    @Test
    void partialOverridesPreserveTheOtherReleaseAndAllowDisablingOneVersion() {
        config.set("render.clients.776.install-url", INSTALL);
        config.set("render.clients.776.download-url", "");
        var releases = FoliaClientRelease.load(config, logger);
        assertEquals(ClickEvent.openUrl(INSTALL), releases.get(776).guide());
        assertNull(releases.get(776).download());
        assertEquals(ClickEvent.openUrl(RELEASES + "tag/v1.6.0"), releases.get(777).guide());
        config.set("render.clients.776.install-url", "");
        assertEquals(Set.of(777), FoliaClientRelease.load(config, logger).keySet());
    }

    @Test
    void invalidLocationsAreIsolatedAndNeverBecomeAChatAction() {
        config.set("render.clients.776.install-url", "file:///private/path");
        config.set("render.clients.777.download-url", "https://user:password@example.org/private.jar");
        assertTrue(FoliaClientRelease.load(config, logger).isEmpty());
        verify(logger).warn(eq("方块渲染"), contains("render.clients.776"));
        verify(logger).warn(eq("方块渲染"), contains("render.clients.777"));
    }
}
