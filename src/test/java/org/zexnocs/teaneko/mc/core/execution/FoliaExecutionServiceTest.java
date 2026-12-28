package org.zexnocs.teaneko.mc.core.execution;

import io.papermc.paper.threadedregions.scheduler.*;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.ProxiedCommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.actuator.task.TaskScope;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.core.world.FoliaLocationSnapshot;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 验证执行域调度、指令反馈、取消传播、关闭竞态和已加载区块恢复。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.10.0
 */
class FoliaExecutionServiceTest {
    private final JavaPlugin plugin = mock(JavaPlugin.class);
    private final Server server = mock(Server.class);
    private final World world = mock(World.class);
    private final Block block = mock(Block.class);
    private final GlobalRegionScheduler global = mock(GlobalRegionScheduler.class);
    private final RegionScheduler region = mock(RegionScheduler.class);
    private final AsyncScheduler async = mock(AsyncScheduler.class);
    private final FoliaPlayerDirectory players = mock();
    private final FoliaExecutionService execution = new FoliaExecutionService(players);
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
    void senderRepliesStayInTheirRegionAndExpireWithTheCommand() throws Exception {
        BlockCommandSender sender = mock();
        when(sender.getBlock()).thenReturn(block);
        var reply = execution.openSenderReply(sender);
        try (reply) {
            var stage = reply.sendMessage("测试反馈").toCompletableFuture();
            globals.remove().fire();
            verify(sender, never()).sendMessage("测试反馈");
            regions.remove().fire();
            stage.get(1, TimeUnit.SECONDS);
            verify(sender).sendMessage("测试反馈");
        }
        assertTrue(reply.sendMessage("迟到").toCompletableFuture().isCancelled());
        assertTrue(globals.isEmpty());
    }

    @Test
    void repliesFollowProxyCallerAndCancelWhenTheEntityRetires() {
        ProxiedCommandSender sender = mock();
        Entity caller = mock();
        EntityScheduler scheduler = mock();
        when(sender.getCaller()).thenReturn(caller);
        when(caller.getScheduler()).thenReturn(scheduler);
        when(scheduler.runDelayed(eq(plugin), any(), any(), eq(1L))).thenAnswer(invocation -> {
            invocation.getArgument(2, Runnable.class).run();
            return mock(ScheduledTask.class);
        });
        try (var reply = execution.openSenderReply(sender)) {
            assertTrue(reply.sendMessage("已退休").toCompletableFuture().isCancelled());
            verify(sender, never()).sendMessage("已退休");
            assertTrue(globals.isEmpty());
        }
    }

    @Test
    void delayedPlayerWorkUsesTheRequestedDeadlineAndCanBeWithdrawn() throws Exception {
        var reference = new FoliaOnlinePlayerRef(UUID.randomUUID(), "观察玩家");
        var player = mock(Player.class);
        var scheduler = mock(EntityScheduler.class);
        var actions = new ArrayDeque<Dispatch>();
        when(players.onlineHandle(reference.uuid()))
                .thenReturn(Optional.of(new FoliaPlayerDirectory.PlayerHandle(player, reference)));
        when(player.getScheduler()).thenReturn(scheduler);
        when(server.isOwnedByCurrentRegion(player)).thenReturn(true);
        when(scheduler.runDelayed(eq(plugin), any(), any(), eq(17L))).thenAnswer(invocation -> {
            var dispatch = new Dispatch(mock(ScheduledTask.class), invocation.getArgument(1));
            actions.add(dispatch);
            return dispatch.task();
        });
        var shown = new ArrayList<Player>();
        assertThrows(IllegalArgumentException.class, () -> execution.runForPlayerLater(reference, 0, shown::add));
        var first = execution.runForPlayerLater(reference, 17, shown::add);
        var later = execution.runForPlayerLater(reference, 17, shown::add);
        assertTrue(first.toCompletableFuture().cancel(false));
        var stale = actions.remove();
        verify(stale.task()).cancel();
        stale.fire();
        assertTrue(shown.isEmpty());
        actions.remove().fire();
        later.toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals(List.of(player), shown);
        assertTrue(actions.isEmpty());
    }

