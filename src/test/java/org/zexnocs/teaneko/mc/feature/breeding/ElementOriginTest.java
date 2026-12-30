package org.zexnocs.teaneko.mc.feature.breeding;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 从定收时保存的两亲供粉和子株需求换算初代，保留实选种粒及原样本号。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
class ElementOriginTest {
    private final UUID sample = UUID.randomUUID();
    private final CropStrain selected = new CropStrain(NekoCrops.CAT_TAIL, 3, 171, 12, 16, 18,
            Map.of("spring", 2, "reserve", 1));

    /** 历史摘要与现行版不同仍可换算，重新读回携带票后不丢失实收品系或重复发放先天。 */
    @Test
    void historicalTwinWheatRetainsSelectedStrainAndInitialStock() {
        try (var breeding = CropTestData.breeding()) {
            var basis = new CropLot.Basis("旧版", "正式", "a".repeat(64), 1,
                    Map.of("GRAIN", 100), Map.of("FLUFF", 100), Map.of("GRAIN", 50, "FLUFF", 50));
            var origin = ElementOrigin.derive(sample, selected, basis);
            assertNotNull(origin);
            var plant = ElementPlant.initial(origin);
            var restored = CropData.element(CropData.element(plant), breeding);
            assertEquals(origin, restored.origin());
            assertEquals(sample, origin.sampleId());
            assertNotEquals(sample, origin.plantId());
            assertEquals(selected, origin.seed());
            var wind = new BigDecimal("9.6");
            var order = new BigDecimal("2.4");
            assertEquals(List.of(wind, BigDecimal.ZERO, BigDecimal.ZERO, wind, order, order),
                    restored.stored().stream().map(BigDecimal::stripTrailingZeros).toList());
            assertEquals(origin.innate(), restored.stored());
            assertEquals(BigDecimal.TWO, origin.heat().stripTrailingZeros());
            assertEquals(BigDecimal.TWO, origin.wet().stripTrailingZeros());
        }
    }

    /** 两亲分别贡献热湿互补，序和变单独取历史目标，不能用供粉均值或当前物种表代填。 */
    @Test
    void complementarySharesAndTargetUseIndependentHistoricalVectors() {
        var basis = new CropLot.Basis("旧版", "正式", "b".repeat(64), 1,
                Map.of("GLOW", 40, "SHADE", 60), Map.of("NECTAR", 25, "WOOD", 75),
                Map.of("RED", 50, "GRAIN", 50));
        var origin = ElementOrigin.derive(sample, selected, basis);
        assertNotNull(origin);
        assertEquals(new BigDecimal("0.1"), origin.heatPair().stripTrailingZeros());
        assertEquals(new BigDecimal("0.45"), origin.wetPair().stripTrailingZeros());
        assertEquals(new BigDecimal("3.6"), origin.innate().get(4).stripTrailingZeros());
        assertEquals(new BigDecimal("1.2"), origin.innate().get(5).stripTrailingZeros());
    }

    /** 两亲和子株需求均须能独立解释，旧样里占比仅一个百分点的未知成分也不能丢弃。 */
    @Test
    void unknownComponentInAnyHistoricalVectorPreventsConversion() {
        var grain = Map.of("GRAIN", 100);
        var fluff = Map.of("FLUFF", 100);
        var target = Map.of("GRAIN", 50, "FLUFF", 50);
        var unknown = Map.of("GRAIN", 99, "UNKNOWN", 1);
        var hash = "c".repeat(64);
        for (var basis : List.of(
                new CropLot.Basis("旧版", "正式", hash, 1, unknown, fluff, target),
                new CropLot.Basis("旧版", "正式", hash, 1, grain, unknown, target),
                new CropLot.Basis("旧版", "正式", hash, 1, grain, fluff, unknown))) {
            assertNull(ElementOrigin.derive(sample, selected, basis));
        }
    }
}
