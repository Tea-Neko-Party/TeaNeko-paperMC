package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaDisplayConnection;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaDisplayTransport;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaViewObserver;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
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
 * @version MC-1.4.0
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
    private final FoliaDisplayKey key = new FoliaDisplayKey(new FoliaBlockPosition(worldId, -4, 70, 16), 4, false);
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
        var other = new FoliaDisplayKey(new FoliaBlockPosition(worldId, 0, 70, 16), 4, false);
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
