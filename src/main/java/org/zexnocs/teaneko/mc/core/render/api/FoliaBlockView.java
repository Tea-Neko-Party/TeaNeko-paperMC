package org.zexnocs.teaneko.mc.core.render.api;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;

/**
 * 已提交方块的可见状态。仅保留可以公开的外观，不保留活方块、玩家、业务存档或渲染句柄。
 *
 * @param instance 放置实例，移除只能撤销同一实例
 * @param base 基础外观键
 * @param rotation 基础外观的水平方向
 * @param detail 上层独立对象，缺省时只显示基础外观
 * @param hideGlass 是否在机身显示时向同一连接隐藏本格的玻璃载体
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.3.2
 * @version MC-1.14.0
 */
public record FoliaBlockView(UUID instance, NamespacedKey base, FoliaViewRotation rotation,
                             @Nullable Detail detail, boolean hideGlass) {
    public FoliaBlockView {
        Objects.requireNonNull(instance, "方块外观缺少放置实例。");
        Objects.requireNonNull(base, "方块外观缺少基础模型。");
        Objects.requireNonNull(rotation, "方块外观缺少基础朝向。");
    }

    /** 普通外观保留实物原有显示。 */
    public FoliaBlockView(UUID instance, NamespacedKey base, FoliaViewRotation rotation, @Nullable Detail detail) {
        this(instance, base, rotation, detail, false);
    }

    /**
     * 可单独移除或播放瞬时效果的对象。同一位置替换部件后，旧回调不能继续操作新对象。
     *
     * @param instance 本次对象的身份
     * @param form 可见形态的模型键
     * @param stage 阶段模型从零编号，静态部件传空
     * @param rotation 相对模型默认方向的水平旋转
     * @param extraA 附属于同一上层实例的第一件静态装饰
     * @param extraB 附属于同一上层实例的第二件静态装饰
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.3.2
     * @version MC-1.14.0
     */
    public record Detail(UUID instance, NamespacedKey form, @Nullable Integer stage, FoliaViewRotation rotation,
                         @Nullable NamespacedKey extraA, @Nullable NamespacedKey extraB) {
        /** 普通上层保持原阶段和朝向。 */
        public Detail(UUID instance, NamespacedKey form, @Nullable Integer stage, FoliaViewRotation rotation) {
            this(instance, form, stage, rotation, null, null);
        }

        /** @throws IllegalArgumentException 阶段为负数，或将静态装饰用于阶段或旋转模型 */
        public Detail {
            Objects.requireNonNull(instance, "上层外观缺少实例。");
            Objects.requireNonNull(form, "上层外观缺少模型。");
            Objects.requireNonNull(rotation, "上层外观缺少朝向。");
            if (stage != null && stage < 0) {
                throw new IllegalArgumentException("外观阶段不能为负数。");
            }
            if ((extraA != null || extraB != null) && (stage != null || rotation != FoliaViewRotation.NONE)) {
                throw new IllegalArgumentException("附属外观只支持已经选定的无旋转静态模型。");
            }
        }
    }
}
