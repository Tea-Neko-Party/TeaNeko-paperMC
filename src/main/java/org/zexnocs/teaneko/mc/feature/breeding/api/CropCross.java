package org.zexnocs.teaneko.mc.feature.breeding.api;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.function.ToDoubleBiFunction;
import java.util.random.RandomGenerator;

/**
 * 一对不同物种形成新物种的规则。概率函数始终按声明顺序接收亲本，剩余概率默认由双方平分。
 *
 * @param first 第一亲本物种
 * @param second 第二亲本物种
 * @param child 新物种
 * @param chance 可选的配对基础率覆盖，默认使用目标物种的基础率
 * @param score 两株达到本目标的吻合度，取零至一百分，五十分及以下不参与。仅用于后台
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.7.0
 */
public record CropCross(NamespacedKey first, NamespacedKey second, NamespacedKey child,
                        @Nullable ToDoubleBiFunction<CropStrain, CropStrain> chance,
                        ToDoubleBiFunction<CropStrain, CropStrain> score) {
    /** 固定配对默认完全吻合，基础机会随目标物种声明。 */
    public CropCross(NamespacedKey first, NamespacedKey second, NamespacedKey child) {
        this(first, second, child, null, (a, b) -> 100);
    }

    /** 沿用原配对扩展的概率函数，不要求为固定配对声明吻合度。 */
    public CropCross(NamespacedKey first, NamespacedKey second, NamespacedKey child,
                     ToDoubleBiFunction<CropStrain, CropStrain> chance) {
        this(first, second, child, chance, (a, b) -> 100);
    }

    /** @throws IllegalArgumentException 亲本重复或子代与亲本相同 */
    public CropCross {
        Objects.requireNonNull(score, "配对必须声明吻合度计算方式。");
        if (first.equals(second) || first.equals(child) || second.equals(child)) {
            throw new IllegalArgumentException("新物种配对必须使用三个不同的物种标识。");
        }
    }

    /**
     * 概率系统以当前亲本为实体。已登记配对按声明顺序处理，普通异种按邻格输入顺序处理。
     *
     * @param other 另一株的品系
     * @param target 配对成功时的新物种，未登记新品种的组合为空
     * @param count 本轮成熟亲本总数
     * @param first 当前实体是否为这对亲本的第一株
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    public record Partner(CropStrain other, @Nullable NamespacedKey target, int count, boolean first) {
    }

    /**
     * 异种配对的两步抽取。第二步只影响物种归属，三项点数仍由两株亲本共同决定。
     *
     * @param hybrid 得到已声明新品种的概率，未登记新品种的组合必须为零
     * @param first 未得到新品种时，子代属于第一株物种的条件概率
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    public record Chances(double hybrid, double first) {
        /** @throws IllegalArgumentException 任意一项不是零至一之间的有限概率 */
        public Chances {
            if (!Double.isFinite(hybrid) || hybrid < 0 || hybrid > 1
                    || !Double.isFinite(first) || first < 0 || first > 1) {
                throw new IllegalArgumentException("杂交与亲本回交概率必须在零至一之间。");
            }
        }
    }

    /**
     * 自然出苗时实际抽中的一对亲本，供附加属性与特殊基因决定传递方式。
     *
     * @param first 第一亲本
     * @param second 第二亲本
     * @param count 本轮成熟亲本总数
     * @param random 本次出苗的随机源，预测不会调用
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    public record Parents(CropStrain first, CropStrain second, int count, RandomGenerator random) {
    }
}