    @Test
    void entityRegistrationCannotBeReusedAfterReleaseRetirementOrShutdown() throws Exception {
        Entity entity = mock();
        EntityScheduler scheduler = mock();
        var actions = new ArrayDeque<Dispatch>();
        var retired = new ArrayDeque<Runnable>();
        when(entity.getScheduler()).thenReturn(scheduler);
        when(entity.getUniqueId()).thenReturn(UUID.randomUUID());
        when(entity.isValid()).thenReturn(true);
        when(scheduler.runDelayed(eq(plugin), any(), any(), eq(1L))).thenAnswer(call -> {
            var next = new Dispatch(mock(), call.getArgument(1));
            actions.add(next);
            retired.add(call.getArgument(2));
            return next.task();
        });
        assertThrows(IllegalArgumentException.class, () -> execution.registerEntity(entity));
        when(server.isOwnedByCurrentRegion(entity)).thenReturn(true);
        var original = execution.registerEntity(entity);
        var obsolete = execution.supplyForEntity(original, 1, borrowed -> fail("旧票据访问了新一代实体。"));
        execution.releaseEntity(original);
        var fresh = execution.registerEntity(entity);
        actions.remove().fire();
        retired.remove();
        assertTrue(obsolete.toCompletableFuture().isCancelled());
        assertFalse(execution.checkOwnedEntity(original, ignored -> true));
        assertTrue(execution.checkOwnedEntity(fresh, borrowed -> borrowed == entity));
        var active = execution.supplyForEntity(fresh, 1, Entity::getUniqueId);
        actions.remove().fire();
        retired.remove();
        assertEquals(entity.getUniqueId(), active.toCompletableFuture().get(1, TimeUnit.SECONDS));
        var leaving = execution.supplyForEntity(fresh, 1, borrowed -> fail("实体已退休。"));
        retired.remove().run();
        actions.remove().fire();
        assertTrue(leaving.toCompletableFuture().isCancelled());
        execution.close();
        execution.initialize(plugin);
        assertFalse(execution.checkOwnedEntity(fresh, ignored -> true));
    }

    @Test
    void entityTasksAreWithdrawnOnTimeoutAndWhenTheirBindingCloses() throws Exception {
        var reference = new FoliaOnlinePlayerRef(UUID.randomUUID(), "等待调度");
        Player player = mock();
        EntityScheduler scheduler = mock();
        var actions = new ArrayDeque<Dispatch>();
        when(players.onlineHandle(reference.uuid()))
                .thenReturn(Optional.of(new FoliaPlayerDirectory.PlayerHandle(player, reference)));
        when(player.getScheduler()).thenReturn(scheduler);
        when(scheduler.runDelayed(eq(plugin), any(), any(), eq(1L))).thenAnswer(invocation -> {
            var dispatch = new Dispatch(mock(ScheduledTask.class), invocation.getArgument(1));
            actions.add(dispatch);
            return dispatch.task();
        });
        var timed = execution.runForPlayer(reference, ignored -> fail("已超时的实体操作仍然执行。"))
                .toCompletableFuture();
        var timedHandle = actions.remove();
        var cancelled = new CompletableFuture<Void>();
        when(timedHandle.task().cancel()).thenAnswer(invocation -> {
            cancelled.complete(null);
            return ScheduledTask.CancelledState.CANCELLED_BY_CALLER;
        });
        timed.orTimeout(0, TimeUnit.SECONDS);
        var failure = assertThrows(ExecutionException.class, () -> timed.get(2, TimeUnit.SECONDS));
        assertInstanceOf(TimeoutException.class, failure.getCause());
        cancelled.get(2, TimeUnit.SECONDS);
        var pending = execution.runForPlayer(reference, ignored -> fail("停服后的实体操作仍然执行。"))
                .toCompletableFuture();
        var pendingHandle = actions.remove();
        execution.close();
        execution.close();
        assertTrue(pending.isCancelled());
        verify(timedHandle.task()).cancel();
        verify(pendingHandle.task()).cancel();
        timedHandle.fire();
        pendingHandle.fire();
        verify(server, never()).isOwnedByCurrentRegion(player);
    }

