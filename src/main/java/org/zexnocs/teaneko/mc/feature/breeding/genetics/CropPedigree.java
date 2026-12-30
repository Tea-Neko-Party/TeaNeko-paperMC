package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;

import java.util.Objects;

/**
 * 出苗时冻结的田间记录，亲本移除后仍能查看配对、两株均值与本次遗传基准。旧记录沿用其原始均值。
 *
 * @param first 实际抽中的第一株
 * @param second 实际抽中的第二株
 * @param growth 配对双亲的平均生长
 * @param yield 配对双亲的平均产量
 * @param resistance 配对双亲的原始平均抗性
 * @param baseline 按起始潜力限制后的固定中心，供箭头比较
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.1.0
 * @version MC-1.14.0
 */
public record CropPedigree(CropParent first, CropParent second, double growth, double yield,
                           double resistance, CropStrain baseline) {
    /** 读取出生记录时也必须验证双亲来历。 */
    public CropPedigree {
        validateParents(first, second);
    }

    /** 普通双亲沿用旧记录；借粉必须是一近一远的两田两株，左右顺序由遗传决定。 */
    static void validateParents(CropParent first, CropParent second) {
        if (first.fieldId() == null && second.fieldId() == null) {
            return;
        }
        if (first.fieldId() == null || second.fieldId() == null || first.fieldId().equals(second.fieldId())
                || Objects.equals(first.plantId(), second.plantId()) || (first.slot() < 9) == (second.slot() < 9)) {
            throw new IllegalArgumentException("借粉需要一近一远两株真实亲本。");
        }
    }
}
