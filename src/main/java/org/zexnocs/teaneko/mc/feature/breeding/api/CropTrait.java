package org.zexnocs.teaneko.mc.feature.breeding.api;

import java.util.Map;
import java.util.Objects;
import java.util.function.IntFunction;

/**
 * 一项特性的稳定定义。适用范围和突变目标分别由作物族声明，定向增幅与目标数量无关。
 *
 * @param id 存档短名
 * @param pool 所属抽取池与继承范围
 * @param max 等级上限
 * @param weight 池内相对权重
 * @param inheritance 单方提供且未受保护时的独立入选百分数，与抽取权重分开维护
 * @param bonus 每级对已声明目标的相对突变加成百分数
 * @param parameters 各级手册使用的具名参数
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.7.0
 */
public record CropTrait(String id, Pool pool, int max, int weight, int inheritance, int bonus,
                        IntFunction<Map<String, ?>> parameters) {
    /** @throws IllegalArgumentException 标识、等级、权重、单方入选率或定向加成不合法 */
    public CropTrait {
        if (!id.matches("[a-z0-9_]+") || max < 1 || max > 3 || weight <= 0
                || inheritance < 0 || inheritance > 100 || bonus < 0) {
            throw new IllegalArgumentException("特性标识、等级、权重、单方入选率或加成无效：" + id);
        }
        Objects.requireNonNull(pool);
        Objects.requireNonNull(parameters);
    }

    /** 不提供定向加成的普通特性。 */
    public CropTrait(String id, Pool pool, int max, int weight, int inheritance,
                     IntFunction<Map<String, ?>> parameters) {
        this(id, pool, max, weight, inheritance, 0, parameters);
    }

    /**
     * 公共项可跨物种，植物专属只在本种内传递，阶位专属只在同阶间传递。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    public enum Pool {
        COMMON, PLANT, TIER
    }
}
