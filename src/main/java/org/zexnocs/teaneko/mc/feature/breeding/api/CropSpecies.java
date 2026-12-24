package org.zexnocs.teaneko.mc.feature.breeding.api;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.esc.EscPipeline;
import org.zexnocs.teaneko.core.esc.EscSystem;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;

/**
 * 物种只声明自身的固定阶位、突破难度、专属特性、外观与产物。潜力和实际点数属于每粒种子。
 *
 * @param initial 原版入口或新物种的时长与扩展属性模板
 * @param tier 作物阶位，影响杂草等级
 * @param difficulty 越界后突破难度系数
 * @param starter 原版入口材料，仅能杂交得到的物种为空
 * @param pollenSeconds 成熟邻株使下一段等待缩短的秒数
 * @param bonusSeedPercent 已有种子时额外收一粒的百分比
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.4.0
 */
public record CropSpecies(CropStrain initial, String name, String seedName, int tier, double difficulty,
                          @Nullable Material starter, Product product, Form form, Trait exclusive,
                          ToIntFunction<CropStrain> pollenSeconds, ToIntFunction<CropStrain> bonusSeedPercent,
                          List<String> hints) {
    /** 遗传抽取、物品说明和属性图鉴共用的只读特性表，顺序决定抽取区间。 */
    public static final List<Trait> COMMON = List.of(
            new Trait("mutable", "易变", 3, 8, "有新物种的配对中，\n出苗后更容易突变。\n双亲取高，不叠加。",
                    n -> "突变 +" + 2 * n + " 个百分点"),
            new Trait("limit", "破限", 3, 4, "至少一项越过上限后，\n才有机会触发突破。\n双亲取高，不叠加。",
                    n -> "突破率 ×" + (1 + n / 10.0)),
            new Trait("spirit", "灵性", 3, 10, "提高新增特性的机会。",
                    n -> "收种 +" + n * 0.5 + " 个百分点，杂交 +" + 2 * n + " 个百分点"),
            new Trait("fertile", "结实", 3, 15, "成熟时独立结籽两次，\n两次都能得到加成。\n单次最高 100%。",
                    n -> "结籽 +" + 5 * n + " 个百分点"),
            new Trait("reserve", "保种", 1, 5, "正常收获时生效。\n两次结籽都失败也能\n留种，适合高抗植株。",
                    n -> "零粒时补一粒种子"),
            new Trait("legacy", "传承", 1, 5, "杂交时保护同株的\n另一项特性。子代也\n能拥有它时才有效。",
                    n -> "优先传递另一项特性"),
            new Trait("locked", "锁变", 1, 4, "任一亲本带有锁变，\n就无法育出新物种。\n已有特性仍可遗传。",
                    n -> "禁止突变和新增特性"),
            new Trait("clean", "净苗", 1, 4, "变草后才生效，\n棘草降为蔓草，\n蔓草降为普通杂草。\n普通杂草不会消失。",
                    n -> "草级降低一级，最低一级"),
            new Trait("shriveled", "瘪籽", 1, 5, "负面特性。两次结籽\n都受影响。留种时可\n优先选没有瘪籽的苗。",
                    n -> "结籽减少 10 个百分点"));

    /** 登记时拒绝重复特性、错误的抽取权重和无效的物种参数。 */
    public CropSpecies {
        hints = List.copyOf(hints);
        if (tier < 0 || !Double.isFinite(difficulty) || difficulty <= 0 || initial.potential() != 0
                || !initial.traits().isEmpty() || initial.components().has(CropStrain.HISTORY)) {
            throw new IllegalArgumentException("物种参数无效或初始模板并非零级零槽：" + initial.species());
        }
        if (COMMON.stream().anyMatch(trait -> trait.id().equals(exclusive.id()))
                || COMMON.stream().mapToInt(Trait::weight).sum() + exclusive.weight() != 100) {
            throw new IllegalArgumentException("专属特性标识或权重不正确：" + exclusive.id());
        }
    }

    /** 按权重表解释一次抽取，抽中已有特性时调用方不得重抽。 */
    public Trait drawTrait(int roll) {
        for (var trait : COMMON) {
            roll -= trait.weight();
            if (roll < 0) {
                return trait;
            }
        }
        return exclusive;
    }

    /** 返回当前物种适用的特性，防止异种专属写入子代。 */
    public @Nullable Trait trait(String id) {
        if (exclusive.id().equals(id)) {
            return exclusive;
        }
        for (var trait : COMMON) {
            if (trait.id().equals(id)) {
                return trait;
            }
        }
        return null;
    }

    /** 读取存档和生成物品时检查物种、基础时长和特性等级。 */
    public void validate(CropStrain strain) {
        int seconds = initial.baseSeconds();
        int time = strain.baseSeconds();
        if (!strain.species().equals(initial.species()) || time != seconds && (starter != null
                || time != Math.round(seconds * 0.95) && time != Math.round(seconds * 1.05))) {
            throw new IllegalArgumentException("种子物种或基础时长无效：" + strain.species());
        }
        strain.traits().forEach((key, value) -> {
            var definition = trait(key);
            if (definition == null || value > definition.max()) {
                throw new IllegalArgumentException("特性或等级不适用于该物种：" + key);
            }
        });
    }

    /** 外观直接取决于本族专属特性。 */
    public String appearance(CropStrain strain) {
        return strain.level(exclusive.id()) > 0 ? form.curled() : form.normal();
    }

    /** 与手册展示使用相同的特性条件。 */
    public NamespacedKey model(CropStrain strain) {
        return strain.level(exclusive.id()) > 0 ? form.curledModel() : form.normalModel();
    }

    /**
     * 允许扩展按已注册组件依次修正等待秒数或额外结籽概率。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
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
     * @version MC-1.4.0
     */
    public record Product(String name, String unit, BiFunction<IFoliaItemRegistry, Integer, ItemStack> factory) {
    }

    /**
     * 普通与专属外观使用相同的生长阶段。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.1.0
     * @version MC-1.4.0
     */
    public record Form(String normal, String curled, NamespacedKey normalModel, NamespacedKey curledModel) {
    }

    /**
     * 特性声明，标识用于存档，图鉴和物品共用各等级的效果说明。
     *
     * @param advice 图鉴中的适用场景和使用建议
     * @param effect 对应等级的一行效果，不重复等级与特性名
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.1.0
     * @version MC-1.4.0
     */
    public record Trait(String id, String name, int max, int weight, String advice,
                        IntFunction<String> effect) {
        public Trait {
            if (id.isBlank() || name.isBlank() || advice.isBlank() || max < 1 || max > 3 || weight <= 0) {
                throw new IllegalArgumentException("特性标识、说明、等级或权重无效：" + id);
            }
        }
    }
}
