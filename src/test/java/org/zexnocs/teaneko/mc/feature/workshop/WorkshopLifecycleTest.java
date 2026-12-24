package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.spatial.FoliaSpatialService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 控制补扫和观察者完成的时机，核对真实区块凭证、方块守卫与业务入口同时开放。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class WorkshopLifecycleTest {
    private static final String OPEN = "工坊恢复就绪，区块补扫和观察者初始化完成，生产与物流已开放。";

    @ParameterizedTest
    @ValueSource(strings = {"补扫失败", "观察者失败", "正常开放"})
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
        var blocks = mock(FoliaBlockService.class);
        var presence = new WorkshopPresence(tasks, blocks, store);
        var events = new WorkshopEvents(tasks, blocks, presence, logger);
        var sites = new WorkshopSites(store, events, mock(), presence, blocks, tasks, logger, directory.toString());
        var access = new WorkshopAccess(presence, store, mock(), sites, tasks, logger);
        var observer = mock(IWorkshopObserver.class);
        var lifecycle = new WorkshopLifecycle(tasks, spatial, mock(), events, sites, store, presence,
                List.of(observer), logger);
        try (var fixture = new FoliaChunkDataFixture(0, 0)) {
            var block = fixture.block(2, 64, 3, Material.GLASS);
            var type = new NamespacedKey("teaneko", "test_machine");
            var instance = new FoliaBlockInstance(type, UUID.randomUUID(), Material.GLASS);
            var ref = new MachineRef(FoliaBlockPosition.capture(block), type, instance.instanceId(), UUID.randomUUID());
            var anchor = new FoliaBlockField<>(new NamespacedKey("teaneko", "workshop/site"), PersistentDataType.STRING);
            var encoded = new WorkshopAnchor(ref, UUID.randomUUID(), 0).encode();
            anchor.write(fixture.chunk, ref.position(), encoded);
            when(blocks.find(block)).thenReturn(Optional.of(instance));
            when(store.restore()).thenReturn(new WorkshopStore.Recovery(List.of(ref), Map.of(), List.of()));
            when(store.current(ref)).thenReturn(new MachineRecord(ref, 1, Map.of(), "空机"));
            var viewer = mock(Player.class);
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
            sites.scan(fixture.chunk);
            assertFalse(access.online(ref));
            assertTrue(access.pending(ref));
            assertFalse(sites.beginBreak(block, instance, viewer, ignored -> true));
            assertFalse(sites.reserve(next, viewer, type, UUID.randomUUID()));
            access.advance(ref);
            var rejected = access.submit(ref, UUID.randomUUID(), edit -> fail("未就绪时不应开始交付。"));
            assertEquals(Transfer.Status.REJECTED, rejected.toCompletableFuture().get(1, TimeUnit.SECONDS).status());
            verify(store, never()).serial(any(), any());
            verifyNoInteractions(observer);
            verify(logger, never()).info("猫猫工坊", OPEN);
            if (outcome.equals("补扫失败")) {
                scan.completeExceptionally(new IllegalStateException("模拟区块读取失败。"));
            } else {
                scan.complete(null);
            }
            if (outcome.equals("正常开放")) {
                assertTrue(access.ready());
                assertTrue(access.online(ref));
                assertTrue(access.authorized(viewer, ref));
                assertTrue(sites.reserve(next, viewer, type, UUID.randomUUID()));
                assertTrue(sites.beginBreak(block, instance, viewer, ignored -> true));
                verify(observer).ready();
                verify(observer).changed(ref, IWorkshopObserver.Change.LOADED);
                verify(logger).info("猫猫工坊", OPEN);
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
            }
        } finally {
            lifecycle.close();
            scan.cancel(false);
        }
        assertFalse(access.ready());
    }
}
