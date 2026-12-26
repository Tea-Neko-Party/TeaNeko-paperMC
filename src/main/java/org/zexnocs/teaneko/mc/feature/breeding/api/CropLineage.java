package org.zexnocs.teaneko.mc.feature.breeding.api;

import java.util.Map;

/**
 * 仅供服务端初始化配对的物种血统。两列各自以整数百分比声明，未列成分为零，不随品系遗传。
 *
 * @param target 作为新物种时的育出需求
 * @param pollen 作为成熟亲本时的供粉比例
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.9.0
 */
public record CropLineage(Map<Component, Integer> target, Map<Component, Integer> pollen) {
    /** @throws IllegalArgumentException 任一列存在负值或合计不为百分之百 */
    public CropLineage {
        target = proportions(target, "育出需求");
        pollen = proportions(pollen, "成熟供粉");
    }

    /** 两列分别取快照，防止外部修改已通过校验的比例。 */
    private static Map<Component, Integer> proportions(Map<Component, Integer> values, String column) {
        var snapshot = Map.copyOf(values);
        int total = 0;
        for (int amount : snapshot.values()) {
            if (amount < 0 || amount > 100) {
                throw new IllegalArgumentException(column + "的各项比例必须在零至一百之间。");
            }
            total += amount;
        }
        if (total != 100) {
            throw new IllegalArgumentException(column + "的比例合计必须为一百，实际为 " + total);
        }
        return snapshot;
    }

    /**
     * 已开放的血统成分，依次为谷、绒、赤、浆、潮、蜜、孢、辉、幽、木。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.8.0
     * @version MC-1.9.0
     */
    public enum Component {
        GRAIN,
        FLUFF,
        RED,
        PULP,
        TIDE,
        NECTAR,
        SPORE,
        GLOW,
        SHADE,
        WOOD
    }
}
