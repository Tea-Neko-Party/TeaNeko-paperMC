package org.zexnocs.teaneko.mc.feature.breeding;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTrait;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.HybridSnapshot;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.List;
import java.util.Map;

import static org.zexnocs.teaneko.mc.feature.breeding.api.CropTrait.Pool.COMMON;
import static org.zexnocs.teaneko.mc.feature.breeding.api.CropTrait.Pool.PLANT;
import static org.zexnocs.teaneko.mc.feature.breeding.api.CropTrait.Pool.TIER;

/**
 * 育种特性定义。公共项按原始点数分配，植物与阶位项的权重只在自己的池内比较。
 * 未绑定的定义不会产生新物种、定向目标或玩家可见入口。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.6.0
 * @version MC-1.13.0
 */
final class NekoTraits {
    private NekoTraits() {
    }

    /** @return 各级图鉴参数与本批稳定标识，作用域由作物族提供 */
    static List<CropTrait> definitions(FoliaMessages messages) {
        return List.of(
                new CropTrait("mutable", COMMON, 3, 7, 50, n -> Map.of()),
                new CropTrait("limit", COMMON, 3, 4, 40, n -> Map.of("factor", 1 + n / 10.0)),
                new CropTrait("spirit", COMMON, 3, 6, 50, n -> Map.of("seed", n * 0.5, "cross", 2 * n)),
                new CropTrait("fertile", COMMON, 3, 7, 50, n -> Map.of("change", 5 * n)),
                new CropTrait("reserve", COMMON, 1, 5, 45, n -> Map.of()),
                new CropTrait("legacy", COMMON, 1, 5, 45, n -> Map.of()),
                new CropTrait("clean", COMMON, 1, 3, 35, n -> Map.of()),
                new CropTrait("early", COMMON, 3, 2, 30, n -> Map.of("change", 2 * n)),
                new CropTrait("plump", COMMON, 3, 2, 30, n -> Map.of("chance", 4 * n)),
                new CropTrait("shade", COMMON, 3, 2, 30, n -> Map.of("change", 20 * n)),
                new CropTrait("shriveled", COMMON, 1, 3, 65, n -> Map.of()),
                new CropTrait("late", COMMON, 1, 2, 65, n -> Map.of("factor", "1.10")),
                new CropTrait("sparse", COMMON, 1, 2, 65, n -> Map.of("factor", "0.70")),
                new CropTrait("pollen_poor", COMMON, 1, 1, 65, n -> Map.of()),
                new CropTrait("locked", COMMON, 1, 3, 50, n -> Map.of()),
                new CropTrait("leggy", COMMON, 1, 2, 50, n -> Map.of("timeFactor", "0.90", "extraFactor", "0.60")),
                new CropTrait("seedy", COMMON, 1, 2, 50, n -> Map.of("change", 12, "timeFactor", "1.10")),
                new CropTrait("bloom", COMMON, 1, 1, 50, n -> Map.of()),
                new CropTrait("bold", COMMON, 1, 1, 50, n -> Map.of("change", 20, "shift", 8)),
                new CropTrait("affinity", TIER, 2, 1, 45, n -> Map.of()),
                new CropTrait("rooted", TIER, 2, 1, 45, n -> Map.of("levels", n)),
                new CropTrait("tillers", PLANT, 3, 1, 50, n -> Map.of("chance", 20 * n)),
                new CropTrait("fluff", PLANT, 3, 1, 50, n -> Map.of("seconds", n)),
                new CropTrait("sugar", PLANT, 3, 1, 50, n -> Map.of("chance", 15 * n)),
                new CropTrait("rind", PLANT, 3, 1, 50, n -> Map.of("factor", (5 - n) / 5.0)),
                new CropTrait("juicy", PLANT, 3, 1, 50, n -> Map.of("chance", 25 * n)),
                new CropTrait("fork", PLANT, 3, 1, 50, n -> Map.of("chance", 20 * n)),
                new CropTrait("eyes", PLANT, 3, 1, 50, n -> Map.of("chance", 15 * n)),
                new CropTrait("dew", PLANT, 3, 1, 50, n -> Map.of("chance", 15 * n)),
                directed("spring", 30),
                new CropTrait("sunny", PLANT, 3, 1, 50, n -> Map.of("chance", 6 * n)),
                new CropTrait("companion", PLANT, 3, 1, 50, n -> Map.of("chance", 10 * n)),
                directed("sticky", 30),
                new CropTrait("twist", PLANT, 2, 1, 50, n -> Map.of("input", 4 * n,
                        "output", messages.text("guide.teaneko.trait.twist.output." + n))),
                directed("woody", 20),
                directed("jointing", 20),
                new CropTrait("orchard", PLANT, 3, 1, 50, n -> Map.of("chance", 10 * n)),
                new CropTrait("bark", PLANT, 3, 1, 50, n -> Map.of("chance", 20 * n)),
                new CropTrait("petals", PLANT, 3, 1, 50, n -> Map.of("change", 2 * n)),
                new CropTrait("cutting", PLANT, 3, 1, 50, n -> Map.of("chance", 10 * n)));
    }

