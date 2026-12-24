package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 单对亲本成功出苗后的物种分布。按吻合度分配上限，再折减升阶与繁花，差额只退回亲本。
 * 这里只消费作物族明确声明的配对和分数，不推断物种来源，也不向面板传递分数。
 *
 * @param targets 每个新物种最终占比
 * @param first 未突变时回到第一亲本的条件概率
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
record CropMutation(Map<NamespacedKey, Double> targets, double first) {
    private static final double GAP_POWER = Math.log(9) / Math.log(1.5);
    private static final double CAP = 0.30;

    /** 同种配对只保留原物种。没有合格目标时仍允许已登记的附加系统调整异种回交比例。 */
    static CropMutation calculate(CropStrain a, CropStrain b, int count, List<CropCross> routes,
                                  Map<NamespacedKey, CropSpecies> species, CropSystems systems) {
        if (a.species().equals(b.species())) {
            return new CropMutation(Map.of(), 1);
        }
        if (routes.isEmpty() || a.level("locked") + b.level("locked") != 0) {
            return new CropMutation(Map.of(), systems.chances(a, b, null, count, 0).first());
        }
        int leftTier = species.get(a.species()).tier();
        int rightTier = species.get(b.species()).tier();
        int highest = Math.max(leftTier, rightTier);
        int gap = Math.abs(leftTier - rightTier);
        var candidates = new ArrayList<Candidate>();
        double first = -1;
        for (var route : routes) {
            var target = species.get(route.child());
            if (target.tier() == 0 || target.tier() - highest > 1) {
                continue;
            }
            boolean forward = route.first().equals(a.species());
            var left = forward ? a : b;
            var right = forward ? b : a;
            double score = route.score().applyAsDouble(left, right);
            if (!Double.isFinite(score) || score < 0 || score > 100) {
                throw new IllegalArgumentException("配对吻合度必须在零至一百之间：" + route.child());
            }
            if (score <= 50) {
                continue;
            }
            var override = route.chance();
            double base = override == null ? target.mutationRate() : override.applyAsDouble(left, right);
            var odds = systems.chances(left, right, route.child(), count, base);
            double backcross = forward ? odds.first() : 1 - odds.first();
            if (first >= 0 && Math.abs(first - backcross) > 1e-12) {
                throw new IllegalArgumentException("同一对亲本的不同目标不能指定相互矛盾的回交比例：" + route.child());
            }
            first = backcross;
            if (odds.hybrid() == 0) {
                continue;
            }
            double bonus = 0;
            for (var effect : target.traits().boosts().entrySet()) {
                int level = Math.max(a.level(effect.getKey()), b.level(effect.getKey()));
                bonus += effect.getValue() * level / 100.0;
            }
            double factor = Math.pow((score - 50) / 50, 2);
            double retain = target.tier() > highest && gap > 0
                    ? factor / (factor + Math.pow(gap / 2.0, GAP_POWER)) : 1;
            candidates.add(new Candidate(route.child(), score, factor, base,
                    odds.hybrid() + base * bonus, retain));
        }
        if (first < 0) {
            return new CropMutation(Map.of(), systems.chances(a, b, null, count, 0).first());
        }
        double mutable = 0.10 * Math.max(a.level("mutable"), b.level("mutable"));
        double bloom = a.level("bloom") + b.level("bloom") > 0 ? 0.70 : 1;
        return new CropMutation(allocate(candidates, mutable, bloom), first);
    }

    /** 易变只由最高分组平分。合计超过三成时按分数优先，同分按各自原始机会同比缩放。 */
    private static Map<NamespacedKey, Double> allocate(List<Candidate> candidates, double mutable, double bloom) {
        candidates.sort(Comparator.comparingDouble(Candidate::score).reversed());
        var result = new LinkedHashMap<NamespacedKey, Double>();
        double remaining = CAP;
        int start = 0;
        while (start < candidates.size() && remaining > 0) {
            int end = start + 1;
            while (end < candidates.size() && candidates.get(start).score() == candidates.get(end).score()) {
                end++;
            }
            double bonus = start == 0 ? mutable / (end - start) : 0;
            double total = 0;
            for (int i = start; i < end; i++) {
                total += candidates.get(i).chance(bonus);
            }
            double scale = total > remaining ? remaining / total : 1;
            for (int i = start; i < end; i++) {
                var candidate = candidates.get(i);
                double chance = candidate.chance(bonus) * scale * candidate.retain() * bloom;
                if (chance > 0) {
                    result.put(candidate.key(), chance);
                }
            }
            remaining -= total;
            start = end;
        }
        return Collections.unmodifiableMap(result);
    }

    /**
     * 单一目标在竞争前的基础率和定向修正。两项相对加成始终使用同一个基础率。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private record Candidate(NamespacedKey key, double score, double factor, double base,
                             double directed, double retain) {
        double chance(double mutable) {
            return (directed + base * mutable) * factor;
        }
    }
}
