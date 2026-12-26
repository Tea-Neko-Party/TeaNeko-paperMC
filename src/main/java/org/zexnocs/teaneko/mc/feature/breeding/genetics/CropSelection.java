package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain.Cultivation;

import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * 选定一对亲本和目标物种后才确定遗传条件。同一架上其余植株不会参与平均。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.3.2
 * @version MC-1.8.0
 */
final class CropSelection {
    private final CropSpecies target;
    private final CropStrain first;
    private final CropStrain second;
    private final boolean mutation;
    private final int high;
    private final Map<Integer, Double> potential;
    private final CropTraits traits;

    CropSelection(CropSpecies target, CropStrain first, CropStrain second) {
        this.target = target;
        this.first = first;
        this.second = second;
        var species = target.initial().species();
        mutation = !species.equals(first.species()) && !species.equals(second.species());
        high = Math.max(first.potential(), second.potential());
        potential = mutation ? Map.of(0, 1.0)
                : CropPotential.distribution(Math.min(first.potential(), second.potential()), high);
        traits = new CropTraits(target, first, second);
    }

    /** 按每个起始潜力分别计算条件概率，最后才合并，保留小概率高等级分支。 */
    void forecast(CropForecast.Builder results, double weight) {
        results.addPair(weight);
        double normal = traits.specialChance(0);
        double advanced = high < Cultivation.MAX ? traits.specialChance(high + 1) : 0;
        potential.forEach((level, share) -> {
            var points = variations(level);
            int max = Cultivation.limit(level);
            double within = 1;
            for (var axis : points) {
                within *= 1 - axis.overflow(max);
            }
            double breakthrough = (1 - within) * breakthrough(level);
            double special = normal + breakthrough * (advanced - normal);
            results.addBranch(weight * share, level, points, breakthrough, special);
        });
    }

    /** 先固定一次潜力、基础时长和遗传基准，实际变化不反写基准。 */
    Result draw(RandomGenerator random) {
        int level = CropPotential.draw(potential, random);
        int seconds;
        if (mutation) {
            int choice = random.nextInt(4);
            double factor = choice == 0 ? 0.95 : choice == 3 ? 1.05 : 1.0;
            seconds = (int) Math.round(target.initial().baseSeconds() * factor);
        } else if (first.species().equals(second.species())) {
            seconds = (random.nextBoolean() ? first : second).baseSeconds();
        } else {
            seconds = (target.initial().species().equals(first.species()) ? first : second).baseSeconds();
        }
        var axes = variations(level);
        var baseline = new CropStrain(target.initial().species(), level, seconds,
                axes[0].center(), axes[1].center(), axes[2].center(), Map.of());
        // 三项各抽一次，追平且越界时整株只抽一次突破，最后才处理特性。
        int[] points = new int[axes.length];
        boolean overflow = false;
        for (int i = 0; i < axes.length; i++) {
            points[i] = axes[i].draw(random);
            overflow |= points[i] > baseline.limit();
        }
        double chance = overflow ? breakthrough(level) : 0;
        boolean advanced = chance > 0 && random.nextDouble() < chance;
        if (advanced) {
            level++;
        } else if (overflow) {
            for (int i = 0; i < points.length; i++) {
                points[i] = Math.min(points[i], baseline.limit());
            }
        }
        var result = traits.draw(points, advanced ? level : 0, random);
        var child = new CropStrain(baseline.species(), level, seconds, points[0], points[1], points[2], result);
        return new Result(baseline, child);
    }

    /**
     * 一次选育抽取。出生记录使用补正前的基准，附加遗传系统只接收已经完成基础结算的子代。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    record Result(CropStrain baseline, CropStrain child) {
    }

    private CropVariation[] variations(int level) {
        int max = Cultivation.limit(level);
        double resistance = (first.resistance() + second.resistance()) / 2.0;
        return new CropVariation[]{
                new CropVariation(first.growth(), second.growth(), max, resistance),
                new CropVariation(first.yield(), second.yield(), max, resistance),
                new CropVariation(first.resistance(), second.resistance(), max, resistance)
        };
    }

    private double breakthrough(int level) {
        if (mutation || level != high) {
            return 0;
        }
        int bonus = Math.max(first.level("limit"), second.level("limit"))
                + 2 * Math.max(first.level("bold"), second.level("bold"));
        return CropPotential.breakthrough(level, target.difficulty(), bonus);
    }
}