    private static CropTrait directed(String id, int percent) {
        return new CropTrait(id, PLANT, 3, 1, 50, percent, n -> Map.of("change", percent * n));
    }

    /**
     * 只对当前整代规则能归纳的效果给出倍率。其他特性的参数仍由原声明提供。
     *
     * @param trait 这页介绍的特性
     * @param level 当前等级
     * @param snapshot 与首配示例同代的规则
     * @param count 可并列目标数量的上界
     * @return 当前等级的说明参数，无法用固定倍率描述时为空
     */
    static @Nullable Map<String, ?> guideParameters(CropTrait trait, int level, HybridSnapshot snapshot, int count) {
        var id = trait.id();
        var formula = snapshot.config().rules().formula();
        if (snapshot.hasTraitTarget(id)) {
            var factor = snapshot.directedFactor(id);
            if (!formula.additiveWeight() || factor.isEmpty()) {
                return null;
            }
            return increase(factor.getAsDouble() * level);
        }
        if (id.equals("mutable")) {
            if (formula.extension()) {
                return Map.of("limit", mutableLimit(formula.mutable(level, 1)));
            }
            if (!snapshot.portable() || !formula.additiveWeight()) {
                return null;
            }
            // 未实际出现的并列数可能不在自定义表达式的定义域内，此时不推断通用的平分规律。
            try {
                double gain = formula.mutable(level, 1);
                for (int leaders = 1; leaders <= count; leaders++) {
                    if (formula.mutable(0, leaders) != 0
                            || !same(gain / leaders, formula.mutable(level, leaders))) {
                        return null;
                    }
                }
                return increase(gain);
            } catch (IllegalArgumentException unsupported) {
                return null;
            }
        }
        if (!id.equals("pollen_poor") && !id.equals("bloom") && !id.equals("affinity")) {
            return trait.parameters().apply(level);
        }
        if (!snapshot.portable()) {
            return null;
        }
        double factor = sproutFactor(id, level, snapshot);
        if (!Double.isFinite(factor) || id.equals("affinity") && factor <= 1
                || !same(factor, Math.rint(factor * 100) / 100)) {
            return null;
        }
        if (id.equals("bloom")) {
            double retained = formula.bloom(true);
            if (formula.bloom(false) != 1 || !same(retained, Math.rint(retained * 100) / 100)) {
                return null;
            }
            return Map.of("sproutFactor", CropText.decimal(factor, 2), "mutationFactor", CropText.decimal(retained, 2));
        }
        return Map.of("factor", CropText.decimal(factor, 2));
    }

    /** 图鉴和预测共用相对增幅。按有效数字消除乘法尾差，极小的自定义上限仍能显示。 */
    static String mutableLimit(double factor) {
        return BigDecimal.valueOf(factor).movePointRight(2).round(MathContext.DECIMAL64)
                .stripTrailingZeros().toPlainString();
    }

    /** 遍历出苗公式的有限输入域，含不同特性的组合。零基准不能用作分母。 */
    private static double sproutFactor(String id, int level, HybridSnapshot snapshot) {
        double factor = Double.NaN;
        for (int potential = 0; potential <= CropStrain.Cultivation.MAX; potential++) {
            for (int affinity = 0; affinity <= snapshot.maxAffinity(); affinity++) {
                for (int mask = 0; mask < 4; mask++) {
                    boolean poor = (mask & 1) != 0;
                    boolean bloom = (mask & 2) != 0;
                    if (poor && id.equals("pollen_poor") || bloom && id.equals("bloom")
                            || affinity != 0 && id.equals("affinity")) {
                        continue;
                    }
                    double base = snapshot.sprout(potential, affinity, poor, bloom);
                    double changed = snapshot.sprout(potential, id.equals("affinity") ? level : affinity,
                            poor || id.equals("pollen_poor"), bloom || id.equals("bloom"));
                    if (Double.isNaN(factor) && base > 0) {
                        factor = changed / base;
                    }
                    if (base == 0 ? changed != 0 : !same(changed, base * factor)) {
                        return Double.NaN;
                    }
                }
            }
        }
        return factor;
    }

    /** 图鉴仅在百分数能准确写出时使用固定增幅，极小加成不能显示为零。 */
    private static @Nullable Map<String, ?> increase(double factor) {
        double percent = factor * 100;
        if (!Double.isFinite(percent) || percent <= 0 || !same(percent, Math.rint(percent * 100) / 100)) {
            return null;
        }
        return Map.of("change", CropText.decimal(percent, 2));
    }

    /** 相同倍率经不同顺序乘除会出现末位误差，容差只用于文案归纳。 */
    private static boolean same(double a, double b) {
        return a == b || a != 0 && b != 0 && Math.abs(a - b) <= 4 * Math.ulp(a);
    }
}
