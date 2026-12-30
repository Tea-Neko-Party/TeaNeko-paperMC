package org.zexnocs.teaneko.mc.feature.workshop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.interfaces.IFoliaBlockDeclarations;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.spatial.FoliaSpatialService;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopMachine;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 控制补扫和观察者完成的时机，核对真实区块凭证、方块守卫与业务入口同时开放。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
class WorkshopLifecycleTest {
    private static final String OPEN = "工坊恢复就绪，区块补扫和观察者初始化完成，生产与物流已开放。";
    private static final String DRAINED = "停服排空完成，已受理的工坊写入已全部结束。";

    /** 复用夹具对 Bukkit 的线程内模拟。世界坐标 16 已跨入东侧区块，锚点必须从相邻区块独立读取。 */
    private static Block eastNeighbor(FoliaChunkDataFixture fixture, int y) {
        var world = fixture.chunk.getWorld();
        var east = mock(Chunk.class);
        var data = mock(PersistentDataContainer.class);
        when(east.getWorld()).thenReturn(world);
        when(east.getX()).thenReturn(1);
        when(east.getZ()).thenReturn(0);
        when(east.isLoaded()).thenReturn(true);
        when(east.getPersistentDataContainer()).thenReturn(data);
        when(Bukkit.isOwnedByCurrentRegion(world, 1, 0)).thenReturn(true);
        var block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getChunk()).thenReturn(east);
        when(block.getX()).thenReturn(16);
        when(block.getY()).thenReturn(y);
        when(block.getZ()).thenReturn(3);
        when(block.getType()).thenReturn(Material.GLASS);
        when(east.getBlock(0, y, 3)).thenReturn(block);
        return block;
    }

    @ParameterizedTest
    @CsvSource({"false, false", "true, false", "false, true", "true, true"})
    void brokenAnchorKeepsOldGrantWhilePhysicalPlanterHasNoCountedSite(
            boolean counted, boolean missing, @TempDir Path directory) {
        var tasks = mock(FoliaExecutionService.class);
        var blocks = mock(FoliaBlockService.class);
        var logger = mock(ILogger.class);
        var store = mock(WorkshopStore.class);
        when(store.writers()).thenReturn(new WorkshopWriters());
        when(store.grant(anyString(), any(), any())).thenReturn(completedFuture(null));
        try (var fixture = new FoliaChunkDataFixture(0, 0);
             var presence = new WorkshopPresence(tasks, blocks, store);
             var sites = new WorkshopSites(store, mock(), mock(), mock(), presence, blocks, mock(), tasks, logger,
                     mock(), directory.toString())) {
            var block = fixture.block(15, 64, 3, Material.GLASS);
            var position = FoliaBlockPosition.capture(block);
            var area = WorkshopArea.at(position);
            var instance = new FoliaBlockInstance(PlanterTier.POWERED.key(), UUID.randomUUID(), Material.GLASS);
            var ref = new MachineRef(position, instance.type(), instance.instanceId(), UUID.randomUUID());
            when(blocks.find(block)).thenReturn(Optional.of(instance));
            when(blocks.findAll(fixture.chunk, instance.type())).thenReturn(Map.of(position, instance));
            var anchor = new FoliaBlockField<>(new NamespacedKey("teaneko", "workshop/site"), PersistentDataType.STRING);
            if (!missing) {
                anchor.write(fixture.chunk, position, "损坏的放置凭证");
            }
            sites.restore(new WorkshopStore.Recovery(counted ? List.of(ref) : List.of(),
                    Map.of(area.key(), "旧许可")));
            sites.scan(fixture.chunk);
            assertTrue(presence.scanned());
            presence.activate();
            var actor = mock(Player.class);
            when(actor.getUniqueId()).thenReturn(UUID.randomUUID());
            var neighbor = eastNeighbor(fixture, 96);
            sites.warm(WorkshopArea.at(FoliaBlockPosition.capture(neighbor)));
            var ticket = UUID.randomUUID();
            assertEquals(counted, sites.reserve(neighbor, actor, PlanterTier.BASIC.key(), ticket));
            if (counted) {
                sites.abort(FoliaBlockPosition.capture(neighbor), ticket, false);
            }
            verify(store, times(counted ? 1 : 0)).grant(eq(area.key()), eq("旧许可"), anyString());
            verify(store, times(counted ? 1 : 0)).grant(eq(area.key()), anyString(), isNull());
            verify(store, never()).serial(any(), any());
            if (missing) {
                assertTrue(anchor.read(fixture.chunk, position).isEmpty());
            } else {
                verify(logger).error(eq("猫猫工坊"), contains("锚点无效"));
                assertEquals("损坏的放置凭证", anchor.read(fixture.chunk, position).orElseThrow());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"异地重复实例", "同址同号异档", "身份无法解码"})
    void uncertainPlanterIdentityCannotReleaseOldGrant(String problem, @TempDir Path directory) {
        var tasks = mock(FoliaExecutionService.class);
        var blocks = mock(FoliaBlockService.class);
        var logger = mock(ILogger.class);
        var store = mock(WorkshopStore.class);
        when(store.writers()).thenReturn(new WorkshopWriters());
        try (var fixture = new FoliaChunkDataFixture(0, 0);
             var presence = new WorkshopPresence(tasks, blocks, store);
             var sites = new WorkshopSites(store, mock(), mock(), mock(), presence, blocks, mock(), tasks, logger,
                     mock(), directory.toString())) {
            var block = fixture.block(15, 64, 3, Material.GLASS);
            var position = FoliaBlockPosition.capture(block);
            var area = WorkshopArea.at(position);
            var instance = new FoliaBlockInstance(PlanterTier.AUTO.key(), UUID.randomUUID(), Material.GLASS);
            var ref = new MachineRef(position, instance.type(), instance.instanceId(), UUID.randomUUID());
            boolean wrongTier = "同址同号异档".equals(problem);
            var other = wrongTier
                    ? new MachineRef(position, PlanterTier.POWERED.key(), ref.instanceId(), ref.ownerId())
                    : new MachineRef(new FoliaBlockPosition(position.worldId(), 55, 64, 3),
                            ref.type(), ref.instanceId(), ref.ownerId());
            if (!"身份无法解码".equals(problem)) {
                var anchor = new FoliaBlockField<>(new NamespacedKey("teaneko", "workshop/site"), PersistentDataType.STRING);
                anchor.write(fixture.chunk, position, new WorkshopAnchor(ref, UUID.randomUUID(), 0).encode());
                when(blocks.find(block)).thenReturn(Optional.of(instance));
                when(blocks.findAll(fixture.chunk, instance.type())).thenReturn(Map.of(position, instance));
            } else {
                when(blocks.findAll(fixture.chunk, instance.type())).thenThrow(new IllegalStateException("身份无法解码"));
            }
            sites.restore(new WorkshopStore.Recovery(List.of(other), Map.of(area.key(), "旧许可")));
            sites.scan(fixture.chunk);
            assertTrue(presence.scanned());
            presence.activate();
            assertEquals(other, presence.find(instance.instanceId()));
            assertEquals(wrongTier ? other : null, presence.at(position));
            var adjacent = eastNeighbor(fixture, 90);
            var key = WorkshopArea.at(FoliaBlockPosition.capture(adjacent));
            when(store.grant(eq(key.key()), isNull(), anyString())).thenReturn(completedFuture(null));
            sites.warm(key);
            var actor = mock(Player.class);
            when(actor.getUniqueId()).thenReturn(ref.ownerId());
            assertFalse(sites.reserve(adjacent, actor, PlanterTier.BASIC.key(), UUID.randomUUID()));
            var paused = FoliaMessages.bundled("workshop").text("workshop.teaneko.error.paused");
            verify(actor).sendMessage(Component.text(paused, NamedTextColor.YELLOW));
            verify(store, never()).grant(eq(area.key()), any(), any());
            verify(store, never()).serial(any(), any());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"补扫失败", "落盘失败", "观察者失败", "正常开放"})
    void startupNeverExposesPartiallyRecoveredSites(String outcome, @TempDir Path directory) throws Exception {
        var plugin = mock(JavaPlugin.class);
        var server = mock(Server.class);
        var manager = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(manager);
        var spatial = mock(FoliaSpatialService.class);
        when(spatial.recovery()).thenReturn(completedFuture(null));
        var tasks = mock(FoliaExecutionService.class);
        var scan = new CompletableFuture<Void>();
        when(tasks.forEachLoadedChunk(any())).thenReturn(scan);
        when(tasks.supplyAsync(any())).thenAnswer(call -> {
            Supplier<?> work = call.getArgument(0);
            return completedFuture(work.get());
        });
        when(tasks.runAsync(any())).thenAnswer(call -> {
            Runnable work = call.getArgument(0);
            work.run();
            return completedFuture(null);
        });
        when(tasks.runAtBlock(any(), any())).thenReturn(completedFuture(null));
        var logger = mock(ILogger.class);
        var store = mock(WorkshopStore.class);
        when(store.writers()).thenReturn(new WorkshopWriters());
        var blocks = mock(FoliaBlockService.class);
        var presence = new WorkshopPresence(tasks, blocks, store);
        var events = new WorkshopEvents(tasks, blocks, presence, logger);
        var persistence = mock(FoliaBlockPersistence.class);
        var saved = new CompletableFuture<Boolean>();
        when(persistence.checkpoint(any(), any(), any(), anyString(), isNull(), isNull())).thenReturn(saved);
        var claims = mock(WorkshopClaims.class);
        var sites = new WorkshopSites(store, events, mock(), mock(), presence, blocks, persistence, tasks, logger,
                claims, directory.toString());
        var access = new WorkshopAccess(presence, store, mock(), mock(), sites, tasks, logger);
        var declarations = mock(IFoliaBlockDeclarations.class);
        var machine = mock(WorkshopMachine.class);
        var type = new NamespacedKey("teaneko", "test_machine");
        when(machine.key()).thenReturn(type);
        when(declarations.blockDefinitions()).thenReturn(List.of(machine));
        when(store.codec()).thenReturn(new WorkshopCodec(List.of(() -> Set.of(type))));
        var observer = mock(IWorkshopObserver.class);
        var storage = mock(FoliaStorageService.class);
        when(storage.run()).thenReturn(UUID.randomUUID());
        var lifecycle = new WorkshopLifecycle(tasks, spatial, mock(), events, sites, store, presence,
                List.of(observer), logger, storage, access, declarations);
        try (var fixture = new FoliaChunkDataFixture(0, 0)) {
            var block = fixture.block(2, 64, 3, Material.GLASS);
            var instance = new FoliaBlockInstance(type, UUID.randomUUID(), Material.GLASS);
            var ref = new MachineRef(FoliaBlockPosition.capture(block), type, instance.instanceId(), UUID.randomUUID());
            var anchor = new FoliaBlockField<>(new NamespacedKey("teaneko", "workshop/site"), PersistentDataType.STRING);
            var encoded = new WorkshopAnchor(ref, UUID.randomUUID(), 0).encode();
            anchor.write(fixture.chunk, ref.position(), encoded);
            when(blocks.find(block)).thenReturn(Optional.of(instance));
            when(tasks.runAtBlock(eq(ref.position()), any())).thenAnswer(call -> {
                Consumer<Block> visit = call.getArgument(1);
                visit.accept(block);
                return completedFuture(null);
            });
            when(store.restore()).thenReturn(completedFuture(new WorkshopStore.Recovery(List.of(ref), Map.of())));
            when(store.current(ref)).thenReturn(new MachineRecord(ref, 1, Map.of(), "空机"));
            var viewer = mock(Player.class);
        when(store.archive()).thenReturn(UUID.randomUUID());
        when(viewer.getName()).thenReturn("拆机者");
        when(claims.wrench(viewer)).thenReturn(true);
        when(claims.sample(ref.type())).thenReturn(new StackSample(1, "AQ==", 64));
        when(claims.fits(eq(viewer), any())).thenReturn(true);
        var connection = new FoliaOnlinePlayerRef(ref.ownerId(), "拆机者", UUID.randomUUID());
        when(tasks.visitOwnedPlayer(any(), any())).thenAnswer(call -> {
            BiConsumer<FoliaOnlinePlayerRef, Player> action = call.getArgument(1);
            action.accept(connection, viewer);
            return true;
        });
            var eye = new Location(block.getWorld(), 2.5, 65.5, 3.5);
            when(viewer.isOnline()).thenReturn(true);
            when(viewer.getGameMode()).thenReturn(GameMode.SURVIVAL);
            when(viewer.getUniqueId()).thenReturn(ref.ownerId());
            when(viewer.getEyeLocation()).thenReturn(eye);
            var next = fixture.block(3, 64, 3, Material.GLASS);
            doAnswer(call -> {
                assertFalse(access.online(ref));
                assertFalse(access.authorized(viewer, ref));
                assertFalse(sites.reserve(next, viewer, type, UUID.randomUUID()));
                if (outcome.equals("观察者失败")) {
                    throw new IllegalStateException("模拟启动观察者失败。");
                }
                return null;
            }).when(observer).ready();
            lifecycle.initialize(plugin);
            ArgumentCaptor<Supplier<? extends CompletionStage<Void>>> drain = ArgumentCaptor.captor();
            var approved = ArgumentCaptor.forClass(Runnable.class);
            verify(storage).registerDrain(eq(WorkshopLifecycle.class), drain.capture(), approved.capture());
            sites.scan(fixture.chunk);
            assertFalse(access.online(ref));
            assertTrue(access.pending(ref));
            assertFalse(sites.beginBreak(block, instance, viewer, ignored -> true));
            assertFalse(sites.reserve(next, viewer, type, UUID.randomUUID()));
            access.advance(ref);
            var notAdmitted = access.submit(ref, WorkshopRequest.of(UUID.randomUUID(), "startup"),
                    edit -> fail("未就绪时不应开始交付。"));
            var failure = assertThrows(ExecutionException.class,
                    () -> notAdmitted.toCompletableFuture().get(1, TimeUnit.SECONDS));
            assertInstanceOf(RejectedExecutionException.class, failure.getCause());
            verify(store, never()).serial(any(), any());
            verify(store, never()).previous(any());
            verifyNoInteractions(observer);
            verify(logger, never()).info("猫猫工坊", OPEN);
            if (outcome.equals("补扫失败")) {
                saved.complete(true);
                scan.completeExceptionally(new IllegalStateException("模拟区块读取失败。"));
            } else {
                scan.complete(null);
                assertFalse(access.ready());
                verifyNoInteractions(observer);
                if (outcome.equals("落盘失败")) {
                    saved.completeExceptionally(new IllegalStateException("模拟区块正式回读失败。"));
                } else {
                    saved.complete(true);
                }
            }
            if (outcome.equals("正常开放")) {
                assertTrue(access.ready());
                assertTrue(access.online(ref));
                assertTrue(access.authorized(viewer, ref));
                var ticket = UUID.randomUUID();
                assertTrue(sites.reserve(next, viewer, type, ticket));
                assertTrue(sites.beginBreak(block, instance, viewer, ignored -> true));
                verify(observer).ready();
                verify(observer).changed(ref, IWorkshopObserver.Change.LOADED);
                verify(logger).info("猫猫工坊", OPEN);
                var draining = drain.getValue().get().toCompletableFuture();
                assertFalse(draining.isDone());
                verify(logger, never()).info("猫猫工坊", DRAINED);
                sites.abort(FoliaBlockPosition.capture(next), ticket, false);
                sites.abortBreak(instance);
                draining.get(1, TimeUnit.SECONDS);
                // 业务排空成功与引导批准继续停服是两个独立时点。
                verify(logger, never()).info("猫猫工坊", DRAINED);
                approved.getValue().run();
                verify(logger).info("猫猫工坊", DRAINED);
            } else {
                sites.scan(fixture.chunk);
                sites.loaded(block, instance);
                assertFalse(access.ready());
                assertFalse(access.online(ref));
                assertFalse(access.authorized(viewer, ref));
                assertFalse(sites.reserve(next, viewer, type, UUID.randomUUID()));
                assertFalse(sites.beginBreak(block, instance, viewer, ignored -> true));
                access.advance(ref);
                verify(store, never()).serial(any(), any());
                verify(observer, never()).changed(any(), any());
                verify(logger, never()).info("猫猫工坊", OPEN);
                verify(logger).error(eq("猫猫工坊"), contains("保留方块保护"), any());
                assertEquals(encoded, anchor.read(fixture.chunk, ref.position()).orElseThrow());
                var failed = drain.getValue().get().toCompletableFuture();
                assertThrows(ExecutionException.class, () -> failed.get(1, TimeUnit.SECONDS));
                verify(logger, never()).info("猫猫工坊", DRAINED);
            }
        } finally {
            lifecycle.close();
            scan.cancel(false);
            saved.cancel(false);
        }
        assertFalse(access.ready());
    }
}
