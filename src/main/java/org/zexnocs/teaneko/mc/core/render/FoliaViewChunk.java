package org.zexnocs.teaneko.mc.core.render;

import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.UUID;

/**
 * 跨执行域使用的区块键。不同世界和负坐标各自独立。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
record FoliaViewChunk(UUID world, int x, int z) {
    static FoliaViewChunk of(FoliaBlockPosition position) {
        return new FoliaViewChunk(position.worldId(), position.chunkX(), position.chunkZ());
    }
}
