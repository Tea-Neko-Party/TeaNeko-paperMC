package org.zexnocs.teaneko.mc.core.block;

import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.zexnocs.teaneko.core.actuator.task.TaskScope;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaPaidPlacement;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockViewProvider;
import org.zexnocs.teaneko.mc.core.block.state.FoliaBlockState;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementCost;
import org.zexnocs.teaneko.mc.core.render.FoliaRenderService;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaPrivateLabel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaChunkCheckpoint;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageBridge;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 通过注册、持久字段恢复及受控区域任务验证实例生命周期，不依赖真实服务器 tick。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.0.0
 * @version MC-1.14.0
 */
class FoliaBlockServiceTest {
    private static final NamespacedKey TYPE = new NamespacedKey("test", "component");
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final FoliaItemService items = mock(FoliaItemService.class);
    private final IFoliaBlockDefinition definition = mock(IFoliaBlockDefinition.class);
    private final Material carrier = mock(Material.class);
    private final JavaPlugin plugin = mock(JavaPlugin.class);
    private final PluginManager manager = mock(PluginManager.class);
    private final List<Scheduled> scheduled = new ArrayList<>();
    private final AtomicReference<Consumer<Chunk>> recoveryAction = new AtomicReference<>();
    private CompletableFuture<Void> recovery;
    private FoliaChunkDataFixture fixture;
    private MockedStatic<Material> materials;
    private FoliaBlockService service;
    private FoliaBlockListener listener;
    private Block block;

    @BeforeEach
    void prepare(@TempDir Path directory) {
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        fixture = new FoliaChunkDataFixture(-1, 2);
        when(carrier.name()).thenReturn("STONE");
        when(carrier.isBlock()).thenReturn(true);
        materials = mockStatic(Material.class, CALLS_REAL_METHODS);
        materials.when(() -> Material.valueOf("STONE")).thenReturn(carrier);
        block = fixture.block(-1, 64, 32, carrier);
        when(definition.key()).thenReturn(TYPE);
        when(definition.carrier()).thenReturn(carrier);
        ItemStack item = mock(ItemStack.class);
        when(item.getType()).thenReturn(carrier);
        when(items.create(TYPE, 1)).thenReturn(item);
        when(plugin.getName()).thenReturn("TeaNekoMC");
        when(plugin.namespace()).thenReturn("teanekomc");
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        Server server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(manager);
        when(execution.forEachLoadedChunk(any())).thenAnswer(call -> {
            recoveryAction.set(call.getArgument(0));
            recovery = new CompletableFuture<>();
            return recovery;
        });
        when(execution.runAtBlockLater(any(), anyLong(), any())).thenAnswer(call -> {
            var task = new Scheduled(call.getArgument(0), call.getArgument(2), new CompletableFuture<>());
            scheduled.add(task);
            return task.result();
        });
        service = new FoliaBlockService(FoliaContentTestFixture.catalog(definition), items, execution, mock(FoliaBlockViews.class));
        service.initialize(plugin);
        listener = FoliaChunkDataFixture.registeredListener(plugin);
    }

    @AfterEach
    void release() {
        service.close();
        materials.close();
        fixture.close();
    }

    /**
     * 仅用一条模型注解接入现有实物生命周期。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.5.0
     */
    @FoliaViewModel("test:marker")
    private record Marker(NamespacedKey key, Material carrier) implements IFoliaBlockDefinition {
    }

    /** 同区块整块写入互斥，邻区块独立。正式回执只能由原票释放，不携带世界或方块对象。 */
    @Test
    void checkpointSerializesWithOtherChunkWritersAndVerifiesExactPhysicalFields() throws Exception {
        var position = FoliaBlockPosition.capture(block);
        var marker = new FoliaBlockField<>(new NamespacedKey("test", "site"), PersistentDataType.STRING);
        when(carrier.getKey()).thenReturn(NamespacedKey.minecraft("stone"));
        var instance = service.attach(block, TYPE, null);
        marker.write(fixture.chunk, position, "现场原票");
        var storage = mock(FoliaStorageService.class);
        var bridge = mock(IFoliaStorageBridge.class);
        var run = UUID.randomUUID();
        when(storage.bridge()).thenReturn(bridge);
        when(bridge.run()).thenReturn(run);
        var saved = new CompletableFuture<FoliaChunkCheckpoint.Published>();
        when(bridge.checkpoint(any())).thenReturn(saved);
        var callbacks = new ArrayDeque<Consumer<Block>>();
        var scheduledCapture = new CompletableFuture<Void>();
        when(execution.runAtBlock(eq(position), any())).thenAnswer(call -> {
            callbacks.add(call.getArgument(1));
            return scheduledCapture;
        });
        try (var persistence = new FoliaBlockPersistence(service, execution, storage)) {
            var first = persistence.checkpoint(position, instance, marker, "现场原票", null, null).toCompletableFuture();
            var same = new FoliaBlockPosition(position.worldId(), -2, 70, 33);
            var other = new FoliaBlockPosition(position.worldId(), 0, 70, 33);
            var waiting = persistence.serialize(same, () -> CompletableFuture.completedFuture(2)).toCompletableFuture();
            assertEquals(3, persistence.serialize(other, () -> CompletableFuture.completedFuture(3))
                    .toCompletableFuture().get(1, TimeUnit.SECONDS));
            assertFalse(waiting.isDone());
            callbacks.remove().accept(block);
            var captor = ArgumentCaptor.forClass(FoliaChunkCheckpoint.class);
            verify(bridge).checkpoint(captor.capture());
            var request = captor.getValue();
            assertEquals(run, request.run());
            assertEquals("minecraft:stone", request.carrier());
            assertEquals(2, request.fields().size());
            assertEquals("现场原票", request.fields().get(marker.keyAt(fixture.chunk, position).toString()));
            assertTrue(request.fields().containsValue("1|test:component|" + instance.instanceId() + "|STONE"));
            assertTrue(request.absent().isEmpty());
            saved.complete(new FoliaChunkCheckpoint.Published(run, request.token(), "测试区块", 1));
            assertFalse(first.isDone());
            assertFalse(waiting.isDone());
            verify(bridge, never()).releaseCheckpoint(any());
            callbacks.remove().accept(block);
            scheduledCapture.complete(null);
            verify(bridge).releaseCheckpoint(request);
            assertTrue(first.get(1, TimeUnit.SECONDS));
            assertEquals(2, waiting.get(1, TimeUnit.SECONDS));
        }
    }

