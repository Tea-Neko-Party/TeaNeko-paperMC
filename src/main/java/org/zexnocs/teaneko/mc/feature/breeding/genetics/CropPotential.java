package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain.Cultivation;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * 双亲的真实潜力决定起始等级。折算等级只用于出苗率与越界后的突破曲线。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.3.2
 * @version MC-1.7.0
 */
final class CropPotential {
    private static final double ALPHA = Math.log(13.6) / Math.log(3);
    private static final double BASE = 0.244 / reference(0);
    private static final double MIDDLE = 0.01929375 / reference(11);
    private static final double LAST = (589.0 / 124875) / reference(20);
    private static final double BETA = Math.log((BASE / LAST - 1) / (BASE / MIDDLE - 1)) / Math.log(2);
    private static final double SCALE = 9 / Math.pow(BASE / MIDDLE - 1, 1 / BETA);

    private CropPotential() {
    }

    /** 用三个均衡苗标定点反求条件概率，不把每株突破率再乘一次越界机会。 */
    private static double reference(int level) {
        int max = Cultivation.limit(level);
        double within = 1;
        for (int value : new int[]{max, max - 1, max - 3}) {
            within *= 1 - new CropVariation(value, value, max, max - 3).overflow(max);
        }
        return 1 - within;
    }

    private static double adjusted(int level) {
        if (level <= 3) {
            return level;
        }
        return level <= 11 ? 3 + 0.75 * (level - 3) : 9 + level - 11;
    }

    /** 逐对计算出苗机会，同名加成和减益只取一次。 */
    static double sprout(CropStrain first, CropStrain second, boolean sameTier) {
        int higher = Math.max(first.potential(), second.potential());
        double rate = 0.08 + 0.42 / (1 + 20 * Math.pow(adjusted(higher) / 9, ALPHA));
        if (sameTier && !first.species().equals(second.species())) {
            rate *= 1 + 0.10 * Math.max(first.level("affinity"), second.level("affinity"));
        }
        if (first.level("pollen_poor") + second.level("pollen_poor") > 0) {
            rate *= 0.85;
        }
        if (first.level("bloom") + second.level("bloom") > 0) {
            rate *= 1.20;
        }
        return Math.min(1, rate);
    }

    /** 只有沿用亲本物种并追平高亲本的越界苗才使用此概率。 */
    static double breakthrough(int higher, double difficulty, int bonus) {
        if (higher == Cultivation.MAX) {
            return 0;
        }
        double rate = BASE / (1 + Math.pow(adjusted(higher) / SCALE, BETA));
        return Math.min(1, rate * (1 + 0.10 * bonus) / difficulty);
    }

    /** 小概率等级同样参与实抽和预览。以五分之一为单位计算中心，避免整级附近的浮点误差。 */
    static Map<Integer, Double> distribution(int low, int high) {
        if (low == high) {
            return Map.of(high, 1.0);
        }
        int distance = high - low;
        double equal = Math.pow(Math.max(0, 1 - distance / 9.0), 2) * Math.pow(0.75, distance * distance);
        int center = Math.min(5 * (high - 1), 5 * low + 2 * distance);
        int left = center / 5;
        int right = (center + 4) / 5;
        double remaining = 1 - equal;
        var weights = new LinkedHashMap<Integer, Double>();
        for (int level = low; level < high; level++) {
            double chance = 0;
            if (level < left) {
                chance = 0.004 / Math.pow(2, left - level - 1);
            } else if (level > right) {
                chance = 0.004 / Math.pow(20, level - right - 1);
            }
            weights.put(level, chance);
            remaining -= chance;
        }
        double fraction = center % 5 / 5.0;
        weights.put(left, remaining * (1 - fraction));
        if (right != left) {
            weights.put(right, remaining * fraction);
        }
        if (equal > 0) {
            weights.put(high, equal);
        }
        return Collections.unmodifiableMap(weights);
    }

    /** 整株共用一次起始潜力抽取。 */
    static int draw(Map<Integer, Double> distribution, RandomGenerator random) {
        double roll = random.nextDouble();
        int result = 0;
        for (var entry : distribution.entrySet()) {
            result = entry.getKey();
            roll -= entry.getValue();
            if (roll < 0) {
                break;
            }
        }
        return result;
    }
}
