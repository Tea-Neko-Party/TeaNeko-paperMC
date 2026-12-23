package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;

/**
 * 出苗时冻结的田间记录，亲本移除后仍能查看配对、全体均值与本次取整基准。
 *
 * @param first 实际抽中的第一株
 * @param second 实际抽中的第二株
 * @param growth 所有成熟亲本的平均生长
 * @param yield 所有成熟亲本的平均产量
 * @param resistance 所有成熟亲本的原始平均抗性
 * @param baseline 独立取整后尚未升降的数值，供箭头比较
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
public record CropPedigree(CropParent first, CropParent second, double growth, double yield,
                           double resistance, CropStrain baseline) {
}
