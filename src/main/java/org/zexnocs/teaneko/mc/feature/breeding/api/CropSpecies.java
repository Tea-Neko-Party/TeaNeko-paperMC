package org.zexnocs.teaneko.mc.feature.breeding.api;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.esc.EscPipeline;
import org.zexnocs.teaneko.core.esc.EscSystem;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.ToIntFunction;

/**
 * 声明固定阶位、突破难度、外观与产物。启动时为每种作物生成带完整特性表的只读副本。
 *
 * @param initial 原版入口或新物种的时长与扩展属性模板
 * @param tier 作物阶位，影响杂草等级
 * @param difficulty 越界后突破难度系数
 * @param starter 原版入口材料，掉落种袋与杂交种均为空
 * @param legacyTrait 旧性状的稳定标识，没有旧存档的物种可留空
 * @param mutationRate 代码扩展的静态基础率，共享配置物种结算时使用本次捕获的规则
 * @param traits 当前装配的特性表
 * @param pollenSeconds 成熟邻株使下一段等待缩短的秒数
 * @param bonusSeedPercent 已有种子时额外收一粒的百分比
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
public record CropSpecies(CropStrain initial, String name, String seedName, int tier, double difficulty,
                          @Nullable Material starter, Product product, Form form, @Nullable String legacyTrait,
                          ToIntFunction<CropStrain> pollenSeconds, ToIntFunction<CropStrain> bonusSeedPercent,
                          List<String> hints, double mutationRate, CropTraitSet traits) {
    private static final CropTraitSet UNBOUND = new CropTraitSet(List.of(), Set.of(), Map.of(),
            Set.of(), Map.of(), Set.of());

    /** 作物族提供原始声明，初始品系没有特性，内容物品可以直接生成初始样品。 */
    public CropSpecies(CropStrain initial, String name, String seedName, int tier, double difficulty,
                       @Nullable Material starter, Product product, Form form, @Nullable String legacyTrait,
                       ToIntFunction<CropStrain> pollenSeconds, ToIntFunction<CropStrain> bonusSeedPercent,
                       List<String> hints) {
        this(initial, name, seedName, tier, difficulty, starter, product, form, legacyTrait, pollenSeconds,
                bonusSeedPercent, hints, defaultRate(initial.species(), tier), UNBOUND);
    }

    /** 特殊物种可指定固定基础率，所有指向它的普通配对共用此值。 */
    public CropSpecies(CropStrain initial, String name, String seedName, int tier, double difficulty,
                       @Nullable Material starter, Product product, Form form, @Nullable String legacyTrait,
                       ToIntFunction<CropStrain> pollenSeconds, ToIntFunction<CropStrain> bonusSeedPercent,
                       List<String> hints, double mutationRate) {
        this(initial, name, seedName, tier, difficulty, starter, product, form, legacyTrait, pollenSeconds,
                bonusSeedPercent, hints, mutationRate, UNBOUND);
    }

    /** 既有声明构造时也取包内原始值，外部族仍可显式指定自己的基础率。 */
    private static double defaultRate(NamespacedKey id, int tier) {
        var defaults = HybridFile.bundled();
        var row = defaults.species().get(id);
        return row != null && row.tier() == tier ? row.base() : defaults.rules().formula().base(tier);
    }

    /** @throws IllegalArgumentException 初始模板或物种参数无效 */
    public CropSpecies {
        hints = List.copyOf(hints);
        if (!Double.isFinite(mutationRate) || mutationRate < 0 || mutationRate > 1 || tier == 0 && mutationRate != 0
                || tier < 0 || !Double.isFinite(difficulty) || difficulty <= 0 || initial.potential() != 0
                || !initial.traits().isEmpty() || initial.components().has(CropStrain.HISTORY)) {
            throw new IllegalArgumentException("物种参数无效或初始模板并非零级零槽：" + initial.species());
        }
    }

    /** @return 绑定本次有效名单的物种，不修改其他装配持有的声明 */
    public CropSpecies withTraits(CropTraitSet rules) {
        return new CropSpecies(initial, name, seedName, tier, difficulty, starter, product, form, legacyTrait,
                pollenSeconds, bonusSeedPercent, hints, mutationRate, rules);
    }

    /**
     * 零阶种源的后代只能沿用固定基础时长。没有原版入口的零阶掉落种也不能取得杂交时长。
     *
     * @param strain 待读取或装袋的品系
     * @throws IllegalArgumentException 物种、基础时长或特性与声明不符
     */
    public void validate(CropStrain strain) {
        int seconds = initial.baseSeconds();
        int time = strain.baseSeconds();
        if (!strain.species().equals(initial.species()) || time != seconds && (tier == 0 || starter != null
                || time != Math.round(seconds * 0.95) && time != Math.round(seconds * 1.05))) {
            throw new IllegalArgumentException("种子物种或基础时长无效：" + strain.species());
        }
        traits.validate(strain.traits());
    }

    /** 外观直接取决于本族专属特性。 */
    public String appearance(CropStrain strain) {
        return traits.special(strain.traits()) ? form.curled() : form.normal();
    }

    /** 与手册展示使用相同的特性条件。 */
    public NamespacedKey model(CropStrain strain) {
        return traits.special(strain.traits()) ? form.curledModel() : form.normalModel();
    }

    /**
     * 允许扩展按已注册组件依次修正等待秒数或额外结籽概率。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.7.0
     */
    public record Effect(int initial, EscPipeline<CropStrain, Integer, Integer> systems)
            implements ToIntFunction<CropStrain> {
        public Effect(int initial, List<EscSystem<CropStrain, Integer, Integer>> declarations) {
            this(initial, new EscPipeline<>(declarations));
        }

        @Override
        public int applyAsInt(CropStrain strain) {
            return systems.run(strain, initial, initial);
        }
    }

    /**
     * 产物始终按普通物品定义创建，不附带品系数据。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.1
     * @version MC-1.7.0
     */
    public record Product(String name, String unit, BiFunction<IFoliaItemRegistry, Integer, ItemStack> factory) {
    }

    /**
     * 普通与专属外观使用相同的生长阶段。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.1.0
     * @version MC-1.7.0
     */
    public record Form(String normal, String curled, NamespacedKey normalModel, NamespacedKey curledModel) {
    }
}
