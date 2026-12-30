package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.jspecify.annotations.Nullable;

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
 * @param mutable 仅存在有效易变贡献时展示该种突变的普通与实际概率
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.1.0
 * @version MC-1.13.0
 */
public record CropForecast(double chance, double perCheck, Map<Integer, Double> levels, double breakthrough,
                           double special, Axis growth, Axis yield, Axis resistance, @Nullable Mutable mutable) {
    public CropForecast {
        levels = Collections.unmodifiableMap(new TreeMap<>(levels));
    }

    /**
     * 该物种来自全部成熟位置对的每检突变份额，不包含回亲。各对生效等级不一致时不展示统一上限。
     *
     * @param ordinary 施加分组增益前的突变概率
     * @param actual 限额内的实际突变概率
     * @param level 贡献者的共同易变等级，混合为零
     * @param limit 该等级的相对增幅上限，混合为零
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    public record Mutable(double ordinary, double actual, int level, double limit) {
    }

    /**
     * 单项补正前的整数中心范围及补正方向和幅度，未合并触底或封顶结果。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.6.0
     */
    public record Axis(Map<Integer, Baseline> baselines, double up, double down, double plusOne, double minusOne) {
        public Axis {
            baselines = Collections.unmodifiableMap(new TreeMap<>(baselines));
        }

        /** @return 所有起始潜力中可能出现的最小基准 */
        public int low() {
            return baselines.values().stream().mapToInt(Baseline::low).min().orElseThrow();
        }

        /** @return 所有起始潜力中可能出现的最大基准 */
        public int high() {
            return baselines.values().stream().mapToInt(Baseline::high).max().orElseThrow();
        }
    }

    /**
     * 同一物种、同一潜力下所有有效配对的单项基准范围，不含后续补正。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.6.0
     */
    public record Baseline(int low, int high) {
        private Baseline combine(Baseline other) {
            return new Baseline(Math.min(low, other.low), Math.max(high, other.high));
        }
    }

    /**
     * 各对按实际产生该物种的机会累计。计算中不取整，也不展开三项补正的笛卡尔积。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.3.2
     * @version MC-1.13.0
     */
    static final class Builder {
        private final Map<Integer, Double> levels = new TreeMap<>();
        private final AxisTotals[] axes = {new AxisTotals(), new AxisTotals(), new AxisTotals()};
        private double probability;
        private double weight;
        private double advances;
        private double specials;
        private double ordinary;
        private double fresh;
        private double limit;
        private int level = -1;

        /** 混合配对只累计真实突变，未带易变的贡献也必须计入分母和两侧读数。 */
        void addMutation(double before, double actual, int rank, double maximum) {
            ordinary += before;
            fresh += actual;
            limit = Math.max(limit, maximum);
            if (level == -1) {
                level = rank;
            } else if (level != rank) {
                level = 0;
            }
        }

        /** 按对计入物种概率。拆分到潜力后再相加的舍入可能改变并列名次。 */
        void addPair(double perCheck) {
            probability += perCheck;
        }

        void addBranch(double share, int level, CropVariation[] variations, double breakthrough, double special) {
            weight += share;
            advances += share * breakthrough;
            specials += share * special;
            levels.merge(level, share, Double::sum);
            for (int i = 0; i < axes.length; i++) {
                axes[i].add(variations[i], level, share / weight);
            }
        }

        CropForecast finish(double all, int pairs) {
            levels.replaceAll((key, value) -> value / weight);
            var mutable = limit > 0 ? new Mutable(ordinary / pairs, fresh / pairs, level, level > 0 ? limit : 0) : null;
            return new CropForecast(probability / all, probability / pairs, levels, advances / weight, specials / weight,
                    axes[0].finish(), axes[1].finish(), axes[2].finish(), mutable);
        }
    }

    /**
     * 汇总实际可能的中心范围，避免把多对亲本的平均数误当成某一对的基准。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.6.0
     */
    private static final class AxisTotals {
        private final Map<Integer, Baseline> baselines = new TreeMap<>();
        private double up;
        private double down;
        private double plus;
        private double minus;

        /** 用当前分支在累计权重中的占比更新均值，使相同分布不因物种权重不同而产生舍入差。 */
        void add(CropVariation axis, int level, double fraction) {
            baselines.merge(level, new Baseline(axis.center(), axis.center()), Baseline::combine);
            double branchUp = 0;
            double branchDown = 0;
            for (int i = 1; i <= 4; i++) {
                branchUp += axis.probability(i);
                branchDown += axis.probability(-i);
            }
            up += (branchUp - up) * fraction;
            down += (branchDown - down) * fraction;
            plus += (axis.probability(1) - plus) * fraction;
            minus += (axis.probability(-1) - minus) * fraction;
        }

        Axis finish() {
            return new Axis(baselines, up, down, plus, minus);
        }
    }
}
