package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.zexnocs.teaneko.mc.feature.breeding.api.CropLineage;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropLineage.Component;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridConfig;

import java.util.Map;

/**
 * 装配期展开的供粉与需求。两列各自从原始整数比例生成一次，不把分出的成分再次展开。
 * 旧版沿用原百分数和逐成分准入，新版保留满分为 20000 的整数分子直到计算定向差额。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
final class HybridLineage {
    private final int[] target;
    private final int[] pollen;
    private final boolean diversity;

    HybridLineage(CropLineage source, HybridConfig.Rules rules) {
        diversity = rules.diversity();
        target = expand(source.target(), rules.expansion());
        pollen = expand(source.pollen(), rules.expansion());
    }

    private int[] expand(Map<Component, Integer> column, Map<String, Map<String, Integer>> expansion) {
        int[] result = new int[Component.values().length];
        for (var entry : column.entrySet()) {
            var component = entry.getKey();
            int amount = entry.getValue();
            var row = expansion.get(component.name());
            if (row == null) {
                result[component.ordinal()] += diversity ? 100 * amount : amount;
            } else {
                row.forEach((name, percent) -> result[Component.valueOf(name).ordinal()] += amount * percent);
            }
        }
        return result;
    }

    /** 供粉不足半份需求只淘汰旧版路线。新版即使各分量都不相交，也保留该候选。 */
    double score(HybridLineage first, HybridLineage second) {
        int overlap = 0;
        for (int i = 0; i < target.length; i++) {
            int combined = first.pollen[i] + second.pollen[i];
            if (!diversity && combined < target[i]) {
                return 0;
            }
            overlap += Math.min(combined, 2 * target[i]);
        }
        return diversity ? overlap : overlap / 2.0;
    }
}