    /** 同一上格从仅有载体、登记身份到解除并清标，迟到的旧请求不能借用新现场。 */
    @Test
    void pairUsesOriginalBytesAndOnlyCurrentIdentities() throws Exception {
        var position = FoliaBlockPosition.capture(block);
        var top = fixture.block(-1, 65, 32, carrier);
        when(carrier.getKey()).thenReturn(NamespacedKey.minecraft("stone"));
        var lower = service.attach(block, TYPE, null);
        var source = new FoliaBlockState<>(service, new NamespacedKey("test", "state"), PersistentDataType.BYTE_ARRAY);
        var state = source.field(lower);
        var bytes = new byte[]{1, 2};
        source.write(block, lower, bytes);
        var marker = new FoliaBlockField<>(new NamespacedKey("test", "pending"), PersistentDataType.STRING);
        marker.write(fixture.chunk, position, "待办");
        var storage = mock(FoliaStorageService.class);
        var bridge = mock(IFoliaStorageBridge.class);
        when(storage.bridge()).thenReturn(bridge);
        when(bridge.run()).thenReturn(UUID.randomUUID());
        var requests = new ArrayList<FoliaChunkCheckpoint>();
        when(bridge.checkpoint(any())).thenAnswer(call -> {
            FoliaChunkCheckpoint request = call.getArgument(0);
            requests.add(request);
            return CompletableFuture.completedFuture(
                    new FoliaChunkCheckpoint.Published(request.run(), request.token(), "测试区块", requests.size()));
        });
        when(execution.runAtBlock(eq(position), any())).thenAnswer(call -> {
            Consumer<Block> action = call.getArgument(1);
            action.accept(block);
            return CompletableFuture.completedFuture(null);
        });
        try (var persistence = new FoliaBlockPersistence(service, execution, storage)) {
            var gate = new CompletableFuture<Void>();
            persistence.serialize(position, () -> gate);
            var copy = bytes.clone();
            var first = persistence.checkpointPair(position, lower, null, carrier, state, copy, marker, "待办");
            copy[0] = 9;
            gate.complete(null);
            assertTrue(first.toCompletableFuture().get(1, TimeUnit.SECONDS));
            var request = requests.getFirst();
            var upperKey = service.current().identities.keyAt(fixture.chunk, FoliaBlockPosition.capture(top)).toString();
            var markerKey = marker.keyAt(fixture.chunk, position).toString();
            assertEquals(Set.of(upperKey), request.absent());
            assertEquals("待办", request.fields().get(markerKey));
            var pair = Objects.requireNonNull(request.pair());
            assertEquals(ByteBuffer.wrap(bytes), pair.state());
            assertTrue(fixture.data.has(NamespacedKey.fromString(pair.stateKey())));

            var upper = service.attach(top, TYPE, null);
            var stale = persistence.checkpointPair(position, lower, null, carrier, state, bytes, marker, "待办");
            assertThrows(ExecutionException.class, () -> stale.toCompletableFuture().get(1, TimeUnit.SECONDS));
            var changed = persistence.checkpointPair(position, lower, upper, carrier, state, copy, marker, "待办");
            assertThrows(ExecutionException.class, () -> changed.toCompletableFuture().get(1, TimeUnit.SECONDS));
            var active = persistence.checkpointPair(position, lower, upper, carrier, state, bytes, marker, "待办");
            assertTrue(active.toCompletableFuture().get(1, TimeUnit.SECONDS));
            assertEquals("1|test:component|" + upper.instanceId() + "|STONE", requests.getLast().fields().get(upperKey));

            service.detach(top, FoliaBlockRemoval.PROGRAMMATIC);
            marker.remove(fixture.chunk, position);
            var cleared = persistence.checkpointPair(position, lower, null, carrier, state, bytes, marker, null);
            assertTrue(cleared.toCompletableFuture().get(1, TimeUnit.SECONDS));
            assertEquals(Set.of(upperKey, markerKey), requests.getLast().absent());
            assertEquals(3, requests.size());
        }
    }

    /** 联合保存只认同一区块内互不重叠的现场，第二处在排队期间变化时不得单独发布第一处。 */
    @Test
    void twoColumnsShareOneTicketAndRecheckBothSites() throws Exception {
        when(carrier.getKey()).thenReturn(NamespacedKey.minecraft("stone"));
        var top = fixture.block(-1, 65, 32, carrier);
        var other = fixture.block(-2, 64, 32, carrier);
        var empty = fixture.block(-2, 65, 32, Material.AIR);
        var target = service.attach(block, TYPE, null);
        var rack = service.attach(top, TYPE, null);
        var source = service.attach(other, TYPE, null);
        var a = FoliaBlockPosition.capture(block);
        var b = FoliaBlockPosition.capture(other);
        var states = new FoliaBlockState<>(service, new NamespacedKey("test", "state"), PersistentDataType.BYTE_ARRAY);
        var marker = new FoliaBlockField<>(new NamespacedKey("test", "pending"), PersistentDataType.STRING);
        states.write(block, target, new byte[]{1});
        states.write(other, source, new byte[]{2});
        marker.write(fixture.chunk, a, "联合");
        marker.write(fixture.chunk, b, "联合");
        var first = new FoliaBlockPersistence.Column(a, target, rack, carrier, states.field(target),
                new byte[]{1}, marker, "联合");
        var bytes = new byte[]{2};
        var second = new FoliaBlockPersistence.Column(b, source, null, Material.AIR, states.field(source),
                bytes, marker, "联合");
        var storage = mock(FoliaStorageService.class);
        var bridge = mock(IFoliaStorageBridge.class);
        when(storage.bridge()).thenReturn(bridge);
        when(bridge.run()).thenReturn(UUID.randomUUID());
        var saved = new CompletableFuture<FoliaChunkCheckpoint.Published>();
        when(bridge.checkpoint(any())).thenReturn(saved);
        when(execution.runAtBlock(eq(a), any())).thenAnswer(call -> {
            Consumer<Block> action = call.getArgument(1);
            action.accept(block);
            return CompletableFuture.completedFuture(null);
        });
        try (var persistence = new FoliaBlockPersistence(service, execution, storage)) {
            assertThrows(IllegalArgumentException.class, () -> persistence.checkpointPair(first, first));
            var outside = new FoliaBlockPosition(a.worldId(), 0, 64, 32);
            var foreign = new FoliaBlockPersistence.Column(outside, source, null, Material.AIR, states.field(source),
                    bytes, marker, "联合");
            assertThrows(IllegalArgumentException.class, () -> persistence.checkpointPair(first, foreign));
            var gate = new CompletableFuture<Void>();
            persistence.serialize(b, () -> gate);
            var stale = persistence.checkpointPair(first, second).toCompletableFuture();
            states.write(other, source, new byte[]{3});
            gate.complete(null);
            assertThrows(ExecutionException.class, () -> stale.get(1, TimeUnit.SECONDS));
            verifyNoInteractions(bridge);

            states.write(other, source, new byte[]{2});
            bytes[0] = 4;
            second.bytes()[0] = 5;
            var result = persistence.checkpointPair(first, second).toCompletableFuture();
            var capture = ArgumentCaptor.forClass(FoliaChunkCheckpoint.class);
            verify(bridge).checkpoint(capture.capture());
            var request = capture.getValue();
            assertEquals("联合", request.fields().get(marker.keyAt(fixture.chunk, a).toString()));
            assertEquals("联合", request.fields().get(marker.keyAt(fixture.chunk, b).toString()));
            assertEquals(Set.of(service.current().identities.keyAt(fixture.chunk,
                    FoliaBlockPosition.capture(empty)).toString()), request.absent());
            assertEquals(ByteBuffer.wrap(new byte[]{1}), Objects.requireNonNull(request.pair()).state());
            assertEquals(ByteBuffer.wrap(new byte[]{2}), Objects.requireNonNull(request.second()).pair().state());
            assertFalse(result.isDone());
            saved.complete(new FoliaChunkCheckpoint.Published(request.run(), request.token(), "测试区块", 1));
            assertTrue(result.get(1, TimeUnit.SECONDS));
            verify(bridge).releaseCheckpoint(same(request));
        }
    }

