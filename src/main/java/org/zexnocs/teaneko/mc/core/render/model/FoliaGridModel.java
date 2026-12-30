package org.zexnocs.teaneko.mc.core.render.model;

import org.bukkit.Material;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.view.ViewCatalog;

import java.util.List;
import java.util.Objects;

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
 * @param links 本地邻接位，低四位为北、东、南、西。普通边框只用 {@link #DIAGONAL} 表示仅对角相接
 * @param aliases 与此图形完全相同的其他邻接位，共用短码和客户端下标
 * @param role 普通模型、装饰主体或两个附属位置之一
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.3.2
 * @version MC-1.14.0
 */
public record FoliaGridModel(String code, String model, boolean detail, FoliaViewRotation rotation,
                             float lift, Material carrier, String source, int links, List<Integer> aliases,
                             ViewCatalog.Role role) {
    public static final int NORTH = 1;
    public static final int EAST = 2;
    public static final int SOUTH = 4;
    public static final int WEST = 8;
    public static final int DIAGONAL = 16;
    public static final int NORTH_EAST = 16;
    public static final int SOUTH_EAST = 32;
    public static final int SOUTH_WEST = 64;
    public static final int NORTH_WEST = 128;
    public static final int EIGHT_WAY_VARIANTS = 256;

    public static final String FILE = "teaneko-render.json";
    public static final String EMPTY = "_";

    public FoliaGridModel {
        aliases = List.copyOf(aliases);
        Objects.requireNonNull(role, "展示短码缺少模型角色。");
        if (role != ViewCatalog.Role.NORMAL && (!detail || rotation != FoliaViewRotation.NONE
                || links != 0 || !aliases.isEmpty())) {
            throw new IllegalArgumentException("装饰部件只能使用独立的上层静态短码。");
        }
    }
}
