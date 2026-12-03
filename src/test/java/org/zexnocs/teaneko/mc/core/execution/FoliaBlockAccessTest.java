package org.zexnocs.teaneko.mc.core.execution;

import io.papermc.paper.threadedregions.scheduler.AsyncScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证方块身份快照、区域归属、世界高度和已加载区块的同步借用。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class FoliaBlockAccessTest {
    private final World world = mock(World.class);
    private final Server server = mock(Server.class);
    private final FoliaExecutionService execution = new FoliaExecutionService(mock(FoliaPlayerDirectory.class));
    private final UUID worldId = UUID.randomUUID();
    private final FoliaBlockPosition position = new FoliaBlockPosition(worldId, -17, -64, -1);

    @BeforeEach
    void open() {
        var plugin = mock(JavaPlugin.class);
        var global = mock(GlobalRegionScheduler.class);
        var async = mock(AsyncScheduler.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getGlobalRegionScheduler()).thenReturn(global);
        when(server.getAsyncScheduler()).thenReturn(async);
        when(world.getUID()).thenReturn(worldId);
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(server.isOwnedByCurrentRegion(world, -2, -1)).thenReturn(true);
        execution.initialize(plugin);
    }

    @AfterEach
    void close() {
        execution.close();
    }

    @Test
    void capturesNegativeCoordinatesAndVisitsOnlyTheOwnedLoadedBlock() {
        var block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(-17);
        when(block.getY()).thenReturn(-64);
        when(block.getZ()).thenReturn(-1);
        when(world.isChunkLoaded(-2, -1)).thenReturn(true);
        when(world.getBlockAt(-17, -64, -1)).thenReturn(block);
        var captured = FoliaBlockPosition.capture(block);
        var visited = new ArrayList<FoliaBlockPosition>();

        assertEquals(position, captured);
        assertEquals(-2, captured.chunkX());
        assertEquals(-1, captured.chunkZ());
        assertTrue(execution.visitLoadedBlock(world, captured,
                borrowed -> visited.add(FoliaBlockPosition.capture(borrowed))));
        assertEquals(List.of(captured), visited);
        verify(server, never()).getRegionScheduler();
    }

    @Test
    void unloadedChunkSkipsCallbackAndBlockLookup() {
        assertFalse(execution.visitLoadedBlock(world, position, block -> fail("未加载的区块不能访问方块")));
        verify(world).isChunkLoaded(-2, -1);
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
    }

    @Test
    void foreignRegionCannotReadChunkState() {
        when(server.isOwnedByCurrentRegion(world, -2, -1)).thenReturn(false);
        assertThrows(IllegalStateException.class,
                () -> execution.visitLoadedBlock(world, position, block -> fail("不能跨区域借用方块")));
        verify(world, never()).isChunkLoaded(anyInt(), anyInt());
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
    }

    @ParameterizedTest
    @ValueSource(ints = {-65, 320})
    void validatesVerticalBoundsBeforeAccess(int y) {
        var outOfBounds = new FoliaBlockPosition(worldId, -17, y, -1);
        assertThrows(IllegalArgumentException.class,
                () -> execution.visitLoadedBlock(world, outOfBounds, block -> fail("不能访问世界高度外的方块")));
        verify(world, never()).isChunkLoaded(anyInt(), anyInt());
    }

    @Test
    void rejectsAnotherWorldAtTheSameCoordinates() {
        var other = new FoliaBlockPosition(UUID.randomUUID(), -17, -64, -1);
        assertThrows(IllegalArgumentException.class,
                () -> execution.visitLoadedBlock(world, other, block -> fail("不能访问另一世界的方块")));
        verify(world, never()).isChunkLoaded(anyInt(), anyInt());
    }

    @Test
    void closedServiceCannotUseBorrowedWorld() {
        execution.close();
        assertThrows(IllegalStateException.class,
                () -> execution.visitLoadedBlock(world, position, block -> fail("执行域服务已关闭")));
        verify(world, never()).getUID();
    }
}