    @Test
    void consoleRepliesEndWithTheirOwningLifecycle() throws Exception {
        ConsoleCommandSender sender = mock();
        try (var reply = execution.openSenderReply(sender)) {
            var stage = reply.sendMessage("控制台反馈").toCompletableFuture();
            verify(sender, never()).sendMessage("控制台反馈");
            globals.remove().fire();
            stage.get(1, TimeUnit.SECONDS);
            verify(sender).sendMessage("控制台反馈");

            var pending = reply.sendMessage("关闭前").toCompletableFuture();
            execution.close();
            execution.initialize(plugin);
            globals.remove().fire();
            assertTrue(pending.isCancelled());
            assertTrue(reply.sendMessage("旧指令").toCompletableFuture().isCancelled());
            verify(sender, never()).sendMessage("关闭前");
            verify(sender, never()).sendMessage("旧指令");
        }
    }

    @Test
    void carriesTheSubmittingBranchAcrossAsyncEntityGlobalAndRegionHops() throws Exception {
        var branch = new TaskScope<String>();
        var reference = new FoliaOnlinePlayerRef(UUID.randomUUID(), "测试玩家");
        Player player = mock();
        EntityScheduler scheduler = mock();
        var asyncActions = new ArrayDeque<Dispatch>();
        var entityActions = new ArrayDeque<Dispatch>();
        when(async.runNow(eq(plugin), any())).thenAnswer(invocation -> {
            var dispatch = new Dispatch(mock(ScheduledTask.class), invocation.getArgument(1));
            asyncActions.add(dispatch);
            return dispatch.task();
        });
        when(players.onlineHandle(reference.uuid()))
                .thenReturn(Optional.of(new FoliaPlayerDirectory.PlayerHandle(player, reference)));
        when(player.getScheduler()).thenReturn(scheduler);
        when(server.isOwnedByCurrentRegion(player)).thenReturn(true);
        when(scheduler.runDelayed(eq(plugin), any(), any(), eq(1L))).thenAnswer(invocation -> {
            var dispatch = new Dispatch(mock(ScheduledTask.class), invocation.getArgument(1));
            entityActions.add(dispatch);
            return dispatch.task();
        });
        var observed = new ArrayList<String>();
        var result = branch.where("监听器").call(() ->
                execution.runAsync(() -> observed.add(branch.orElse("异步域")))
                        .thenCompose(ignored -> execution.runForPlayer(reference,
                                borrowed -> observed.add(branch.orElse("实体域"))))
                        .thenCompose(ignored -> execution.runAtBlock(position,
                                borrowed -> observed.add(branch.orElse("区域域")))));
        asyncActions.remove().fire();
        entityActions.remove().fire();
        globals.remove().fire();
        regions.remove().fire();
        result.toCompletableFuture().get(2, TimeUnit.SECONDS);
        assertEquals(List.of("监听器", "监听器", "监听器"), observed);
        assertEquals("独立请求", branch.orElse("独立请求"));
    }

