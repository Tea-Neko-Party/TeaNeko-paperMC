package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.zexnocs.teaneko.mc.feature.breeding.api.CropGenes;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;

import java.util.HashMap;
import java.util.Map;

/**
 * 一种候选作物的总机会和每个位点的联合概率。先按物种与配对加权合并，选定物种后才换算条件概率。
 *
 * @param chance 每次出苗得到该物种的概率
 * @param growth 生长位点的三种结果
 * @param yield 产量位点的三种结果
 * @param resistance 抗性位点的三种结果
 * @param form 形态位点的三种结果
 * @param curledValues 同时得到该物种、隐性形态和指定有效值的概率，按未来两株配对计算
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
public record CropForecast(double chance, Distribution growth, Distribution yield, Distribution resistance,
                           Distribution form, Map<Integer, Double> curledValues) {
    public CropForecast {
        curledValues = Map.copyOf(curledValues);
    }

    /** 一对亲本分别计算形态、低波动和随机取整的联合结果，再合并到物种，避免混用不同配对的条件概率。 */
    static CropForecast from(CropGenes a, CropGenes b, double weight, CropSpecies.Form form, int sum, double average) {
        var shape = distribution(a.form(), b.form(), weight);
        var values = new HashMap<Integer, Double>();
        if (shape.recessive() > 0) {
            double stable = a.resistance().recessiveChance() * b.resistance().recessiveChance();
            int low = sum / 2;
            int high = (sum + 1) / 2;
            double share = shape.recessive() / (high - low + 1);
            for (int base = low; base <= high; base++) {
                accumulate(values, form, base, share * (1 - stable), CropVariation.of(average, false));
                accumulate(values, form, base, share * stable, CropVariation.of(average, true));
            }
        }
        return new CropForecast(weight, distribution(a.growth(), b.growth(), weight),
                distribution(a.yield(), b.yield(), weight), distribution(a.resistance(), b.resistance(), weight),
                shape, values);
    }

    /** 先截断基础值，之后再应用形态修正，与实际出苗后使用性状的顺序一致。 */
    private static void accumulate(Map<Integer, Double> values, CropSpecies.Form form, int base, double weight,
                                   CropVariation variation) {
        if (weight == 0) {
            return;
        }
        values.merge(form.adjusted(Math.max(0, base - 1), 2), weight * variation.down(), Double::sum);
        values.merge(form.adjusted(base, 2), weight * (1 - variation.down() - variation.up()), Double::sum);
        values.merge(form.adjusted(Math.min(10, base + 1), 2), weight * variation.up(), Double::sum);
    }

    /**
     * @param minimum 目标物种独立配对时的有效性状门槛
     * @return 每次出苗同时满足目标物种、隐性形态与性状门槛的概率
     */
    public double curledAtLeast(int minimum) {
        return curledValues.entrySet().stream().filter(entry -> entry.getKey() >= minimum)
                .mapToDouble(Map.Entry::getValue).sum();
    }

    private static Distribution distribution(CropGenes.Pair a, CropGenes.Pair b, double weight) {
        double left = a.recessiveChance();
        double right = b.recessiveChance();
        return new Distribution((1 - left) * (1 - right) * weight,
                (left * (1 - right) + right * (1 - left)) * weight, left * right * weight);
    }

    /** 合并不同配对指向同一物种的贡献。 */
    CropForecast plus(CropForecast other) {
        var values = new HashMap<>(curledValues);
        other.curledValues.forEach((value, weight) -> values.merge(value, weight, Double::sum));
        return new CropForecast(chance + other.chance, growth.plus(other.growth), this.yield.plus(other.yield),
                resistance.plus(other.resistance), form.plus(other.form), values);
    }

    /**
     * 同一位点的三种互斥结果，合计为物种出现概率。
     *
     * @param dominant 显性且不携带隐性
     * @param carrier 显性且携带隐性
     * @param recessive 隐性表现
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.1.0
     * @version MC-1.1.0
     */
    public record Distribution(double dominant, double carrier, double recessive) {
        private Distribution plus(Distribution other) {
            return new Distribution(dominant + other.dominant, carrier + other.carrier, recessive + other.recessive);
        }
    }
}
