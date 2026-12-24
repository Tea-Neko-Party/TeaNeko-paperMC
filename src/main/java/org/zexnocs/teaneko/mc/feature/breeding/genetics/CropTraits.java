package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain.Cultivation;

import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.random.RandomGenerator;

/**
 * 一对亲本与一个目标物种的特性分布。先确定入槽组合，再为留下的同名特性抽取等级。
 * 同一个分布同时用于实抽和手册，查看不会推进随机源。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.3.2
 * @version MC-1.7.0
 */
final class CropTraits {
    private final CropSpecies target;
    private final CropInheritance inherited;
    private final boolean locked;
    private final double spirit;
    private final double extra;
    private final double setback;

    /** 只有本轮实际抽到的亲本能修正新增和回落。 */
    CropTraits(CropSpecies target, CropStrain a, CropStrain b) {
        this.target = target;
        locked = a.level("locked") + b.level("locked") != 0;
        spirit = 0.02 * Math.max(a.level("spirit"), b.level("spirit"));
        extra = a.species().equals(b.species()) ? 0.02 * Math.max(a.level("petals"), b.level("petals")) : 0;
        setback = Math.max(a.level("bold"), b.level("bold")) * 0.08;
        inherited = new CropInheritance(target, a, b);
    }

    /** 直属种保留原有合法组合，停用项不占子代的槽，也不保留旧记录。 */
    static CropStrain direct(CropSpecies species, CropStrain parent, RandomGenerator random) {
        var components = parent.components().without(CropStrain.HISTORY);
        if (parent.traits().size() < 2 && parent.level("locked") == 0
                && random.nextDouble() < 0.02 + 0.005 * parent.level("spirit")) {
            var trait = species.traits().draw(random);
            if (!species.traits().blocked(parent.traits(), trait.id())) {
                var updated = new TreeMap<>(parent.traits());
                updated.put(trait.id(), 1);
                components = components.with(CropStrain.TRAITS, new CropStrain.Traits(updated));
            }
        }
        return components == parent.components() ? parent : new CropStrain(parent.species(), components);
    }

    /** 结合各继承状态，折入突破新增、首破保底和脱落造成的外观变化。 */
    double specialChance(int newLevel) {
        double chance = 0;
        var rules = target.traits();
        for (var entry : inherited.outcomes.entrySet()) {
            var traits = entry.getKey();
            if (rules.special(traits)) {
                double loss = newLevel > 0 ? damageChance(newLevel) * inherited.appearanceLoss(traits) : 0;
                chance += entry.getValue() * (1 - loss);
            } else if (!locked && traits.size() < 2) {
                chance += entry.getValue() * addChance(traits, newLevel) * rules.specialChance(traits);
            }
        }
        return chance;
    }

    private double addChance(Map<String, Integer> traits, int newLevel) {
        if (newLevel == 0) {
            return 0.10 + spirit + extra;
        }
        return newLevel == 1 && traits.isEmpty() && !locked ? 1 : 0.25 + spirit;
    }

    /** 新潜力从一级至二十一级，受损由 5% 逐级升至 10%。预览与实抽共用。 */
    private static double damageChance(int newLevel) {
        return (5 + 0.25 * (newLevel - 1)) / 100;
    }

    /**
     * 成功突破只结算一次额外变化。新增或强化失败改为增点，受损无候选改为回落。
     *
     * @param points 普通微调后的点数。未突破时已经封顶，突破时按新上限结算额外变化并原地写回
     * @param newLevel 突破后的等级，未突破传零
     * @param random 本株的随机源
     * @return 本次遗传和额外变化完成后的特性及等级
     */
    Map<String, Integer> draw(int[] points, int newLevel, RandomGenerator random) {
        var highest = inherited.select(random);
        var traits = inherited.levels(highest, random);
        double roll = random.nextDouble();
        double add = addChance(traits, newLevel);
        if (roll < add) {
            if (!locked && traits.size() < 2) {
                var chosen = target.traits().draw(random);
                if (!target.traits().blocked(traits, chosen.id())) {
                    traits.put(chosen.id(), 1);
                    return traits;
                }
            }
        } else if (newLevel > 0 && roll < add + 0.15) {
            var candidates = new ArrayList<String>();
            traits.forEach((id, level) -> {
                var trait = Objects.requireNonNull(target.traits().get(id), "继承了目标物种未声明的特性。");
                // 继承时已经高过双亲的项本代不能再升级，降级项可以补回一级。
                if (level < trait.max() && level <= highest.get(id)) {
                    candidates.add(id);
                }
            });
            if (!candidates.isEmpty()) {
                traits.merge(candidates.get(random.nextInt(candidates.size())), 1, Integer::sum);
                return traits;
            }
        } else if (newLevel > 0) {
            // 回落每级增加 1.25 个百分点。冒进只从增点转给回落，不改变受损率。
            double setbackStart = 1 - (10 + 1.25 * (newLevel - 1)) / 100 - setback;
            if (roll >= setbackStart - damageChance(newLevel)) {
                if (roll < setbackStart && damageTrait(traits, random)) {
                    return traits;
                }
                int amount = magnitude(newLevel, false, random);
                for (int i = 0; i < points.length; i++) {
                    points[i] = Math.max(1, points[i] - amount);
                }
                return traits;
            }
        }
        if (newLevel > 0) {
            // 普通补正至多加四，新潜力至少开放五点，三项都还有空间。
            int axis = random.nextInt(points.length);
            int amount = magnitude(newLevel, true, random);
            points[axis] = Math.min(Cultivation.limit(newLevel), points[axis] + amount);
        }
        return traits;
    }

    /**
     * 在未受保护的项中等概率选一项，按继承后的实际等级判断脱落或降级。
     *
     * @param traits 已确定等级的子代特性，原地修改
     * @param random 本株的随机源
     * @return 有特性受损时为真，无可选项时由调用方改为三维回落
     */
    private boolean damageTrait(Map<String, Integer> traits, RandomGenerator random) {
        var removable = new ArrayList<>(traits.keySet());
        removable.removeAll(inherited.protectedIds);
        if (removable.isEmpty()) {
            return false;
        }
        String id = removable.get(random.nextInt(removable.size()));
        int level = traits.get(id);
        if (level == 1 || random.nextDouble() < CropInheritance.dropChance(level)) {
            traits.remove(id);
        } else {
            traits.put(id, level - 1);
        }
        return true;
    }

    /**
     * 以千分率和整级进度计算三道嵌套门槛。把分母统一为 1000 × 20³，保留最小的八百万分之一。
     * 同一张签从四点开始比较。回落时将签值乘三，等价于将增点的三道门槛均除以三。
     *
     * @param newLevel 突破后的潜力，从 1 级起算
     * @param gain 为真时给一项增点，否则三项共用本次回落幅度
     * @param random 本株的随机源
     * @return 截断前的变化幅度，范围为 1 至 4
     */
    private static int magnitude(int newLevel, boolean gain, RandomGenerator random) {
        int step = newLevel - 1;
        int span = Cultivation.MAX - 1;
        int draw = random.nextInt(1_000 * span * span * span);
        if (!gain) {
            draw *= 3;
        }
        if (draw < 3 * step * step * step) {
            return 4;
        }
        if (draw < 90 * step * step * span) {
            return 3;
        }
        return draw < 600 * step * span * span ? 2 : 1;
    }
}
