package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropLineage;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

/**
 * 汇总作物声明，按植株而非物种枚举无序配对。预测与实际出苗共用同一组候选和概率。
 * 计算只依赖传入的邻格快照，跨区域不共享随机数状态。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
@Component
public final class CropBreeding {
    private final Map<NamespacedKey, CropSpecies> species;
    private final Map<Material, CropStrain> starters;
    private final Set<String> directedTraits;
    private final Map<Set<NamespacedKey>, List<CropCross>> crosses;
    private final CropSystems systems;

    /**
     * @param families 所有作物家族
     * @throws IllegalArgumentException 物种、原版入口、血统或配对重复，或声明引用未知物种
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
        species = new CropTraitRegistry(families, types).compile();
        directedTraits = species.values().stream().flatMap(type -> type.traits().boosts().keySet().stream())
                .collect(Collectors.toUnmodifiableSet());
        starters = Map.copyOf(ordinary);
        crosses = compileCrosses(families);
        systems = new CropSystems(families, species);
    }

    /**
     * 汇总各族后再匹配。自动配对按物种键降序固定亲本方向，保留原有小麦先于蒲公英的亲本记录。
     * 显式配对保留声明方向，两种来源共用同一套去重与排序规则。
     *
     * @param families 本次装配的作物族
     * @return 按无序亲本对索引、按目标键排序的只读配对
     * @throws IllegalArgumentException 声明引用未知物种，或血统、配对目标重复
     */
    private Map<Set<NamespacedKey>, List<CropCross>> compileCrosses(List<ICropFamily> families) {
        var lineages = new HashMap<NamespacedKey, CropLineage>();
        var declarations = new ArrayList<CropCross>();
        for (var family : families) {
            declarations.addAll(family.crosses());
            family.lineages().forEach((key, lineage) -> {
                species(key);
                if (lineage == null || lineages.putIfAbsent(key, lineage) != null) {
                    throw new IllegalArgumentException("作物血统为空或重复：" + key);
                }
            });
        }
        var parents = lineages.keySet().stream().sorted(Comparator.reverseOrder()).toList();
        for (int i = 0; i < parents.size(); i++) {
            var first = parents.get(i);
            for (int j = i + 1; j < parents.size(); j++) {
                var second = parents.get(j);
                int highest = Math.max(species(first).tier(), species(second).tier());
                for (var child : parents) {
                    int tier = species(child).tier();
                    if (child.equals(first) || child.equals(second) || tier == 0 || tier - highest > 1) {
                        continue;
                    }
                    double score = match(lineages.get(first), lineages.get(second), lineages.get(child));
                    if (score > 50) {
                        declarations.add(new CropCross(first, second, child, null, (a, b) -> score));
                    }
                }
            }
        }
        var rules = new HashMap<Set<NamespacedKey>, List<CropCross>>();
        for (var rule : declarations) {
            species(rule.first());
            species(rule.second());
            species(rule.child());
            var routes = rules.computeIfAbsent(Set.of(rule.first(), rule.second()), ignored -> new ArrayList<>());
            if (routes.stream().anyMatch(route -> route.child().equals(rule.child()))) {
                throw new IllegalArgumentException("作物配对的目标重复：" + rule.first() + " × " + rule.second()
                        + " → " + rule.child());
            }
            routes.add(rule);
        }
        rules.replaceAll((key, routes) -> routes.stream().sorted(Comparator.comparing(CropCross::child)).toList());
        return Map.copyOf(rules);
    }

    /**
     * 以半个百分点为单位累计两株供粉与目标的重合量，任一成分不足需求一半即淘汰。
     *
     * @param first 第一株亲本
     * @param second 第二株亲本
     * @param child 候选新物种
     * @return 未折算概率的吻合度，未通过门槛时为零
     */
    private static double match(CropLineage first, CropLineage second, CropLineage child) {
        int overlap = 0;
        for (var entry : child.target().entrySet()) {
            var component = entry.getKey();
            int combined = first.pollen().getOrDefault(component, 0) + second.pollen().getOrDefault(component, 0);
            int required = entry.getValue();
            if (combined < required) {
                return 0;
            }
            overlap += Math.min(combined, 2 * required);
        }
        return overlap / 2.0;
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
     * 定向加成由育出目标声明。携带特性的亲本自身不必是目标。
     *
     * @param trait 特性标识
     * @return 是否有已登记的目标可受这项特性加成
     */
    public boolean hasTraitTarget(String trait) {
        return directedTraits.contains(trait);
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
                var selection = new CropSelection(species(child), pair.left().active(), pair.right().active());
                selection.forecast(totals.computeIfAbsent(child, key -> new CropForecast.Builder()),
                        chance * pair.sprout());
            });
        }
        var result = new LinkedHashMap<NamespacedKey, CropForecast>();
        for (var entry : totals.entrySet()) {
            result.put(entry.getKey(), entry.getValue().finish(all, pairs.size()));
        }
        return Collections.unmodifiableMap(result);
    }

    /** 每株只过滤一次，原始快照留给亲本记录。不同目标按各自声明的方向计算。 */
    private List<Pair> pairs(List<CropParent> mature) {
        var slots = new HashSet<Integer>();
        var parents = new ArrayList<Parent>(mature.size());
        var pairs = new ArrayList<Pair>();
        for (var parent : mature) {
            if (!slots.add(parent.slot())) {
                throw new IllegalArgumentException("同一邻格不能重复充当亲本。");
            }
            var source = species(parent.strain().species());
            parents.add(new Parent(parent, source.traits().effective(parent.strain()), source.tier()));
        }
        for (int i = 0; i < parents.size(); i++) {
            var a = parents.get(i);
            for (int j = i + 1; j < parents.size(); j++) {
                var b = parents.get(j);
                var first = a.active().species();
                var second = b.active().species();
                List<CropCross> routes = first.equals(second) ? List.of()
                        : crosses.getOrDefault(Set.of(first, second), List.of());
                var left = routes.isEmpty() || routes.getFirst().first().equals(first) ? a : b;
                var right = left == a ? b : a;
                var odds = CropMutation.calculate(left.active(), right.active(), mature.size(), routes, species, systems);
                double sprout = CropPotential.sprout(left.active(), right.active(), a.tier() == b.tier());
                pairs.add(new Pair(left, right, odds, sprout));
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
        var a = selected.left().active();
        var b = selected.right().active();
        var type = species(selected.draw(random));
        var result = new CropSelection(type, a, b).draw(random);
        var pedigree = new CropPedigree(selected.left().original(), selected.right().original(),
                (a.growth() + b.growth()) / 2.0,
                (a.yield() + b.yield()) / 2.0, (a.resistance() + b.resistance()) / 2.0, result.baseline());
        var parents = new CropCross.Parents(a, b, mature.size(), random);
        return new Offspring(systems.inherit(result.child(), type.initial(), parents), pedigree, attempt);
    }

    /**
     * 单格亲本快照。出苗读取启用项，出生记录保留完整品系。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private record Parent(CropParent original, CropStrain active, int tier) {
    }

    /**
     * 每对亲本使用自己的出苗率和物种分布，未分配份额只进入回交。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.1.0
     * @version MC-1.7.0
     */
    private record Pair(Parent left, Parent right, CropMutation chances, double sprout) {
        /** 新物种共用一次抽取，未命中沿用原回交选择。 */
        NamespacedKey draw(RandomGenerator random) {
            var a = left.active().species();
            var b = right.active().species();
            if (a.equals(b)) {
                return a;
            }
            if (!chances.targets().isEmpty()) {
                double roll = random.nextDouble();
                for (var entry : chances.targets().entrySet()) {
                    roll -= entry.getValue();
                    if (roll < 0) {
                        return entry.getKey();
                    }
                }
            }
            boolean pickFirst = chances.first() == 0.5 ? random.nextBoolean() : random.nextDouble() < chances.first();
            return pickFirst ? a : b;
        }

        /** 预测直接读取实际配对分布，不再扫描或抽取。 */
        Map<NamespacedKey, Double> outcomes() {
            var a = left.active().species();
            var b = right.active().species();
            if (a.equals(b)) {
                return Map.of(a, 1.0);
            }
            var outcomes = new LinkedHashMap<>(chances.targets());
            double remaining = 1 - chances.targets().values().stream().mapToDouble(Double::doubleValue).sum();
            if (chances.first() > 0) {
                outcomes.put(a, remaining * chances.first());
            }
            if (chances.first() < 1) {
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
     * @version MC-1.7.0
     */
    public record Offspring(CropStrain strain, CropPedigree pedigree, long attempt) {
    }
}
