package org.zexnocs.teaneko.mc.core.block;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.event.Listener;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 模拟一个区域内的已加载区块，以内存保存简单 PDC 字段供方块状态与库存组合测试使用。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
public final class FoliaChunkDataFixture implements AutoCloseable {
    public final UUID worldId = UUID.randomUUID();
    public final Chunk chunk = mock(Chunk.class);
    final World world = mock(World.class);
    final PersistentDataContainer data = mock(PersistentDataContainer.class);
    final MockedStatic<Bukkit> ownership;

    /**
     * @param chunkX 区块 X 坐标
     * @param chunkZ 区块 Z 坐标
     */
    public FoliaChunkDataFixture(int chunkX, int chunkZ) {
        when(chunk.getX()).thenReturn(chunkX);
        when(chunk.getZ()).thenReturn(chunkZ);
        when(chunk.getWorld()).thenReturn(world);
        when(world.getUID()).thenReturn(worldId);
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(chunk.isLoaded()).thenReturn(true);
        when(chunk.getPersistentDataContainer()).thenReturn(data);

        Map<NamespacedKey, Object> values = new HashMap<>();
        doAnswer(call -> {
            values.put(call.getArgument(0), call.getArgument(2));
            return null;
        }).when(data).set(any(), any(), any());
        when(data.get(any(), any())).thenAnswer(call -> {
            PersistentDataType<?, ?> type = call.getArgument(1);
            Object value = values.get(call.getArgument(0, NamespacedKey.class));
            if (value != null && !type.getComplexType().isInstance(value)) {
                throw new IllegalArgumentException("持久化字段的类型不兼容。");
            }
            return value;
        });
        when(data.has(any(NamespacedKey.class)))
                .thenAnswer(call -> values.containsKey(call.getArgument(0, NamespacedKey.class)));
        doAnswer(call -> {
            values.remove(call.getArgument(0, NamespacedKey.class));
            return null;
        }).when(data).remove(any(NamespacedKey.class));
        when(data.getKeys()).thenAnswer(call -> Set.copyOf(values.keySet()));
        ownership = mockStatic(Bukkit.class);
        ownership.when(() -> Bukkit.isOwnedByCurrentRegion(world, chunkX, chunkZ)).thenReturn(true);
    }

    /**
     * 建立当前区块内的方块，并使区块恢复入口能按本地坐标取得同一对象。
     *
     * @param x 世界 X 坐标
     * @param y 世界 Y 坐标
     * @param z 世界 Z 坐标
     * @param material 初始载体
     * @return 可由测试调整载体的方块
     */
    public Block block(int x, int y, int z, Material material) {
        Block block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getChunk()).thenReturn(chunk);
        when(block.getX()).thenReturn(x);
        when(block.getY()).thenReturn(y);
        when(block.getZ()).thenReturn(z);
        when(block.getType()).thenReturn(material);
        when(block.getLocation()).thenAnswer(ignored -> new Location(world, x, y, z));
        when(chunk.getBlock(x & 15, y, z & 15)).thenReturn(block);
        return block;
    }

    /** 从插件实际注册的监听器投递事件，避免绕过方块组件的启停边界。 */
    static FoliaBlockListener registeredListener(JavaPlugin plugin) {
        var registered = ArgumentCaptor.forClass(Listener.class);
        verify(plugin.getServer().getPluginManager()).registerEvents(registered.capture(), eq(plugin));
        return assertInstanceOf(FoliaBlockListener.class, registered.getValue());
    }

    /** 释放测试线程的区域归属模拟。 */
    @Override
    public void close() {
        ownership.close();
    }
}
