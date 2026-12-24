package org.zexnocs.teaneko.mc.core.render.api;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * 仅指定玩家可见的物品和数量。只接收外观标识，不接收原物品、名称、持久数据或库存。
 * 授权变化由提供器主动刷新，发送前在玩家实体域复核，不能在判定中保留玩家或访问方块。
 *
 * @param viewer 唯一候选观察者
 * @param allowed 验证当前登录的查看权限
 * @param material 原版图标的材质
 * @param model 可选的物品模型，留空使用原版外观
 * @param amount 实存数量，零仍保留图标
 * @param layout 由外观提供器指定的局部牌面尺寸
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public record FoliaPrivateLabel(UUID viewer, Predicate<Player> allowed, Material material,
                                @Nullable NamespacedKey model, int amount, Layout layout) {
    /** 私有数字层的物品入口，不进入公开模型目录。 */
    public static final NamespacedKey NUMBER_MODEL = new NamespacedKey("teaneko", "render/number");

    /** @throws IllegalArgumentException 无可用图标或数量超出四位十进制范围 */
    public FoliaPrivateLabel {
        Objects.requireNonNull(viewer, "私有标牌缺少观察者。");
        Objects.requireNonNull(allowed, "私有标牌缺少授权判定。");
        Objects.requireNonNull(material, "私有标牌缺少图标材质。");
        Objects.requireNonNull(layout, "私有标牌缺少布局。");
        if (material == Material.AIR || amount < 0 || amount > 9999) {
            throw new IllegalArgumentException("私有标牌需要有效物品和 0 至 9999 之间的数量。");
        }
    }

    /**
     * 相对基础模型的局部布局。以十六分之一格为单位，图标与数值共享水平基线。
     *
     * @param iconX 图标中心横坐标
     * @param numberX 数值中心横坐标
     * @param y 牌面中心高度
     * @param z 牌面正面深度，正面朝局部正 Z 轴
     * @param iconWidth 图标宽高
     * @param numberWidth 四位数字总宽
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Layout(float iconX, float numberX, float y, float z, float iconWidth, float numberWidth) {
        /** @throws IllegalArgumentException 坐标或尺寸非有限数，或者尺寸非正 */
        public Layout {
            if (!Float.isFinite(iconX) || !Float.isFinite(numberX) || !Float.isFinite(y) || !Float.isFinite(z)
                    || !Float.isFinite(iconWidth) || !Float.isFinite(numberWidth)
                    || iconWidth <= 0 || numberWidth <= 0) {
                throw new IllegalArgumentException("私有标牌的坐标必须有限，尺寸必须为有限正数。");
            }
        }
    }
}
