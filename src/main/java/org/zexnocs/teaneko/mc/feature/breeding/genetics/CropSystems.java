package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.esc.EscComponent;
import org.zexnocs.teaneko.core.esc.EscPipeline;
import org.zexnocs.teaneko.core.esc.EscSystem;
import org.zexnocs.teaneko.core.esc.IEscEntity;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropAttribute;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropPlant;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * 从本次加载的作物族装配附加属性、配对概率、自然遗传与直属繁育。所有区域共享只读声明。
 * 只有真正出苗和收获时才将随机源交给系统。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.3.2
 * @version MC-1.8.0
 */
public final class CropSystems {
    private final Map<NamespacedKey, CropSpecies> species;
    private final Map<String, CropAttribute<?>> attributes;
    private final EscPipeline<CropStrain, CropCross.Partner, CropCross.Chances> chances;
    private final EscPipeline<CropStrain, CropCross.Parents, CropStrain> inheritance;
    private final EscPipeline<ICropPlant, ICropPlant.Seed, CropStrain> seeds;

    /** 收齐全部物种后校验跨作物族的引用，未注册的属性不能进入初始品系或系统声明。 */
    CropSystems(List<ICropFamily> families, Map<NamespacedKey, CropSpecies> species) {
        this.species = species;
        var declarations = new HashMap<String, CropAttribute<?>>();
        for (var family : families) {
            for (var key : family.attributes()) {
                if (key.id().equals(CropStrain.HISTORY.id()) || key.id().equals("teaneko:crop/genes")
                        || CropStrain.BASE.stream().anyMatch(base -> base.id().equals(key.id()))
                        || declarations.putIfAbsent(key.id(), key) != null) {
                    throw new IllegalArgumentException("作物组件标识重复：" + key.id());
                }
                if (!species.keySet().containsAll(key.species())) {
                    throw new IllegalArgumentException("附加属性引用了未知物种：" + key.id());
                }
            }
        }
        attributes = Map.copyOf(declarations);
        species.values().forEach(this::validateSpecies);
        chances = compile(families, ICropFamily::chanceSystems);
        inheritance = compile(families, ICropFamily::inheritanceSystems);
        seeds = compile(families, ICropFamily::seedSystems);
    }

    /** 初始品系必须能存档，收种和花粉系统的可选依赖也必须适用于当前物种。 */
    private void validateSpecies(CropSpecies type) {
        var initial = type.initial();
        for (var attribute : initial.attributes()) {
            checkDeclaration(attribute);
            attribute.encode(initial.components());
        }
        for (var function : List.of(type.bonusSeedPercent(), type.pollenSeconds())) {
            if (!(function instanceof CropSpecies.Effect effect)) {
                continue;
            }
            for (var key : effect.systems().dependencies()) {
                checkDeclaration(key);
                if (key instanceof CropAttribute<?> attribute && !attribute.appliesTo(initial.species())) {
                    throw new IllegalArgumentException("物种 " + initial.species() + " 无法使用属性：" + key.id());
                }
            }
        }
    }

    /** 多个扩展可以贡献同一事件的系统，但不能使用不同的声明读取同一属性。 */
    private <E extends IEscEntity<?>, C, R> EscPipeline<E, C, R> compile(
            List<ICropFamily> families, Function<ICropFamily, Collection<EscSystem<E, C, R>>> selector) {
        var systems = families.stream().flatMap(family -> selector.apply(family).stream()).toList();
        var pipeline = new EscPipeline<>(systems);
        pipeline.dependencies().forEach(this::checkDeclaration);
        return pipeline;
    }

    private void checkDeclaration(EscComponent<?> key) {
        if (!CropStrain.BASE.contains(key) && attributes.get(key.id()) != key) {
            throw new IllegalArgumentException("作物组件未注册或声明不一致：" + key.id());
        }
    }

