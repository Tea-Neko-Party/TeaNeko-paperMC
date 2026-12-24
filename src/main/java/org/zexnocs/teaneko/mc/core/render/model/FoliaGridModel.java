package org.zexnocs.teaneko.mc.core.render.model;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;

import java.util.List;

/**
 * 原版组合入口及其选择表的共同格式。短码只在同一构建的资源包和插件间有效。
 *
 * @param code 一个非空槽对应的短码
 * @param model 已验证的物品模型标识
 * @param detail 是否放入上层
 * @param rotation 此分支对应的水平朝向
 * @param lift 模型底边相对方块底部的高度
 * @param carrier 独立展示时的载体
 * @param source 业务快照中的稳定模型键
 * @param links 本地四边的连接位，孤立时为零，仅对角相接时为 {@link #DIAGONAL}
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
public record FoliaGridModel(String code, String model, boolean detail, FoliaViewRotation rotation,
                             float lift, Material carrier, String source, int links) {
    public static final int NORTH = 1;
    public static final int EAST = 2;
    public static final int SOUTH = 4;
    public static final int WEST = 8;
    public static final int DIAGONAL = 16;

    public static final String FILE = "teaneko-render.json";
    public static final String EMPTY = "_";
    public static final List<Integer> WIDTHS = List.of(1, 2, 4);

    /**
     * @param width 组合边长
     * @return 此尺寸共用的物品入口
     */
    public static NamespacedKey item(int width) {
        return new NamespacedKey("teaneko", "render/grid_" + width);
    }

    /**
     * @param width 组合边长
     * @param x 组内横向下标
     * @param z 组内纵向下标
     * @param detail 是否为上层
     * @return 先基础层后上层，各层按行排列的组件下标
     */
    public static int slot(int width, int x, int z, boolean detail) {
        return (detail ? width * width : 0) + z * width + x;
    }
}
