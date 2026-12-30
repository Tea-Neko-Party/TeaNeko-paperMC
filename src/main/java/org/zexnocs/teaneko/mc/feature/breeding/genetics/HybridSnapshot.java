package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropLineage;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTrait;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridConfig;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridReader;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.TreeMap;

/**
 * 单次授粉、预测或手册使用的规则代。只缓存静态血统、路线与有限取值的出苗率，不保存植株。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
public final class HybridSnapshot {
    private final long generation;
    private final Map<Set<NamespacedKey>, List<Route>> routes;
    private final Map<Set<NamespacedKey>, Map<Integer, Reference>> references;
    private final Map<NamespacedKey, List<Recommendation>> recommendations;
    private final Map<String, Set<Double>> directed;
    private final double[][] sprouts;
    private final double smallestRate;
    private final Map<Integer, Double> highShares;
    final HybridConfig config;
    final Registry registry;

    /** 验证已登记实物和静态表达式，所有索引成功建成后才允许对外发布。 */
    HybridSnapshot(Registry registry, HybridConfig config, long generation) {
        this.registry = registry;
        this.config = config;
        this.generation = generation;
        config.requireBindings(HybridFile.bundled());
        var source = new HashMap<>(registry.lineages());
        var targets = new HashMap<NamespacedKey, Target>();
        var enabled = new HashMap<String, Set<Double>>();
        for (var entry : registry.types().entrySet()) {
            var key = entry.getKey();
            var type = entry.getValue();
            var boosts = new TreeMap<String, Double>();
            type.traits().boosts().forEach((id, bonus) -> boosts.put(id, bonus / 100.0));
            double rate = type.mutationRate();
            String pool = config.rules().diversity() ? (type.tier() == 1 ? "first" : "upper") : null;
            if (registry.managed().contains(key)) {
                var row = config.species().get(key);
                if (row == null || row.tier() != type.tier() || !row.model().equals(type.form().normalModel())) {
                    throw new IllegalArgumentException(HybridConfig.RESOURCE + " $.species 实物登记不匹配：" + key);
                }
                rate = row.base();
                pool = row.pool();
                if (!registry.directed().containsAll(row.boosts().keySet())) {
                    throw new IllegalArgumentException(HybridConfig.RESOURCE + " $.species " + key
                            + ".boosts 只接受已声明的定向特性。");
                }
                boosts.putAll(row.boosts());
                var lineage = new CropLineage(components(row.target()), components(row.pollen()));
                if (source.putIfAbsent(key, lineage) != null) {
                    throw new IllegalArgumentException("作物血统重复：" + key);
                }
                // 只排除首次育出。已有品系仍可供粉、同种繁育或回到亲本。
                if (row.binding().firstRecipe() != null) {
                    continue;
                }
            }
            boosts.values().removeIf(bonus -> bonus == 0);
            boosts.forEach((id, bonus) -> enabled.computeIfAbsent(id, ignored -> new HashSet<>()).add(bonus));
            targets.put(key, new Target(rate, pool, Collections.unmodifiableMap(boosts)));
        }
        enabled.replaceAll((id, bonuses) -> Set.copyOf(bonuses));
        directed = Map.copyOf(enabled);
        var formula = config.rules().formula();
        sprouts = new double[CropStrain.Cultivation.MAX + 1][(registry.affinity() + 1) * 4];
        var rules = config.rules();
        var shares = new HashMap<Integer, Double>();
        if (rules.diversity()) {
            var tiers = registry.types().values().stream().map(CropSpecies::tier).distinct().toList();
            for (int left : tiers) {
                for (int right : tiers) {
                    shares.computeIfAbsent(Math.abs(left - right), formula::highShare);
                }
            }
        }
        highShares = Map.copyOf(shares);
        double minimum = 1;
        for (int level = 0; level < sprouts.length; level++) {
            for (int mask = 0; mask < sprouts[level].length; mask++) {
                boolean flowering = (mask & 1) != 0;
                double rate = formula.sprout(level, mask >>> 2, (mask & 2) != 0, flowering);
                if (rate > 0) {
                    if (rate * rules.firstShare() == 0 || rules.diversity()
                            && rules.shareCap() > 0 && rate * rules.shareCap() == 0) {
                        throw new IllegalArgumentException(HybridConfig.RESOURCE
                                + " $.rules.formula.r 潜力 " + level + " 的回亲概率或总限下溢。");
                    }
                    for (double share : highShares.values()) {
                        if (share > 0 && rate * share == 0) {
                            throw new IllegalArgumentException(HybridConfig.RESOURCE
                                    + " $.rules.formula.highShare 高阶亲本的每检回交概率下溢。");
                        }
                    }
                }
                double retain = formula.bloom(flowering);
                if (rate > 0 && retain > 0) {
                    minimum = Math.min(minimum, rate * retain);
                }
                sprouts[level][mask] = rate;
            }
        }
        smallestRate = minimum;
        var compiled = new HashMap<Set<NamespacedKey>, Map<Integer, Reference>>();
        routes = compile(source, targets, compiled);
        references = Map.copyOf(compiled);
        routes.values().forEach(this::validateWeights);
        recommendations = rankInitialPairs();
    }

    /** @return 本进程中单调增加的规则代次 */
    public long generation() {
        return generation;
    }

    /** @return 只读配置，状态与教程均从本次捕获的同一代读取 */
    public HybridConfig config() {
        return config;
    }

    /**
     * @param child 想首次育出的物种
     * @return 起始品系的静态路线，按每检概率降序，同率按完整亲本标识排序
     */
    public List<Recommendation> recommendations(NamespacedKey child) {
        return recommendations.getOrDefault(child, List.of());
    }

    /** @return 全部公开概率是否可由共享文件独立复现 */
    public boolean portable() {
        return registry.portable();
    }

    /** @return 注册的亲和特性最高等级 */
    public int maxAffinity() {
        return registry.affinity();
    }

    /**
     * 供图鉴按等级比较本代已经核验的出苗率。真实配对另按两株的生效特性确定输入。
     *
     * @param potential 较高潜力
     * @param affinity 已满足亲本条件的较高亲和等级
     * @param poor 是否少粉
     * @param bloom 是否繁花
     * @return 每次检测的出苗率
     */
    public double sprout(int potential, int affinity, boolean poor, boolean bloom) {
        return sprouts[potential][(affinity << 2) | (poor ? 2 : 0) | (bloom ? 1 : 0)];
    }

    /**
     * @param id 定向特性
     * @return 所有适用目标都相同的每级系数，无法由文件归纳时为空
     */
    public OptionalDouble directedFactor(String id) {
        var values = directed.get(id);
        if (registry.customChances() || values == null || values.size() != 1) {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(values.iterator().next());
    }

    /**
     * 异步编译候选，仅借用启动时冻结的登记。准备阶段不发布任何变更。
     *
     * @param bytes 固定路径下的一份完整输入
     * @return 同摘要返回本代，否则返回经完整核验的下一代
     * @throws IllegalArgumentException 输入不合法或与实物登记不相容
     */
    public HybridSnapshot prepare(byte[] bytes) {
        var next = HybridReader.updated(config, bytes);
        return next == config ? this : new HybridSnapshot(registry, next, generation + 1);
    }

    /** @return 是否存在当前定向特性的有效育出目标 */
    public boolean hasTraitTarget(String id) {
        return directed.containsKey(id);
    }

    /** 同阶异种才计入亲和，少粉和繁花由任意生效亲本提供一次。 */
    double sprout(CropStrain a, CropStrain b, boolean sameTier) {
        return sprouts[Math.max(a.potential(), b.potential())][sproutIndex(a, b, sameTier)];
    }

    private static int sproutIndex(CropStrain a, CropStrain b, boolean sameTier) {
        int affinity = sameTier && !a.species().equals(b.species()) ? Math.max(a.level("affinity"), b.level("affinity")) : 0;
        int poor = a.level("pollen_poor") + b.level("pollen_poor") > 0 ? 2 : 0;
        int bloom = a.level("bloom") + b.level("bloom") > 0 ? 1 : 0;
        return (affinity << 2) | poor | bloom;
    }

    /** 同种仍有两株实际亲本，只是配对索引中只有一个物种键。 */
    private static Set<NamespacedKey> pair(NamespacedKey a, NamespacedKey b) {
        return a.equals(b) ? Set.of(a) : Set.of(a, b);
    }

    List<Route> routes(NamespacedKey a, NamespacedKey b) {
        return routes.getOrDefault(pair(a, b), List.of());
    }

    /** 返回第一亲本的回亲份额。实际检测把跨阶高亲放在前面，保留极小的高亲概率。 */
    double parentShare(NamespacedKey a, NamespacedKey b) {
        var rules = config.rules();
        if (!rules.diversity()) {
            return rules.firstShare();
        }
        int left = registry.types().get(a).tier();
        int right = registry.types().get(b).tier();
        double high = highShares.get(Math.abs(left - right));
        return left >= right ? high : 1 - high;
    }

    private static Map<CropLineage.Component, Integer> components(Map<String, Integer> values) {
        var result = new EnumMap<CropLineage.Component, Integer>(CropLineage.Component.class);
        values.forEach((name, amount) -> result.put(CropLineage.Component.valueOf(name), amount));
        return result;
    }

    /** 预检和实际结算共用排序、加成和组限。调用方持有本次计算独占的候选列表。 */
    HybridAllocation.Distribution distribute(List<Candidate> candidates, CropStrain a, CropStrain b, double sprout) {
        // 固定索引已按完整目标 ID 升序排列，稳定排序保证同分层累加顺序一致。
        candidates.sort(Comparator.comparingDouble((Candidate c) -> c.match.score()).reversed());
        double best = candidates.getFirst().match.score();
        int leaders = 1;
        while (leaders < candidates.size() && candidates.get(leaders).match.score() == best) {
            leaders++;
        }
        var rules = config.rules();
        var formula = rules.formula();
        int mutationLevel = Math.max(a.level("mutable"), b.level("mutable"));
        double mutable = formula.extension() ? 0 : formula.mutable(mutationLevel, leaders);
        double bloom = formula.bloom(a.level("bloom") + b.level("bloom") > 0);
        // 纯配置路线已在装配时算完 F。动态路线仍需用同代的实际候选或固定参考。
        boolean dynamic = rules.diversity() && (registry.customChances()
                || candidates.stream().anyMatch(candidate -> candidate.route.fixed() == null));
        var reference = references.getOrDefault(pair(a.species(), b.species()), Map.of());
        var shares = dynamic ? factors(candidates, reference) : Map.<NamespacedKey, Double>of();
        var allocation = new HybridAllocation(sprout, rules, a.species().equals(b.species()));
        for (var candidate : candidates) {
            var match = candidate.match;
            double boost = 0;
            for (var effect : candidate.route.target().boosts().entrySet()) {
                int level = Math.max(a.level(effect.getKey()), b.level(effect.getKey()));
                boost += effect.getValue() * level;
            }
            double bonus = match.score() == best ? mutable : 0;
            var child = candidate.route.cross().child();
            double factor = dynamic ? shares.get(child) : match.factor();
            double weight = formula.weight(candidate.hybrid, match.base(), boost, bonus, factor);
            var pool = candidate.route.target().pool();
            allocation.add(child, pool, match.score(), weight, match.retain(), bloom);
            if (formula.extension() && !"intro".equals(pool)) {
                int tier = registry.types().get(child).tier();
                var row = reference.get(tier);
                if (row != null) {
                    allocation.reference(tier, row.total(), match.retain(), bloom);
                }
            }
        }
        return allocation.distribute(mutationLevel);
    }

    /** 保留旧版自动路线的亲本记录方向，额外 Java 路线的回调仍按声明方向执行。 */
    private Map<Set<NamespacedKey>, List<Route>> compile(Map<NamespacedKey, CropLineage> source,
                                                        Map<NamespacedKey, Target> targets,
                                                        Map<Set<NamespacedKey>, Map<Integer, Reference>> compiled) {
        var rules = config.rules();
        var index = new HashMap<Set<NamespacedKey>, List<Route>>();
        for (var cross : registry.extra()) {
            if (!targets.containsKey(cross.child())) {
                throw new IllegalArgumentException("首粒只能合成的物种不能作为扩展路线目标：" + cross.child());
            }
            register(index, cross, targets.get(cross.child()), null);
        }
        if (!registry.managed().isEmpty()) {
            for (var extra : config.extra()) {
                var cross = new CropCross(extra.first(), extra.second(), extra.child());
                var target = targets.get(extra.child());
                double rate = extra.base() == null ? target.base() : extra.base();
                double score = rules.diversity() ? Math.rint(extra.score() * 200) : extra.score();
                register(index, cross, target, match(cross, score, rate));
            }
        }
        var lineages = new HashMap<NamespacedKey, HybridLineage>();
        source.forEach((key, lineage) -> lineages.put(key, new HybridLineage(lineage, rules)));
        var parents = source.keySet().stream().sorted(Comparator.reverseOrder()).toList();
        for (int i = 0; i < parents.size(); i++) {
            var a = parents.get(i);
            for (int j = rules.diversity() ? i : i + 1; j < parents.size(); j++) {
                var b = parents.get(j);
                int left = registry.types().get(a).tier();
                int right = registry.types().get(b).tier();
                for (var child : parents) {
                    var target = targets.get(child);
                    if (target == null || child.equals(a) || child.equals(b)
                            || !rules.reachable(left, right, registry.types().get(child).tier())) {
                        continue;
                    }
                    double score = lineages.get(child).score(lineages.get(a), lineages.get(b));
                    if (rules.diversity() ? target.base() > 0 : score > rules.threshold()) {
                        var cross = new CropCross(a, b, child);
                        register(index, cross, target, match(cross, score, target.base()));
                    }
                }
            }
        }
        var vectors = new HashMap<Integer, List<Map<CropLineage.Component, Integer>>>();
        var expanded = new HashMap<Map<CropLineage.Component, Integer>, int[]>();
        rules.reference().forEach((tier, rows) -> {
            var raw = rows.stream().map(HybridSnapshot::components).toList();
            vectors.put(tier, raw);
            raw.forEach(row -> expanded.computeIfAbsent(row, key -> HybridLineage.expand(key, rules)));
        });
        index.replaceAll((pair, list) -> {
            var sorted = list.stream().filter(route -> {
                // 不可达的扩展不执行回调。未登记血统的额外亲本也必须受相同阶位约束。
                var cross = route.cross();
                return (rules.diversity() || !cross.first().equals(cross.second()))
                        && rules.reachable(registry.types().get(cross.first()).tier(),
                        registry.types().get(cross.second()).tier(), registry.types().get(cross.child()).tier());
            }).sorted(Comparator.comparing(r -> r.cross().child().asString())).toList();
            if (rules.diversity()) {
                var fixed = fixedCandidates(sorted);
                fixed.sort(Comparator.comparingDouble((Candidate c) -> c.match.score()).reversed());
                var reference = new HashMap<Integer, Reference>();
                if (!vectors.isEmpty() && !sorted.isEmpty()) {
                    var cross = sorted.getFirst().cross();
                    var left = lineages.get(cross.first());
                    var right = lineages.get(cross.second());
                    // 只有本阶存在合法目标才使用参考。亲本按物种去重，移除的是展开前恰好相等的一行。
                    for (var route : sorted) {
                        int tier = registry.types().get(route.cross().child()).tier();
                        if ("intro".equals(route.target().pool()) || reference.containsKey(tier)
                                || left == null || right == null || !vectors.containsKey(tier)
                                || route.fixed() != null && route.fixed().base() == 0) {
                            continue;
                        }
                        var rows = new ArrayList<>(vectors.get(tier));
                        for (var parent : pair) {
                            var target = targets.get(parent);
                            if (target != null && target.base() > 0 && !"intro".equals(target.pool())
                                    && registry.types().get(parent).tier() == tier) {
                                // 扩展声明可以显式填写零，比较时与省略该成分等价。
                                var demand = new EnumMap<>(source.get(parent).target());
                                demand.values().removeIf(value -> value == 0);
                                rows.remove(demand);
                            }
                        }
                        var scores = rows.stream().map(row -> HybridLineage.score(expanded.get(row), left, right))
                                .sorted(Comparator.reverseOrder()).mapToDouble(Double::doubleValue).toArray();
                        reference.put(tier, new Reference(scores, rules.formula().referenceTotal(tier, scores)));
                    }
                    compiled.put(pair, Map.copyOf(reference));
                }
                var shares = factors(fixed, reference);
                sorted = sorted.stream().map(route -> {
                    var match = route.fixed();
                    if (match == null || match.base() == 0) {
                        return route;
                    }
                    double factor = shares.get(route.cross().child());
                    return new Route(route.cross(), route.target(),
                            new Match(match.score(), match.base(), factor, match.retain()));
                }).toList();
            }
            return sorted;
        });
        index.values().removeIf(List::isEmpty);
        return Map.copyOf(index);
    }

    /**
     * 编译期复用田间分配器。起始种袋无特性，无需计算三维继承或潜力分布。
     * 依赖动态扩展回调的配对只在真实预测时计算，不在加载线程调用扩展。
     */
    private Map<NamespacedKey, List<Recommendation>> rankInitialPairs() {
        double rate = sprouts[0][0];
        if (registry.customChances() || rate == 0) {
            return Map.of();
        }
        var index = new HashMap<NamespacedKey, List<Recommendation>>();
        for (var options : routes.values()) {
            if (options.stream().anyMatch(route -> route.fixed() == null)) {
                continue;
            }
            var candidates = fixedCandidates(options);
            if (candidates.isEmpty()) {
                continue;
            }
            var pair = options.getFirst().cross();
            boolean forward = pair.first().asString().compareTo(pair.second().asString()) < 0;
            var first = forward ? pair.first() : pair.second();
            var second = forward ? pair.second() : pair.first();
            var a = registry.types().get(first).initial();
            var b = registry.types().get(second).initial();
            distribute(candidates, a, b, rate).targets().forEach((child, share) ->
                    index.computeIfAbsent(child, ignored -> new ArrayList<>())
                            .add(new Recommendation(first, second, share * rate)));
        }
        var order = Comparator.comparingDouble(Recommendation::perCheck).reversed()
                .thenComparing(row -> row.first().asString()).thenComparing(row -> row.second().asString());
        index.replaceAll((child, ranked) -> ranked.stream().sorted(order).toList());
        return Map.copyOf(index);
    }

    /** 入门独立。其余目标在各自阶内分配，普通一阶的探索余量不会影响高阶。 */
    private Map<NamespacedKey, Double> factors(List<Candidate> ranked, Map<Integer, Reference> reference) {
        var formula = config.rules().formula();
        var result = new HashMap<NamespacedKey, Double>();
        var tiers = new HashMap<Integer, List<Candidate>>();
        for (var candidate : ranked) {
            var child = candidate.route.cross().child();
            if ("intro".equals(candidate.route.target().pool())) {
                result.put(child, formula.introduction(candidate.match.score() / 20000.0));
            } else {
                int tier = registry.types().get(child).tier();
                if (formula.extension()) {
                    var row = reference.getOrDefault(tier, Reference.EMPTY);
                    result.put(child, formula.referenceShare(tier, candidate.match.score(), row.scores()));
                } else {
                    tiers.computeIfAbsent(tier, ignored -> new ArrayList<>()).add(candidate);
                }
            }
        }
        tiers.forEach((tier, group) -> {
            double[] scores = group.stream().mapToDouble(candidate -> candidate.match.score()).toArray();
            double[] shares = formula.shares(tier, scores);
            for (int i = 0; i < group.size(); i++) {
                result.put(group.get(i).route.cross().child(), shares[i]);
            }
        });
        return result;
    }

    private static void register(Map<Set<NamespacedKey>, List<Route>> index, CropCross cross, Target target,
                                 @Nullable Match fixed) {
        var list = index.computeIfAbsent(pair(cross.first(), cross.second()), ignored -> new ArrayList<>());
        if (list.stream().anyMatch(row -> row.cross().child().equals(cross.child()))) {
            throw new IllegalArgumentException(HybridConfig.RESOURCE + " $.relations 作物配对的目标重复："
                    + cross.first() + " × " + cross.second() + " → " + cross.child());
        }
        list.add(new Route(cross, target, fixed));
    }

    /** 固定路线在装配期计算一次，依赖实际品系的代码回调在结算期计算。 */
    @Nullable Match match(CropCross cross, double score, double base) {
        var rules = config.rules();
        if (!Double.isFinite(score) || score < 0 || score > (rules.diversity() ? 20000 : 100)
                || !Double.isFinite(base) || base < 0 || base > 1) {
            throw new IllegalArgumentException("配对吻合度或基础率超出范围：" + cross.child());
        }
        int left = registry.types().get(cross.first()).tier();
        int right = registry.types().get(cross.second()).tier();
        int tier = registry.types().get(cross.child()).tier();
        if (!rules.reachable(left, right, tier) || !rules.diversity() && score <= rules.threshold()) {
            return null;
        }
        var formula = rules.formula();
        if (rules.diversity()) {
            // 尚未看到本阶其余目标，此时只能计算阶位倍率。
            return new Match(score, base, 0, formula.tierMultiplier(left, right, tier));
        }
        int highest = Math.max(left, right);
        double factor = formula.fitness(score, rules.threshold());
        double retain = formula.retention(tier > highest && left != right, factor, Math.abs(left - right));
        return new Match(score, base, factor, retain);
    }

    /** 穷举每个固定目标实际可用的定向等级和易变等级。回调改变的 H 仍在执行时校验。 */
    private void validateWeights(List<Route> list) {
        var formula = config.rules().formula();
        var maxima = new HashMap<Double, Double>();
        double smallest = 1;
        double limit = 1;
        double best = 0;
        int leaders = 0;
        for (var route : list) {
            var fixed = route.fixed();
            if (fixed == null || fixed.base() == 0 || fixed.score() < best) {
                continue;
            }
            leaders = fixed.score() > best ? 1 : leaders + 1;
            best = fixed.score();
        }
        for (var route : list) {
            var fixed = route.fixed();
            if (fixed == null || fixed.base() == 0) {
                continue;
            }
            var a = registry.types().get(route.cross().first());
            var b = registry.types().get(route.cross().second());
            Set<Double> possible = Set.of(0.0);
            for (var effect : route.target().boosts().entrySet()) {
                var sums = new HashSet<Double>();
                int max = maxLevel(a, b, effect.getKey());
                for (double sum : possible) {
                    for (int i = 0; i <= max; i++) {
                        sums.add(sum + effect.getValue() * i);
                    }
                }
                possible = sums;
            }
            String pool = route.target().pool();
            if (pool != null) {
                double cap = config.rules().limits().getOrDefault(pool, 1.0);
                if (cap > 0) {
                    limit = Math.min(limit, cap);
                }
            }
            double peak = 0;
            int levels = formula.extension() ? 0 : maxLevel(a, b, "mutable");
            for (int i = 0; i <= levels; i++) {
                double bonus = fixed.score() == best ? formula.mutable(i, leaders) : 0;
                for (double boost : possible) {
                    if (!Double.isFinite(boost)) {
                        throw new IllegalArgumentException(HybridConfig.RESOURCE + " $.species.boosts 定向加成溢出。");
                    }
                    double weight;
                    try {
                        weight = formula.weight(fixed.base(), fixed.base(), boost, bonus, fixed.factor());
                    } catch (IllegalArgumentException failure) {
                        var cross = route.cross();
                        throw new IllegalArgumentException(failure.getMessage() + " 亲本 " + cross.first() + " × "
                                + cross.second() + "，目标 " + cross.child() + "。", failure);
                    }
                    double same = a == b ? config.rules().sameSpecies() : 1;
                    double demand = weight * fixed.retain() * same;
                    if (weight > 0 && fixed.retain() > 0 && same > 0) {
                        smallest = Math.min(smallest, demand);
                    }
                    peak = Math.max(peak, config.rules().diversity() ? demand : weight);
                }
            }
            maxima.merge(fixed.score(), peak, Double::sum);
        }
        if (maxima.isEmpty()) {
            return;
        }
        // 等比分配不存在逐层耗尽。按所有目标同时达到峰值估计缩放下界，极端输入才穷举真实组合。
        if (config.rules().diversity() || maxima.size() == 1) {
            double peak = 0;
            for (double maximum : maxima.values()) {
                peak += maximum;
            }
            double cap = config.rules().shareCap();
            if (peak == 0 && smallest > 0 || Double.isFinite(peak) && smallest * smallestRate * Math.min(1, limit / peak)
                    * (cap == 0 ? 1 : Math.min(1, cap / peak)) >= Double.MIN_NORMAL) {
                return;
            }
        }
        validateLayers(list);
    }

    /** 零率目标不参与最高分和易变平分，排序只修改本次计算的列表。 */
    private static List<Candidate> fixedCandidates(List<Route> routes) {
        var candidates = new ArrayList<Candidate>();
        for (var route : routes) {
            var fixed = route.fixed();
            if (fixed != null && fixed.base() > 0) {
                candidates.add(new Candidate(route, fixed, fixed.base()));
            }
        }
        return candidates;
    }

    /** 多层余额及极值不能从独立峰值推出。按两株能共同携带的等级回放真实分配。 */
    private void validateLayers(List<Route> routes) {
        var candidates = fixedCandidates(routes);
        var effects = new HashSet<>(Set.of("mutable", "bloom", "pollen_poor", "affinity"));
        candidates.forEach(candidate -> effects.addAll(candidate.route.target().boosts().keySet()));
        var pair = candidates.getFirst().route.cross();
        var a = registry.types().get(pair.first());
        var b = registry.types().get(pair.second());
        var right = profiles(b, effects);
        var seen = new HashSet<Map<String, Integer>>();
        for (var first : profiles(a, effects)) {
            for (var second : right) {
                var levels = new HashMap<>(first.traits());
                second.traits().forEach((id, level) -> levels.merge(id, level, Math::max));
                if (!seen.add(levels)) {
                    continue;
                }
                int index = sproutIndex(first, second, a.tier() == b.tier());
                var checked = new HashSet<Double>();
                for (int potential = 0; potential < sprouts.length; potential++) {
                    double rate = sprouts[potential][index];
                    if (rate == 0 || !checked.add(rate)) {
                        continue;
                    }
                    try {
                        distribute(candidates, first, second, rate);
                    } catch (IllegalArgumentException failure) {
                        throw new IllegalArgumentException(failure.getMessage() + " 亲本 " + pair.first() + " × "
                                + pair.second() + "，潜力 " + potential + "，出苗率 " + rate + "，特性 "
                                + first.traits() + "、" + second.traits() + "。", failure);
                    }
                }
            }
        }
    }

    /** 每株只带实际可用的两槽特性，互斥项不拼成虚假的溢出组合。 */
    private static List<CropStrain> profiles(CropSpecies species, Set<String> effects) {
        var combinations = new ArrayList<Map<String, Integer>>();
        combinations.add(Map.of());
        for (var trait : species.traits().enabled()) {
            String id = trait.id();
            if (!effects.contains(id)) {
                continue;
            }
            String opposite = species.traits().opposite(id);
            int previous = combinations.size();
            for (int i = 0; i < previous; i++) {
                var prior = combinations.get(i);
                if (prior.size() == 2 || opposite != null && prior.containsKey(opposite)) {
                    continue;
                }
                for (int level = 1; level <= trait.max(); level++) {
                    var next = new HashMap<>(prior);
                    next.put(id, level);
                    combinations.add(next);
                }
            }
        }
        var seed = species.initial();
        return combinations.stream().map(traits -> new CropStrain(seed.species(),
                seed.components().with(CropStrain.TRAITS, new CropStrain.Traits(traits)))).toList();
    }

    private static int maxLevel(CropSpecies a, CropSpecies b, String id) {
        var left = a.traits().get(id);
        var right = b.traits().get(id);
        return Math.max(left == null ? 0 : left.max(), right == null ? 0 : right.max());
    }

    /**
     * 只在装配阶段读取作物族和注册表。重载不触碰 Spring、物品注册器或活跃田块。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Registry(Map<NamespacedKey, CropSpecies> types, Set<NamespacedKey> managed,
                    Map<NamespacedKey, CropLineage> lineages, List<CropCross> extra, Set<String> directed,
                    int affinity, boolean customChances, boolean portable) {
        static Registry capture(List<ICropFamily> families, Map<NamespacedKey, CropSpecies> types,
                                Set<NamespacedKey> managed, boolean customChances) {
            if (!managed.isEmpty() && !managed.equals(HybridFile.bundled().species().keySet())) {
                throw new IllegalArgumentException(HybridConfig.RESOURCE + " $.species 与已登记实物不一致。");
            }
            var lineages = new HashMap<NamespacedKey, CropLineage>();
            var extra = new ArrayList<CropCross>();
            var directed = new HashSet<String>();
            int affinity = 0;
            for (var family : families) {
                for (CropTrait trait : family.traits()) {
                    if (trait.bonus() > 0) {
                        directed.add(trait.id());
                    }
                    if ("affinity".equals(trait.id())) {
                        affinity = trait.max();
                    }
                }
                for (var cross : family.crosses()) {
                    if (!types.keySet().containsAll(List.of(cross.first(), cross.second(), cross.child()))) {
                        throw new IllegalArgumentException("作物配对引用未知物种：" + cross.child());
                    }
                    extra.add(cross);
                }
                family.lineages().forEach((key, lineage) -> {
                    if (!types.containsKey(key) || lineage == null || lineages.putIfAbsent(key, lineage) != null) {
                        throw new IllegalArgumentException("作物血统为空、重复或未登记：" + key);
                    }
                });
            }
            boolean portable = !customChances && extra.isEmpty() && managed.equals(types.keySet())
                    && types.values().stream().noneMatch(type -> !type.traits().boosts().isEmpty());
            return new Registry(types, Set.copyOf(managed), Map.copyOf(lineages), List.copyOf(extra),
                    Set.copyOf(directed), affinity, customChances, portable);
        }
    }

    /**
     * 当前亲本对和阶位专用的降序参考分与未替换首项时的参考总倍率，编译后只读。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    private record Reference(double[] scores, double total) {
        private static final Reference EMPTY = new Reference(new double[0], 0);
    }

    /**
     * 目标的基础率、分配组和按稳定 ID 排列的定向系数。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Target(double base, @Nullable String pool, Map<String, Double> boosts) {
    }

    /**
     * 两株起始亲本每次检测育出指定新种的概率，包含未出苗的检测。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Recommendation(NamespacedKey first, NamespacedKey second, double perCheck) {
    }

    /**
     * 固定路线的份额与阶位倍率在装配时算好。score 在旧版为百分制，新版为未归一化的吻合分子。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.8.0
     * @version MC-1.9.0
     */
    record Match(double score, double base, double factor, double retain) {
    }

    /**
     * 同一个无序亲本对只有一个指向特定物种的声明，动态回调保留原方向。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Route(CropCross cross, Target target, @Nullable Match fixed) {
    }

    /**
     * 已执行亲本系统、等待分配易变的目标。固定路线预检时采用同一条记录，H 等于 B。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Candidate(Route route, Match match, double hybrid) {
    }
}
