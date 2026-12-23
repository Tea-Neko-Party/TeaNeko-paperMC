package org.zexnocs.teaneko.mc.feature.breeding.api;

import org.bukkit.NamespacedKey;

import java.util.Map;
import java.util.function.ToDoubleBiFunction;

/**
 * 一对不同物种形成新物种的规则。概率函数始终按声明顺序接收亲本，剩余概率由双方平分。
 *
 * @param first 第一亲本物种
 * @param second 第二亲本物种
 * @param child 新物种
 * @param chance 按亲本本次有效性状决定新物种出现概率，范围零至一
 * @param inheritance 每个子代性状的两个来源
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
public record CropCross(NamespacedKey first, NamespacedKey second, NamespacedKey child,
                        ToDoubleBiFunction<CropSpecies.Expression, CropSpecies.Expression> chance,
                        Map<String, Sources> inheritance) {
    /** @throws IllegalArgumentException 亲本重复或子代与亲本相同 */
    public CropCross {
        if (first.equals(second) || first.equals(child) || second.equals(child)) {
            throw new IllegalArgumentException("新物种配对必须使用三个不同的物种标识。");
        }
        inheritance = Map.copyOf(inheritance);
    }

    /**
     * 只有明确映射的性状参与新品种遗传。
     *
     * @param first 第一亲本的性状标识
     * @param second 第二亲本的性状标识
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.1.0
     * @version MC-1.1.0
     */
    public record Sources(String first, String second) {
    }
}
