package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropGenes;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * 汇总作物声明，按植株而非物种枚举无序配对。预测与实际出苗共用同一组候选和概率。
 * 计算只依赖传入的邻格快照，跨区域不共享随机数状态。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.2.0
 */
@Component
public final class CropBreeding {
    private final Map<NamespacedKey, CropSpecies> species;
    private final Map<Material, CropStrain> starters;
    private final Map<Set<NamespacedKey>, CropCross> crosses;

    /**
     * @param families 所有作物家族
     * @throws IllegalArgumentException 物种、原版入口或配对重复，或遗传来源不完整
     */
    public CropBreeding(List<ICropFamily> families) {
        var types = new HashMap<NamespacedKey, CropSpecies>();
        var ordinary = new HashMap<Material, CropStrain>();
        for (var family : families) {
            for (var type : family.species()) {
                var initial = type.initial();
                if (types.putIfAbsent(initial.species(), type) != null) {
                    throw new IllegalArgumentException("作物标识重复：" + initial.species());
                }
                if (type.starter() != null && ordinary.putIfAbsent(type.starter(), initial) != null) {
                    throw new IllegalArgumentException("原版播种材料重复：" + type.starter());
                }
            }
        }
        species = Map.copyOf(types);
        starters = Map.copyOf(ordinary);
        var rules = new HashMap<Set<NamespacedKey>, CropCross>();
        for (var family : families) {
            for (var rule : family.crosses()) {
                var a = species(rule.first());
                var b = species(rule.second());
                if (!species(rule.child()).traits().keySet().equals(rule.inheritance().keySet())
                        || rule.inheritance().values().stream().anyMatch(source ->
                        !a.traits().containsKey(source.first()) || !b.traits().containsKey(source.second()))) {
                    throw new IllegalArgumentException("子代性状或亲本来源不完整：" + rule.child());
                }
                if (rules.putIfAbsent(Set.of(rule.first(), rule.second()), rule) != null) {
                    throw new IllegalArgumentException("作物配对重复：" + rule.first() + " × " + rule.second());
                }
            }
        }
        crosses = Map.copyOf(rules);
    }

    /**
     * @param key 作物与种苗共用的标识
     * @return 已登记的物种
     * @throws IllegalArgumentException 存档或声明引用了未知物种
     */
    public CropSpecies species(NamespacedKey key) {
        var type = species.get(key);
        if (type == null) {
            throw new IllegalArgumentException("未注册的作物：" + key);
        }
        return type;
    }

    /** @return 全部种苗身份，用于区分普通材料、其他特殊物品与可播种的品系 */
    public Set<NamespacedKey> seedKeys() {
        return species.keySet();
    }

    /**
     * @param material 不带插件身份的材料
     * @return 可直接播种的基础品系
     */
    public Optional<CropStrain> starter(Material material) {
        return Optional.ofNullable(starters.get(material));
    }

    /**
     * @param mature 当前成熟的邻格
     * @return 合并相同物种后的出苗和各位点联合概率，亲本不足时为空
     */
    public Map<NamespacedKey, CropForecast> forecast(List<CropParent> mature) {
        var pairs = pairs(mature);
        var probabilities = new LinkedHashMap<NamespacedKey, CropForecast>();
        double resistance = mature.stream().mapToInt(parent -> parent.strain().resistance()).average().orElse(0);
        for (var pair : pairs) {
            var a = pair.first().strain().genes();
            var b = pair.second().strain().genes();
            pair.outcomes().forEach((child, chance) -> {
                var form = species(child).form();
                int total = pair.traitSum(child, form.trait());
                var forecast = CropForecast.from(a, b, chance / pairs.size(), form, total, resistance);
                probabilities.merge(child, forecast, CropForecast::plus);
            });
        }
        return Map.copyOf(probabilities);
    }

    /** 交换亲本时仍按声明的第一、第二亲本取性状，避免方向影响结果。 */
    private List<Pair> pairs(List<CropParent> mature) {
        var slots = new HashSet<Integer>();
        var pairs = new ArrayList<Pair>();
        for (int i = 0; i < mature.size(); i++) {
            var a = mature.get(i);
            if (!slots.add(a.slot())) {
                throw new IllegalArgumentException("同一邻格不能重复充当亲本。");
            }
            for (int j = i + 1; j < mature.size(); j++) {
                var b = mature.get(j);
                var first = a.strain().species();
                var second = b.strain().species();
                var rule = first.equals(second) ? null : crosses.get(Set.of(first, second));
                if (rule == null) {
                    pairs.add(new Pair(a, b, null, 0));
                } else {
                    var left = rule.first().equals(first) ? a : b;
                    var right = left == a ? b : a;
                    double chance = rule.chance().applyAsDouble(
                            species(rule.first()).express(left.strain(), mature.size()),
                            species(rule.second()).express(right.strain(), mature.size()));
                    if (!Double.isFinite(chance) || chance < 0 || chance > 1) {
                        throw new IllegalArgumentException("物种出现概率超出范围：" + rule.child());
                    }
                    pairs.add(new Pair(left, right, rule, chance));
                }
            }
        }
        return pairs;
    }