    /** @return 用于按持久标识解码的只读声明表 */
    public Map<String, CropAttribute<?>> attributes() {
        return attributes;
    }

    /** @return 是否有不能由单文件还原的自定义概率系统 */
    boolean hasChanceSystems() {
        return !chances.isEmpty();
    }

    /** 先按声明顺序分别计算两株亲本的影响。没有新品种映射时仍可调整回交偏向。 */
    CropCross.Chances chances(CropStrain first, CropStrain second, @Nullable NamespacedKey target,
                              int count, double hybrid, double firstShare) {
        var base = new CropCross.Chances(hybrid, firstShare);
        if (chances.isEmpty() || first.species().equals(second.species())) {
            return base;
        }
        var left = chances.run(first, new CropCross.Partner(second, target, count, true), base);
        var result = chances.run(second, new CropCross.Partner(first, target, count, false), left);
        if (target == null && result.hybrid() != 0) {
            throw new IllegalArgumentException("未声明子代的配对只能调整回交概率："
                    + first.species() + " × " + second.species());
        }
        return result;
    }

    /** 新苗先取得本物种声明的默认附加组件，再由系统决定怎样继承亲本的属性。 */
    CropStrain inherit(CropStrain child, CropStrain template, CropCross.Parents parents) {
        if (template.hasAttributes()) {
            var components = template.components()
                    .with(CropStrain.STATS, child.components().require(CropStrain.STATS))
                    .with(CropStrain.TRAITS, child.components().require(CropStrain.TRAITS))
                    .with(CropStrain.CULTIVATION, child.components().require(CropStrain.CULTIVATION));
            child = new CropStrain(child.species(), components);
        }
        return inheritance.isEmpty() ? child : checked(child, inheritance.run(child, parents, child));
    }

    /**
     * 每粒直属种都从原品系独立开始。相同结果按首次出现的次序合并，供背包规划和破坏掉落共用。
     *
     * @param plant 实际成熟植株
     * @param count 已结算的种子数量
     * @param random 结籽后逐粒使用的随机源
     * @return 不可变的品系与数量映射
     * @throws IllegalArgumentException 数量为负或系统返回不符合声明的品系
     */
    public Map<CropStrain, Integer> seeds(ICropPlant plant, int count, RandomGenerator random) {
        if (count < 0) {
            throw new IllegalArgumentException("收获种子数量不能为负数。");
        }
        var type = species.get(plant.strain().species());
        var source = type.traits().effective(plant.strain());
        if (source != plant.strain() && !seeds.isEmpty()) {
            plant = new SeedSource(plant.id(), source, plant.plantedAt());
        }
        var result = new LinkedHashMap<CropStrain, Integer>();
        for (int index = 0; index < count; index++) {
            var seed = CropTraits.direct(type, source, random);
            if (!seeds.isEmpty()) {
                seed = checked(seed, seeds.run(plant, new ICropPlant.Seed(index, random), seed));
            }
            result.merge(seed, 1, Integer::sum);
        }
        return Collections.unmodifiableMap(result);
    }

    /** 附加遗传发生在潜力、点数和特性结算之后，不能暗中改变已预测的基础结果。 */
    private CropStrain checked(CropStrain base, CropStrain result) {
        if (base == result) {
            return base;
        }
        if (!base.species().equals(result.species()) || result.components().has(CropStrain.HISTORY)) {
            throw new IllegalArgumentException("附加遗传系统不能改变物种或写入旧记录：" + base.species());
        }
        for (var key : CropStrain.BASE) {
            if (!base.components().require(key).equals(result.components().require(key))) {
                throw new IllegalArgumentException("附加遗传系统不能改变基础组件：" + key.id());
            }
        }
        result.attributes().forEach(this::checkDeclaration);
        return result;
    }

    /**
     * 停用项不进入直属扩展的实体视图，原株与原种仍保留其完整数据。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private record SeedSource(UUID id, CropStrain strain, long plantedAt) implements ICropPlant {
    }
}
