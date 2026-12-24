package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.Messenger;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaDisplayConnection;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaDisplayTransport;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaViewObserver;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridSize;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.view.IViewChange.ViewCell;
import org.zexnocs.teaneko.view.IViewChange;
import org.zexnocs.teaneko.view.IViewPacket;
import org.zexnocs.teaneko.view.ViewCatalog;
import org.zexnocs.teaneko.view.ViewPacketCodec;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 控制区块和资源包通知的先后顺序，以真实的玩家订阅入口核对跨域合并及连接隔离。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.5.0
 */
class FoliaVirtualDisplaysTest {
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final FoliaPlayerDirectory players = mock(FoliaPlayerDirectory.class);
    private final IFoliaDisplayTransport transport = mock(IFoliaDisplayTransport.class);
    private final ILogger logger = mock(ILogger.class);
    private final Player player = mock(Player.class);
    private final Block block = mock(Block.class);
    private final World world = mock(World.class);
    private final UUID worldId = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();
    private final UUID pack = UUID.randomUUID();
    private final String digest = "b".repeat(40);
    private final FoliaDisplayKey key = new FoliaDisplayKey(
            new FoliaBlockPosition(worldId, -4, 70, 16), FoliaGridSize.FOUR, false);
    private final List<IFoliaViewObserver> observers = new ArrayList<>();
    private final List<IFoliaDisplayConnection> links = new ArrayList<>();
    private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
    private final FoliaVirtualDisplays output =
            new FoliaVirtualDisplays(execution, players, transport, pack, digest, logger);

    @BeforeEach
    void prepare() {
        when(player.getWorld()).thenReturn(world);
        when(world.getUID()).thenReturn(worldId);
        when(players.referenceOf(player)).thenReturn(new FoliaOnlinePlayerRef(user, "View", UUID.randomUUID()));
        when(transport.observe(eq(player), eq(pack), eq(digest), any())).thenAnswer(call -> {
            var link = mock(IFoliaDisplayConnection.class);
            when(link.spawn(eq(player), anyDouble(), anyDouble(), anyDouble(), anyFloat(), anyFloat(), any(), any()))
                    .thenReturn(41, 42, 43);
            links.add(link);
            observers.add(call.getArgument(3));
            return link;
        });
        when(execution.runForPlayer(any(), any())).thenAnswer(call -> {
            Consumer<Player> task = call.getArgument(1);
            var stage = new CompletableFuture<Void>();
            tasks.add(() -> {
                // 即使上游已取消也模拟已出队的回调，验证旧会话不能发包。
                try {
                    task.accept(player);
                    stage.complete(null);
                } catch (RuntimeException failure) {
                    stage.completeExceptionally(failure);
                }
            });
            return stage;
        });
    }

    @AfterEach
    void close() {
        output.close();
        verifyNoMoreInteractions(logger);
    }

    private FoliaDisplayImage image() {
        var image = mock(FoliaDisplayImage.class);
        var item = mock(ItemStack.class);
        when(image.stack()).thenReturn(item);
        when(image.matrix(any())).thenReturn(new Matrix4f());
        return image;
    }

