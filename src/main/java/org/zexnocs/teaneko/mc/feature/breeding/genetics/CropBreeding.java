package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.execution.FoliaChangeListeners;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridConfig;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.random.RandomGenerator;

/**
 * 汇总作物声明，按植株而非物种枚举无序配对。预测与实际出苗共用同一组候选和概率。
 * 计算只依赖传入的邻格快照，跨区域不共享随机数状态。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.1.0
 * @version MC-1.14.0
 */
@Component
public final class CropBreeding implements AutoCloseable {
    private final Map<NamespacedKey, CropSpecies> species;
    private final Map<Material, CropStrain> starters;
    private final CropSystems systems;
    private final AtomicReference<HybridSnapshot> active;
    private final FoliaChangeListeners<Boolean> changes = new FoliaChangeListeners<>();
    private boolean closed;

    /**
     * 独立装配或构建验证只使用包内基线，不读写服务器目录。
     *
     * @param families 所有作物家族
     * @throws IllegalArgumentException 物种、原版入口、血统或配对重复，或声明引用未知物种
     */
    public CropBreeding(List<ICropFamily> families) {
        this(families, HybridFile.bundled());
    }

    /** 插件的冷启动入口。已有配置不合法时终止装配，禁止静默改用包内数值。 */
    @Autowired
    CropBreeding(List<ICropFamily> families, @Value("${teaneko.mc.data-directory}") String directory) throws IOException {
        this(families, HybridFile.install(Path.of(directory).resolve(HybridConfig.RESOURCE)));
    }

    private CropBreeding(List<ICropFamily> families, HybridConfig config) {
        var types = new LinkedHashMap<NamespacedKey, CropSpecies>();
        var ordinary = new HashMap<Material, CropStrain>();
        var managed = new HashSet<NamespacedKey>();
        for (var family : families) {
            boolean configured = family.usesHybridRules();
            for (var type : family.species()) {
                var initial = type.initial();
                if (types.putIfAbsent(initial.species(), type) != null) {
                    throw new IllegalArgumentException("作物标识重复：" + initial.species());
                }
                if (type.starter() != null && ordinary.putIfAbsent(type.starter(), initial) != null) {
                    throw new IllegalArgumentException("原版播种材料重复：" + type.starter());
                }
                if (configured) {
                    managed.add(initial.species());
                }
            }
        }
        species = new CropTraitRegistry(families, types).compile();
        starters = Map.copyOf(ordinary);
        systems = new CropSystems(families, species);
        var registry = HybridSnapshot.Registry.capture(families, species, managed, systems.hasChanceSystems());
        active = new AtomicReference<>(new HybridSnapshot(registry, config, 1));
    }

    /** @return 本次操作固定的规则，离线补算各段共用同一个对象 */
    public HybridSnapshot snapshot() {
        return active.get();
    }

    /** @param signal 发布成功后使已有预测失效的信号
     * @return 本次会话的订阅句柄
     */
    public AutoCloseable watchRules(Runnable signal) {
        return changes.watch(Boolean.TRUE, signal);
    }

    /**
     * 仅供全局执行域发布异步校验好的整代规则，不允许跨装配实例或跳代替换。
     *
     * @param before 发起重载时的规则
     * @param after 本次编译结果
     * @throws IllegalStateException 当前规则已经改变
     */
    public synchronized void publish(HybridSnapshot before, HybridSnapshot after) {
        if (closed) {
            throw new IllegalStateException("育种规则发布已结束。");
        }
        if (before.registry != after.registry || after.generation() != before.generation() + 1
                || !active.compareAndSet(before, after)) {
            throw new IllegalStateException("育种规则代次已改变，本次结果未应用。");
        }
        changes.changedAll();
    }

    /** 停止发送失效信号，已捕获的规则仍可完成本次计算。 */
    @Override
    public synchronized void close() {
        closed = true;
        changes.close();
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
        return snapshot().hasTraitTarget(trait);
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
        return forecast(mature, snapshot());
    }

    /** @param mature 当前成熟邻株
     * @param snapshot 一起用于当前界面或手册的规则
     * @return 与实际抽签共用的可达结果
     */
    public Map<NamespacedKey, CropForecast> forecast(List<CropParent> mature, HybridSnapshot snapshot) {
        var pairs = pairs(mature, snapshot);
        var totals = new LinkedHashMap<NamespacedKey, CropForecast.Builder>();
        double all = 0;
        for (var pair : pairs) {
            if (pair.sprout() == 0) {
                continue;
            }
            all += pair.sprout();
            var formula = snapshot.config.rules().formula();
            int level = Math.max(pair.left().active().level("mutable"), pair.right().active().level("mutable"));
            double limit = formula.extension() ? formula.mutable(level, 1) : 0;
            pair.outcomes().forEach((child, chance) -> {
                double weight = chance * pair.sprout();
                if (weight > 0) {
                    var selection = new CropSelection(species(child), pair.left().active(), pair.right().active());
                    var result = totals.computeIfAbsent(child, key -> new CropForecast.Builder());
                    selection.forecast(result, weight);
                    if (formula.extension() && pair.chances().targets().containsKey(child)) {
                        double plain = pair.chances().ordinary().get(child);
                        result.addMutation(plain * pair.sprout(), weight, level, limit);
                    }
                }
            });
        }
        var result = new LinkedHashMap<NamespacedKey, CropForecast>();
        for (var entry : totals.entrySet()) {
            result.put(entry.getKey(), entry.getValue().finish(all, pairs.size()));
        }
        return Collections.unmodifiableMap(result);
    }

