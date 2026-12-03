package org.zexnocs.teaneko.mc.core.execution;

import io.papermc.paper.threadedregions.scheduler.AsyncScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.RegionScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Chunk;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 验证方块调度的执行域、取消传播、关闭竞态和已加载区块恢复。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class FoliaExecutionServiceTest {
    private final JavaPlugin plugin = mock(JavaPlugin.class);
    private final Server server = mock(Server.class);
    private final World world = mock(World.class);
    private final Block block = mock(Block.class);
    private final GlobalRegionScheduler global = mock(GlobalRegionScheduler.class);
    private final RegionScheduler region = mock(RegionScheduler.class);
    private final AsyncScheduler async = mock(AsyncScheduler.class);
    private final FoliaExecutionService execution = new FoliaExecutionService(mock(FoliaPlayerDirectory.class));
    private final UUID worldId = UUID.randomUUID();
    private final FoliaBlockPosition position = new FoliaBlockPosition(worldId, -17, 64, -1);
    private final ArrayDeque<Dispatch> globals = new ArrayDeque<>();
    private final ArrayDeque<Dispatch> regions = new ArrayDeque<>();

    @BeforeEach
    void open() {
        when(plugin.getServer()).thenReturn(server);
        when(server.getGlobalRegionScheduler()).thenReturn(global);
        when(server.getRegionScheduler()).thenReturn(region);
        when(server.getAsyncScheduler()).thenReturn(async);
        when(server.getWorld(worldId)).thenReturn(world);
        when(server.isOwnedByCurrentRegion(eq(world), anyInt(), anyInt())).thenReturn(true);
        when(world.getUID()).thenReturn(worldId);
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.isChunkLoaded(-2, -1)).thenReturn(true);
        when(world.getBlockAt(-17, 64, -1)).thenReturn(block);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(-17);
        when(block.getY()).thenReturn(64);
        when(block.getZ()).thenReturn(-1);
        when(global.run(eq(plugin), any())).thenAnswer(invocation -> {
            var dispatch = new Dispatch(mock(ScheduledTask.class), invocation.getArgument(1));
            globals.add(dispatch);
            return dispatch.task();
        });
        when(region.runDelayed(eq(plugin), eq(world), anyInt(), anyInt(), any(), anyLong()))
                .thenAnswer(invocation -> {
                    var dispatch = new Dispatch(mock(ScheduledTask.class), invocation.getArgument(4));
                    regions.add(dispatch);
                    return dispatch.task();
                });
        when(region.run(eq(plugin), eq(world), anyInt(), anyInt(), any())).thenAnswer(invocation -> {
            var dispatch = new Dispatch(mock(ScheduledTask.class), invocation.getArgument(4));
            regions.add(dispatch);
            return dispatch.task();
        });
        execution.initialize(plugin);
    }

    @AfterEach
    void close() {
        execution.close();
    }

    @Test
    void delaysInTheOwnedRegionAndResolvesTheBlockOnlyWhenDue() throws Exception {
        var visited = new ArrayList<Block>();
        var future = execution.runAtBlockLater(block, 40L, visited::add).toCompletableFuture();

        assertFalse(future.isDone());
        assertTrue(visited.isEmpty());
        verify(region).runDelayed(eq(plugin), eq(world), eq(-2), eq(-1), any(), eq(40L));
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
        verify(global, never()).run(any(), any());
        regions.remove().fire();

        assertNull(future.get(1, TimeUnit.SECONDS));
        assertEquals(List.of(block), visited);
    }

    @Test
    void resolvesWorldInGlobalThenDispatchesToRegion() throws Exception {
        var visited = new ArrayList<Block>();
        var future = execution.runAtBlock(position, visited::add).toCompletableFuture();
        assertTrue(regions.isEmpty());
        verify(server, never()).getWorld(worldId);
        globals.remove().fire();

        assertFalse(future.isDone());
        verify(server).getWorld(worldId);
        regions.remove().fire();
        assertNull(future.get(1, TimeUnit.SECONDS));
        assertEquals(List.of(block), visited);
    }

    @Test
    void missingWorldAndColdChunkCancelWithoutLoading() {
        when(server.getWorld(worldId)).thenReturn(null);
        var missingWorld = execution.runAtBlock(position, ignored -> fail("世界已卸载，不能访问方块"))
                .toCompletableFuture();
        globals.remove().fire();
        assertTrue(missingWorld.isCancelled());
        assertTrue(regions.isEmpty());

        when(world.isChunkLoaded(-2, -1)).thenReturn(false);
        var coldChunk = execution.runAtBlockLater(block, 1L, ignored -> fail("区块已卸载，不能访问方块"))
                .toCompletableFuture();
        regions.remove().fire();
        assertThrows(CancellationException.class, () -> coldChunk.get(1, TimeUnit.SECONDS));
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
    }

    @Test
    void rejectsWrongRegionAndInvalidHeightBeforeReadingTheChunk() throws Exception {
        when(server.isOwnedByCurrentRegion(world, -2, -1)).thenReturn(false);
        assertThrows(IllegalStateException.class,
                () -> execution.runAtBlockLater(block, 1L, ignored -> fail("不能跨区域提交方块操作")));
        verify(region, never()).runDelayed(any(), any(World.class), anyInt(), anyInt(), any(), anyLong());

        when(server.isOwnedByCurrentRegion(world, -2, -1)).thenReturn(true);
        var invalidHeight = new FoliaBlockPosition(worldId, -17, 320, -1);
        var future = execution.runAtBlock(invalidHeight, ignored -> fail("不能访问世界高度之外的方块"))
                .toCompletableFuture();
        globals.remove().fire();
        regions.remove().fire();
        var failure = assertThrows(ExecutionException.class, () -> future.get(1, TimeUnit.SECONDS));
        assertInstanceOf(IllegalArgumentException.class, failure.getCause());
        verify(world, never()).isChunkLoaded(anyInt(), anyInt());
    }

    @Test
    void cancellingTheReturnedStageCancelsItsTaskAndSkipsLateCallback() {
        var future = execution.runAtBlockLater(block, 20L, ignored -> fail("已取消的操作不能回调"))
                .toCompletableFuture();
        Dispatch dispatch = regions.remove();
        assertTrue(future.cancel(false));
        verify(dispatch.task()).cancel();
        dispatch.fire();
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
    }

    @Test
    void closeFinishesPendingGlobalAndRegionStages() {
        var pendingGlobal = execution.runAtBlock(position, ignored -> fail("关闭后不能派发方块操作"))
                .toCompletableFuture();
        var pendingRegion = execution.runAtBlockLater(block, 20L, ignored -> fail("关闭后不能访问方块"))
                .toCompletableFuture();
        Dispatch globalDispatch = globals.remove();
        Dispatch regionDispatch = regions.remove();
        execution.close();
        execution.close();

        assertTrue(pendingGlobal.isCancelled());
        assertTrue(pendingRegion.isCancelled());
        verify(globalDispatch.task()).cancel();
        verify(regionDispatch.task()).cancel();
        verify(global).cancelTasks(plugin);
        verify(async).cancelTasks(plugin);
        globalDispatch.fire();
        regionDispatch.fire();
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
    }

    @Test
    void callbackDuringCloseCannotRunBeforePendingStagesAreCancelled() {
        var future = execution.runAtBlockLater(block, 20L, ignored -> fail("关闭期间不能开始方块操作"))
                .toCompletableFuture();
        Dispatch dispatch = regions.remove();
        doAnswer(invocation -> {
            dispatch.fire();
            return null;
        }).when(global).cancelTasks(plugin);

        execution.close();
        assertTrue(future.isCancelled());
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
    }

    @Test
    void closesLateTaskHandleEvenAfterTheServiceWasReinitialized() throws Exception {
        ScheduledTask lateTask = mock(ScheduledTask.class);
        when(region.runDelayed(eq(plugin), eq(world), anyInt(), anyInt(), any(), anyLong()))
                .thenAnswer(invocation -> {
                    execution.close();
                    execution.initialize(plugin);
                    return lateTask;
                });
        var stale = execution.runAtBlockLater(block, 20L, ignored -> fail("旧运行不能继续操作"))
                .toCompletableFuture();
        assertTrue(stale.isCancelled());
        verify(lateTask).cancel();

        var current = execution.supplyGlobal(() -> 7).toCompletableFuture();
        globals.remove().fire();
        assertEquals(7, current.get(1, TimeUnit.SECONDS));
    }

    @Test
    void closeBetweenAcceptanceAndFutureRegistrationCannotLeaveAPendingStage() {
        var intercepted = new AtomicBoolean();
        when(block.getWorld()).thenAnswer(invocation -> {
            if (intercepted.compareAndSet(false, true)) {
                execution.close();
                execution.initialize(plugin);
            }
            return world;
        });
        var future = execution.runAtBlockLater(block, 20L, ignored -> fail("关闭前的提交不能进入新运行"))
                .toCompletableFuture();
        assertTrue(future.isCancelled());
        assertTrue(regions.isEmpty());
    }

    @Test
    void restoresLoadedChunksInTheirRegionsAndSkipsChunksUnloadedSinceTheSnapshot() throws Exception {
        var first = mock(Chunk.class);
        var second = mock(Chunk.class);
        when(first.getX()).thenReturn(-2);
        when(first.getZ()).thenReturn(-1);
        when(second.getX()).thenReturn(2);
        when(second.getZ()).thenReturn(3);
        when(server.getWorlds()).thenReturn(List.of(world));
        when(world.getLoadedChunks()).thenReturn(new Chunk[]{first, second});
        when(world.getChunkAt(-2, -1)).thenReturn(first);
        var visited = new ArrayList<Chunk>();
        var future = execution.forEachLoadedChunk(visited::add).toCompletableFuture();
        globals.remove().fire();
        assertEquals(2, regions.size());
        assertTrue(visited.isEmpty());

        regions.remove().fire();
        assertFalse(future.isDone());
        regions.remove().fire();
        assertNull(future.get(1, TimeUnit.SECONDS));
        assertEquals(List.of(first), visited);
        verify(world, never()).getChunkAt(2, 3);
    }

    @Test
    void loadedChunkRestoreFailureCompletesTheStageAndCancelsOtherRegionTasks() {
        var first = mock(Chunk.class);
        var second = mock(Chunk.class);
        when(first.getX()).thenReturn(-2);
        when(first.getZ()).thenReturn(-1);
        when(second.getX()).thenReturn(2);
        when(second.getZ()).thenReturn(3);
        when(server.getWorlds()).thenReturn(List.of(world));
        when(world.getLoadedChunks()).thenReturn(new Chunk[]{first, second});
        when(world.getChunkAt(-2, -1)).thenReturn(first);
        var failure = new IllegalStateException("恢复处理失败。");
        var future = execution.forEachLoadedChunk(ignored -> {
            throw failure;
        }).toCompletableFuture();
        globals.remove().fire();
        regions.remove().fire();
        Dispatch pending = regions.remove();

        var result = assertThrows(ExecutionException.class, () -> future.get(1, TimeUnit.SECONDS));
        assertSame(failure, result.getCause());
        verify(pending.task()).cancel();
        pending.fire();
        verify(world, never()).isChunkLoaded(2, 3);
    }

    /**
     * 保存可显式推进的调度回调，使取消和关闭交错无需睡眠或真实服务器线程。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Dispatch(ScheduledTask task, Consumer<ScheduledTask> callback) {
        void fire() {
            callback.accept(task);
        }
    }
}
