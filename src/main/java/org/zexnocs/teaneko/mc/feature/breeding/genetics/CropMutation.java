package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;

import java.util.ArrayList;
import java.util.Map;

/**
 * 单对亲本成功出苗后的物种分布。保存本对按当前规则分配的结果与易变前份额。
 *
 * @param targets 每个新物种最终占比
 * @param first 未突变时回到第一亲本的条件概率
 * @param ordinary 易变生效时新种的普通占比，不含回亲
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.6.0
 * @version MC-1.13.0
 */
record CropMutation(Map<NamespacedKey, Double> targets, double first, Map<NamespacedKey, Double> ordinary) {
    /** 按这一次选中的两株判定锁变。新版的同种配对也先分配新种，再合并剩余回亲。 */
    static CropMutation calculate(CropStrain a, CropStrain b, int count, HybridSnapshot snapshot,
                                  CropSystems systems, double sprout) {
        var rules = snapshot.config.rules();
        if (!rules.diversity() && a.species().equals(b.species())) {
            return new CropMutation(Map.of(), 1, Map.of());
        }
        double share = snapshot.parentShare(a.species(), b.species());
        if (sprout == 0) {
            return new CropMutation(Map.of(), share, Map.of());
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
                    if (!rules.diversity() && score <= rules.threshold()) {
                        continue;
                    }
                    var override = cross.chance();
                    double rate = override == null ? route.target().base() : override.applyAsDouble(left, right);
                    match = snapshot.match(cross, rules.diversity() ? score * 200 : score, rate);
                    if (match == null) {
                        continue;
                    }
                }
                if (rules.formula().extension() && match.base() == 0) {
                    continue;
                }
                double declared = forward ? share : 1 - share;
                var odds = systems.chances(left, right, cross.child(), count, match.base(), declared);
                // 回调未更改回交时保留原始高亲比例，避免反向声明造成两次相减。
                double backcross = odds.first() == declared ? share : forward ? odds.first() : 1 - odds.first();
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
            first = systems.chances(a, b, null, count, 0, share).first();
        }
        if (candidates.isEmpty()) {
            return new CropMutation(Map.of(), first, Map.of());
        }
        var shares = snapshot.distribute(candidates, a, b, sprout);
        return new CropMutation(shares.targets(), first, shares.ordinary());
    }
}