    /** 同栈到达队首只登记一刻后的取证。普通归票一经认领，调度取消也不能让同区块写者抢跑。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void claimedRemovalReleaseKeepsChunkUntilActualOutcome(boolean failBoth) throws Exception {
        var position = FoliaBlockPosition.capture(block);
        var field = new FoliaBlockField<>(new NamespacedKey("test", "receipt"), PersistentDataType.STRING);
        field.write(fixture.chunk, position, "移除");
        var storage = mock(FoliaStorageService.class);
        var bridge = mock(IFoliaStorageBridge.class);
        when(storage.bridge()).thenReturn(bridge);
        when(bridge.run()).thenReturn(UUID.randomUUID());
        var saved = new CompletableFuture<FoliaChunkCheckpoint.Published>();
        when(bridge.checkpoint(any())).thenReturn(saved);
        var dispatch = new CompletableFuture<Void>();
        when(execution.runAtBlock(eq(position), any())).thenReturn(dispatch);
        try (var persistence = new FoliaBlockPersistence(service, execution, storage)) {
            var first = persistence.checkpoint(position, null, field, "移除", block, Material.AIR)
                    .toCompletableFuture();
            var next = persistence.serialize(position, () -> CompletableFuture.completedFuture(2)).toCompletableFuture();
            verify(execution).runAtBlockLater(same(block), eq(1L), any());
            verifyNoInteractions(bridge);
            when(block.getType()).thenReturn(Material.AIR);
            scheduled.getFirst().run();
            var captured = ArgumentCaptor.forClass(FoliaChunkCheckpoint.class);
            verify(bridge).checkpoint(captured.capture());
            var request = captured.getValue();
            assertEquals("minecraft:air", request.carrier());
            verify(execution, never()).runAtBlock(any(), any());
            var saveFailure = new IllegalStateException("正式回读失败。");
            var releaseFailure = new IllegalStateException("原票释放失败。");
            if (failBoth) {
                saved.completeExceptionally(saveFailure);
            } else {
                saved.complete(new FoliaChunkCheckpoint.Published(request.run(), request.token(), "测试区块", 1));
            }
            ArgumentCaptor<Consumer<Block>> release = ArgumentCaptor.captor();
            verify(execution).runAtBlock(eq(position), release.capture());
            verify(bridge, never()).releaseCheckpoint(any());
            doAnswer(call -> {
                dispatch.cancel(false);
                assertFalse(first.isDone());
                assertFalse(next.isDone());
                if (failBoth) {
                    throw releaseFailure;
                }
                return null;
            }).when(bridge).releaseCheckpoint(same(request));
            release.getValue().accept(block);
            verify(bridge).releaseCheckpoint(same(request));
            if (failBoth) {
                var thrown = assertThrows(ExecutionException.class, () -> first.get(1, TimeUnit.SECONDS));
                var failure = TaskFuture.unwrapException(thrown);
                assertSame(releaseFailure, TaskFuture.unwrapException(failure.getCause()));
                assertArrayEquals(new Throwable[]{saveFailure}, failure.getSuppressed());
            } else {
                assertTrue(first.get(1, TimeUnit.SECONDS));
            }
            assertEquals(2, next.get(1, TimeUnit.SECONDS));
        }
    }

    /** 归票时已经取得原生票，取消不能回退成取证前的未接管。 */
    @Test
    void unclaimedRemovalReleaseFailsAndRejectsLateCallback() {
        var position = FoliaBlockPosition.capture(block);
        var field = new FoliaBlockField<>(new NamespacedKey("test", "receipt"), PersistentDataType.STRING);
        field.write(fixture.chunk, position, "移除");
        var storage = mock(FoliaStorageService.class);
        var bridge = mock(IFoliaStorageBridge.class);
        when(storage.bridge()).thenReturn(bridge);
        when(bridge.run()).thenReturn(UUID.randomUUID());
        when(bridge.checkpoint(any())).thenAnswer(call -> {
            FoliaChunkCheckpoint request = call.getArgument(0);
            return CompletableFuture.completedFuture(
                    new FoliaChunkCheckpoint.Published(request.run(), request.token(), "测试区块", 1));
        });
        var dispatch = new CompletableFuture<Void>();
        when(execution.runAtBlock(eq(position), any())).thenReturn(dispatch);
        try (var persistence = new FoliaBlockPersistence(service, execution, storage)) {
            var result = persistence.checkpoint(position, null, field, "移除", block, null).toCompletableFuture();
            scheduled.getFirst().run();
            ArgumentCaptor<Consumer<Block>> release = ArgumentCaptor.captor();
            verify(execution).runAtBlock(eq(position), release.capture());
            dispatch.cancel(false);
            var thrown = assertThrows(ExecutionException.class, () -> result.get(1, TimeUnit.SECONDS));
            assertInstanceOf(CancellationException.class, TaskFuture.unwrapException(thrown));
            release.getValue().accept(block);
            verify(bridge, never()).releaseCheckpoint(any());
        }
    }

