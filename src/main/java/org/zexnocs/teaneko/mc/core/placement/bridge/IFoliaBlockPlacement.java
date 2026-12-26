package org.zexnocs.teaneko.mc.core.placement.bridge;

import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * 在玩家所属执行域同步预判或执行一次副手放置。实现仅在调用期间借用参数。
 * 调用方负责核验起点可达性、项目物品身份和批次中的原有方块状态。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@NullMarked
public interface IFoliaBlockPlacement {
    /**
     * 附格按实际主落点和方向定位。无法准确绘制的状态允许为空。
     *
     * @param state 主落点状态
     * @param extension 从主落点指向附格的方向，单格放置时为空
     * @param extraState 附格状态
     * @param replacesSupport 原生规则在底格叠合或替换时为真，否则主落点沿命中面向外一格
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record Prediction(@Nullable BlockData state, @Nullable BlockFace extension, @Nullable BlockData extraState,
                      boolean replacesSupport) {
    }

    /**
     * @param player 当前玩家
     * @return 玩家当前能否用副手材料尝试放置
     */
    boolean supports(Player player);

    /**
     * 只读预判，不触发放置事件，结果不授予放置权限。
     *
     * @param player 当前玩家
     * @param support 底块
     * @param face 底块朝向目标的面
     * @param hit 命中点相对底块西北下角的坐标，各分量与格中心的差值绝对值须小于 1.0000001
     * @return 本次放置占格及可绘制状态，已知无法尝试放置时返回空值
     */
    @Nullable Prediction preview(Player player, Block support, BlockFace face, Vector hit);

    /**
     * 重新核验现场，通过原生副手放置流程处理事件、回滚和材料消耗。
     *
     * @param player 当前玩家
     * @param support 底块
     * @param face 底块朝向目标的面
     * @param hit 与预判相同的相对命中点
     * @param expected 预判占格，邻格引起的朝向和连接变化由原生放置重新决定
     * @return 原生流程是否确认成功放在预定格
     */
    boolean place(Player player, Block support, BlockFace face, Vector hit, Prediction expected);
}