    @Test
    void foreignResultBetweenSchedulersKeepsTheBranchWithoutRetainingTheWorkerContext() throws Exception {
        var branch = new TaskScope<String>();
        var transport = new CompletableFuture<Void>();
        var call = branch.where("模板请求").call(() -> execution.runGlobal(() -> {}));
        var hop = call.thenCompose(ignored -> transport);
        var result = hop.thenCompose(ignored -> execution.supplyGlobal(() -> branch.orElse("空")));
        var other = branch.where("另一请求").call(() -> hop.thenApply(ignored -> branch.orElse("空")));
        globals.remove().fire();
        try (var worker = Executors.newSingleThreadExecutor()) {
            var previous = worker.submit(() -> branch.where("外部线程").call(() -> {
                transport.complete(null);
                return branch.orElse("空");
            }));
            assertEquals("外部线程", previous.get(2, TimeUnit.SECONDS));
        }
        globals.remove().fire();
        assertEquals("模板请求", result.toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertEquals("另一请求", other.toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertEquals("空", branch.orElse("空"));
    }

    @Test
    void synchronousHandAccessRequiresCurrentOwnershipAndPreservesConnectionIdentity() {
        var snapshot = new FoliaOnlinePlayerRef(UUID.randomUUID(), "种植者");
        var current = new FoliaOnlinePlayerRef(snapshot.uuid(), snapshot.name(), UUID.randomUUID());
        Player player = mock();
        assertFalse(execution.visitOwnedPlayer(snapshot, (ref, handle) -> fail("离线不能修改背包")));
        when(players.onlineHandle(snapshot.uuid()))
                .thenReturn(Optional.of(new FoliaPlayerDirectory.PlayerHandle(player, current)));
        assertFalse(execution.visitOwnedPlayer(snapshot, (ref, handle) -> fail("不能跨区域修改背包")));
        when(server.isOwnedByCurrentRegion(player)).thenReturn(true);
        var previous = new FoliaOnlinePlayerRef(snapshot.uuid(), snapshot.name(), UUID.randomUUID());
        assertFalse(execution.visitOwnedPlayer(previous, (ref, handle) -> fail("旧连接不能操作新玩家")));
        assertTrue(execution.visitOwnedPlayer(snapshot, (ref, handle) -> {
            assertEquals(current, ref);
            assertSame(player, handle);
        }));
        verifyNoInteractions(player);
    }

    @Test
    void refusesToScheduleAnOldConnectionOnTheReplacementPlayer() {
        var previous = new FoliaOnlinePlayerRef(UUID.randomUUID(), "原连接", UUID.randomUUID());
        var replacement = new FoliaOnlinePlayerRef(previous.uuid(), previous.name(), UUID.randomUUID());
        Player player = mock();
        when(players.onlineHandle(previous.uuid()))
                .thenReturn(Optional.of(new FoliaPlayerDirectory.PlayerHandle(player, replacement)));
        var pending = execution.runForPlayer(previous, target -> fail("不应向新连接发送旧消息")).toCompletableFuture();
        assertThrows(CancellationException.class, () -> pending.get(1, TimeUnit.SECONDS));
        verifyNoInteractions(player);
    }

    @Test
    void loadsOnlyEligibleChunksAndReturnsToTheOwningRegionBeforeReading() throws Exception {
        var point = prepareRegion();
        var load = new CompletableFuture<Chunk>();
        when(world.isChunkLoaded(-2, -1)).thenReturn(false, true);
        when(world.getChunkAtAsync(-2, -1, true)).thenReturn(load);
        var skipped = execution.supplyAtChunk(point, location -> false, location -> fail("不可访问界外区块"));
        globals.remove().fire();
        regions.remove().fire();
        assertTrue(skipped.toCompletableFuture().get(1, TimeUnit.SECONDS).isEmpty());
        verify(world, never()).getChunkAtAsync(-2, -1, true);

        var branch = new TaskScope<String>();
        var result = branch.where("查找落点").call(() -> execution.supplyAtChunk(point,
                location -> true, location -> Optional.of(branch.orElse("外部回调")))).toCompletableFuture();
        globals.remove().fire();
        regions.remove().fire();
        assertFalse(result.isDone());
        load.complete(mock(Chunk.class));
        assertFalse(result.isDone());
        regions.remove().fire();
        assertEquals(Optional.of("查找落点"), result.get(1, TimeUnit.SECONDS));
        verify(server, times(3)).isOwnedByCurrentRegion(any(Location.class));
        verify(world, never()).getChunkAt(-2, -1);
    }

    @Test
    void chunkUnloadedBeforeTheRegionCallbackDoesNotTriggerBlockAccess() throws Exception {
        var point = prepareRegion();
        when(world.isChunkLoaded(-2, -1)).thenReturn(false);
        when(world.getChunkAtAsync(-2, -1, true)).thenReturn(CompletableFuture.completedFuture(mock(Chunk.class)));
        var result = execution.supplyAtChunk(point, location -> true, location -> fail("已卸载的区块不可访问"));
        globals.remove().fire();
        regions.remove().fire();
        regions.remove().fire();
        assertTrue(result.toCompletableFuture().get(1, TimeUnit.SECONDS).isEmpty());
        verify(world, times(2)).isChunkLoaded(-2, -1);
    }

    @Test
    void closingDuringChunkGenerationDetachesTheServerResult() {
        var point = prepareRegion();
        var load = new CompletableFuture<Chunk>();
        when(world.isChunkLoaded(-2, -1)).thenReturn(false);
        when(world.getChunkAtAsync(-2, -1, true)).thenReturn(load);
        var result = execution.supplyAtChunk(point, location -> true, location -> fail("关闭后不可读区块"))
                .toCompletableFuture();
        globals.remove().fire();
        regions.remove().fire();
        execution.close();
        assertThrows(CancellationException.class, () -> result.get(1, TimeUnit.SECONDS));
        assertFalse(load.isCancelled());
        load.complete(mock(Chunk.class));
        assertTrue(regions.isEmpty());
    }

    private FoliaLocationSnapshot prepareRegion() {
        var point = new FoliaLocationSnapshot("目标世界", -17, 64, -1, 90, 0);
        when(server.getWorld(point.worldName())).thenReturn(world);
        when(server.isOwnedByCurrentRegion(any(Location.class))).thenReturn(true);
        when(region.run(eq(plugin), any(Location.class), any())).thenAnswer(invocation -> {
            var dispatch = new Dispatch(mock(ScheduledTask.class), invocation.getArgument(2));
            regions.add(dispatch);
            return dispatch.task();
        });
        return point;
    }

    @Test
    void teleportKeepsTheServerResultAndCancelsPendingRepliesOnClose() throws Exception {
        var reference = new FoliaOnlinePlayerRef(UUID.randomUUID(), "测试玩家");
        var destination = new FoliaLocationSnapshot("目标世界", -17, 64, -1, 90, 0);
        Player player = mock();
        EntityScheduler scheduler = mock();
        var actions = new ArrayDeque<Dispatch>();
        when(server.getWorld(destination.worldName())).thenReturn(world);
        when(players.onlineHandle(reference.uuid()))
                .thenReturn(Optional.of(new FoliaPlayerDirectory.PlayerHandle(player, reference)));
        when(player.getScheduler()).thenReturn(scheduler);
        when(server.isOwnedByCurrentRegion(player)).thenReturn(true);
        when(scheduler.runDelayed(eq(plugin), any(), any(), eq(1L))).thenAnswer(invocation -> {
            var dispatch = new Dispatch(mock(ScheduledTask.class), invocation.getArgument(1));
            actions.add(dispatch);
            return dispatch.task();
        });
        var transfer = new CompletableFuture<Boolean>();
        var retired = new CompletableFuture<Boolean>();
        var delayed = new CompletableFuture<Boolean>();
        when(player.teleportAsync(any(Location.class))).thenReturn(CompletableFuture.completedFuture(false))
                .thenReturn(delayed)
                .thenReturn(retired)
                .thenReturn(transfer);

        var first = execution.teleportPlayer(reference, destination).toCompletableFuture();
        verifyNoInteractions(players);
        globals.remove().fire();
        verify(player, never()).teleportAsync(any(Location.class));
        actions.remove().fire();
        assertFalse(first.get(1, TimeUnit.SECONDS));

        var permission = new AtomicBoolean(true);
        var guarded = execution.teleportPlayer(reference, destination, who -> permission.get());
        globals.remove().fire();
        permission.set(false);
        actions.remove().fire();
        assertFalse(guarded.toCompletableFuture().get(1, TimeUnit.SECONDS));
        verify(player, times(1)).teleportAsync(any(Location.class));

        var branch = new TaskScope<String>();
        var received = branch.where("传送请求").call(() -> execution.teleportPlayer(reference, destination))
                .thenApply(success -> branch.orElse("服务端回执"));
        globals.remove().fire();
        actions.remove().fire();
        delayed.complete(true);
        assertEquals("传送请求", received.toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertEquals("独立请求", branch.orElse("独立请求"));

        var cancelled = execution.teleportPlayer(reference, destination).toCompletableFuture();
        globals.remove().fire();
        actions.remove().fire();
        assertTrue(retired.cancel(false));
        assertTrue(cancelled.isCancelled());

        var pending = execution.teleportPlayer(reference, destination).toCompletableFuture();
        globals.remove().fire();
        actions.remove().fire();
        assertFalse(pending.isDone());
        execution.close();
        assertTrue(pending.isCancelled(), "停服后不能继续等待服务端的传送结果");
        assertTrue(transfer.complete(true), "执行域不拥有服务端的传送任务");
        assertTrue(pending.isCancelled());
    }

    @Test
    void locationAccessRemainsTrackedAfterWorldLookup() throws Exception {
        var snapshot = new FoliaLocationSnapshot("目标世界", -17, 64, -1, 90, 0);
        when(server.getWorld(snapshot.worldName())).thenReturn(world);
        when(server.isOwnedByCurrentRegion(any(Location.class))).thenReturn(true);
        when(region.run(eq(plugin), any(Location.class), any())).thenAnswer(invocation -> {
            var dispatch = new Dispatch(mock(ScheduledTask.class), invocation.getArgument(2));
            regions.add(dispatch);
            return dispatch.task();
        });

        var first = execution.supplyAtRegion(snapshot, Location::getBlockX).toCompletableFuture();
        assertTrue(regions.isEmpty());
        globals.remove().fire();
        assertFalse(first.isDone());
        regions.remove().fire();
        assertEquals(-17, first.get(1, TimeUnit.SECONDS));

        var delayed = execution.runAtRegion(snapshot, ignored -> fail("旧位置回调不能进入新运行"))
                .toCompletableFuture();
        globals.remove().fire();
        execution.close();
        execution.initialize(plugin);
        regions.remove().fire();
        assertTrue(delayed.isCancelled());
        verify(server, times(1)).isOwnedByCurrentRegion(any(Location.class));
    }

    @Test
    void unresolvedWorldStopsBothLocationAndTeleportBeforeDispatch() {
        var destination = new FoliaLocationSnapshot("未加载", 0, 64, 0, 0, 0);
        var reference = new FoliaOnlinePlayerRef(UUID.randomUUID(), "测试玩家");
        var move = execution.teleportPlayer(reference, destination).toCompletableFuture();
        var at = execution.supplyAtRegion(destination, Location::getWorld).toCompletableFuture();
        globals.remove().fire();
        globals.remove().fire();
        for (var stage : List.of(move, at)) {
            var failure = assertThrows(ExecutionException.class, () -> stage.get(1, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, failure.getCause());
            assertTrue(failure.getCause().getMessage().contains(destination.worldName()));
        }
        verifyNoInteractions(players, region);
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
    void repeatingGlobalTasksKeepTheirScopeAndStopWithTheirOwner() throws Exception {
        when(global.runAtFixedRate(eq(plugin), any(), eq(20L), eq(20L))).thenAnswer(invocation -> {
            var dispatch = new Dispatch(mock(ScheduledTask.class), invocation.getArgument(1));
            globals.add(dispatch);
            return dispatch.task();
        });
        var branch = new TaskScope<String>();
        var calls = new ArrayList<String>();
        var subscription = branch.where("全局采样").call(() -> execution.repeatGlobal(20, source -> {
            assertSame(server, source);
            calls.add(branch.orElse("独立请求"));
        }));
        var first = globals.remove();
        first.fire();
        first.fire();
        subscription.close();
        subscription.close();
        first.fire();
        verify(first.task()).cancel();
        assertEquals(List.of("全局采样", "全局采样"), calls);
        assertEquals("独立请求", branch.orElse("独立请求"));

        execution.repeatGlobal(20, ignored -> fail("关闭后不能重新调用旧周期任务"));
        var old = globals.remove();
        execution.close();
        execution.initialize(plugin);
        old.fire();
        verify(old.task()).cancel();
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
    void aFailingFoliaCancellationIsReportedAndDoesNotStrandOtherRegions() {
        Logger logger = mock();
        when(plugin.getLogger()).thenReturn(logger);
        var first = execution.runAtBlockLater(block, 1L, ignored -> fail("已停服。")).toCompletableFuture();
        var second = execution.runAtBlockLater(block, 2L, ignored -> fail("已停服。")).toCompletableFuture();
        var rejected = regions.remove();
        var remaining = regions.remove();
        var failure = new IllegalStateException("调度器撤销失败。");
        when(rejected.task().cancel()).thenThrow(failure);
        execution.close();
        assertTrue(first.isCancelled());
        assertTrue(second.isCancelled());
        verify(rejected.task()).cancel();
        verify(remaining.task()).cancel();
        verify(logger).log(eq(Level.WARNING), anyString(), same(failure));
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