    /**
     * 全体亲本贡献通用属性，只有等概率抽中的两株提供物种、四对基因与专属性状。
     *
     * @param mature 成熟邻株，至少两株
     * @param random 本次出苗使用的随机源
     * @return 不随周围环境再次变化的子代与出生记录
     * @throws IllegalArgumentException 亲本数量不足、位置重复或配对概率非法
     */
    public Offspring breed(List<CropParent> mature, RandomGenerator random) {
        var pairs = pairs(mature);
        if (pairs.isEmpty()) {
            throw new IllegalArgumentException("杂交至少需要两株成熟作物。");
        }
        var selected = pairs.get(random.nextInt(pairs.size()));
        var a = selected.first().strain();
        var b = selected.second().strain();
        var rule = selected.rule();
        NamespacedKey child;
        if (rule != null && random.nextDouble() < selected.chance()) {
            child = rule.child();
        } else {
            child = a.species().equals(b.species()) || random.nextBoolean() ? a.species() : b.species();
        }
        var genes = a.genes().combine(b.genes(), random);

        int growth = 0;
        int yieldSum = 0;
        int resistance = 0;
        for (var parent : mature) {
            growth += parent.strain().growth();
            yieldSum += parent.strain().yield();
            resistance += parent.strain().resistance();
        }
        int count = mature.size();
        double average = (double) resistance / count;
        var traits = new HashMap<String, Integer>();
        for (String trait : species(child).traits().keySet()) {
            traits.put(trait, round(selected.traitSum(child, trait), 2, random));
        }
        var baseline = new CropStrain(child, round(growth, count, random), round(yieldSum, count, random),
                round(resistance, count, random), traits, genes);
        var pedigree = new CropPedigree(selected.first(), selected.second(), (double) growth / count,
                (double) yieldSum / count, average, baseline);
        var changed = new HashMap<String, Integer>();
        var common = CropVariation.of(average, false);
        var special = CropVariation.of(average, genes.resistance() == CropGenes.Pair.RECESSIVE);
        baseline.traits().forEach((name, value) -> changed.put(name, special.apply(value, random)));
        var strain = new CropStrain(child, common.apply(baseline.growth(), random),
                common.apply(baseline.yield(), random), common.apply(baseline.resistance(), random), changed, genes);
        return new Offspring(strain, pedigree);
    }

    /** 用整数余数抽取进位，避免每代向下取整的偏差。 */
    private static int round(int total, int count, RandomGenerator random) {
        int remainder = total % count;
        return total / count + (remainder != 0 && random.nextInt(count) < remainder ? 1 : 0);
    }

    /**
     * 两个邻格的一次无序配对，未声明的异种平分概率。
     *
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.1.0
     * @version MC-1.1.0
     */
    private record Pair(CropParent first, CropParent second, @Nullable CropCross rule, double chance) {
        /** 没有概率质量的候选不会出现在物种选择页。 */
        Map<NamespacedKey, Double> outcomes() {
            var a = first.strain().species();
            var b = second.strain().species();
            if (a.equals(b)) {
                return Map.of(a, 1.0);
            }
            if (rule == null || chance == 0) {
                return Map.of(a, 0.5, b, 0.5);
            }
            if (chance == 1) {
                return Map.of(rule.child(), 1.0);
            }
            double share = (1 - chance) / 2;
            return Map.of(rule.child(), chance, a, share, b, share);
        }

        /** 统一以两份基础值表示，只有一方与子代同种时直接使用它的值，不把另一方视作零。 */
        int traitSum(NamespacedKey child, String trait) {
            var a = first.strain();
            var b = second.strain();
            if (rule != null && rule.child().equals(child)) {
                var sources = rule.inheritance().get(trait);
                return a.traits().get(sources.first()) + b.traits().get(sources.second());
            }
            if (a.species().equals(b.species())) {
                return a.traits().get(trait) + b.traits().get(trait);
            }
            return 2 * (child.equals(a.species()) ? a : b).traits().get(trait);
        }
    }

    /**
     * 一次出苗的最终品系和出生记录。
     *
     * @param strain 本次实际数值
     * @param pedigree 田间记录
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.1.0
     * @version MC-1.1.0
     */
    public record Offspring(CropStrain strain, CropPedigree pedigree) {
    }
}
