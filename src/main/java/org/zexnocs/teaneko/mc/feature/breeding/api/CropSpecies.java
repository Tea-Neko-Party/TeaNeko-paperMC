package org.zexnocs.teaneko.mc.feature.breeding.api;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;
import java.util.function.ToIntFunction;

/**
 * 物种的初始品系、外观和田间行为。声明在多个区域间共享，所有函数只读品系，不访问世界。
 *
 * @param initial 直接播种原版材料和图鉴使用的初始值
 * @param name 植株名称
 * @param seedName 带品系的种子名称
 * @param starter 可直接播种的原版载体，杂交子代为 null
 * @param product 不随品系改变的收获物
 * @param form 形态名称、模型和指定性状的临时修正
 * @param traits 专属性状名称与效果
 * @param pollenSeconds 开花时可缩短的等待秒数，多株取最大值
 * @param harvest 成熟后在田里取得的同品系种子保底数量
 * @param hints 常驻物品引导
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.3.1
 */
public record CropSpecies(CropStrain initial, String name, String seedName, @Nullable Material starter,
                          Product product, Form form, Map<String, Trait> traits, ToIntFunction<Expression> pollenSeconds,
                          ToIntFunction<Expression> harvest, List<String> hints) {
    /** @throws IllegalArgumentException 初始品系和性状声明不一致 */
    public CropSpecies {
        traits = Map.copyOf(traits);
        hints = List.copyOf(hints);
        if (!initial.traits().keySet().equals(traits.keySet()) || !traits.containsKey(form.trait())) {
            throw new IllegalArgumentException("初始品系与性状声明不一致：" + initial.species());
        }
    }

    /**
     * 计算当前用途的形态修正，保留原始品系供遗传使用。
     *
     * @param strain 该物种的基础品系
     * @param parents 当前目标田块的成熟亲本数，单株观察按两株配对预览
     * @return 只有指定性状被修正并限制在零到十之间的有效值
     */
    public Expression express(CropStrain strain, int parents) {
        if (strain.genes().form() != CropGenes.Pair.RECESSIVE) {
            return new Expression(strain, strain.traits());
        }
        var effective = new HashMap<>(strain.traits());
        effective.put(form.trait(), form.adjusted(strain.traits().get(form.trait()), parents));
        return new Expression(strain, effective);
    }

    /**
     * @param strain 该物种的基础品系
     * @return 按本株形态计算的保底种子数量，额外的一粒在收获时单独判定
     */
    public int seedCount(CropStrain strain) {
        return harvest.applyAsInt(express(strain, 2));
    }

    /**
     * 产物工厂只接收物品注册表和数量，同种作物的不同品系可以合堆。
     *
     * @param name 田间观察和收获提示中显示的名称
     * @param unit 田间预览使用的量词
     * @param factory 在当前执行域创建指定数量的原版物品或已注册材料
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.3.1
     * @version MC-1.3.1
     */
    public record Product(String name, String unit, BiFunction<IFoliaItemRegistry, Integer, ItemStack> factory) {
    }

    /**
     * @param strain 该物种的基础品系
     * @return 当前形态和隐性携带提示，两种直尾也能用文字区分
     */
    public String appearance(CropStrain strain) {
        return switch (strain.genes().form()) {
            case DOMINANT -> form.normal() + " · 不携带" + form.curled();
            case CARRIER -> form.normal() + " · 携带" + form.curled();
            case RECESSIVE -> form.curled();
        };
    }

    /**
     * @param strain 该物种的基础品系
     * @return 种子与检查菜单共用的品系图标，也是田间各生长阶段的基础路径
     */
    public NamespacedKey model(CropStrain strain) {
        return strain.genes().form() == CropGenes.Pair.RECESSIVE ? form.curledModel() : form.normalModel();
    }

    /**
     * 只调整该物种明确指定的一个性状，其余性状仍用基础值。
     *
     * @param normal 显性形态
     * @param curled 隐性形态
     * @param trait 受影响的性状标识
     * @param bonus 按成熟亲本数计算的修正值
     * @param normalModel 显性贴图模型
     * @param curledModel 隐性贴图模型
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.1.0
     * @version MC-1.2.0
     */
    public record Form(String normal, String curled, String trait, IntUnaryOperator bonus,
                       NamespacedKey normalModel, NamespacedKey curledModel) {
        /**
         * @param base 完成升降后的基础值
         * @param parents 目标田块的成熟亲本数
         * @return 隐性形态在本次使用时的有效值
         */
        public int adjusted(int base, int parents) {
            return Math.clamp(base + bonus.applyAsInt(parents), 0, 10);
        }
    }

    /**
     * 供传粉、收种和配对概率函数读取的当前表现，不写回种苗。
     *
     * @param strain 基础品系
     * @param traits 本次生效的性状
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.1.0
     * @version MC-1.2.0
     */
    public record Expression(CropStrain strain, Map<String, Integer> traits) {
        public Expression {
            traits = Map.copyOf(traits);
        }
    }

    /**
     * 在物品和检查菜单里解释当前数值对田间操作的实际影响。
     *
     * @param name 性状名称
     * @param effect 数值对应的中文说明
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.1.0
     * @version MC-1.2.0
     */
    public record Trait(String name, IntFunction<String> effect) {
    }
}