    /** 每株只过滤一次，原始快照留给亲本记录。不同目标按各自声明的方向计算。 */
    private List<Pair> pairs(List<CropParent> mature, HybridSnapshot snapshot) {
        var slots = new HashSet<Integer>();
        var parents = new ArrayList<Parent>(mature.size());
        var pairs = new ArrayList<Pair>();
        if (mature.size() == 2) {
            CropPedigree.validateParents(mature.getFirst(), mature.getLast());
        }
        for (var parent : mature) {
            if (parent.fieldId() != null && mature.size() != 2) {
                throw new IllegalArgumentException("隔畦借粉仅允许指定的一对亲本。");
            }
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
                var routes = snapshot.routes(first, second);
                // 跨阶时直接抽取较小的高亲份额，不能用 1 减去几乎为 1 的低亲份额倒推。
                boolean firstOnLeft = snapshot.config.rules().diversity() && a.tier() != b.tier()
                        ? a.tier() > b.tier() : routes.isEmpty() || routes.getFirst().cross().first().equals(first);
                var left = firstOnLeft ? a : b;
                var right = firstOnLeft ? b : a;
                double sprout = snapshot.sprout(left.active(), right.active(), a.tier() == b.tier());
                var odds = CropMutation.calculate(left.active(), right.active(), mature.size(), snapshot, systems, sprout);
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
        return detect(mature, attempts, random, snapshot());
    }

    /** @param mature 恒定时段的邻株
     * @param attempts 时段内经过的检测次数
     * @param random 本次补算使用的随机源
     * @param snapshot 田间结算开始时一次捕获的规则
     * @return 首次成功的子代或未出苗
     */
    public @Nullable Offspring detect(List<CropParent> mature, long attempts, RandomGenerator random,
                                      HybridSnapshot snapshot) {
        var pairs = pairs(mature, snapshot);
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
            if (total == 0) {
                return null;
            }
            double rate = total / pairs.size();
            if (rate < 1) {
                double misses = Math.log1p(-random.nextDouble()) / Math.log1p(-rate);
                if (misses >= attempts) {
                    return null;
                }
                attempt += (long) misses;
            }
            double roll = random.nextDouble() * total;
            selected = pairs.getFirst();
            for (var pair : pairs) {
                if (pair.sprout() == 0) {
                    continue;
                }
                selected = pair;
                roll -= pair.sprout();
                if (roll < 0) {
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
     * @date 2026/12/26
     * @since MC-1.6.0
     * @version MC-1.8.0
     */
    private record Parent(CropParent original, CropStrain active, int tier) {
    }

    /**
     * 每对亲本使用自己的出苗率和物种分布，未分配份额只进入回交。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.1.0
     * @version MC-1.9.0
     */
    private record Pair(Parent left, Parent right, CropMutation chances, double sprout) {
        /** 新物种共用一次抽取，未命中沿用原回交选择。 */
        NamespacedKey draw(RandomGenerator random) {
            var a = left.active().species();
            var b = right.active().species();
            if (!chances.targets().isEmpty()) {
                double roll = random.nextDouble();
                for (var entry : chances.targets().entrySet()) {
                    roll -= entry.getValue();
                    if (roll < 0) {
                        return entry.getKey();
                    }
                }
            }
            if (a.equals(b)) {
                return a;
            }
            boolean pickFirst = chances.first() == 0.5 ? random.nextBoolean() : random.nextDouble() < chances.first();
            return pickFirst ? a : b;
        }

        /** 预测直接读取实际配对分布，不再扫描或抽取。 */
        Map<NamespacedKey, Double> outcomes() {
            var a = left.active().species();
            var b = right.active().species();
            var outcomes = new LinkedHashMap<>(chances.targets());
            double allocated = 0;
            for (double value : chances.targets().values()) {
                allocated += value;
            }
            double remaining = 1 - allocated;
            if (a.equals(b)) {
                if (remaining > 0) {
                    outcomes.put(a, remaining);
                }
            } else {
                double first = remaining * chances.first();
                if (first > 0) {
                    outcomes.put(a, first);
                }
                if (remaining > first) {
                    outcomes.put(b, remaining - first);
                }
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
     * @version MC-1.8.0
     */
    public record Offspring(CropStrain strain, CropPedigree pedigree, long attempt) {
    }
}
