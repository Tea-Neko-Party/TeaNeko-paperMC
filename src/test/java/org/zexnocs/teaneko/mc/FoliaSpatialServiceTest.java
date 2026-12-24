package org.zexnocs.teaneko.mc;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.spatial.FoliaSpatialEntry;
import org.zexnocs.teaneko.mc.core.spatial.FoliaSpatialIndex;
import org.zexnocs.teaneko.mc.core.spatial.FoliaSpatialService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.FoliaPlayerLifecycleTest.deliver;

/**
 * 通过初始化器实际注册的监听器和恢复入口，验证各执行域共享的世界快照。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
class FoliaSpatialServiceTest {
    private static final NamespacedKey KEY = new NamespacedKey("test", "positions");
    private final JavaPlugin plugin = mock();
    private final PluginManager manager = mock();
    private final FoliaExecutionService execution = mock();
    private final ILogger logger = mock();
    private final List<Consumer<Chunk>> scans = new ArrayList<>();
    private final List<CompletableFuture<Void>> results = new ArrayList<>();
    private final Queue<Runnable> maintenance = new ArrayDeque<>();
    private final Queue<CompletableFuture<Void>> pending = new ArrayDeque<>();
    private FoliaSpatialService service;

    @BeforeEach
    void prepare() {
        Server server = mock();
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(manager);
        when(execution.forEachLoadedChunk(any())).thenAnswer(call -> {
            scans.add(call.getArgument(0));
            var handle = new CompletableFuture<Void>();
            results.add(handle);
            return handle;
        });
        when(execution.runAsync(any())).thenAnswer(call -> {
            Runnable action = call.getArgument(0);
            var handle = new CompletableFuture<Void>();
            maintenance.add(() -> {
                action.run();
                handle.complete(null);
            });
            pending.add(handle);
            return handle;
        });
    }

    @AfterEach
    void release() {
        if (service != null) {
            service.close();
        }
    }

    /** 从真实注册处取得本轮监听器，防止测试绕过初始化和注销边界。 */
    private List<Listener> start(FoliaSpatialIndex<?>... indexes) {
        service = new FoliaSpatialService(execution, List.of(indexes), logger);
        service.initialize(plugin);
        var captor = ArgumentCaptor.forClass(Listener.class);
        verify(manager, times(scans.size())).registerEvents(captor.capture(), same(plugin));
        return List.of(captor.getValue());
    }

    @Test
    void noDeclarationsSkipRegistrationAndDuplicateKeysReleasePartialBindings() {
        service = new FoliaSpatialService(execution, List.of(), logger);
        service.initialize(plugin);
        assertTrue(service.recovery().toCompletableFuture().isDone());
        service.close();
        var first = new FoliaSpatialIndex<String>(KEY, chunk -> List.of());
        var other = new FoliaSpatialIndex<Integer>(KEY, chunk -> List.of());
        service = new FoliaSpatialService(execution, List.of(first, other), logger);
        assertThrows(IllegalArgumentException.class, () -> service.initialize(plugin));
        assertThrows(IllegalStateException.class, () -> first.snapshot(UUID.randomUUID()));
        assertThrows(IllegalStateException.class, service::recovery);
        verifyNoInteractions(manager, execution);
        start(first);
        assertEquals(0, first.snapshot(UUID.randomUUID()).size());
    }

    @Test
    void persistentFieldRestoresBeforeAndAfterRestartAndNeverDeletesOnUnload() throws Exception {
        try (var data = new FoliaChunkDataFixture(-2, -1)) {
            var field = new FoliaBlockField<>(KEY, PersistentDataType.STRING);
            var index = new FoliaSpatialIndex<>(KEY, field);
            var position = new FoliaBlockPosition(data.worldId, -17, -64, -1);
            var other = new FoliaBlockPosition(data.worldId, -32, 319, -16);
            var old = new FoliaSpatialEntry<>(position, "原值");
            var extra = new FoliaSpatialEntry<>(other, "补充");
            var changed = new FoliaSpatialEntry<>(position, "新值");
            field.write(data.chunk, position, old.value());
            var listener = start(index);
            var observer = service.recovery().toCompletableFuture();
            assertTrue(observer.cancel(false));
            assertFalse(results.getFirst().isDone());
            // 在枚举抵达前写入第二条，首次变更也要保留同区块旧存档。
            field.write(data.chunk, other, extra.value());
            index.update(data.chunk, List.of(), List.of(extra));
            var before = index.snapshot(data.worldId);
            assertEquals(2, before.size());
            assertEquals(old, before.nearest(position).orElseThrow());
            scans.getFirst().accept(data.chunk);
            deliver(listener, new ChunkLoadEvent(data.chunk, false));
            results.getFirst().complete(null);
            service.recovery().toCompletableFuture().get(1, TimeUnit.SECONDS);

            field.write(data.chunk, position, changed.value());
            index.update(data.chunk, List.of(old), List.of(changed));
            index.update(data.chunk, List.of(old), List.of());
            assertEquals(List.of(changed), index.snapshot(data.worldId).within(position, 0));
            assertEquals(List.of(old), before.within(position, 0));
            deliver(listener, new ChunkUnloadEvent(data.chunk, true));
            deliver(listener, new ChunkUnloadEvent(data.chunk, true));
            assertEquals(0, index.snapshot(data.worldId).size());
            assertEquals(changed.value(), field.read(data.chunk, position).orElseThrow());
            deliver(listener, new ChunkLoadEvent(data.chunk, false));
            assertEquals(2, index.snapshot(data.worldId).size());
            field.remove(data.chunk, other);
            index.refresh(data.chunk);
            assertEquals(1, index.snapshot(data.worldId).size());
            service.close();
            service.close();
            assertThrows(IllegalStateException.class, () -> index.snapshot(data.worldId));

            // 新声明没有内存成员表，只能从原始区块字段恢复。
            var restarted = new FoliaSpatialIndex<>(KEY, new FoliaBlockField<>(KEY, PersistentDataType.STRING));
            start(restarted);
            scans.getLast().accept(data.chunk);
            results.getLast().complete(null);
            service.recovery().toCompletableFuture().get(1, TimeUnit.SECONDS);
            assertEquals(List.of(changed), restarted.snapshot(data.worldId).within(position, 0));
            assertEquals(1, restarted.snapshot(data.worldId).size());
            verifyNoInteractions(logger);
        }
    }

    @Test
    void worldAndIndexIsolationPreserveCoincidentEntriesAndClosedThreeDimensionalBounds() throws Exception {
        try (var owner = mockStatic(Bukkit.class)) {
            owner.when(() -> Bukkit.isOwnedByCurrentRegion(any(World.class), anyInt(), anyInt())).thenReturn(true);
            var world = UUID.randomUUID();
            var second = UUID.randomUUID();
            var west = chunk(world, -1, 0);
            var east = chunk(world, 0, 0);
            var foreign = chunk(second, 0, 0);
            var center = new FoliaBlockPosition(world, 0, 70, 0);
            var above = new FoliaBlockPosition(world, -3, 74, 0);
            var across = new FoliaBlockPosition(second, 0, 70, 0);
            var a = new FoliaSpatialEntry<>(center, 1);
            var b = new FoliaSpatialEntry<>(center, 2);
            var c = new FoliaSpatialEntry<>(above, 3);
            var d = new FoliaSpatialEntry<>(across, 4);
            var index = new FoliaSpatialIndex<Integer>(KEY, chunk -> {
                if (chunk == west) {
                    return List.of(c);
                }
                return chunk == east ? List.of(a, b, b) : List.of(d);
            });
            var other = new FoliaSpatialIndex<String>(new NamespacedKey("test", "extra"),
                    chunk -> chunk == east ? List.of(new FoliaSpatialEntry<>(center, "独立")) : List.of());
            var listener = start(index, other);
            for (var chunk : List.of(west, east, foreign, west)) {
                deliver(listener, new ChunkLoadEvent(chunk, false));
            }
            verify(execution).forEachLoadedChunk(any());
            var view = index.snapshot(world);
            assertEquals(3, view.size());
            assertEquals(Set.of(a, b), Set.copyOf(view.within(center, Math.nextDown(5.0))));
            assertEquals(Set.of(a, b, c), Set.copyOf(view.within(center, 5)));
            assertEquals(c, view.nearest(above).orElseThrow());
            assertEquals(List.of(c), view.range(above, above));
            assertTrue(view.anyWithin(above, 0));
            assertEquals(d, index.snapshot(second).nearest(across).orElseThrow());
            assertEquals("独立", other.snapshot(world).nearest(center).orElseThrow().value());
            assertThrows(IllegalArgumentException.class, () -> view.nearest(across));
            assertThrows(IllegalArgumentException.class, () -> view.within(across, 1));
            assertThrows(IllegalArgumentException.class, () -> view.anyWithin(across, 1));
            assertThrows(IllegalArgumentException.class, () -> view.range(center, across));
            assertThrows(IllegalArgumentException.class, () -> view.range(center, above));
            assertThrows(IllegalArgumentException.class, () -> index.update(east, List.of(a), List.of(c)));
            assertThrows(IllegalArgumentException.class, () -> index.update(east, List.of(a), List.of(d)));
            var high = new FoliaSpatialEntry<>(new FoliaBlockPosition(world, 0, 320, 0), 5);
            assertThrows(IllegalArgumentException.class, () -> index.update(east, List.of(a), List.of(high)));
            assertEquals(3, index.snapshot(world).size());

            deliver(listener, new ChunkUnloadEvent(east, true));
            assertEquals(1, index.snapshot(world).size());
            assertEquals(c, index.snapshot(world).nearest(center).orElseThrow());
            assertEquals(0, other.snapshot(world).size());
            assertEquals(1, index.snapshot(second).size());
            deliver(listener, new WorldUnloadEvent(west.getWorld()));
            assertEquals(0, index.snapshot(world).size());
            assertEquals(1, index.snapshot(second).size());
            assertEquals(3, view.size());
            deliver(listener, new ChunkLoadEvent(west, false));
            assertEquals(1, index.snapshot(world).size());
            verifyNoInteractions(logger);
        }
    }

    @Test
    void invalidSourceKeepsLastSnapshotWithoutBlockingOtherIndexesOrChunks() throws Exception {
        try (var data = new FoliaChunkDataFixture(0, 0)) {
            var position = new FoliaBlockPosition(data.worldId, 0, 12, 0);
            var good = new FoliaSpatialEntry<>(position, "有效");
            var foreign = new FoliaSpatialEntry<>(new FoliaBlockPosition(data.worldId, 16, 0, 0), "越界");
            var values = new AtomicReference<>(List.of(good));
            var index = new FoliaSpatialIndex<>(KEY, chunk -> values.get());
            var neighbor = new FoliaSpatialIndex<String>(new NamespacedKey("test", "neighbor"),
                    chunk -> List.of(good));
            var listener = start(index, neighbor);
            index.refresh(data.chunk);
            values.set(List.of(new FoliaSpatialEntry<>(position, "未完成"), foreign));
            scans.getFirst().accept(data.chunk);
            results.getFirst().complete(null);
            var failed = service.recovery().toCompletableFuture();
            var error = assertThrows(ExecutionException.class, () -> failed.get(1, TimeUnit.SECONDS));
            assertInstanceOf(IllegalArgumentException.class, error.getCause());
            assertEquals(List.of(good), index.snapshot(data.worldId).within(position, 0));
            assertEquals(1, neighbor.snapshot(data.worldId).size());
            verify(logger).error(eq("空间索引"), contains(KEY.toString()), isA(IllegalArgumentException.class));
            values.set(List.of());
            deliver(listener, new ChunkLoadEvent(data.chunk, false));
            assertEquals(0, index.snapshot(data.worldId).size());
            assertEquals(1, neighbor.snapshot(data.worldId).size());
        }
    }

    @Test
    void ownershipAndLoadAreCheckedBeforeReadingAnySourceOrStartingAWrite() {
        try (var owner = mockStatic(Bukkit.class)) {
            var id = UUID.randomUUID();
            var chunk = chunk(id, 0, 0);
            var world = chunk.getWorld();
            var index = new FoliaSpatialIndex<String>(KEY, ignored -> fail("失效的区块不能读取持久数据。"));
            start(index);
            assertThrows(IllegalStateException.class, () -> index.refresh(chunk));
            verify(chunk, never()).isLoaded();
            owner.when(() -> Bukkit.isOwnedByCurrentRegion(world, 0, 0)).thenReturn(true);
            when(chunk.isLoaded()).thenReturn(false);
            assertThrows(IllegalStateException.class, () -> index.update(chunk, List.of(), List.of()));
            assertThrows(IllegalStateException.class, () -> index.refresh(chunk));
            assertTrue(index.snapshot(id).nearest(new FoliaBlockPosition(id, 0, 0, 0)).isEmpty());
            verify(world, never()).getChunkAt(anyInt(), anyInt());
            verify(chunk, never()).load();
        }
    }

    @Test
    void cancelledRecoveryAndRetiredListenersCannotTouchTheNextSession() throws Exception {
        try (var data = new FoliaChunkDataFixture(2, -2)) {
            var position = new FoliaBlockPosition(data.worldId, 33, 57, -32);
            var value = new AtomicReference<>("旧值");
            var index = new FoliaSpatialIndex<String>(KEY,
                    chunk -> List.of(new FoliaSpatialEntry<>(position, value.get())));
            var old = start(index);
            deliver(old, new ChunkLoadEvent(data.chunk, false));
            var stopped = service.recovery().toCompletableFuture();
            service.close();
            assertTrue(results.getFirst().isCancelled());
            assertTrue(stopped.isCompletedExceptionally());
            value.set("新值");
            start(index);
            scans.getLast().accept(data.chunk);
            value.set("迟到记录");
            scans.getFirst().accept(data.chunk);
            deliver(old, new ChunkLoadEvent(data.chunk, false));
            deliver(old, new ChunkUnloadEvent(data.chunk, true));
            deliver(old, new WorldUnloadEvent(data.chunk.getWorld()));
            assertEquals("新值", index.snapshot(data.worldId).nearest(position).orElseThrow().value());
            results.getLast().complete(null);
            service.recovery().toCompletableFuture().get(1, TimeUnit.SECONDS);
            verifyNoInteractions(logger);
        }
    }

    @Test
    void restartingDuringAChunkReadDiscardsItsLateResult() throws Exception {
        var id = UUID.randomUUID();
        var chunk = chunk(id, -1, 0);
        var world = chunk.getWorld();
        var position = new FoliaBlockPosition(id, -1, 32, 0);
        var entered = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var index = new FoliaSpatialIndex<String>(KEY, ignored -> {
            if (entered.getCount() != 0) {
                entered.countDown();
                try {
                    assertTrue(resume.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(failure);
                }
                return List.of(new FoliaSpatialEntry<>(position, "旧存档"));
            }
            return List.of(new FoliaSpatialEntry<>(position, "本轮存档"));
        });
        start(index);
        var old = scans.getFirst();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var reading = pool.submit(() -> {
                try (var owner = mockStatic(Bukkit.class)) {
                    owner.when(() -> Bukkit.isOwnedByCurrentRegion(world, -1, 0)).thenReturn(true);
                    old.accept(chunk);
                }
            });
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                service.close();
                service.initialize(plugin);
                try (var owner = mockStatic(Bukkit.class)) {
                    owner.when(() -> Bukkit.isOwnedByCurrentRegion(world, -1, 0)).thenReturn(true);
                    scans.getLast().accept(chunk);
                }
            } finally {
                resume.countDown();
            }
            reading.get(5, TimeUnit.SECONDS);
        }
        assertEquals(List.of(new FoliaSpatialEntry<>(position, "本轮存档")), index.snapshot(id).within(position, 0));
        verifyNoInteractions(logger);
    }

    @Test
    void deferredMaintenanceIsCoalescedAndRetiredWithItsWorld() throws Exception {
        try (var owner = mockStatic(Bukkit.class)) {
            owner.when(() -> Bukkit.isOwnedByCurrentRegion(any(World.class), anyInt(), anyInt())).thenReturn(true);
            var id = UUID.randomUUID();
            var index = new FoliaSpatialIndex<Integer>(KEY, chunk -> IntStream.range(0, 256)
                    .mapToObj(offset -> new FoliaSpatialEntry<>(new FoliaBlockPosition(id,
                            chunk.getX() * 16 + offset % 16, 60, offset / 16), offset)).toList());
            var listener = start(index);
            var first = chunk(id, 0, 0);
            for (int x = 0; x < 6; x++) {
                deliver(listener, new ChunkLoadEvent(chunk(id, x, 0), false));
            }
            assertEquals(6 * 256, index.snapshot(id).size());
            assertEquals(1, maintenance.size());
            var retired = pending.remove();
            deliver(listener, new WorldUnloadEvent(first.getWorld()));
            assertTrue(retired.isCancelled());
            deliver(listener, new ChunkLoadEvent(first, false));
            maintenance.remove().run();
            assertEquals(256, index.snapshot(id).size());
            for (int x = 1; x < 6; x++) {
                deliver(listener, new ChunkLoadEvent(chunk(id, x, 0), false));
            }
            deliver(listener, new ChunkUnloadEvent(first, true));
            assertEquals(1, maintenance.size());
            maintenance.remove().run();
            assertEquals(5 * 256, index.snapshot(id).size());
            assertTrue(maintenance.isEmpty());
            assertFalse(index.snapshot(id).anyWithin(new FoliaBlockPosition(id, 0, 60, 0), 0));
            verifyNoInteractions(logger);
        }
    }

    @Test
    void concurrentRegionsSwapWholeBatchesWithoutMixingSnapshots() throws Exception {
        var id = UUID.randomUUID();
        var index = new FoliaSpatialIndex<Integer>(KEY, chunk -> List.of());
        start(index);
        int regions = 4;
        int rounds = 80;
        var start = new CyclicBarrier(regions + 1);
        var tasks = new ArrayList<Future<?>>();
        try (var pool = Executors.newFixedThreadPool(regions + 1)) {
            for (int i = 0; i < regions; i++) {
                int x = i * 64 - 128;
                var chunk = chunk(id, x, -1);
                var position = new FoliaBlockPosition(id, x * 16, 63, -1);
                tasks.add(pool.submit(() -> {
                    try (var owner = mockStatic(Bukkit.class)) {
                        var world = chunk.getWorld();
                        owner.when(() -> Bukkit.isOwnedByCurrentRegion(world, x, -1)).thenReturn(true);
                        start.await(5, TimeUnit.SECONDS);
                        List<FoliaSpatialEntry<Integer>> previous = List.of();
                        for (int round = 1; round <= rounds; round++) {
                            var next = List.of(new FoliaSpatialEntry<>(position, -round),
                                    new FoliaSpatialEntry<>(position, round));
                            index.update(chunk, previous, next);
                            previous = next;
                        }
                    }
                    return null;
                }));
            }
            tasks.add(pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                var min = new FoliaBlockPosition(id, -4096, 0, -16);
                var max = new FoliaBlockPosition(id, 4096, 80, 16);
                for (int round = 0; round < rounds; round++) {
                    var view = index.snapshot(id);
                    var entries = view.range(min, max);
                    assertEquals(view.size(), entries.size());
                    for (var entry : entries) {
                        assertTrue(entries.contains(new FoliaSpatialEntry<>(entry.position(), -entry.value())));
                    }
                }
                return null;
            }));
            for (var task : tasks) {
                task.get(15, TimeUnit.SECONDS);
            }
        }
        var view = index.snapshot(id);
        assertEquals(regions * 2, view.size());
        var center = new FoliaBlockPosition(id, 0, 63, -1);
        assertEquals(Set.of(new FoliaSpatialEntry<>(center, -rounds), new FoliaSpatialEntry<>(center, rounds)),
                Set.copyOf(view.within(center, 0)));
        verifyNoInteractions(logger);
    }

    /** 仅提供位置和加载信息，任何测试查询都不应从世界反查或加载区块。 */
    private static Chunk chunk(UUID worldId, int x, int z) {
        var world = mock(World.class);
        when(world.getUID()).thenReturn(worldId);
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        var result = mock(Chunk.class);
        when(result.getWorld()).thenReturn(world);
        when(result.getX()).thenReturn(x);
        when(result.getZ()).thenReturn(z);
        when(result.isLoaded()).thenReturn(true);
        return result;
    }
}
