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
 * @date 2026/12/28
 * @since MC-1.0.0
 * @version MC-1.12.0
 */
record RtpArea(FoliaLocationSnapshot origin, int minX, int maxX, int minZ, int maxZ) {
    private static final double PLAYER_HALF_WIDTH = 0.3;

    /**
     * 在起点区域读取边界，给玩家碰撞箱预留半宽。方形按格心左闭右开，先确定首列再取整段边长，
     * 避免起点恰在半格时多出一列。
     *
     * @param location 触发指令时的世界与位置
     * @param sideLength 未裁切的方形边长
     * @return 与世界边界相交后的格子范围，两端均包含
     */
    static RtpArea capture(Location location, int sideLength) {
        var origin = FoliaLocationSnapshot.capture(location);
        WorldBorder border = location.getWorld().getWorldBorder();
        var center = border.getCenter();
        double half = border.getSize() / 2 - PLAYER_HALF_WIDTH;
        double limit = border.getMaxSize() / 2 - PLAYER_HALF_WIDTH;
        double offset = sideLength / 2.0 + 0.5;
        int firstX = (int) Math.ceil(origin.x() - offset);
        int firstZ = (int) Math.ceil(origin.z() - offset);
        return new RtpArea(origin,
                Math.max(firstX, lower(center.getX() - half, -limit)),
                Math.min(firstX + sideLength - 1, upper(center.getX() + half, limit)),
                Math.max(firstZ, lower(center.getZ() - half, -limit)),
                Math.min(firstZ + sideLength - 1, upper(center.getZ() + half, limit)));
    }

    private static int lower(double border, double limit) {
        return (int) Math.ceil(Math.max(border, limit) - 0.5);
    }

    private static int upper(double border, double limit) {
        return (int) Math.floor(Math.min(border, limit) - 0.5);
    }

    /**
     * 区块加载期间边界可能收缩。Folia 的 isInside 按方块整数坐标判断，仍需核对格心两侧的站立空间。
     *
     * @param target 目标区域内的候选格心
     * @return 当前位置仍在界内且容得下玩家
     */
    static boolean fitsBorder(Location target) {
        var border = target.getWorld().getWorldBorder();
        var center = border.getCenter();
        double half = border.getSize() / 2 - PLAYER_HALF_WIDTH;
        return border.isInside(target) && Math.abs(target.getX() - center.getX()) <= half
                && Math.abs(target.getZ() - center.getZ()) <= half;
    }

    /**
     * 按行将候选格连续编号，跳过玩家原格，一次等概率抽取，不在窄边界内反复试抽。
     *
     * @return 候选格中心，交集为空或只剩原格时返回空
     */
    Optional<FoliaLocationSnapshot> sample() {
        if (minX > maxX || minZ > maxZ) {
            return Optional.empty();
        }
        int width = maxX - minX + 1;
        long count = (long) width * (maxZ - minZ + 1);
        int startX = (int) Math.floor(origin.x());
        int startZ = (int) Math.floor(origin.z());
        long skip = count;
        if (startX >= minX && startX <= maxX && startZ >= minZ && startZ <= maxZ) {
            skip = (long) (startZ - minZ) * width + (startX - minX);
            count--;
            if (count == 0) {
                return Optional.empty();
            }
        }
        long index = ThreadLocalRandom.current().nextLong(count);
        if (index >= skip) {
            index++;
        }
        return Optional.of(new FoliaLocationSnapshot(origin.worldName(),
                minX + index % width + 0.5, origin.y(), minZ + index / width + 0.5,
                origin.yaw(), origin.pitch()));
    }
}
