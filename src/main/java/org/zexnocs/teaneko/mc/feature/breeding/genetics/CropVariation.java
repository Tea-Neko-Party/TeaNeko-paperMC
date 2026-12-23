package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import java.util.random.RandomGenerator;

/**
 * 出苗与概率预览共用的基础值升降规则。三维始终使用常规波动，只有专属性状受子代低波动影响。
 *
 * @param down 降一点的概率
 * @param up 升一点的概率
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
record CropVariation(double down, double up) {
    /** 平均抗性保留小数，只把减少的部分转给持平。 */
    static CropVariation of(double resistance, boolean stable) {
        double scale = stable ? 0.5 : 1;
        return new CropVariation((25 - 2 * resistance) / 100 * scale, 0.25 * scale);
    }

    /** 每项取整后独立抽取一次，边界处越界部分归入原值。 */
    int apply(int value, RandomGenerator random) {
        double roll = random.nextDouble();
        int step = roll < down ? -1 : roll >= 1 - up ? 1 : 0;
        return Math.clamp(value + step, 0, 10);
    }
}