    @Test
    void releaseAfterBadOrMissingProofCannotAuthorizeAnotherRequest() throws Exception {
        var position = FoliaBlockPosition.capture(block);
        var field = new FoliaBlockField<>(new NamespacedKey("test", "receipt"), PersistentDataType.STRING);
        field.write(fixture.chunk, position, "移除");
        var storage = mock(FoliaStorageService.class);
        var bridge = mock(IFoliaStorageBridge.class);
        var run = UUID.randomUUID();
        when(storage.bridge()).thenReturn(bridge);
        when(bridge.run()).thenReturn(run);
        when(execution.runAtBlock(eq(position), any())).thenAnswer(call -> {
            Consumer<Block> action = call.getArgument(1);
            action.accept(block);
            return CompletableFuture.completedFuture(null);
        });
        var failed = new IllegalStateException("模拟正式存盘失败。");
        var saved = new CompletableFuture<FoliaChunkCheckpoint.Published>();
        when(bridge.checkpoint(any())).thenReturn(saved)
                .thenReturn(CompletableFuture.completedFuture(
                        new FoliaChunkCheckpoint.Published(run, UUID.randomUUID(), "其他回执", 1)));
        try (var persistence = new FoliaBlockPersistence(service, execution, storage)) {
            var changed = persistence.checkpoint(position, null, field, "其他标记", null, null).toCompletableFuture();
            assertThrows(ExecutionException.class, () -> changed.get(1, TimeUnit.SECONDS));
            var occupied = persistence.checkpoint(position, null, field, "移除", null, Material.AIR)
                    .toCompletableFuture();
            assertThrows(ExecutionException.class, () -> occupied.get(1, TimeUnit.SECONDS));
            verifyNoInteractions(bridge);
            var first = persistence.checkpoint(position, null, field, "移除", null, null).toCompletableFuture();
            saved.completeExceptionally(failed);
            assertSame(failed, assertThrows(ExecutionException.class, () -> first.get(1, TimeUnit.SECONDS)).getCause());
            var second = persistence.checkpoint(position, null, field, "移除", null, null).toCompletableFuture();
            assertThrows(ExecutionException.class, () -> second.get(1, TimeUnit.SECONDS));
            var captured = ArgumentCaptor.forClass(FoliaChunkCheckpoint.class);
            var released = ArgumentCaptor.forClass(FoliaChunkCheckpoint.class);
            verify(bridge, times(2)).checkpoint(captured.capture());
            verify(bridge, times(2)).releaseCheckpoint(released.capture());
            assertEquals(captured.getAllValues(), released.getAllValues());
            assertEquals(1, captured.getValue().absent().size());
            assertEquals("", captured.getValue().carrier());
        }
    }

    /** 推进旧队首时，即使同线程恰在登记邻区块的另一笔拆机，也不能借用它的现场。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void queuedRemovalUsesOnlyItsPositionAfterCallerReturns(boolean otherThread) throws Exception {
        var position = FoliaBlockPosition.capture(block);
        var field = new FoliaBlockField<>(new NamespacedKey("test", "site"), PersistentDataType.STRING);
        var storage = mock(FoliaStorageService.class);
        var previous = new CompletableFuture<Void>();
        var pending = new CompletableFuture<Void>();
        when(execution.runAtBlock(eq(position), any())).thenReturn(pending);
        try (var persistence = new FoliaBlockPersistence(service, execution, storage)) {
            persistence.serialize(new FoliaBlockPosition(position.worldId(), -2, 70, 33), () -> previous);
            var queued = persistence.checkpoint(position, null, field, "移除", block, null).toCompletableFuture();
            verify(execution, never()).runAtBlockLater(any(), anyLong(), any());
            verify(execution, never()).runAtBlock(any(), any());
            clearInvocations(block);
            if (otherThread) {
                CompletableFuture.runAsync(() -> previous.complete(null), Thread::startVirtualThread)
                        .get(1, TimeUnit.SECONDS);
            } else {
                var neighbor = mock(Block.class);
                when(neighbor.getWorld()).thenReturn(fixture.world);
                when(neighbor.getZ()).thenReturn(32);
                var other = FoliaBlockPosition.capture(neighbor);
                var local = new CompletableFuture<Void>();
                doAnswer(call -> {
                    previous.complete(null);
                    return local;
                }).when(execution).runAtBlockLater(same(neighbor), eq(1L), any());
                var nested = persistence.checkpoint(other, null, field, "邻格", neighbor, null).toCompletableFuture();
                local.cancel(false);
                assertFalse(nested.get(1, TimeUnit.SECONDS));
            }
            verifyNoInteractions(block);
            verify(execution).runAtBlock(eq(position), any());
            pending.cancel(false);
            assertFalse(queued.get(1, TimeUnit.SECONDS));
            verifyNoInteractions(storage);
        }
    }

    /** 原格不符或已经失去持区权限时直接失败，禁止再走普通调度重投。 */
    @Test
    void invalidBorrowOrRejectedLocalDispatchCannotResubmit() {
        var position = FoliaBlockPosition.capture(block);
        var field = new FoliaBlockField<>(new NamespacedKey("test", "site"), PersistentDataType.STRING);
        var storage = mock(FoliaStorageService.class);
        try (var persistence = new FoliaBlockPersistence(service, execution, storage)) {
            var other = new FoliaBlockPosition(position.worldId(), -2, 64, 32);
            var wrong = persistence.checkpoint(other, null, field, "移除", block, null).toCompletableFuture();
            assertThrows(ExecutionException.class, () -> wrong.get(1, TimeUnit.SECONDS));
            verify(execution, never()).runAtBlockLater(any(), anyLong(), any());
            var denied = new IllegalStateException("当前线程已不持有目标区域。");
            doThrow(denied).when(execution).runAtBlockLater(same(block), eq(1L), any());
            var refused = persistence.checkpoint(position, null, field, "移除", block, null).toCompletableFuture();
            var thrown = assertThrows(ExecutionException.class, () -> refused.get(1, TimeUnit.SECONDS));
            assertSame(denied, TaskFuture.unwrapException(thrown));
            verify(execution, never()).runAtBlock(any(), any());
            verifyNoInteractions(storage);
        }
    }

