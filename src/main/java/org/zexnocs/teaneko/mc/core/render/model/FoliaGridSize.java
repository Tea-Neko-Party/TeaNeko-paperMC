package org.zexnocs.teaneko.mc.core.render.model;

import org.bukkit.NamespacedKey;

/**
 * 组合模型的几何与寻址契约。底座、上层和两件装饰分别按行寻址，方形保留原物品键。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.4.0
 * @version MC-1.14.0
 */
public enum FoliaGridSize {
    ONE(1, 1),
    TWO(2, 2),
    FOUR(4, 4),
    WIDE(8, 4),
    DEEP(4, 8),
    EIGHT(8, 8);

    public static final int LAYERS = 4;
    public static final NamespacedKey DETAIL_ITEM = new NamespacedKey("teaneko", "render/detail");

    private final int width;
    private final int depth;
    private final NamespacedKey item;

    FoliaGridSize(int width, int depth) {
        this.width = width;
        this.depth = depth;
        this.item = new NamespacedKey("teaneko", "render/grid_" + this);
    }

    /** @return 沿 X 轴的格数 */
    public int width() {
        return width;
    }

    /** @return 沿 Z 轴的格数 */
    public int depth() {
        return depth;
    }

    /** @return 每层的槽位数 */
    public int area() {
        return width * depth;
    }

    /** @return 本次构建生成的原版物品入口 */
    public NamespacedKey item() {
        return item;
    }

    /**
     * @param x 相对西北角的横向下标
     * @param z 相对西北角的纵向下标
     * @param detail 是否为上层
     * @return 先基础层后上层，各层按行排列的组件下标
     */
    public int slot(int x, int z, boolean detail) {
        return slot(x, z, detail ? 1 : 0);
    }

    /**
     * @param x 距西边的格数
     * @param z 距北边的格数
     * @param layer 从零起的底座、上层、第一或第二附属层
     * @return 当前尺寸下的字符串下标
     */
    public int slot(int x, int z, int layer) {
        return layer * area() + z * width + x;
    }

    /**
     * @param value 启动参数中的边长或宽与深
     * @return 与已生成入口匹配的尺寸
     * @throws IllegalArgumentException 该尺寸不存在时抛出
     */
    public static FoliaGridSize parse(String value) {
        for (var size : values()) {
            if (size.toString().equals(value)) {
                return size;
            }
        }
        throw new IllegalArgumentException("不支持的展示网格尺寸：" + value);
    }

    /** @return 资源入口中的尺寸后缀 */
    @Override
    public String toString() {
        return width == depth ? Integer.toString(width) : width + "x" + depth;
    }
}
