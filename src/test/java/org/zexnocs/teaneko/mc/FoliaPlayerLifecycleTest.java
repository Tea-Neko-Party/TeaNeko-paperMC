package org.zexnocs.teaneko.mc;

import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerHideEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.feature.home.HomeService;
import org.zexnocs.teaneko.mc.feature.home.command.completion.HomeNameCompletionProvider;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 使用注册给服务端的玩家监听器，验证目录索引与预加载只接受当前轮次的事件。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.0.0
 * @version MC-1.8.0
 */
class FoliaPlayerLifecycleTest {
    @Test
    void closingDuringEventRegistrationCannotReactivateEitherListener() {
        var plugin = mock(JavaPlugin.class);
        var server = mock(Server.class);
        var manager = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(manager);
        when(server.getOfflinePlayers()).thenReturn(new OfflinePlayer[0]);
        var directory = new FoliaPlayerDirectory();
        var homes = mock(HomeService.class);
        var provider = new HomeNameCompletionProvider(homes, mock(ILogger.class));
        doAnswer(invocation -> {
            directory.close();
            return null;
        }).doAnswer(invocation -> {
            provider.close();
            return null;
        }).when(manager).registerEvents(any(), eq(plugin));
        try {
            assertAll(
                    () -> assertThrows(IllegalStateException.class, () -> directory.initialize(plugin)),
                    () -> assertThrows(IllegalStateException.class, () -> provider.initialize(plugin)));
            assertTrue(directory.knownPlayerNames().isEmpty());
            verify(homes, never()).preloadHomeNames(any());
        } finally {
            provider.close();
            directory.close();
        }
    }

    @Test
    void closingWhileEnumeratingOnlinePlayersStopsTheRemainingPreloads() {
        var plugin = mock(JavaPlugin.class);
        var server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        var first = mock(Player.class);
        var second = mock(Player.class);
        var firstId = UUID.randomUUID();
        var secondId = UUID.randomUUID();
        when(first.getUniqueId()).thenReturn(firstId);
        when(second.getUniqueId()).thenReturn(secondId);
        doReturn(List.of(first, second)).when(server).getOnlinePlayers();
        var homes = mock(HomeService.class);
        var provider = new HomeNameCompletionProvider(homes, mock(ILogger.class));
        when(homes.preloadHomeNames(any())).thenAnswer(invocation -> {
            provider.close();
            return CompletableFuture.completedFuture(null);
        });
        try {
            assertThrows(IllegalStateException.class, () -> provider.initialize(plugin));
            verify(homes).preloadHomeNames(firstId);
            verify(homes, never()).preloadHomeNames(secondId);
        } finally {
            provider.close();
        }
    }

    @Test
    void failedOnlinePreloadRegistrationInvalidatesAlreadySubmittedWork() {
        var plugin = mock(JavaPlugin.class);
        var server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        var first = mock(Player.class);
        var second = mock(Player.class);
        var firstId = UUID.randomUUID();
        when(first.getUniqueId()).thenReturn(firstId);
        when(second.getUniqueId()).thenThrow(new IllegalArgumentException("读取在线玩家标识失败"));
        doReturn(List.of(first, second)).when(server).getOnlinePlayers();
        var homes = mock(HomeService.class);
        when(homes.preloadHomeNames(firstId)).thenReturn(CompletableFuture.completedFuture(null));
        var provider = new HomeNameCompletionProvider(homes, mock(ILogger.class));
        try {
            assertThrows(IllegalArgumentException.class, () -> provider.initialize(plugin));
            verify(homes).preloadHomeNames(firstId);
            verify(homes).clearCachedHomeNames();
            doReturn(List.of()).when(server).getOnlinePlayers();
            provider.initialize(plugin);
        } finally {
            provider.close();
        }
    }

