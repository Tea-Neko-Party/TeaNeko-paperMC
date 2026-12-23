package org.zexnocs.teaneko.mc.feature.rtp;

import org.bukkit.Location;
import org.bukkit.WorldBorder;
import org.zexnocs.teaneko.mc.core.world.FoliaLocationSnapshot;

import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 随机传送的水平搜索区域。先与世界边界求交，再从格子中心采样，避免小地图反复加载界外区块。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
record RtpArea(FoliaLocationSnapshot origin, int radius, int minX, int maxX, int minZ, int maxZ) {
    /** 在起点区域读取边界，给玩家碰撞箱预留半宽。 */
    static RtpArea capture(Location location, int radius) {
        var origin = FoliaLocationSnapshot.capture(location);
        WorldBorder border = location.getWorld().getWorldBorder();
        var center = border.getCenter();
        double half = border.getSize() / 2 - 0.3;
        double limit = border.getMaxSize() / 2 - 0.3;
        return new RtpArea(origin, radius,
                lower(origin.x() - radius, center.getX() - half, -limit),
                upper(origin.x() + radius, center.getX() + half, limit),
                lower(origin.z() - radius, center.getZ() - half, -limit),
                upper(origin.z() + radius, center.getZ() + half, limit));
    }

    private static int lower(double edge, double border, double limit) {
        return (int) Math.ceil(Math.max(Math.max(edge, border), limit) - 0.5);
    }

    private static int upper(double edge, double border, double limit) {
        return (int) Math.floor(Math.min(Math.min(edge, border), limit) - 0.5);
    }

    /** 拒绝圆外点及原地传送。边界过小或玩家已在界外时也要有限结束。 */
    Optional<FoliaLocationSnapshot> sample() {
        if (minX > maxX || minZ > maxZ) {
            return Optional.empty();
        }
        var random = ThreadLocalRandom.current();
        for (int i = 0; i < 32; i++) {
            int x = random.nextInt(minX, maxX + 1);
            int z = random.nextInt(minZ, maxZ + 1);
            if (x == Math.floor(origin.x()) && z == Math.floor(origin.z())) {
                continue;
            }
            double dx = x + 0.5 - origin.x();
            double dz = z + 0.5 - origin.z();
            if (dx * dx + dz * dz <= (double) radius * radius) {
                return Optional.of(new FoliaLocationSnapshot(origin.worldName(), x + 0.5, origin.y(), z + 0.5,
                        origin.yaw(), origin.pitch()));
            }
        }
        return Optional.empty();
    }
}
