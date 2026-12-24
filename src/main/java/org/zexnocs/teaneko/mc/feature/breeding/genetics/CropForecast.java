package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * 单个目标物种的条件预览。只有单次检测机会以全部检测为分母，潜力、突破和特殊外观均以本物种为分母。
 *
 * @param chance 已出苗时该物种的占比
 * @param perCheck 单次检测得到该物种的概率
 * @param levels 该物种的起始潜力分布
 * @param breakthrough 整株实际突破率，已计入追平与越界
 * @param special 获得本族专属外观的概率，包括继承、新增和脱落
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.4.0
 */
public record CropForecast(double chance, double perCheck, Map<Integer, Double> levels, double breakthrough,
                           double special, Axis growth, Axis yield, Axis resistance) {
    public CropForecast {
        levels = Collections.unmodifiableMap(new TreeMap<>(levels));
    }

    /**
     * 单项补正前的整数中心范围及补正方向和幅度，未合并触底或封顶结果。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    public record Axis(int low, int high, double up, double down, double plusOne, double minusOne) {
    }

    /**
     * 各对按实际产生该物种的机会累计。计算中不取整，也不展开三项补正的笛卡尔积。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    static final class Builder {
        private final Map<Integer, Double> levels = new TreeMap<>();
        private final AxisTotals[] axes = {new AxisTotals(), new AxisTotals(), new AxisTotals()};
        private double weight;
        private double advances;
        private double specials;

        void add(double share, int level, CropVariation[] variations, double breakthrough, double special) {
            weight += share;
            advances += share * breakthrough;
            specials += share * special;
            levels.merge(level, share, Double::sum);
            for (int i = 0; i < axes.length; i++) {
                axes[i].add(variations[i], share);
            }
        }

        CropForecast finish(double all, int pairs) {
            levels.replaceAll((key, value) -> value / weight);
            return new CropForecast(weight / all, weight / pairs, levels, advances / weight, specials / weight,
                    axes[0].finish(weight), axes[1].finish(weight), axes[2].finish(weight));
        }
    }

    /**
     * 汇总实际可能的中心范围，避免把多对亲本的平均数误当成某一对的基准。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    private static final class AxisTotals {
        private int low = Integer.MAX_VALUE;
        private int high;
        private double up;
        private double down;
        private double plus;
        private double minus;

        void add(CropVariation axis, double weight) {
            low = Math.min(low, axis.center());
            high = Math.max(high, axis.center());
            for (int i = 1; i <= 4; i++) {
                up += axis.probability(i) * weight;
                down += axis.probability(-i) * weight;
            }
            plus += axis.probability(1) * weight;
            minus += axis.probability(-1) * weight;
        }

        Axis finish(double weight) {
            return new Axis(low, high, up / weight, down / weight, plus / weight, minus / weight);
        }
    }
}
