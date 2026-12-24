package org.zexnocs.teaneko.mc.core.spatial;

import org.zexnocs.teaneko.core.framework.spatial.ISpatialPoint;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.Objects;

/**
 * 空间索引的不可变条目。相同位置允许多个不同的值，位置和值均相等时只登记一次。
 *
 * @param position 世界内的方块位置
 * @param value 可跨线程使用且相等性稳定的标识或业务快照，不能持有 Bukkit 活对象
 * @param <T> 条目值类型
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
public record FoliaSpatialEntry<T>(FoliaBlockPosition position, T value) implements ISpatialPoint {
    public FoliaSpatialEntry {
        Objects.requireNonNull(position, "空间条目的位置不能为空。");
        Objects.requireNonNull(value, "空间条目的值不能为空。");
    }

    @Override
    public int dimensions() {
        return position.dimensions();
    }

    @Override
    public double coordinate(int axis) {
        return position.coordinate(axis);
    }
}