    @Test
    void unloadedBeforeCaptureCannotRunALateCallback() throws Exception {
        var position = FoliaBlockPosition.capture(block);
        var field = new FoliaBlockField<>(new NamespacedKey("test", "site"), PersistentDataType.STRING);
        var storage = mock(FoliaStorageService.class);
        var callback = new AtomicReference<Consumer<Block>>();
        var pending = new CompletableFuture<Void>();
        when(execution.runAtBlock(eq(position), any())).thenAnswer(call -> {
            callback.set(call.getArgument(1));
            return pending;
        });
        try (var persistence = new FoliaBlockPersistence(service, execution, storage)) {
            var waiting = persistence.checkpoint(position, null, field, "移除", null, null).toCompletableFuture();
            pending.cancel(false);
            assertFalse(waiting.get(1, TimeUnit.SECONDS));
            callback.get().accept(block);
            verifyNoInteractions(storage);
        }
    }

    @Test
    void staticBindingFollowsAttachmentRecoveryAndRemoval() {
        service.close();
        var catalog = FoliaContentTestFixture.catalog(new Marker(TYPE, carrier));
        var render = mock(FoliaRenderService.class);
        var providers = new DefaultListableBeanFactory().getBeanProvider(IFoliaBlockViewProvider.class);
        var views = new FoliaBlockViews(catalog, providers, render, mock(ILogger.class));
        try {
            views.initialize(plugin);
            service = new FoliaBlockService(catalog, items, execution, views);
            service.initialize(plugin);
            var instance = service.attach(block, TYPE, null);
            var view = new FoliaBlockView(instance.instanceId(), new NamespacedKey("test", "marker"),
                    FoliaViewRotation.NONE, null);
            verify(render).show(block, view, null);
            service.close();
            service.initialize(plugin);
            recoveryAction.get().accept(fixture.chunk);
            verify(render, times(2)).show(block, view, null);
            service.detach(block, FoliaBlockRemoval.PROGRAMMATIC);
            verify(render).remove(block, instance.instanceId());
            service.attach(block, TYPE, null);
            service.refreshView(block, instance);
            verify(render, times(2)).show(block, view, null);
        } finally {
            views.close();
        }
    }

    @Test
    void explicitProviderOverridesStaticViewAndRejectsDuplicates() {
        service.close();
        var catalog = FoliaContentTestFixture.catalog(new Marker(TYPE, carrier));
        var render = mock(FoliaRenderService.class);
        var provider = mock(IFoliaBlockViewProvider.class);
        when(provider.key()).thenReturn(TYPE);
        var factory = new DefaultListableBeanFactory();
        factory.registerSingleton("first", provider);
        var views = new FoliaBlockViews(catalog, factory.getBeanProvider(IFoliaBlockViewProvider.class),
                render, mock(ILogger.class));
        try {
            views.initialize(plugin);
            service = new FoliaBlockService(catalog, items, execution, views);
            service.initialize(plugin);
            var instance = service.attach(block, TYPE, null);
            verify(render).remove(block, instance.instanceId());
            var next = new FoliaBlockView(instance.instanceId(), TYPE, FoliaViewRotation.LEFT, null);
            when(provider.view(block, instance)).thenReturn(next);
            var label = new FoliaPrivateLabel(UUID.randomUUID(), player -> true, carrier, TYPE, 4096,
                    new FoliaPrivateLabel.Layout(4, 11, 8, 16, 4, 6));
            when(provider.label(block, instance)).thenReturn(label)
                    .thenThrow(new IllegalStateException("无法读取授权状态。"));
            service.refreshView(block, instance);
            var order = inOrder(render);
            order.verify(render).show(block, next, null);
            order.verify(render).showLabel(block, instance.instanceId(), label);
            service.refreshView(block, instance);
            order.verify(render).show(block, next, null);
            order.verify(render).showLabel(block, instance.instanceId(), null);
            verifyNoMoreInteractions(render);
            views.close();
            var other = mock(IFoliaBlockViewProvider.class);
            when(other.key()).thenReturn(TYPE);
            factory.registerSingleton("second", other);
            var error = assertThrows(IllegalArgumentException.class, () -> views.initialize(plugin));
            assertTrue(error.getMessage().contains(TYPE.toString()));
        } finally {
            views.close();
        }
    }

    @Test
    void terrainRegistrationNeedsNoInventoryItemAndRejectsPlacementSources() {
        service.close();
        clearInvocations(items, manager);
        when(definition.programmaticOnly()).thenReturn(true);
        service.initialize(plugin);
        verify(items, never()).create(TYPE, 1);
        var terrain = FoliaChunkDataFixture.registeredListener(plugin);
        var placedItem = mock(ItemStack.class);
        when(items.hasIdentity(placedItem)).thenReturn(true);
        when(items.keyOf(placedItem)).thenReturn(Optional.of(TYPE));
        var event = mock(BlockPlaceEvent.class);
        when(event.getItemInHand()).thenReturn(placedItem);
        when(event.getBlockPlaced()).thenReturn(block);
        when(event.getPlayer()).thenReturn(mock(Player.class));
        terrain.validatePlacement(event);
        verify(event).setCancelled(true);
        assertThrows(IllegalArgumentException.class, () -> service.attach(block, TYPE, placedItem));
        assertTrue(service.find(block).isEmpty());
        var instance = service.attach(block, TYPE, null);
        assertEquals(instance, service.find(block).orElseThrow());
        verify(definition).onPlaced(block, instance, null);
        service.detach(block, FoliaBlockRemoval.PROGRAMMATIC);
        assertTrue(service.find(block).isEmpty());
    }

