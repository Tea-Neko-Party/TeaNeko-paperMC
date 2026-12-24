package org.zexnocs.teaneko.mc.core.render;

import org.zexnocs.teaneko.mc.core.render.model.FoliaGridSize;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

/**
 * 原版显示目标。网格以西北角定位，临时独立对象可以与同格基础模型并存。
 *
 * @param origin 网格起点
 * @param size 两轴尺寸
 * @param detail 是否为独立上层展示
 * @param offsetX 取光位置相对网格中心的横向偏移
 * @param offsetZ 取光位置相对网格中心的纵向偏移
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.5.0
 */
record FoliaDisplayKey(FoliaBlockPosition origin, FoliaGridSize size, boolean detail, float offsetX, float offsetZ) {
    /** 以方块上表面为取光高度，稀疏组合的中心即使落在相邻实心方块上，也不会从它的内部取光。 */
    static final double HEIGHT = 1;

    FoliaDisplayKey(FoliaBlockPosition origin, FoliaGridSize size, boolean detail) {
        this(origin, size, detail, 0, 0);
    }

    /** 取光点偏移时一并扩大剔除范围，确保远端的格子仍在显示包围盒内。 */
    float bounds() {
        return 0.5f + Math.max(size.width() + 2 * Math.abs(offsetX), size.depth() + 2 * Math.abs(offsetZ));
    }

    /** 以单格约 32 格的视距为基准，补偿取光点到最远角的距离和模型高度。 */
    float range() {
        double radius = Math.hypot(size.width() * 0.5 + Math.abs(offsetX), size.depth() * 0.5 + Math.abs(offsetZ));
        return (float) ((32 + radius + 1) / 64);
    }

    /** 以本组西北角为原点，对齐构建选择器与运行时的两层槽位。 */
    int slot(FoliaBlockPosition position, boolean upper) {
        return size.slot(position.x() - origin.x(), position.z() - origin.z(), upper);
    }

    double x() {
        return origin.x() + size.width() * 0.5 + offsetX;
    }

    double y() {
        return origin.y() + HEIGHT;
    }

    double z() {
        return origin.z() + size.depth() * 0.5 + offsetZ;
    }
}