    @Test
    void staleLoginEventsCannotReachTheNextDirectoryOrPreloader() throws Exception {
        var plugin = mock(JavaPlugin.class);
        var server = mock(Server.class);
        var manager = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(manager);
        when(server.getOfflinePlayers()).thenReturn(new OfflinePlayer[0]);
        var homes = mock(HomeService.class);
        var id = UUID.randomUUID();
        var login = mock(AsyncPlayerPreLoginEvent.class);
        when(login.getUniqueId()).thenReturn(id);
        when(login.getName()).thenReturn("Neko");
        when(homes.preloadHomeNames(id)).thenReturn(CompletableFuture.completedFuture(null));
        var directory = new FoliaPlayerDirectory();
        var provider = new HomeNameCompletionProvider(homes, mock(ILogger.class));
        try {
            directory.initialize(plugin);
            provider.initialize(plugin);
            provider.close();
            directory.close();
            directory.initialize(plugin);
            provider.initialize(plugin);
            var registered = ArgumentCaptor.forClass(Listener.class);
            verify(manager, times(4)).registerEvents(registered.capture(), same(plugin));
            var listeners = registered.getAllValues();
            deliver(listeners.subList(0, 2), login);
            assertTrue(directory.knownPlayerNames().isEmpty());
            verify(homes, never()).preloadHomeNames(id);

            deliver(listeners.subList(2, 4), login);
            assertEquals(id, directory.findKnown("neko").orElseThrow().uuid());
            verify(homes).preloadHomeNames(id);
            var player = mock(Player.class);
            when(player.getUniqueId()).thenReturn(id);
            when(player.getName()).thenReturn("Neko");
            var join = mock(PlayerJoinEvent.class);
            when(join.getPlayer()).thenReturn(player);
            var quit = mock(PlayerQuitEvent.class);
            when(quit.getPlayer()).thenReturn(player);
            var self = mock(Runnable.class);
            var others = mock(Runnable.class);
            try (var view = directory.watchVisiblePlayers(id, self);
                 var other = directory.watchVisiblePlayers(UUID.randomUUID(), others)) {
                deliver(listeners.subList(2, 4), join);
                verify(self).run();
                verify(others).run();
                var hidden = mock(PlayerHideEntityEvent.class);
                when(hidden.getPlayer()).thenReturn(player);
                when(hidden.getEntity()).thenReturn(mock(Player.class));
                deliver(listeners.subList(2, 4), hidden);
                verify(self, times(2)).run();
                verifyNoMoreInteractions(others);
            }
            var original = directory.referenceOf(player);
            assertTrue(directory.isOnline(original));
            assertEquals(original, directory.findOnline("neko").orElseThrow());
            deliver(listeners.subList(0, 2), quit);
            assertEquals(List.of("Neko"), directory.onlinePlayerNames());
            deliver(listeners.subList(2, 4), quit);
            assertTrue(directory.findOnline(id.toString()).isEmpty());
            verifyNoMoreInteractions(self, others);
            assertFalse(directory.isOnline(original));

            var reconnected = mock(Player.class);
            when(reconnected.getUniqueId()).thenReturn(id);
            when(reconnected.getName()).thenReturn("Neko");
            when(join.getPlayer()).thenReturn(reconnected);
            deliver(listeners.subList(2, 4), join);
            deliver(listeners.subList(2, 4), quit);
            assertFalse(directory.isOnline(original));
            assertTrue(directory.isOnline(directory.referenceOf(reconnected)));
            assertThrows(CancellationException.class, () -> directory.referenceOf(player));
        } finally {
            provider.close();
            directory.close();
        }
        assertTrue(directory.knownPlayerNames().isEmpty());
    }

    /** 从实际注册对象的事件注解发现回调，内部监听器无需公开供测试访问。 */
    static void deliver(List<Listener> listeners, Event event) throws Exception {
        for (var listener : listeners) {
            for (var method : listener.getClass().getMethods()) {
                if (method.isAnnotationPresent(EventHandler.class) && method.getParameterCount() == 1
                        && method.getParameterTypes()[0].isInstance(event)) {
                    EventExecutor.create(method, method.getParameterTypes()[0].asSubclass(Event.class))
                            .execute(listener, event);
                }
            }
        }
    }
}
