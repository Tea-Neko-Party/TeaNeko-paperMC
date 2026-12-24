package org.zexnocs.teaneko.mc.core.render.bridge;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.joml.Matrix4fc;
import org.joml.Vector3fc;

/**
 * 可独立设置初始缩放的连接。旧引导仍可显示公开层，缺少此能力时保留中性标牌。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public interface IFoliaScaledDisplayConnection extends IFoliaDisplayConnection {
    /**
     * 缩放在模型局部坐标中生效，后续更新物品与姿态时保持不变。
     *
     * @param player 当前连接的玩家
     * @param x 世界横坐标
     * @param y 展示锚点高度
     * @param z 世界纵坐标
     * @param width 水平剔除宽度
     * @param range 原版展示视距倍率
     * @param item 原版显示物品
     * @param pose 仅含平移和旋转的模型变换
     * @param scale 三轴缩放，独立于旋转矩阵
     * @return 本次展示分配的实体编号
     */
    int spawnScaled(Player player, double x, double y, double z, float width, float range, ItemStack item,
                    Matrix4fc pose, Vector3fc scale);
}
