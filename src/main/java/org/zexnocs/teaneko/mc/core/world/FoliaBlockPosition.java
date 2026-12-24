package org.zexnocs.teaneko.mc.core.world;

import org.bukkit.block.Block;
import org.zexnocs.teaneko.core.framework.spatial.ISpatialPoint;

import java.util.Objects;
import java.util.UUID;

/**
 * 使用世界 UUID 和整数坐标标识方块，可跨执行域传递和保存。
 * 欧氏距离只度量坐标，使用空间索引前由调用方或世界快照核对世界身份。
 *
 * @param worldId 世界 UUID
 * @param x 方块 X 坐标
 * @param y 方块 Y 坐标
 * @param z 方块 Z 坐标
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.0.0
 * @version MC-1.7.0
 */
public record FoliaBlockPosition(UUID worldId, int x, int y, int z) implements ISpatialPoint {
    /** @throws NullPointerException 世界 UUID 为空时抛出 */
    public FoliaBlockPosition {
        Objects.requireNonNull(worldId, "方块所属世界的 UUID 不能为空。");
    }

    /**
     * 在方块所属区域的回调中记录位置。
     *
     * @param block 当前回调借用的方块
     * @return 不持有方块或世界对象的位置
     */
    public static FoliaBlockPosition capture(Block block) {
        return new FoliaBlockPosition(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
    }

    /** @return 世界内的三个空间维度，世界标识由上层索引隔离 */
    @Override
    public int dimensions() {
        return 3;
    }

    /**
     * @param axis 依次为 X、Y、Z 轴
     * @return 对应的方块坐标
     * @throws IndexOutOfBoundsException 轴编号不在 0 到 2 之间
     */
    @Override
    public double coordinate(int axis) {
        return switch (axis) {
            case 0 -> x;
            case 1 -> y;
            case 2 -> z;
            default -> throw new IndexOutOfBoundsException("无效的方块坐标轴：" + axis);
        };
    }

    /** @return 所属区块的 X 坐标 */
    public int chunkX() {
        return x >> 4;
    }

    /** @return 所属区块的 Z 坐标 */
    public int chunkZ() {
        return z >> 4;
    }
}
