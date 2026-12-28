package org.zexnocs.teaneko.mc.feature.itembrowser;

import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.Messenger;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.view.IRecipePacket;
import org.zexnocs.teaneko.view.IRecipePacket.Clear;
import org.zexnocs.teaneko.view.IRecipePacket.Hello;
import org.zexnocs.teaneko.view.IRecipePacket.Page;
import org.zexnocs.teaneko.view.IRecipePacket.Renew;
import org.zexnocs.teaneko.view.RecipeCatalog;
import org.zexnocs.teaneko.view.RecipeCatalogCodec;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Logger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.view.IRecipePacket.CHANNEL;

/**
 * 从实际登记的消息入口驱动连接和延迟回调，核对发给玩家的目录、撤销和续期帧。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
class FoliaRecipeChannelTest {
    private final JavaPlugin plugin = mock();
    private final Messenger messenger = mock();
    private final FoliaRecipeService recipes = mock();
    private final FoliaPlayerDirectory players = mock();
    private final FoliaExecutionService execution = mock();
    private final FoliaRecipeChannel channel = new FoliaRecipeChannel(recipes, players, execution);
    private final Player player = mock();
    private final UUID nonce = UUID.randomUUID();
    private final List<IRecipePacket> sent = new ArrayList<>();
    private final ArrayDeque<Runnable> pending = new ArrayDeque<>();
    private FoliaOnlinePlayerRef current = new FoliaOnlinePlayerRef(UUID.randomUUID(), "玩家", UUID.randomUUID());
    private RecipeCatalog catalog = new RecipeCatalog(List.of(new RecipeCatalog.IItem.Vanilla("minecraft:paper")), List.of());
    private PluginMessageListener listener;
    private boolean allowed;
    private boolean entityDomain;

    @BeforeEach
    void attach() {
        var server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(server.getMessenger()).thenReturn(messenger);
        when(server.getPluginManager()).thenReturn(mock());
        when(recipes.catalog()).thenAnswer(call -> catalog);
        when(players.referenceOf(player)).thenAnswer(call -> current);
        when(players.isOnline(any())).thenAnswer(call -> current.equals(call.getArgument(0)));
        when(player.hasPermission("teaneko.recipe.browse")).thenAnswer(call -> {
            assertTrue(entityDomain);
            return allowed;
        });
        doAnswer(call -> {
            assertTrue(entityDomain);
            sent.add(RecipeCatalogCodec.decodeServer(call.getArgument(2)));
            return null;
        }).when(player).sendPluginMessage(eq(plugin), eq(CHANNEL), any());
        when(execution.supplyForPlayer(any(), any())).thenAnswer(call -> {
            FoliaOnlinePlayerRef ref = call.getArgument(0);
            Function<Player, ?> action = call.getArgument(1);
            var result = new CompletableFuture<>();
            pending.add(() -> {
                if (!ref.equals(current)) {
                    result.cancel(false);
                } else if (!result.isDone()) {
                    entityDomain = true;
                    try {
                        result.complete(action.apply(player));
                    } finally {
                        entityDomain = false;
                    }
                }
            });
            return result;
        });
        when(execution.supplyAsync(any())).thenAnswer(call -> {
            Supplier<?> action = call.getArgument(0);
            var result = new CompletableFuture<>();
            pending.add(() -> {
                if (!result.isDone()) {
                    assertFalse(entityDomain);
                    result.complete(action.get());
                }
            });
            return result;
        });
        channel.initialize(plugin);
        var capture = ArgumentCaptor.forClass(PluginMessageListener.class);
        verify(messenger).registerIncomingPluginChannel(eq(plugin), eq(CHANNEL), capture.capture());
        listener = capture.getValue();
    }

    @AfterEach
    void close() {
        channel.close();
        drain();
    }

    @Test
    void subscribesOnlyOnDemandAndRequiresFullDeliveryAfterPermissionLoss() {
        var wrongDirection = RecipeCatalogCodec.encode(new Clear(nonce, 1));
        listener.onPluginMessageReceived(CHANNEL, player, wrongDirection);
        listener.onPluginMessageReceived("example:other", player, RecipeCatalogCodec.encode(new Hello(nonce, "")));
        assertTrue(pending.isEmpty());
        subscribe(nonce, "");
        drain();
        var denied = assertInstanceOf(Clear.class, sent.removeFirst());
        verifyNoInteractions(recipes);

        allowed = true;
        String known = RecipeCatalogCodec.prepare(catalog).revision();
        subscribe(nonce, known);
        drain();
        var full = assertInstanceOf(Page.class, sent.removeFirst());
        assertTrue(full.epoch() > denied.epoch());
        assertEquals(catalog, RecipeCatalogCodec.assemble(List.of(full)));
        allowed = false;
        subscribe(nonce, known);
        drain();
        var revoked = assertInstanceOf(Clear.class, sent.removeFirst());
        assertTrue(revoked.epoch() > full.epoch());
        allowed = true;
        subscribe(nonce, known);
        drain();
        var restored = assertInstanceOf(Page.class, sent.removeFirst());
        assertTrue(restored.epoch() > revoked.epoch());
        assertTrue(sent.isEmpty());
        verify(execution, times(1)).supplyAsync(any());
    }

    @Test
    void coalescesPendingRequestsAndRenewsOnlyTheSameRuntimeOnTheSameLogin() {
        allowed = true;
        for (int i = 0; i < 30; i++) {
            subscribe(nonce, "");
        }
        drain();
        var first = assertInstanceOf(Page.class, sent.removeFirst());
        assertTrue(sent.isEmpty());
        subscribe(nonce, first.revision());
        drain();
        var renewal = assertInstanceOf(Renew.class, sent.removeFirst());
        assertTrue(renewal.epoch() > first.epoch());
        assertEquals(first.revision(), renewal.revision());
        UUID replacement = UUID.randomUUID();
        subscribe(replacement, first.revision());
        drain();
        assertEquals(replacement, assertInstanceOf(Page.class, sent.removeFirst()).nonce());

        subscribe(replacement, first.revision());
        pending.removeFirst().run();
        current = new FoliaOnlinePlayerRef(current.uuid(), current.name(), UUID.randomUUID());
        drain();
        assertTrue(sent.isEmpty());
        subscribe(replacement, first.revision());
        drain();
        assertInstanceOf(Page.class, sent.removeFirst());
        verify(execution, times(1)).supplyAsync(any());
    }

    @Test
    void lateEncodingNeverPublishesAReplacedCatalogOrAShutDownSession() {
        allowed = true;
        subscribe(nonce, "");
        pending.removeFirst().run();
        catalog = new RecipeCatalog(List.of(new RecipeCatalog.IItem.Vanilla("minecraft:iron_ingot")), List.of());
        drain();
        assertInstanceOf(Clear.class, sent.removeFirst());
        subscribe(nonce, "");
        drain();
        assertEquals(catalog, RecipeCatalogCodec.assemble(List.of(assertInstanceOf(Page.class, sent.removeFirst()))));

        catalog = new RecipeCatalog(List.of(), List.of());
        subscribe(nonce, "");
        pending.removeFirst().run();
        channel.close();
        subscribe(nonce, "");
        drain();
        assertTrue(sent.isEmpty());
        verify(messenger).unregisterIncomingPluginChannel(plugin, CHANNEL, listener);
        verify(messenger).unregisterOutgoingPluginChannel(plugin, CHANNEL);
    }

    @Test
    void permissionChangeStopsAnIncompleteBatchAndInvalidatesItsEpoch() {
        allowed = true;
        var entries = IntStream.range(0, 1000).<RecipeCatalog.IItem>mapToObj(i -> new RecipeCatalog.IItem.Registered(
                "example:item_" + i, 1, "minecraft:paper", "材料".repeat(26), "", "")).toList();
        catalog = new RecipeCatalog(entries, List.of());
        subscribe(nonce, "");
        while (sent.isEmpty()) {
            pending.removeFirst().run();
        }
        var page = assertInstanceOf(Page.class, sent.getFirst());
        assertTrue(sent.size() < page.total());
        int partial = sent.size();
        allowed = false;
        drain();
        assertEquals(partial + 1, sent.size());
        assertTrue(assertInstanceOf(Clear.class, sent.getLast()).epoch() > page.epoch());
    }

    private void subscribe(UUID token, String known) {
        listener.onPluginMessageReceived(CHANNEL, player, RecipeCatalogCodec.encode(new Hello(token, known)));
    }

    private void drain() {
        while (!pending.isEmpty()) {
            pending.removeFirst().run();
        }
    }
}
