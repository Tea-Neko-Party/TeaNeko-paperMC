package org.zexnocs.teaneko.mc.feature.breeding.api;

import org.bukkit.NamespacedKey;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * 物种、全部基础值和四对基因共同确定品系。专属性状按稳定标识排序，种苗不携带时间、位置或亲本历史。
 *
 * @param species 与种苗物品共用的物种标识
 * @param growth 生长
 * @param yield 产量
 * @param resistance 抗性
 * @param traits 本物种的全部专属性状
 * @param genes 规范化的基因型
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.3.1
 */
public record CropStrain(NamespacedKey species, int growth, int yield, int resistance, Map<String, Integer> traits,
                         CropGenes genes) {
    /** @throws IllegalArgumentException 数值超出零至十、缺少性状或标识为空 */
    public CropStrain {
        Objects.requireNonNull(species, "品系必须指定物种。");
        Objects.requireNonNull(genes, "品系必须指定基因型。");
        if (growth < 0 || growth > 10 || yield < 0 || yield > 10 || resistance < 0 || resistance > 10
                || traits.isEmpty() || traits.keySet().stream().anyMatch(String::isBlank)
                || traits.values().stream().anyMatch(value -> value < 0 || value > 10)) {
            throw new IllegalArgumentException("品系需要有效的性状，且所有数值必须在零至十之间：" + species);
        }
        traits = Collections.unmodifiableMap(new TreeMap<>(traits));
    }

    /** @return 从播种或出苗到田间成熟的秒数，后期加速只影响后续栽培批次 */
    public int growthSeconds() {
        return 150 - growth * 6;
    }

    /** @return 本株种子和产物各自独立增加一份的概率百分比 */
    public int extraYieldPercent() {
        return this.yield * 5;
    }
}
