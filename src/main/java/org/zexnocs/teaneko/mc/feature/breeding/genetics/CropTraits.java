package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.random.RandomGenerator;

/**
 * 一对亲本与一个目标物种的特性分布。先处理传承和同名升级，再给单边特性分配剩余位置。
 * 同一个分布同时用于实抽和手册，查看不会推进随机源。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
final class CropTraits {
    private final CropSpecies target;
    private final Set<String> protectedIds = new HashSet<>();
    private final Map<Map<String, Integer>, Double> inherited = new LinkedHashMap<>();
    private final boolean locked;
    private final double spirit;

    /** 亲本最多含四个不同标识，枚举剩余槽位的组合即可精确计算每种继承状态。 */
    CropTraits(CropSpecies target, CropStrain a, CropStrain b) {
        this.target = target;
        locked = a.level("locked") + b.level("locked") != 0;
        spirit = 0.02 * Math.max(a.level("spirit"), b.level("spirit"));
        var keys = new TreeSet<>(a.traits().keySet());
        keys.addAll(b.traits().keySet());
        var shared = new TreeMap<String, Integer>();
        var required = new TreeMap<String, Integer>();
        var optional = new ArrayList<String>();
        for (String id : keys) {
            var trait = target.trait(id);
            if (trait == null) {
                continue;
            }
            int left = a.level(id);
            int right = b.level(id);
            int level = left == right ? Math.min(left + 1, trait.max()) : Math.max(left, right);
            if (!id.equals("legacy") && (left > 0 && a.level("legacy") > 0 || right > 0 && b.level("legacy") > 0)) {
                required.put(id, level);
                protectedIds.add(id);
            } else if (left > 0 && right > 0) {
                shared.put(id, level);
            } else {
                optional.add(id);
            }
        }
        for (var entry : shared.entrySet()) {
            if (required.size() < 2) {
                required.put(entry.getKey(), entry.getValue());
            }
        }
        int space = 2 - required.size();
        if (space == 0 || optional.isEmpty()) {
            inherited.put(required, 1.0);
            return;
        }

        // 单边候选等概率独立命中，超额时均匀取足。所有同大小的最终组合对称。
        int cases = 1 << optional.size();
        int full = 0;
        int overflow = 0;
        for (int mask = 0; mask < cases; mask++) {
            if (Integer.bitCount(mask) == space) {
                full++;
            } else if (Integer.bitCount(mask) > space) {
                overflow++;
            }
        }
        for (int mask = 0; mask < cases; mask++) {
            int size = Integer.bitCount(mask);
            if (size > space) {
                continue;
            }
            var result = new TreeMap<>(required);
            for (int i = 0; i < optional.size(); i++) {
                if ((mask & 1 << i) != 0) {
                    String id = optional.get(i);
                    result.put(id, Math.max(a.level(id), b.level(id)));
                }
            }
            inherited.put(result, (size == space ? 1.0 + (double) overflow / full : 1.0) / cases);
        }
    }

    /** 直属种只尝试新增一次，既有特性、潜力和基础时长均保留。 */
    static CropStrain direct(CropSpecies species, CropStrain parent, RandomGenerator random) {
        var components = parent.components().without(CropStrain.HISTORY);
        if (parent.traits().size() < 2 && parent.level("locked") == 0
                && random.nextDouble() < 0.02 + 0.005 * parent.level("spirit")) {
            var trait = species.drawTrait(random.nextInt(100));
            if (parent.level(trait.id()) == 0) {
                var updated = new TreeMap<>(parent.traits());
                updated.put(trait.id(), 1);
                components = components.with(CropStrain.TRAITS, new CropStrain.Traits(updated));
            }
        }
        return components == parent.components() ? parent : new CropStrain(parent.species(), components);
    }

    /** 结合各继承状态，折入突破新增、首破保底和脱落造成的外观变化。 */
    double specialChance(int newLevel) {
        String exclusive = target.exclusive().id();
        double chance = 0;
        for (var entry : inherited.entrySet()) {
            var traits = entry.getKey();
            if (traits.containsKey(exclusive)) {
                double loss = newLevel > 0 && !protectedIds.contains(exclusive)
                        ? lossChance(newLevel) / (traits.size() - protectedIds.size()) : 0;
                chance += entry.getValue() * (1 - loss);
            } else if (!locked && traits.size() < 2) {
                chance += entry.getValue() * addChance(traits, newLevel) * target.exclusive().weight() / 100;
            }
        }
        return chance;
    }

    /** 新等级为零表示没有突破，按普通杂交处理。 */
    private double addChance(Map<String, Integer> traits, int newLevel) {
        if (newLevel == 0) {
            return 0.10 + spirit;
        }
        return newLevel == 1 && traits.isEmpty() && !locked ? 1 : 0.25 + spirit;
    }

    private static double lossChance(int newLevel) {
        return newLevel <= 3 ? 0.05 : newLevel <= 11 ? 0.10 : 0.15;
    }

    /**
     * 成功突破只结算一次额外变化。新增或强化失败改为增点，脱落无候选改为回落。
     *
     * @param points 三项封底并完成本次上限处理的点数，突破变化原地写回
     * @param newLevel 突破后的等级，未突破传零
     */
    Map<String, Integer> draw(int[] points, int newLevel, RandomGenerator random) {
        double roll = random.nextDouble();
        var traits = new TreeMap<String, Integer>();
        for (var entry : inherited.entrySet()) {
            roll -= entry.getValue();
            if (roll < 0) {
                traits.putAll(entry.getKey());
                break;
            }
        }
        roll = random.nextDouble();
        double add = addChance(traits, newLevel);
        if (roll < add) {
            if (!locked && traits.size() < 2) {
                var chosen = target.drawTrait(random.nextInt(100));
                if (traits.putIfAbsent(chosen.id(), 1) == null) {
                    return traits;
                }
            }
        } else if (newLevel > 0 && roll < add + 0.15) {
            var candidates = new ArrayList<String>();
            traits.forEach((id, level) -> {
                var trait = Objects.requireNonNull(target.trait(id), "继承了目标物种未声明的特性。");
                if (level < trait.max()) {
                    candidates.add(id);
                }
            });
            if (!candidates.isEmpty()) {
                traits.merge(candidates.get(random.nextInt(candidates.size())), 1, Integer::sum);
                return traits;
            }
        } else if (newLevel > 0 && roll >= 1 - 3 * lossChance(newLevel)) {
            var removable = new ArrayList<>(traits.keySet());
            removable.removeAll(protectedIds);
            if (roll < 1 - 2 * lossChance(newLevel) && !removable.isEmpty()) {
                traits.remove(removable.get(random.nextInt(removable.size())));
            } else {
                for (int i = 0; i < points.length; i++) {
                    points[i] = Math.max(1, points[i] - 1);
                }
            }
            return traits;
        }
        if (newLevel > 0) {
            // 普通补正至多加四，新潜力至少开放五点，三项都还有空间。
            points[random.nextInt(points.length)]++;
        }
        return traits;
    }
}
