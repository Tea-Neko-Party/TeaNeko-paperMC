package org.zexnocs.teaneko.mc.feature.breeding;

import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTrait;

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
 * @date 2026/12/25
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
final class NekoTraits {
    private NekoTraits() {
    }

    /** @return 各级图鉴参数与本批稳定标识，作用域由作物族提供 */
    static List<CropTrait> definitions(FoliaMessages messages) {
        return List.of(
                new CropTrait("mutable", COMMON, 3, 7, 50, n -> Map.of("change", 10 * n)),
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
                new CropTrait("pollen_poor", COMMON, 1, 1, 65, n -> Map.of("factor", "0.85")),
                new CropTrait("locked", COMMON, 1, 3, 50, n -> Map.of()),
                new CropTrait("leggy", COMMON, 1, 2, 50, n -> Map.of("timeFactor", "0.90", "extraFactor", "0.60")),
                new CropTrait("seedy", COMMON, 1, 2, 50, n -> Map.of("change", 12, "timeFactor", "1.10")),
                new CropTrait("bloom", COMMON, 1, 1, 50, n -> Map.of("sproutFactor", "1.20", "mutationFactor", "0.70")),
                new CropTrait("bold", COMMON, 1, 1, 50, n -> Map.of("change", 20, "shift", 8)),
                new CropTrait("affinity", TIER, 2, 1, 45, n -> Map.of("factor", 1 + n / 10.0)),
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
}
