package org.zexnocs.teaneko.mc.core.render;

import org.zexnocs.teaneko.mc.core.render.model.FoliaGridSize;

/**
 * 仅控制原版展示如何合组。单格和较小的固定网格不参与四格网格的邻接运算。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.4.0
 * @version MC-1.5.0
 */
enum FoliaGridMerge {
    FIXED,
    RECTANGLE,
    SQUARE;

    /**
     * @param value 启动参数中的合并方式
     * @param base 调用方指定的基础网格尺寸
     * @return 在该尺寸下可以使用的布局策略
     * @throws IllegalArgumentException 未知策略或动态合并的基础网格不是 4×4 时抛出
     */
    static FoliaGridMerge parse(String value, FoliaGridSize base) {
        var mode = switch (value) {
            case "fixed" -> FIXED;
            case "rectangle" -> RECTANGLE;
            case "square" -> SQUARE;
            default -> throw new IllegalArgumentException("不支持的展示合并方式：" + value);
        };
        if (mode != FIXED && base != FoliaGridSize.FOUR) {
            throw new IllegalArgumentException("动态合并需要使用 4×4 基础网格。");
        }
        return mode;
    }
}
