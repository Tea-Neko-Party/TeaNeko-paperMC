package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;

import java.util.ArrayList;
import java.util.Map;

/**
 * 单对亲本成功出苗后的物种分布。扩展按声明方向处理，易变只在所有合格目标的最高层分配一次。
 *
 * @param targets 每个新物种最终占比
 * @param first 未突变时回到第一亲本的条件概率
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.6.0
 * @version MC-1.8.0
 */
record CropMutation(Map<NamespacedKey, Double> targets, double first) {
    /** 同种配对只保留原种。异种没有合格路线时，仍允许附加系统调整回交。 */
    static CropMutation calculate(CropStrain a, CropStrain b, int count, HybridSnapshot snapshot,
                                  CropSystems systems, double sprout) {
        if (a.species().equals(b.species())) {
            return new CropMutation(Map.of(), 1);
        }
        var rules = snapshot.config.rules();
        if (sprout == 0) {
            return new CropMutation(Map.of(), rules.firstShare());
        }
        var candidates = new ArrayList<HybridSnapshot.Candidate>();
        double first = -1;
        if (a.level("locked") + b.level("locked") == 0) {
            for (var route : snapshot.routes(a.species(), b.species())) {
                var cross = route.cross();
                boolean forward = cross.first().equals(a.species());
                var left = forward ? a : b;
                var right = forward ? b : a;
                var match = route.fixed();
                if (match == null) {
                    double score = cross.score().applyAsDouble(left, right);
                    if (!Double.isFinite(score) || score < 0 || score > 100) {
                        throw new IllegalArgumentException("配对吻合度必须在零至一百之间：" + cross.child());
                    }
                    if (score <= rules.threshold()) {
                        continue;
                    }
                    var override = cross.chance();
                    double rate = override == null ? route.target().base() : override.applyAsDouble(left, right);
                    match = snapshot.match(cross, score, rate);
                    if (match == null) {
                        continue;
                    }
                }
                var odds = systems.chances(left, right, cross.child(), count, match.base(), rules.firstShare());
                double backcross = forward ? odds.first() : 1 - odds.first();
                if (first >= 0 && Math.abs(first - backcross) > 1e-12) {
                    throw new IllegalArgumentException("同一对亲本的不同目标不能指定相互矛盾的回交比例：" + cross.child());
                }
                first = backcross;
                if (odds.hybrid() == 0) {
                    continue;
                }
                candidates.add(new HybridSnapshot.Candidate(route, match, odds.hybrid()));
            }
        }
        if (first < 0) {
            first = systems.chances(a, b, null, count, 0, rules.firstShare()).first();
        }
        if (candidates.isEmpty()) {
            return new CropMutation(Map.of(), first);
        }
        return new CropMutation(snapshot.distribute(candidates, a, b, sprout), first);
    }
}