    @Test
    void paidPlacementWaitsForTheRealFinalDecisionAndTransfersOnlyOnce() {
        service.close();
        clearInvocations(manager);
        var paid = mock(IFoliaPaidPlacement.class);
        when(paid.key()).thenReturn(TYPE);
        when(paid.carrier()).thenReturn(carrier);
        service = new FoliaBlockService(FoliaContentTestFixture.catalog(paid), items, execution, mock(FoliaBlockViews.class));
        service.initialize(plugin);
        var events = FoliaChunkDataFixture.registeredListener(plugin);
        var player = mock(Player.class);
        var inventory = mock(PlayerInventory.class);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.getInventory()).thenReturn(inventory);
        var stack = mock(ItemStack.class);
        var copy = mock(ItemStack.class);
        when(stack.clone()).thenReturn(copy);
        when(copy.clone()).thenReturn(mock(ItemStack.class));
        when(inventory.getItem(40)).thenReturn(stack);
        when(items.hasIdentity(stack)).thenReturn(true);
        when(items.keyOf(stack)).thenReturn(Optional.of(TYPE));
        when(items.keyOf(copy)).thenReturn(Optional.of(TYPE));
        var event = mock(BlockPlaceEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getItemInHand()).thenReturn(stack);
        when(event.getBlockPlaced()).thenReturn(block);
        when(event.canBuild()).thenReturn(true);
        when(paid.paymentProblem()).thenReturn("原票未就绪", (String) null);
        events.validatePlacement(event);
        verify(event).setCancelled(true);
        verify(player).sendMessage("原票未就绪");
        assertTrue(service.find(block).isEmpty());
        var taken = new ArrayList<Boolean>();
        for (boolean allow : List.of(false, true)) {
            assertEquals(allow, FoliaPlacementCost.dispatch(event, () -> {
                events.validatePlacement(event);
                events.placed(event);
                assertTrue(service.find(block).isEmpty());
                return allow;
            }, () -> 40, taken::add));
            assertEquals(allow, service.find(block).isPresent());
        }
        assertEquals(List.of(false, true), taken);
        verify(paid).reserve(event, service.find(block).orElseThrow(), 40, copy);
        verify(paid, never()).onPlaced(any(), any(), any());
    }

    @Test
    void identityCallbacksCannotReplaceTheSamePositionBeforeTheTransitionEnds() {
        doAnswer(invocation -> {
            assertThrows(IllegalStateException.class,
                    () -> service.detach(block, FoliaBlockRemoval.PROGRAMMATIC));
            return null;
        }).when(definition).onPlaced(eq(block), any(), isNull());
        var instance = service.attach(block, TYPE, null);
        assertEquals(instance, service.find(block).orElseThrow());

        doAnswer(invocation -> {
            assertThrows(IllegalStateException.class, () -> service.attach(block, TYPE, null));
            return null;
        }).when(definition).onRemoved(block, instance, FoliaBlockRemoval.PROGRAMMATIC);
        service.detach(block, FoliaBlockRemoval.PROGRAMMATIC);
        assertTrue(service.find(block).isEmpty());
        assertNotEquals(instance, service.attach(block, TYPE, null));
    }

    @Test
    void placementUnloadAndRecoveryKeepIdentityWithOneCallbackPerActivePeriod() {
        var instance = service.attach(block, TYPE, null);
        verify(definition).onPlaced(block, instance, null);
        assertEquals(instance, service.find(block).orElseThrow());
        recoveryAction.get().accept(fixture.chunk);
        listener.loaded(new ChunkLoadEvent(fixture.chunk, false));
        verify(definition, never()).onLoaded(any(), any());
        listener.unloaded(new ChunkUnloadEvent(fixture.chunk, true));
        listener.unloaded(new ChunkUnloadEvent(fixture.chunk, true));
        verify(definition).onUnloaded(FoliaBlockPosition.capture(block), instance);
        assertEquals(instance, service.find(block).orElseThrow());
        listener.loaded(new ChunkLoadEvent(fixture.chunk, false));
        listener.loaded(new ChunkLoadEvent(fixture.chunk, false));
        verify(definition).onLoaded(block, instance);
    }

    @Test
    void staleRecoveryAndListenerCannotActivateTheNextRun() {
        var instance = service.attach(block, TYPE, null);
        var firstRecovery = recoveryAction.get();
        service.close();
        clearInvocations(definition);
        service.initialize(plugin);
        firstRecovery.accept(fixture.chunk);
        listener.loaded(new ChunkLoadEvent(fixture.chunk, false));
        verify(definition, never()).onLoaded(any(), any());

        recoveryAction.get().accept(fixture.chunk);
        verify(definition).onLoaded(block, instance);
        listener.unloaded(new ChunkUnloadEvent(fixture.chunk, true));
        verify(definition, never()).onUnloaded(any(), any());
    }

    @Test
    void newServiceRestoresTheSavedInstanceWithoutInventingANewPlacement() {
        var instance = service.attach(block, TYPE, null);
        service.close();
        clearInvocations(definition);
        service = new FoliaBlockService(FoliaContentTestFixture.catalog(definition), items, execution, mock(FoliaBlockViews.class));
        service.initialize(plugin);
        recoveryAction.get().accept(fixture.chunk);
        recoveryAction.get().accept(fixture.chunk);
        assertEquals(instance, service.find(block).orElseThrow());
        verify(definition).onLoaded(block, instance);
        verify(definition, never()).onPlaced(any(), any(), any());
    }

    @Test
    void carrierReplacementRemovesTheOldIdentityAndFailedPlacementRollsBack() {
        var instance = service.attach(block, TYPE, null);
        listener.unloaded(new ChunkUnloadEvent(fixture.chunk, true));
        when(block.getType()).thenReturn(mock(Material.class));
        listener.loaded(new ChunkLoadEvent(fixture.chunk, false));
        assertTrue(service.find(block).isEmpty());
        verify(definition).onRemoved(block, instance, FoliaBlockRemoval.REPLACED);

        when(block.getType()).thenReturn(carrier);
        doThrow(new IllegalStateException("初始化业务状态失败。"))
                .when(definition).onPlaced(eq(block), any(), any());
        assertThrows(IllegalStateException.class, () -> service.attach(block, TYPE, null));
        assertTrue(service.find(block).isEmpty());
    }

    @Test
    void unknownAndDamagedIdentitiesArePreservedDuringRecovery() {
        var identities = new FoliaBlockField<>(new NamespacedKey(plugin, "content/block"),
                PersistentDataType.STRING);
        var unknown = "1|missing:component|" + UUID.randomUUID() + "|STONE";
        var damagedBlock = fixture.block(-2, 64, 32, carrier);
        var position = FoliaBlockPosition.capture(block);
        var damagedPosition = FoliaBlockPosition.capture(damagedBlock);
        identities.write(fixture.chunk, position, unknown);
        var missing = new NamespacedKey("missing", "component");
        var snapshot = service.findAll(fixture.chunk, missing);
        assertEquals(Map.of(position, service.find(block).orElseThrow()), snapshot);
        assertTrue(service.findAll(fixture.chunk, TYPE).isEmpty());
        assertThrows(UnsupportedOperationException.class, snapshot::clear);
        identities.write(fixture.chunk, damagedPosition, "无法识别的旧记录");
        var error = assertThrows(IllegalStateException.class, () -> service.findAll(fixture.chunk, missing));
        assertTrue(error.getMessage().contains(damagedPosition.toString()));
        listener.loaded(new ChunkLoadEvent(fixture.chunk, false));
        assertEquals(missing, service.find(block).orElseThrow().type());
        assertThrows(IllegalStateException.class, () -> service.find(damagedBlock));
        assertEquals(unknown, identities.read(fixture.chunk, position).orElseThrow());
        assertEquals("无法识别的旧记录", identities.read(fixture.chunk, damagedPosition).orElseThrow());
        verify(definition, never()).onLoaded(any(), any());
        verify(definition, never()).onRemoved(any(), any(), any());
    }

    @Test
    void unloadingStillReleasesActiveResourcesWhenStoredIdentityHasBecomeDamaged() {
        var instance = service.attach(block, TYPE, null);
        var pending = service.wakeAfter(block, instance, 10).toCompletableFuture();
        var identities = new FoliaBlockField<>(new NamespacedKey(plugin, "content/block"),
                PersistentDataType.STRING);
        var position = FoliaBlockPosition.capture(block);
        identities.write(fixture.chunk, position, "损坏的身份");
        listener.unloaded(new ChunkUnloadEvent(fixture.chunk, true));
        listener.unloaded(new ChunkUnloadEvent(fixture.chunk, true));
        assertTrue(pending.isCompletedExceptionally());
        verify(definition).onUnloaded(position, instance);
        assertEquals("损坏的身份", identities.read(fixture.chunk, position).orElseThrow());
    }

    @Test
    void wakeCoalescingAndInstanceReplacementEndOldRequests() throws Exception {
        var first = service.attach(block, TYPE, null);
        var replacedRequest = service.wakeAfter(block, first, 20).toCompletableFuture();
        var currentRequest = service.wakeAfter(block, first, 10).toCompletableFuture();
        assertTrue(replacedRequest.isCompletedExceptionally());
        assertTrue(scheduled.getFirst().result().isCancelled());
        scheduled.get(1).run();
        currentRequest.get(1, TimeUnit.SECONDS);
        verify(definition).onWake(block, first);

        var staleRequest = service.wakeAfter(block, first, 10).toCompletableFuture();
        service.detach(block, FoliaBlockRemoval.REPLACED);
        var second = service.attach(block, TYPE, null);
        assertNotEquals(first.instanceId(), second.instanceId());
        assertTrue(staleRequest.isCompletedExceptionally());
        scheduled.get(2).run();
        verify(definition, times(1)).onWake(any(), any());
        assertTrue(service.wakeAfter(block, first, 1).toCompletableFuture().isCompletedExceptionally());
        assertThrows(IllegalArgumentException.class, () -> service.wakeAfter(block, second, 0));
    }

    @Test
    void onlyTheCurrentInstanceMayCancelItsPendingWake() {
        var prior = service.attach(block, TYPE, null);
        service.detach(block, FoliaBlockRemoval.REPLACED);
        var current = service.attach(block, TYPE, null);
        var pending = service.wakeAfter(block, current, 5).toCompletableFuture();
        service.cancelWake(block, prior);
        assertFalse(pending.isDone());
        service.cancelWake(block, current);
        service.cancelWake(block, current);
        assertTrue(pending.isCompletedExceptionally());
        scheduled.getFirst().run();
        verify(definition, never()).onWake(any(), any());
    }

    @Test
    void wakeCallbackCanScheduleItsSuccessorWithoutCancellingItsOwnResult() throws Exception {
        var instance = service.attach(block, TYPE, null);
        var successor = new AtomicReference<CompletableFuture<Void>>();
        doAnswer(call -> {
            if (successor.get() == null) {
                successor.set(service.wakeAfter(block, instance, 2).toCompletableFuture());
            }
            return null;
        }).when(definition).onWake(block, instance);
        var first = service.wakeAfter(block, instance, 1).toCompletableFuture();
        scheduled.getFirst().run();
        first.get(1, TimeUnit.SECONDS);
        assertFalse(successor.get().isDone());
        scheduled.get(1).run();
        successor.get().get(1, TimeUnit.SECONDS);
        verify(definition, times(2)).onWake(block, instance);
    }

    @Test
    void aReplacedWakeEndsInItsOriginalBranchInsteadOfTheNextRequest() throws Exception {
        var branch = new TaskScope<String>();
        var instance = service.attach(block, TYPE, null);
        var prior = branch.where("原唤醒").call(() -> service.wakeAfter(block, instance, 1))
                .handle((ignored, failure) -> {
                    assertNotNull(failure);
                    return branch.orElse("空");
                });
        var current = branch.where("新唤醒").call(() -> service.wakeAfter(block, instance, 2))
                .thenApply(ignored -> branch.orElse("空"));
        assertEquals("原唤醒", prior.toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertTrue(scheduled.getFirst().result().isCancelled());
        branch.where("区域线程").run(scheduled.getLast()::run);
        assertEquals("新唤醒", current.toCompletableFuture().get(2, TimeUnit.SECONDS));
    }

    @Test
    void unloadingAndClosingCancelPendingWorkWithoutDeletingSavedState() {
        var instance = service.attach(block, TYPE, null);
        var unloaded = service.wakeAfter(block, instance, 10).toCompletableFuture();
        listener.unloaded(new ChunkUnloadEvent(fixture.chunk, true));
        assertTrue(unloaded.isCompletedExceptionally());
        assertTrue(scheduled.getFirst().result().isCancelled());
        listener.loaded(new ChunkLoadEvent(fixture.chunk, false));
        var stopped = service.wakeAfter(block, instance, 10).toCompletableFuture();
        service.close();
        service.close();
        assertTrue(stopped.isCompletedExceptionally());
        assertTrue(recovery.isCancelled());
        verify(definition).onUnloaded(FoliaBlockPosition.capture(block), instance);
        verify(definition).close();
        var identities = new FoliaBlockField<>(new NamespacedKey(plugin, "content/block"),
                PersistentDataType.STRING);
        assertTrue(identities.read(fixture.chunk, FoliaBlockPosition.capture(block)).isPresent());
        assertThrows(IllegalStateException.class, service::keys);
    }

    @Test
    void closingInsideListenerRegistrationMustNotLeaveLateRecoveryRunning() {
        service.close();
        clearInvocations(execution, definition);
        doAnswer(invocation -> {
            service.close();
            return null;
        }).when(manager).registerEvents(any(FoliaBlockListener.class), eq(plugin));
        assertThrows(IllegalStateException.class, () -> service.initialize(plugin));
        assertThrows(IllegalStateException.class, service::keys);
        verify(execution, never()).forEachLoadedChunk(any());
        verify(definition).close();
    }

    @Test
    void emptyDefinitionsDoNotRegisterListenersOrScheduleRecovery() {
        service.close();
        clearInvocations(manager, execution);
        service = new FoliaBlockService(FoliaContentTestFixture.catalog(), items, execution, mock(FoliaBlockViews.class));
        service.initialize(plugin);
        assertTrue(service.keys().isEmpty());
        verifyNoInteractions(manager, execution);
    }

    @Test
    void standaloneItemDefinitionsStillRegisterPlacementValidationWithoutScanningChunks() {
        service.close();
        clearInvocations(manager, execution);
        when(items.keys()).thenReturn(Set.of(TYPE));
        service = new FoliaBlockService(FoliaContentTestFixture.catalog(), items, execution, mock(FoliaBlockViews.class));
        service.initialize(plugin);
        var registered = ArgumentCaptor.forClass(Listener.class);
        verify(manager).registerEvents(registered.capture(), eq(plugin));
        var listener = assertInstanceOf(FoliaBlockListener.class, registered.getValue());
        var standalone = mock(ItemStack.class);
        when(items.hasIdentity(standalone)).thenReturn(true);
        when(items.keyOf(standalone)).thenReturn(Optional.of(TYPE));
        var event = mock(BlockPlaceEvent.class);
        when(event.getItemInHand()).thenReturn(standalone);
        when(event.getPlayer()).thenReturn(mock(Player.class));
        listener.validatePlacement(event);
        verify(event).setCancelled(true);
        assertTrue(service.find(block).isEmpty());
        verifyNoInteractions(execution);
    }

    @Test
    void duplicateDefinitionsFailBeforePublishingOrRegisteringEvents() {
        service.close();
        clearInvocations(manager, execution);
        var duplicate = mock(IFoliaBlockDefinition.class);
        when(duplicate.key()).thenReturn(TYPE);
        when(duplicate.carrier()).thenReturn(carrier);
        service = new FoliaBlockService(FoliaContentTestFixture.catalog(definition, duplicate), items, execution, mock(FoliaBlockViews.class));
        assertThrows(IllegalArgumentException.class, () -> service.initialize(plugin));
        assertThrows(IllegalStateException.class, service::keys);
        verifyNoInteractions(manager, execution);
    }

    @Test
    void instanceFieldsSurviveUnloadAndRejectWritesFromReplacedInstances() {
        var state = new FoliaBlockState<>(service, new NamespacedKey("test", "counter"),
                PersistentDataType.INTEGER);
        var first = service.attach(block, TYPE, null);
        state.write(block, first, 12);
        listener.unloaded(new ChunkUnloadEvent(fixture.chunk, true));
        when(fixture.chunk.isLoaded()).thenReturn(false);
        assertThrows(IllegalStateException.class, () -> state.write(block, first, 13));
        when(fixture.chunk.isLoaded()).thenReturn(true);
        listener.loaded(new ChunkLoadEvent(fixture.chunk, false));
        assertEquals(12, state.read(block, first).orElseThrow());

        service.detach(block, FoliaBlockRemoval.REPLACED);
        var second = service.attach(block, TYPE, null);
        assertTrue(state.read(block, second).isEmpty());
        state.write(block, second, 4);
        assertThrows(IllegalStateException.class, () -> state.write(block, first, 15));
        assertEquals(12, state.read(block, first).orElseThrow());
        assertTrue(state.remove(block, first));
        assertFalse(state.remove(block, first));
        assertEquals(4, state.read(block, second).orElseThrow());
    }

    @Test
    void removalCallbackCanReadAndClearOnlyItsOwnFields() {
        var state = new FoliaBlockState<>(service, new NamespacedKey("test", "counter"),
                PersistentDataType.INTEGER);
        var instance = service.attach(block, TYPE, null);
        state.write(block, instance, 6);
        doAnswer(call -> {
            assertEquals(6, state.read(block, instance).orElseThrow());
            assertThrows(IllegalStateException.class, () -> state.write(block, instance, 7));
            assertTrue(state.remove(block, instance));
            return null;
        }).when(definition).onRemoved(block, instance, FoliaBlockRemoval.PROGRAMMATIC);
        service.detach(block, FoliaBlockRemoval.PROGRAMMATIC);
        assertTrue(state.read(block, instance).isEmpty());
    }

    @Test
    void placementSourceMustBelongToTheDeclaredItemBeforeCreatingAnIdentity() {
        var ordinary = mock(ItemStack.class);
        when(items.keyOf(ordinary)).thenReturn(Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> service.attach(block, TYPE, ordinary));
        assertTrue(service.find(block).isEmpty());
        verify(definition, never()).onPlaced(any(), any(), any());
    }

    /**
     * 可由测试直接推进的一次区域任务，取消后遵循调度器不再执行回调的契约。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Scheduled(Block block, Consumer<Block> action, CompletableFuture<Void> result) {
        private void run() {
            if (!result.isDone()) {
                try {
                    action.accept(block);
                    result.complete(null);
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                }
            }
        }
    }
}
