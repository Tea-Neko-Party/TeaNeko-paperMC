package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;

import java.util.ArrayList;
import java.util.Collections;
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
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.6.0
 */
@Component
public final class CropBreeding {
    private final Map<NamespacedKey, CropSpecies> species;
    private final Map<Material, CropStrain> starters;
    private final Map<Set<NamespacedKey>, CropCross> crosses;
    private final CropSystems systems;

    /**
     * @param families 所有作物家族
     * @throws IllegalArgumentException 物种、原版入口或配对重复，或配对引用未知物种
     */
    public CropBreeding(List<ICropFamily> families) {
        var types = new LinkedHashMap<NamespacedKey, CropSpecies>();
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
        species = Collections.unmodifiableMap(types);
        starters = Map.copyOf(ordinary);
        var rules = new HashMap<Set<NamespacedKey>, CropCross>();
        for (var family : families) {
            for (var rule : family.crosses()) {
                species(rule.first());
                species(rule.second());
                species(rule.child());
                if (rules.putIfAbsent(Set.of(rule.first(), rule.second()), rule) != null) {
                    throw new IllegalArgumentException("作物配对重复：" + rule.first() + " × " + rule.second());
                }
            }
        }
        crosses = Map.copyOf(rules);
        systems = new CropSystems(families, species);
    }

    /** @return 与本物种表一起完成校验的组件和系统 */
    public CropSystems systems() {
        return systems;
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

    /** @return 按物种声明顺序排列的种苗身份，用于区分普通材料、其他特殊物品与可播种的品系 */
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
     * 每一对先按出苗率加权，再按物种条件合并各个起始等级的分支。
     *
     * @param mature 当前成熟的邻格
     * @return 只有确实能出现的物种参与预览，亲本不足时为空
     */
    public Map<NamespacedKey, CropForecast> forecast(List<CropParent> mature) {
        var pairs = pairs(mature);
        var totals = new LinkedHashMap<NamespacedKey, CropForecast.Builder>();
        double all = 0;
        for (var pair : pairs) {
            all += pair.sprout();
            pair.outcomes().forEach((child, chance) -> {
                var selection = new CropSelection(species(child), pair.first().strain(), pair.second().strain());
                selection.forecast(totals.computeIfAbsent(child, key -> new CropForecast.Builder()),
                        chance * pair.sprout());
            });
        }
        var result = new LinkedHashMap<NamespacedKey, CropForecast>();
        for (var entry : totals.entrySet()) {
            result.put(entry.getKey(), entry.getValue().finish(all, pairs.size()));
        }
        return Map.copyOf(result);
    }

    /** 先固定声明顺序，再应用物种与附加系统的概率，锁变最后否决突变。 */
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
                var left = rule == null || rule.first().equals(first) ? a : b;
                var right = left == a ? b : a;
                var x = left.strain();
                var y = right.strain();
                double chance = rule == null ? 0 : rule.chance().applyAsDouble(x, y);
                var odds = systems.chances(x, y, rule == null ? null : rule.child(), mature.size(), chance);
                if (rule != null) {
                    double bonus = 0.02 * Math.max(x.level("mutable"), y.level("mutable"));
                    boolean locked = x.level("locked") + y.level("locked") > 0;
                    odds = new CropCross.Chances(locked ? 0 : Math.min(1, odds.hybrid() + bonus), odds.first());
                }
                double sprout = CropPotential.sprout(Math.max(x.potential(), y.potential()));
                pairs.add(new Pair(left, right, rule, odds, sprout));
            }
        }
        return pairs;
    }

    /**
     * 结算亲本不变的一段检测，仅生成最早成功的那一株。单次先等概率选对再判出苗。
     * 离田时用等价的几何分布跳过连续失败，并按成功权重选对，耗时不随离田时长增加。
     *
     * @param mature 每次检测时相同的成熟邻株
     * @param attempts 已经过的完整检测次数
     * @param random 本次结算随机源
     * @return 首株及其检测序号，整段未出苗时为空
     */
    public @Nullable Offspring detect(List<CropParent> mature, long attempts, RandomGenerator random) {
        var pairs = pairs(mature);
        if (pairs.isEmpty() || attempts < 1) {
            throw new IllegalArgumentException("检测需要至少两株成熟亲本与一次完整等待。");
        }
        long attempt = 1;
        Pair selected;
        if (attempts == 1) {
            selected = pairs.get(random.nextInt(pairs.size()));
            if (random.nextDouble() >= selected.sprout()) {
                return null;
            }
        } else {
            double total = pairs.stream().mapToDouble(Pair::sprout).sum();
            attempt += (long) (Math.log1p(-random.nextDouble()) / Math.log1p(-total / pairs.size()));
            if (attempt > attempts) {
                return null;
            }
            double roll = random.nextDouble() * total;
            selected = pairs.getLast();
            for (var pair : pairs) {
                roll -= pair.sprout();
                if (roll < 0) {
                    selected = pair;
                    break;
                }
            }
        }
        var a = selected.first().strain();
        var b = selected.second().strain();
        var type = species(selected.draw(random));
        var result = new CropSelection(type, a, b).draw(random);
        var pedigree = new CropPedigree(selected.first(), selected.second(), (a.growth() + b.growth()) / 2.0,
                (a.yield() + b.yield()) / 2.0, (a.resistance() + b.resistance()) / 2.0, result.baseline());
        var parents = new CropCross.Parents(a, b, mature.size(), random);
        return new Offspring(systems.inherit(result.child(), type.initial(), parents), pedigree, attempt);
    }

    /**
     * 按声明顺序排列的候选亲本，附带本次出苗及回交权重。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.1.0
     * @version MC-1.6.0
     */
    private record Pair(CropParent first, CropParent second, @Nullable CropCross rule, CropCross.Chances chances,
                        double sprout) {
        NamespacedKey draw(RandomGenerator random) {
            var a = first.strain().species();
            var b = second.strain().species();
            if (a.equals(b)) {
                return a;
            }
            if (rule != null && random.nextDouble() < chances.hybrid()) {
                return rule.child();
            }
            boolean pickFirst = chances.first() == 0.5 ? random.nextBoolean() : random.nextDouble() < chances.first();
            return pickFirst ? a : b;
        }

        /** 没有概率质量的候选不会出现在物种选择页。 */
        Map<NamespacedKey, Double> outcomes() {
            var a = first.strain().species();
            var b = second.strain().species();
            if (a.equals(b)) {
                return Map.of(a, 1.0);
            }
            var outcomes = new LinkedHashMap<NamespacedKey, Double>();
            if (rule != null && chances.hybrid() > 0) {
                outcomes.put(rule.child(), chances.hybrid());
            }
            double remaining = 1 - chances.hybrid();
            if (remaining > 0 && chances.first() > 0) {
                outcomes.put(a, remaining * chances.first());
            }
            if (remaining > 0 && chances.first() < 1) {
                outcomes.put(b, remaining * (1 - chances.first()));
            }
            return outcomes;
        }
    }

    /**
     * 成功出苗时固定的品系和出生记录。
     *
     * @param attempt 在当前恒定亲本时段内从一开始计算的检测序号
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.1.0
     * @version MC-1.6.0
     */
    public record Offspring(CropStrain strain, CropPedigree pedigree, long attempt) {
    }
}
