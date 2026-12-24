package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import java.util.random.RandomGenerator;

/**
 * 单项遗传中心与一次补正分布。预览、实抽和概率标定共用这九个结果，越界在三项抽完后才结算。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.4.0
 */
final class CropVariation {
    private final int center;
    private final double[] probabilities = new double[9];

    /**
     * @param first 第一亲本原始点数
     * @param second 第二亲本原始点数
     * @param limit 子代起始上限
     * @param resistance 两株原始抗性的均值，不受子代上限影响
     */
    CropVariation(int first, int second, int limit, double resistance) {
        int a = Math.min(first, limit);
        int b = Math.min(second, limit);
        int difference = Math.abs(a - b);
        center = Math.min(a, b) + (4 * difference + 6) / 10;
        double gap = difference / (difference + 8.0);
        double strength = resistance * resistance
                / (resistance * resistance + (200 - resistance) * (200 - resistance));
        double high = Math.max(0, center - 10);
        double early = 1 / (1 + Math.pow(high / 10, 3));
        double up = (0.10 + 0.32 * early + 0.25 * strength) * (1 - 0.30 * gap);
        double down = 0.38 - 0.28 * strength + 0.10 * gap;
        probabilities[4] = 1 - up - down;
        distribute(1, up, (0.40 + 0.15 * strength - 0.15 * gap) / (1 + Math.pow(high / 50, 2)));
        distribute(-1, down, 0.40 - 0.25 * strength + 0.15 * gap);
    }

    /** 每个方向独立归一化，幅度不再消耗第二次抽取。 */
    private void distribute(int sign, double chance, double t) {
        double unit = chance / (1 + t + t * t / 5 + t * t * t / 125);
        probabilities[4 + sign] = unit;
        probabilities[4 + 2 * sign] = unit * t;
        probabilities[4 + 3 * sign] = unit * t * t / 5;
        probabilities[4 + 4 * sign] = unit * t * t * t / 125;
    }

    int center() {
        return center;
    }

    double probability(int change) {
        return probabilities[change + 4];
    }

    /** 只下限封底，上限留给整株突破处理。 */
    int draw(RandomGenerator random) {
        double roll = random.nextDouble();
        for (int i = 0; i < probabilities.length - 1; i++) {
            roll -= probabilities[i];
            if (roll < 0) {
                return Math.max(1, center + i - 4);
            }
        }
        return center + 4;
    }

    double overflow(int limit) {
        double chance = 0;
        for (int step = limit - center + 1; step <= 4; step++) {
            chance += probability(step);
        }
        return chance;
    }
}
