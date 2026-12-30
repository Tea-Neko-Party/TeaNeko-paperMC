package org.zexnocs.teaneko.mc.feature.breeding;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 终身保留出生依据。初代只认定收样本，子代按主副亲顺序记录两株及本次交付的起存。
 * 两种出生方式互斥，换田或重新签发携带票均不改变来历。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
record ElementOrigin(UUID plantId, @Nullable UUID sampleId, CropStrain seed, ElementStock birth,
                     BigDecimal heat, BigDecimal wet, BigDecimal heatPair, BigDecimal wetPair,
                     @Nullable UUID mainId, @Nullable UUID mateId, int generation, int tier, int capacity,
                     @Nullable ElementDirection direction) {
    /** 初代一律按原六散项换算，既无复合起存也无习性。 */
    ElementOrigin(UUID plantId, UUID sampleId, CropStrain seed, List<BigDecimal> innate,
                  BigDecimal heat, BigDecimal wet, BigDecimal heatPair, BigDecimal wetPair) {
        this(plantId, sampleId, seed, new ElementStock(innate, Map.of(), Map.of()), heat, wet, heatPair, wetPair,
                null, null, 0, 0, 60, null);
    }

    ElementOrigin {
        var innate = birth.loose();
        if (!birth.reserves().isEmpty() || !birth.fits(capacity)
                || heat.signum() < 0 || wet.signum() < 0 || heat.add(wet).compareTo(BigDecimal.valueOf(4)) != 0
                || heatPair.signum() < 0 || wetPair.signum() < 0
                || heatPair.add(wetPair).compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("噬元种的起存或耐受依据无效。");
        }
        if (generation == 0) {
            if (sampleId == null || plantId.equals(sampleId) || mainId != null || mateId != null
                    || tier != 0 || capacity != 60 || direction != null || !birth.compounds().isEmpty()
                    || birth.occupied().compareTo(BigDecimal.valueOf(24)) != 0
                    || heat.multiply(BigDecimal.valueOf(48, 1)).compareTo(innate.get(0).add(innate.get(2))) != 0
                    || wet.multiply(BigDecimal.valueOf(48, 1)).compareTo(innate.get(1).add(innate.get(3))) != 0) {
                throw new IllegalArgumentException("初代噬元种的封样或先天库存无效。");
            }
        } else if (generation < 1 || sampleId != null || mainId == null || mateId == null || mainId.equals(mateId)
                || plantId.equals(mainId) || plantId.equals(mateId) || tier < 0 || tier > 3 || generation < tier
                || capacity < 60 || capacity > 200 || capacity % 5 != 0 || birth.occupied().signum() == 0
                || birth.compounds().keySet().stream().anyMatch(key -> ElementStock.tier(key) > tier)
                || innate.stream().anyMatch(value -> value.stripTrailingZeros().scale() > 0)) {
            throw new IllegalArgumentException("噬元种子代的亲株、种阶、容量或起存无效。");
        }
    }

    /** @return 按风、水、火、土、序、变排列的出生散存 */
    List<BigDecimal> innate() {
        return birth.loose();
    }

    /**
     * 对三份历史记录分别归并。未识别的成分不等于零，此时仍可免费拆封。
     * 两亲每个整百分点折 0.096，目标每个整百分点折 0.048，赤对序、变各出一半。
     */
    static @Nullable ElementOrigin derive(UUID sampleId, CropStrain seed, CropLot.Basis basis) {
        int[] a = group(basis.first());
        int[] b = group(basis.second());
        int[] target = group(basis.target());
        if (a == null || b == null || target == null) {
            return null;
        }
        var values = new ArrayList<BigDecimal>(6);
        for (int i = 0; i < 4; i++) {
            values.add(BigDecimal.valueOf(96L * (a[i] + b[i]), 3));
        }
        values.add(BigDecimal.valueOf(48L * target[0] + 24L * target[2], 3));
        values.add(BigDecimal.valueOf(48L * (target[1] + target[3]) + 24L * target[2], 3));
        return new ElementOrigin(UUID.randomUUID(), sampleId, seed, values,
                BigDecimal.valueOf(2L * (a[0] + b[0] + a[2] + b[2]), 2),
                BigDecimal.valueOf(2L * (a[1] + b[1] + a[3] + b[3]), 2),
                BigDecimal.valueOf(a[0] * b[2] + a[2] * b[0], 4),
                BigDecimal.valueOf(a[1] * b[3] + a[3] * b[1], 4));
    }

    private static int @Nullable [] group(Map<String, Integer> percentages) {
        int[] result = new int[4];
        for (var entry : percentages.entrySet()) {
            int group = switch (entry.getKey()) {
                case "GRAIN", "NECTAR" -> 0;
                case "PULP", "TIDE", "SHADE" -> 1;
                case "RED", "GLOW" -> 2;
                case "FLUFF", "SPORE", "WOOD" -> 3;
                default -> -1;
            };
            if (group == -1) {
                return null;
            }
            result[group] += entry.getValue();
        }
        return result;
    }
}
