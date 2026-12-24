package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 验证安全线、风险曲线、同株结果固定、逐粒留种与退化种的损失顺序。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
class CropGrowthTest {
    private final CropBreeding breeding = new CropBreeding(List.of(new NekoCrops(), new CropExtensionFixture()));
    private final CropStrain wheat = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();

    @ParameterizedTest
    @CsvSource({"3,20,108000,0.16666667,0.93333333,0", "11,100,84000,0.5,0.8,0",
            "12,101,83887,0.5019,0.7981,0.1032", "17,160,72221,0.6963,0.6037,0.4337",
            "21,200,54000,1.0,0.3,0.95"})
    void gainsAndRisksFollowTheTwoCurves(int level, int value, long time, double extra, double seed, double risk) {
        var strain = new CropStrain(wheat.species(), level, 120, value, value, value, Map.of());
        assertEquals(time, strain.growthMillis());
        assertEquals(extra, strain.extraYield(), 0.00005);
        assertEquals(seed, strain.seedChance(), 0.00005);
        assertEquals(risk, strain.weedChance(), 0.00005);
    }

    @Test
    void onlyGrowthAndYieldCrossingTheThresholdCauseWeeds() {
        var growth = new CropStrain(wheat.species(), 12, 120, 101, 100, 100, Map.of());
        var yield = new CropStrain(wheat.species(), 12, 120, 100, 101, 100, Map.of());
        var resistance = new CropStrain(wheat.species(), 12, 120, 100, 100, 101, Map.of());
        assertEquals(0.1024, growth.weedChance(), 0.00005);
        assertEquals(0.1021, yield.weedChance(), 0.00005);
        assertEquals(0, resistance.weedChance());
        assertTrue(resistance.seedChance() < growth.seedChance());
        var fertile = new CropStrain(wheat.species(), 0, 120, 4, 5, 2, Map.of("fertile", 3));
        assertEquals(1, fertile.seedChance());
        assertEquals("正常成熟至少两粒", CropText.seeds(fertile));
        assertEquals("零粒机会 64.00%", CropText.seeds(new CropStrain(wheat.species(), 21, 120,
                100, 100, 200, Map.of("shriveled", 1))));
        assertEquals("保种生效，至少一粒", CropText.seeds(new CropStrain(wheat.species(), 21, 120,
                100, 100, 200, Map.of("reserve", 1))));
        assertEquals("约 1 / 2000000", CropText.percent(0.0000005));
        var weak = new CropStrain(wheat.species(), 21, 120, 5, 5, 200, Map.of("shriveled", 1));
        assertEquals(0.2, weak.seedChance(), 1e-12);
    }

    @ParameterizedTest
    @CsvSource({"1,8,70,70,60", "2,5,40,40,40", "3,4,30,30,30"})
    void pullingWeedsReducesPotentialBeforeClampingStatsAndKeepsBaseTimeAndAttributes(
            int weed, int level, int growth, int yield, int resistance) {
        var strain = new CropStrain(NekoCrops.CAT_TAIL, 17, 189, 160, 144, 120,
                Map.of("spring", 2, "reserve", 1)).with(CropExtensionFixture.LEVEL, 9);
        var plant = new CropPlant(new UUID(0, 2), strain, 0, null, strain.growthMillis(), weed, 0, 0, 0);
        var original = CropFieldState.empty(0).planted(plant);
        var restored = CropData.field(CropData.field(original), breeding, 100_000);
        assertEquals(original, restored);
        var degraded = plant.degraded();
        assertEquals(degraded, restored.plant().degraded());
        assertEquals(level, degraded.potential());
        assertEquals(189, degraded.baseSeconds());
        assertEquals(9, degraded.components().require(CropExtensionFixture.LEVEL));
        assertEquals(new CropStrain.Stats(growth, yield, resistance), degraded.components().require(CropStrain.STATS));
        assertTrue(strain.traits().entrySet().containsAll(degraded.traits().entrySet()));
    }

    @Test
    void everyActualSeedDrawsSeparatelyAndDuplicateTraitsAreNotRerolled() {
        var type = breeding.species(wheat.species());
        var source = new CropStrain(wheat.species(), 3, 120, 17, 18, 16, Map.of("spirit", 2));
        var plant = CropPlant.start(type, source, 0, null);
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.029, 0.0301, 0.01);
        when(random.nextInt(100)).thenReturn(60, 13);
        var results = breeding.systems().seeds(plant, 3, random);
        assertEquals(2, results.get(source));
        var child = results.keySet().stream().filter(seed -> !seed.equals(source)).findFirst().orElseThrow();
        assertEquals(Map.of("spirit", 2, "tillers", 1), child.traits());
        assertEquals(source.potential(), child.potential());
        assertEquals(source.components().require(CropStrain.STATS), child.components().require(CropStrain.STATS));
        verify(random, times(2)).nextInt(100);
        assertEquals(Map.of(), breeding.systems().seeds(plant, 0, random));
        var stable = new CropStrain(wheat.species(), 3, 120, 17, 18, 16, Map.of("locked", 1));
        assertEquals(Map.of(stable, 3), breeding.systems().seeds(CropPlant.start(type, stable, 0, null), 3, random));
        verify(random, times(3)).nextDouble();
    }
}
