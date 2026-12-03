package org.zexnocs.teaneko.mc.core.world;

import org.bukkit.Location;
import org.bukkit.World;

import java.util.Objects;

/**
 * 保存与 Bukkit 世界对象解耦的不可变位置快照。
 *
 * @param worldName 世界名称
 * @param x X 坐标
 * @param y Y 坐标
 * @param z Z 坐标
 * @param yaw 水平朝向
 * @param pitch 垂直朝向
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaLocationSnapshot(String worldName, double x, double y, double z,
                                    float yaw, float pitch) {
    public FoliaLocationSnapshot {
        Objects.requireNonNull(worldName, "世界名称不能为空。");
    }

    /**
     * 在拥有玩家的区域线程中捕获位置。
     *
     * @param location Bukkit 位置
     * @return 不可变位置快照
     * @throws IllegalArgumentException 位置没有世界时抛出
     */
    public static FoliaLocationSnapshot capture(Location location) {
        Objects.requireNonNull(location, "位置不能为空。");
        World world = location.getWorld();
        if (world == null) {
            throw new IllegalArgumentException("位置必须属于一个已加载世界。");
        }
        return new FoliaLocationSnapshot(
                world.getName(), location.getX(), location.getY(), location.getZ(),
                location.getYaw(), location.getPitch()
        );
    }
}
