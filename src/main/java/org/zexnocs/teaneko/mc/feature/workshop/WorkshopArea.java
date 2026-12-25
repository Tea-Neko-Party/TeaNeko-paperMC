package org.zexnocs.teaneko.mc.feature.workshop;

import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 只用世界和区块划分盆位目录，垂直方向共享名额。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
record WorkshopArea(UUID world, int x, int z) {
    static WorkshopArea at(FoliaBlockPosition position) {
        return new WorkshopArea(position.worldId(), position.chunkX(), position.chunkZ());
    }

    String key() {
        return "open/" + world + "/" + x + "/" + z;
    }

    /** @return 任意连续 16×16 盆位窗口可能触及的本区块和八个邻区块 */
    List<WorkshopArea> neighborhood() {
        var areas = new ArrayList<WorkshopArea>(9);
        for (int cx = x - 1; cx <= x + 1; cx++) {
            for (int cz = z - 1; cz <= z + 1; cz++) {
                areas.add(new WorkshopArea(world, cx, cz));
            }
        }
        return areas;
    }

    static WorkshopArea parse(String key) {
        String[] parts = key.split("/", -1);
        if (parts.length != 4 || !parts[0].equals("open")) {
            throw new IllegalArgumentException("工坊放置标记缺少准确的世界和区块。");
        }
        return new WorkshopArea(UUID.fromString(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
    }
}
