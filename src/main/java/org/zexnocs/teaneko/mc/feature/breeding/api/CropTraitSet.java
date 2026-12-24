package org.zexnocs.teaneko.mc.feature.breeding.api;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.random.RandomGenerator;

/**
 * 一个物种的只读特性表。旧种按历史名单验真，所有新结算只读取启用项。
 * 抽取先定池再按池内整数权重选一次，排除和非整百分比不引入取整误差。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
public final class CropTraitSet {
    private final Map<String, CropTrait> known;
    private final Map<String, CropTrait> active;
    private final Map<String, String> opposites;
    private final Set<String> historical;
    private final Map<String, Integer> boosts;
    private final Set<NamespacedKey> peers;
    private final Group common;
    private final Group plants;
    private final Group tiers;

    /**
     * @param known 本物种可读取的历史声明
     * @param excluded 只停用效果的标识
     * @param opposites 双向冲突映射
     * @param historical 曾允许共存的冲突项
     * @param boosts 以本物种为突变目标时各项的每级相对加成
     * @param peers 与本物种同阶的物种
     */
    public CropTraitSet(Collection<CropTrait> known, Set<String> excluded, Map<String, String> opposites,
                        Set<String> historical, Map<String, Integer> boosts, Set<NamespacedKey> peers) {
        var definitions = new LinkedHashMap<String, CropTrait>();
        known.forEach(trait -> definitions.put(trait.id(), trait));
        this.known = Map.copyOf(definitions);
        definitions.keySet().removeAll(excluded);
        active = Collections.unmodifiableMap(definitions);
        this.opposites = Map.copyOf(opposites);
        this.historical = Set.copyOf(historical);
        this.boosts = Map.copyOf(boosts);
        this.peers = Set.copyOf(peers);
        common = group(CropTrait.Pool.COMMON);
        plants = group(CropTrait.Pool.PLANT);
        tiers = group(CropTrait.Pool.TIER);
    }

    private Group group(CropTrait.Pool pool) {
        var choices = active.values().stream().filter(trait -> trait.pool() == pool).toList();
        return new Group(choices, choices.stream().mapToLong(CropTrait::weight).sum());
    }

    /** @return 适用项与稳定的手册顺序 */
    public Collection<CropTrait> enabled() {
        return active.values();
    }

    /** @return 可触发本物种特殊外观的全部特性 */
    public List<CropTrait> plants() {
        return plants.traits();
    }

    /** @return 启用的定义，未开放或已停用时为空 */
    public @Nullable CropTrait get(String id) {
        return active.get(id);
    }

    /** @return 含已停用项的原始定义，供读取旧种和显示等级 */
    public @Nullable CropTrait saved(String id) {
        return known.get(id);
    }

    /** @return 与指定特性在本物种中互斥的另一项 */
    public @Nullable String opposite(String id) {
        String other = opposites.get(id);
        return other != null && active.containsKey(other) ? other : null;
    }

    /** @return 本物种成为候选时，能增加其机会的定向特性与每级百分数 */
    public Map<String, Integer> boosts() {
        return boosts;
    }

    /** 检查原始两槽。明确曾可共存的组合允许取回，下一次杂交仍须竞争。 */
    void validate(Map<String, Integer> traits) {
        traits.forEach((id, value) -> {
            var trait = known.get(id);
            if (trait == null || value > trait.max()) {
                throw new IllegalArgumentException("特性或等级不适用于该物种：" + id);
            }
            String other = opposites.get(id);
            if (other != null && traits.containsKey(other) && !historical.contains(id)) {
                throw new IllegalArgumentException("存档包含不能共存的特性：" + id + "、" + other);
            }
        });
    }

    /**
     * 只在存在停用项时构造计算副本。原件留在物品、田块及亲本记录里。
     *
     * @param strain 已核验的原品系
     * @return 仅含启用特性的品系
     */
    public CropStrain effective(CropStrain strain) {
        if (active.keySet().containsAll(strain.traits().keySet())) {
            return strain;
        }
        validate(strain.traits());
        var filtered = new TreeMap<>(strain.traits());
        filtered.keySet().retainAll(active.keySet());
        return new CropStrain(strain.species(),
                strain.components().with(CropStrain.TRAITS, new CropStrain.Traits(filtered)));
    }

    /** @return 来源已过滤后，该项可向目标物种传递的等级 */
    public int inheritedLevel(CropTrait trait, CropStrain source, NamespacedKey target) {
        boolean allowed = switch (trait.pool()) {
            case COMMON -> true;
            case PLANT -> target.equals(source.species());
            case TIER -> peers.contains(source.species());
        };
        return allowed ? source.level(trait.id()) : 0;
    }

    /** @return 已有项和相反项均算重复，不能替换或重抽 */
    public boolean blocked(Map<String, Integer> traits, String id) {
        String other = opposites.get(id);
        return traits.containsKey(id) || other != null && traits.containsKey(other);
    }

    /** @return 当前特性是否触发特殊形态 */
    public boolean special(Map<String, Integer> traits) {
        return plants.traits().stream().anyMatch(trait -> traits.containsKey(trait.id()));
    }

    /** @return 一次新增能取得任一未冲突植物专属的概率 */
    public double specialChance(Map<String, Integer> traits) {
        if (plants.weight() == 0) {
            return 0;
        }
        long allowed = plants.traits().stream().filter(trait -> !blocked(traits, trait.id()))
                .mapToLong(CropTrait::weight).sum();
        return (tiers.weight() == 0 ? 0.40 : 0.35) * allowed / plants.weight();
    }

    /** @return 一次候选抽取，植物池为空时其份额回到公共池 */
    public CropTrait draw(RandomGenerator random) {
        int roll = random.nextInt(100);
        if (roll >= 95 && tiers.weight() != 0) {
            return tiers.draw(random);
        }
        if (roll >= 60 && plants.weight() != 0) {
            return plants.draw(random);
        }
        return common.draw(random);
    }

    /**
     * 保存一个池内原始权重之和，无须在高频抽取时重建分布。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private record Group(List<CropTrait> traits, long weight) {
        CropTrait draw(RandomGenerator random) {
            if (traits.size() == 1) {
                return traits.getFirst();
            }
            long roll = random.nextLong(weight);
            for (var trait : traits) {
                roll -= trait.weight();
                if (roll < 0) {
                    return trait;
                }
            }
            throw new IllegalStateException("特性池权重与声明不一致。");
        }
    }
}
