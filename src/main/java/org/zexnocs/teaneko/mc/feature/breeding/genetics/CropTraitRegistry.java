package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.bukkit.NamespacedKey;
import org.springframework.aop.support.AopUtils;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTrait;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTraitConflict;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTraitScope;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTraitSet;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTraitTarget;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 仅在装配时使用。先收齐所有作物族，再按目标类上的声明构建快照，不依赖 Spring 注入顺序。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
final class CropTraitRegistry {
    private final Map<NamespacedKey, CropSpecies> species;
    private final Map<String, Binding> bindings = new LinkedHashMap<>();
    private final Map<String, String> opposites = new HashMap<>();
    private final Map<String, String> conflictSources = new HashMap<>();
    private final Set<String> historical = new HashSet<>();
    private final Map<NamespacedKey, Map<String, Integer>> boosts = new HashMap<>();

    /** @throws IllegalArgumentException 重复定义、未知引用、错误阶位或重叠的互斥关系 */
    CropTraitRegistry(List<ICropFamily> families, Map<NamespacedKey, CropSpecies> species) {
        this.species = species;
        var sources = new ArrayList<Class<?>>();
        for (var family : families.stream().sorted(Comparator.comparing(value ->
                AopUtils.getTargetClass(value).getName())).toList()) {
            var source = AopUtils.getTargetClass(family);
            sources.add(source);
            for (var trait : family.traits()) {
                var previous = bindings.putIfAbsent(trait.id(), new Binding(trait, source.getName()));
                if (previous != null) {
                    throw new IllegalArgumentException("特性定义重复：" + trait.id() + "，来源 "
                            + previous.source() + " 和 " + source.getName());
                }
            }
        }
        for (var source : sources) {
            for (var scope : source.getAnnotationsByType(CropTraitScope.class)) {
                scope(source, scope);
            }
            for (var target : source.getAnnotationsByType(CropTraitTarget.class)) {
                var trait = require(source, target.trait()).trait();
                if (trait.bonus() == 0 || target.targets().length == 0) {
                    throw new IllegalArgumentException(source.getName() + " 的定向加成或目标为空：" + trait.id());
                }
                for (String id : target.targets()) {
                    boosts.computeIfAbsent(key(source, id), ignored -> new HashMap<>())
                            .put(trait.id(), trait.bonus());
                }
            }
            for (var conflict : source.getAnnotationsByType(CropTraitConflict.class)) {
                conflict(source, conflict);
            }
        }
    }

    private Binding require(Class<?> source, String id) {
        var binding = bindings.get(id);
        if (binding == null) {
            throw new IllegalArgumentException(source.getName() + " 引用了未登记的特性：" + id);
        }
        return binding;
    }

    private NamespacedKey key(Class<?> source, String id) {
        var key = NamespacedKey.fromString(id);
        if (key == null || !key.toString().equals(id) || !species.containsKey(key)) {
            throw new IllegalArgumentException(source.getName() + " 引用了未登记的完整物种标识：" + id);
        }
        return key;
    }

    /** 排除单独记录，汇总完所有附加声明以后才执行。 */
    private void scope(Class<?> source, CropTraitScope scope) {
        var binding = require(source, scope.trait());
        for (int tier : scope.tiers()) {
            if (tier < 0 || binding.trait().pool() != CropTrait.Pool.TIER) {
                throw new IllegalArgumentException(source.getName() + " 的特性不能按此阶位开放："
                        + scope.trait() + "，阶位 " + tier);
            }
            binding.tiers().add(tier);
        }
        for (String id : scope.include()) {
            binding.included().add(key(source, id));
        }
        for (String id : scope.exclude()) {
            binding.excluded().add(key(source, id));
        }
    }

    private void conflict(Class<?> source, CropTraitConflict conflict) {
        String[] ids = conflict.value();
        if (ids.length != 2 || ids[0].equals(ids[1])) {
            throw new IllegalArgumentException(source.getName() + " 的互斥声明必须指定两个不同特性。");
        }
        for (int i = 0; i < ids.length; i++) {
            String id = ids[i];
            require(source, id);
            String other = ids[1 - i];
            var previous = opposites.putIfAbsent(id, other);
            conflictSources.putIfAbsent(id, source.getName());
            if (previous != null && (!previous.equals(other) || historical.contains(id) != conflict.legacy())) {
                throw new IllegalArgumentException(source.getName() + " 和 " + conflictSources.get(id)
                        + " 的特性互斥关系重叠或历史标记不一致：" + id);
            }
            if (conflict.legacy()) {
                historical.add(id);
            }
        }
    }

    /** 只读副本保存已排除但确曾适用的项。单独声明排除不能伪造未知旧种。 */
    Map<NamespacedKey, CropSpecies> compile() {
        var tiers = new HashMap<Integer, Set<NamespacedKey>>();
        species.forEach((key, type) -> tiers.computeIfAbsent(type.tier(), ignored -> new HashSet<>()).add(key));
        tiers.replaceAll((tier, members) -> Set.copyOf(members));
        var result = new LinkedHashMap<NamespacedKey, CropSpecies>();
        species.forEach((key, type) -> {
            var known = new ArrayList<CropTrait>();
            var excluded = new HashSet<String>();
            for (var binding : bindings.values()) {
                var trait = binding.trait();
                boolean tier = binding.tiers().contains(type.tier());
                if (trait.pool() == CropTrait.Pool.TIER && binding.included().contains(key) && !tier) {
                    throw new IllegalArgumentException(binding.source() + " 的阶位特性不能跨阶授予："
                            + trait.id() + "，物种 " + key);
                }
                if (trait.pool() == CropTrait.Pool.COMMON || tier || binding.included().contains(key)) {
                    known.add(trait);
                    if (binding.excluded().contains(key)) {
                        excluded.add(trait.id());
                    }
                }
            }
            var rules = new CropTraitSet(known, excluded, opposites, historical,
                    boosts.getOrDefault(key, Map.of()), tiers.get(type.tier()));
            if (rules.enabled().stream().noneMatch(trait -> trait.pool() == CropTrait.Pool.COMMON)) {
                throw new IllegalArgumentException("物种没有可用的公共特性：" + key + "，已排除 " + excluded);
            }
            if (type.legacyTrait() != null && rules.saved(type.legacyTrait()) == null) {
                throw new IllegalArgumentException("物种未声明旧性状映射：" + key + "，特性 " + type.legacyTrait());
            }
            result.put(key, type.withTraits(rules));
        });
        return Collections.unmodifiableMap(result);
    }

    /**
     * 一项定义和全部来源声明的临时并集，不随装配结果发布。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private record Binding(CropTrait trait, String source, Set<Integer> tiers,
                           Set<NamespacedKey> included, Set<NamespacedKey> excluded) {
        Binding(CropTrait trait, String source) {
            this(trait, source, new HashSet<>(), new HashSet<>(), new HashSet<>());
        }
    }
}