    @Test
    void onlyNegotiatedVisibleCellsArePublishedAndLateAcknowledgementsCatchUp() throws Exception {
        var plugin = mock(JavaPlugin.class);
        var server = mock(Server.class);
        var messenger = mock(Messenger.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        when(server.getMessenger()).thenReturn(messenger);
        var listener = ArgumentCaptor.forClass(PluginMessageListener.class);
        var packets = new ArrayList<IViewPacket>();
        doAnswer(call -> {
            packets.add(ViewPacketCodec.decode(call.getArgument(2), false));
            return null;
        }).when(player).sendPluginMessage(eq(plugin), eq(IViewPacket.CHANNEL), any());
        output.open(plugin);
        verify(messenger).registerIncomingPluginChannel(eq(plugin), eq(IViewPacket.CHANNEL), listener.capture());
        Consumer<IViewPacket> send = packet ->
                listener.getValue().onPluginMessageReceived(IViewPacket.CHANNEL, player, ViewPacketCodec.encode(packet));
        var layers = output.layers();
        assertNotNull(layers);
        String hash;
        try (var input = getClass().getResourceAsStream("/" + ViewCatalog.FILE)) {
            assertNotNull(input);
            hash = ViewCatalog.digest(input.readAllBytes());
        }
        output.connect(player);
        var observer = observers.getFirst();
        observer.chunk(-1, 1, true);
        var view = new FoliaBlockView(UUID.randomUUID(), new NamespacedKey("test", "soil"),
                FoliaViewRotation.NONE, null);
        var pose = image();
        layers.show(new FoliaViewFrame(key.origin(), 1, view), 1, -1, null);
        output.put(block, key, pose);
        send.accept(new IViewPacket.Hello(1, "a".repeat(64)));
        send.accept(new IViewPacket.Hello(2, hash));
        assertTrue(tasks.isEmpty());
        observer.ready(true);
        tasks.remove().run();
        var begin = assertInstanceOf(IViewPacket.Begin.class, packets.getFirst());
        assertEquals(2, begin.request());
        assertEquals(worldId, begin.world());
        var full = assertInstanceOf(IViewPacket.Layer.class, packets.get(1));
        assertEquals(0, full.previous());
        var initial = assertInstanceOf(ViewCell.class, full.changes().get(12));
        assertEquals(1, initial.base());
        assertEquals(view.instance(), initial.instance());
        assertEquals(new IViewPacket.Signal(begin.token(), IViewPacket.Action.FENCE), packets.getLast());
        layers.border(key.origin(), 2);
        output.put(block, key, pose);
        tasks.remove().run();
        assertEquals(3, packets.size());
        verify(links.getFirst(), never()).remove(any(), any());
        send.accept(new IViewPacket.Signal(begin.token(), IViewPacket.Action.READY));
        tasks.remove().run();
        var patch = assertInstanceOf(IViewPacket.Layer.class, packets.get(3));
        assertEquals(full.sequence(), patch.previous());
        assertEquals(2, assertInstanceOf(IViewChange.Update.class, patch.changes().get(12)).base());
        assertEquals(new IViewPacket.Signal(begin.token(), IViewPacket.Action.FENCE), packets.getLast());
        verify(links.getFirst(), never()).remove(any(), any());
        send.accept(new IViewPacket.Signal(begin.token(), IViewPacket.Action.READY));
        tasks.remove().run();
        assertEquals(new IViewPacket.Signal(begin.token(), IViewPacket.Action.ACTIVATE), packets.getLast());
        verify(links.getFirst()).remove(player, new int[]{41});
        var another = new FoliaBlockView(UUID.randomUUID(), view.base(), view.rotation(), null);
        layers.show(new FoliaViewFrame(key.origin(), 3, another), 2, -1, null);
        output.put(block, key, pose);
        tasks.remove().run();
        var replacement = assertInstanceOf(IViewPacket.Layer.class, packets.getLast());
        assertEquals(another.instance(), assertInstanceOf(ViewCell.class, replacement.changes().get(12)).instance());
        int sent = packets.size();
        send.accept(new IViewPacket.Repair(begin.token(), 34, 55));
        send.accept(new IViewPacket.Repair(begin.token() + 1, -1, 1));
        tasks.remove().run();
        assertEquals(sent, packets.size());
        send.accept(new IViewPacket.Repair(begin.token(), -1, 1));
        tasks.remove().run();
        assertInstanceOf(IViewPacket.Forget.class, packets.get(sent));
        assertEquals(0, assertInstanceOf(IViewPacket.Layer.class, packets.getLast()).previous());
        observer.chunk(-1, 1, false);
        tasks.remove().run();
        assertInstanceOf(IViewPacket.Forget.class, packets.getLast());
        output.close();
        verify(messenger).unregisterIncomingPluginChannel(plugin, IViewPacket.CHANNEL, listener.getValue());
        verify(messenger).unregisterOutgoingPluginChannel(plugin, IViewPacket.CHANNEL);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void bothConditionsAndOnlyTheLatestFrameAreRequired(boolean packFirst) {
        var old = image();
        var current = image();
        output.put(block, key, old);
        assertTrue(tasks.isEmpty());
        output.connect(player);
        var observer = observers.getFirst();
        if (packFirst) {
            observer.ready(true);
        } else {
            observer.chunk(-1, 1, true);
        }
        assertTrue(tasks.isEmpty());
        observer.ready(true);
        observer.chunk(-1, 1, true);
        output.put(block, key, current);
        output.put(block, key, current);
        assertEquals(1, tasks.size());
        tasks.remove().run();
        verify(old, never()).stack();
        var link = links.getFirst();
        verify(link).spawn(player, key.x(), key.y(), key.z(), 4.5f, key.range(), current.stack(), current.matrix(key));
        output.put(block, key, current);
        assertTrue(tasks.isEmpty());
        var next = image();
        output.put(block, key, next);
        tasks.remove().run();
        verify(link).update(player, 41, next.stack(), next.matrix(key), 0);
        observer.ready(false);
        observer.ready(true);
        tasks.remove().run();
        verify(link).remove(player, new int[]{41});
        verify(link).spawn(player, key.x(), key.y(), key.z(), 4.5f, key.range(), next.stack(), next.matrix(key));
        output.remove(block, key);
        tasks.remove().run();
        verify(link).remove(player, new int[]{42});
        verifyNoMoreInteractions(link);
    }

    @Test
    void mergingPublishesOnlyTheCommittedLayoutAndIdenticalEditsDoNotWakeThePlayer() {
        var chunk = FoliaViewChunk.of(key.origin());
        var west = new FoliaDisplayKey(new FoliaBlockPosition(worldId, -8, 70, 16), FoliaGridSize.FOUR, false);
        var combined = new FoliaDisplayKey(west.origin(), FoliaGridSize.WIDE, false);
        var before = Map.of(west, image(), key, image());
        var after = Map.of(combined, image());
        output.connect(player);
        var observer = observers.getFirst();
        observer.ready(true);
        observer.chunk(-1, 1, true);
        output.commit(block, chunk, Set.of(), before);
        tasks.remove().run();
        var link = links.getFirst();
        verify(link, times(2)).spawn(eq(player), anyDouble(), anyDouble(), anyDouble(), anyFloat(), anyFloat(),
                any(), any());
        output.commit(block, chunk, before.keySet(), after);
        assertEquals(1, tasks.size());
        clearInvocations(link);
        tasks.remove().run();
        var order = inOrder(link);
        order.verify(link).remove(eq(player), argThat(ids -> ids.length == 2 && ids[0] + ids[1] == 83));
        order.verify(link).spawn(eq(player), eq(combined.x()), eq(combined.y()), eq(combined.z()),
                eq(8.5f), eq(combined.range()), any(), any());
        verifyNoMoreInteractions(link);
        output.commit(block, chunk, Set.of(), after);
        assertTrue(tasks.isEmpty());
        output.commit(block, chunk, after.keySet(), before);
        output.unload(chunk);
        tasks.remove().run();
        verify(link).remove(player, new int[]{43});
        verifyNoMoreInteractions(link);
    }

    @Test
    void unloadingBeforeDispatchAndLeavingDuringAnUpdateCannotLeakDisplays() {
        output.connect(player);
        var observer = observers.getFirst();
        var link = links.getFirst();
        observer.chunk(-1, 1, true);
        observer.ready(true);
        output.put(block, key, image());
        output.unload(FoliaViewChunk.of(key.origin()));
        tasks.remove().run();
        verifyNoInteractions(link);
        output.put(block, key, image());
        tasks.remove().run();
        output.put(block, key, image());
        observer.chunk(-1, 1, false);
        tasks.remove().run();
        verify(link).remove(player, new int[]{41});
        verify(link, never()).update(any(), anyInt(), any(), any(), anyInt());
        output.put(block, key, image());
        assertTrue(tasks.isEmpty());
    }

    @Test
    void aFailedSendWaitsForAnExplicitRefreshAndKeepsOtherChunksIndependent() {
        output.connect(player);
        var observer = observers.getFirst();
        var link = links.getFirst();
        var failure = new IllegalStateException("模拟发送失败");
        var item = image();
        var other = new FoliaDisplayKey(new FoliaBlockPosition(worldId, 0, 70, 16), FoliaGridSize.FOUR, false);
        when(link.spawn(eq(player), eq(key.x()), anyDouble(), anyDouble(), anyFloat(), anyFloat(), any(), any()))
                .thenThrow(failure).thenReturn(45);
        observer.chunk(-1, 1, true);
        observer.chunk(0, 1, true);
        observer.ready(true);
        output.put(block, key, item);
        output.put(block, other, image());
        tasks.remove().run();
        verify(logger).warn(eq("方块渲染"), contains(user.toString()), same(failure));
        verify(link).spawn(eq(player), eq(other.x()), anyDouble(), anyDouble(), anyFloat(), anyFloat(), any(), any());
        assertTrue(tasks.isEmpty());
        output.put(block, key, item);
        tasks.remove().run();
        verify(link, times(2)).spawn(eq(player), eq(key.x()), anyDouble(), anyDouble(), anyFloat(), anyFloat(), any(), any());
        output.put(block, key, item);
        assertTrue(tasks.isEmpty());
        output.unload(FoliaViewChunk.of(key.origin()));
        tasks.remove().run();
        verify(link).remove(player, new int[]{45});
    }

    @Test
    void worldRoundTripRebindsEvenWhenTheFinalWorldIsUnchanged() {
        output.connect(player);
        var previous = observers.getFirst();
        previous.reset();
        previous.reset();
        assertEquals(1, tasks.size());
        tasks.remove().run();
        verify(links.getFirst()).close();
        assertEquals(2, observers.size());
        previous.ready(true);
        previous.chunk(-1, 1, true);
        output.put(block, key, image());
        assertTrue(tasks.isEmpty());
        var current = observers.getLast();
        current.ready(true);
        current.chunk(-1, 1, true);
        tasks.remove().run();
        verify(links.getLast()).spawn(eq(player), anyDouble(), anyDouble(), anyDouble(), anyFloat(), anyFloat(), any(), any());
    }

    @Test
    void lateCallbacksCannotWriteToANewLoginOrOutliveClose() {
        output.connect(player);
        output.put(block, key, image());
        var previous = observers.getFirst();
        previous.ready(true);
        previous.chunk(-1, 1, true);
        when(players.referenceOf(player)).thenReturn(new FoliaOnlinePlayerRef(user, "View", UUID.randomUUID()));
        output.connect(player);
        previous.disconnected();
        tasks.remove().run();
        verify(links.getFirst()).close();
        verifyNoMoreInteractions(links.getFirst());
        var current = observers.getLast();
        current.ready(true);
        current.chunk(-1, 1, true);
        output.close();
        output.close();
        tasks.remove().run();
        current.reset();
        output.connect(player);
        assertEquals(2, observers.size());
        verify(links.getLast()).close();
        verifyNoMoreInteractions(links.getLast());
        assertTrue(tasks.isEmpty());
    }
}
