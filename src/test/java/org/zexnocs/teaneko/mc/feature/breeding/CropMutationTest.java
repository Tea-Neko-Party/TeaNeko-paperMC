package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTraitScope;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTraitTarget;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFormula;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropForecast;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 用独立作物族复算阶差、并列候选与定向比例，不向正式内容注册任何新物种。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.6.0
 * @version MC-1.8.0
 */
class CropMutationTest {
    private static final NamespacedKey ONE = new NamespacedKey("test", "one");
    private static final NamespacedKey TWO = new NamespacedKey("test", "two");
    private static final NamespacedKey PEER = new NamespacedKey("test", "peer");
    private static final NamespacedKey THREE = new NamespacedKey("test", "three");
    private static final NamespacedKey SECOND = new NamespacedKey("test", "second");
    private static final NamespacedKey FOUR = new NamespacedKey("test", "four");
    private final NekoCrops crops = new NekoCrops(CropTestData.LABELS);
    private final CropBreeding base = new CropBreeding(List.of(crops));
    private final CropStrain wheat = base.starter(Material.WHEAT_SEEDS).orElseThrow();
    private final CropStrain flower = base.starter(Material.DANDELION).orElseThrow();
    private final CropStrain twin = base.species(NekoCrops.CAT_TAIL).initial();
    private final Family family;
    private final CropBreeding extended;

    /** 代码扩展的基础率在物种构造时已固定，历史配对必须在装配扩展前先取得原版公式。 */
    CropMutationTest() {
        HybridBaseline.restore(base);
        family = new Family(base.species(wheat.species()), base.snapshot().config().rules().formula());
        extended = new CropBreeding(List.of(crops, family));
        HybridBaseline.restore(extended);
    }

    @Test
    void extensionDefaultsFollowTheBundledTierFormula() {
        var bundled = HybridFile.bundled();
        for (var plant : family.species()) {
            var actual = new CropSpecies(plant.initial(), plant.name(), plant.seedName(), plant.tier(),
                    plant.difficulty(), null, plant.product(), plant.form(), null, strain -> 0, strain -> 0, List.of());
            assertEquals(bundled.rules().formula().base(plant.tier()), actual.mutationRate(), 1e-14);
        }
        for (var row : bundled.species().values()) {
            assertEquals(row.base(), base.species(row.id()).mutationRate(), 1e-14);
        }
    }

    private static CropStrain marked(CropStrain strain, Map<String, Integer> traits) {
        return new CropStrain(strain.species(), 0, strain.baseSeconds(), 4, 4, 3, traits);
    }

    private static List<CropParent> pair(CropStrain a, CropStrain b) {
        return List.of(new CropParent(0, a, 0), new CropParent(8, b, 0));
    }

    private static double sprout(Map<NamespacedKey, CropForecast> forecast) {
        return forecast.values().stream().mapToDouble(CropForecast::perCheck).sum();
    }

    @Test
    void eachTierAndTheExistingMainRouteUseTheTargetRate() {
        for (var entry : Map.of(ONE, 0.15, TWO, 0.10, THREE, 0.06, FOUR, 0.04,
                twin.species(), 0.20, wheat.species(), 0.0).entrySet()) {
            assertEquals(entry.getValue(), extended.species(entry.getKey()).mutationRate(), 1e-14);
        }
        var rare = marked(wheat, Map.of("mutable", 2, "bloom", 1));
        var other = marked(flower, Map.of("pollen_poor", 1, "bloom", 1));
        var mixed = base.forecast(pair(rare, other));
        assertEquals(0.51, sprout(mixed), 1e-14);
        assertEquals(0.20 * 1.20 * 0.70, mixed.get(twin.species()).chance(), 1e-14);
        assertEquals(0.51 * (1 - 0.20 * 1.20 * 0.70) / 2, mixed.get(wheat.species()).perCheck(), 1e-14);
        var locked = marked(flower, Map.of("locked", 1));
        assertFalse(base.forecast(pair(rare, locked)).containsKey(twin.species()));
        var three = List.of(new CropParent(0, rare, 0), new CropParent(1, other, 0), new CropParent(2, wheat, 0));
        var forecast = base.forecast(three);
        assertEquals((0.51 + 0.60 + 0.51) / 3, sprout(forecast), 1e-14);
        double perCheck = (0.51 * 0.24 * 0.70 + 0.51 * 0.20 * 0.70) / 3;
        assertEquals(perCheck, forecast.get(twin.species()).perCheck(), 1e-14);
        assertEquals(perCheck / sprout(forecast), forecast.get(twin.species()).chance(), 1e-14);
    }

    @Test
    void bonusAndGapAreAppliedExactlyOnceAndCannotCreateATarget() {
        var curled = marked(twin, Map.of("spring", 3));
        assertFalse(base.forecast(pair(curled, flower)).containsKey(TWO));
        var cross = pair(curled, flower);
        var odds = extended.forecast(cross);
        assertEquals(0.185661, odds.get(TWO).chance(), 0.000001);
        assertEquals(0.097716, extended.forecast(pair(twin, flower)).get(TWO).chance(), 0.000001);
        assertEquals(0.214975, extended.forecast(pair(curled, marked(flower, Map.of("mutable", 3))))
                .get(TWO).chance(), 0.000001);
        assertEquals(odds, extended.forecast(cross.reversed()));
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.0, 0.18565, 0.9);
        var child = extended.detect(cross, 1, random).strain();
        assertEquals(TWO, child.species());
        assertEquals(0, child.level("spring"));
        when(random.nextDouble()).thenReturn(0.0, 0.18567, 0.9);
        assertNotEquals(TWO, extended.detect(cross, 1, random).strain().species());
        var disabled = new CropBreeding(List.of(new NoSpring(), crops, family));
        HybridBaseline.restore(disabled);
        assertEquals(0.097716, disabled.forecast(cross).get(TWO).chance(), 0.000001);
        assertEquals(0.004, extended.forecast(pair(wheat, extended.species(THREE).initial())).get(FOUR).chance(), 1e-12);
        assertEquals(0.03, extended.forecast(pair(wheat, extended.species(TWO).initial())).get(THREE).chance(), 1e-12);
    }

    @Test
    void multipleScoresAndIndependentReversedRoutesShareOnlyTheTopBonus() {
        var first = extended.species(ONE).initial();
        var paired = pair(wheat, first);
        var mixed = extended.forecast(paired);
        assertEquals(0.072, mixed.get(twin.species()).chance(), 1e-14);
        assertEquals(0.097716, mixed.get(TWO).chance(), 0.000001);
        assertFalse(mixed.containsKey(THREE));
        assertEquals(mixed, extended.forecast(paired.reversed()));
        var mutable = marked(wheat, Map.of("mutable", 3));
        var adjusted = extended.forecast(pair(mutable, first));
        assertEquals(0.072, adjusted.get(twin.species()).chance(), 1e-14);
        assertEquals(mixed.get(TWO).chance() * 1.30, adjusted.get(TWO).chance(), 1e-14);
        var enhanced = marked(extended.species(TWO).initial(), Map.of("mutable", 3, "woody", 3));
        var equal = extended.forecast(pair(enhanced, extended.species(PEER).initial()));
        assertEquals(0.06 * 1.75, equal.get(THREE).chance(), 1e-14);
        assertEquals(0.06 * 1.15, equal.get(SECOND).chance(), 1e-14);
        assertEquals(1, equal.values().stream().mapToDouble(CropForecast::chance).sum(), 1e-12);
    }

    @Test
    void sameTierAffinityOnlyBoostsDifferentSpeciesAndCanPassOnlyWithinTheTier() {
        var first = marked(extended.species(TWO).initial(), Map.of("affinity", 2, "legacy", 1));
        var second = extended.species(PEER).initial();
        var pair = pair(first, second);
        assertEquals(0.60, sprout(extended.forecast(pair)), 1e-12);
        assertEquals(0.50, sprout(extended.forecast(pair(first, first))), 1e-12);
        assertEquals(0.50, sprout(extended.forecast(pair(first, wheat))), 1e-12);
        var bloom = marked(second, Map.of("affinity", 1, "bloom", 1));
        assertEquals(0.72, sprout(extended.forecast(pair(first, bloom))), 1e-12);
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.59, 0.05, 0.8);
        var promoted = extended.detect(pair, 1, random).strain();
        assertEquals(3, extended.species(promoted.species()).tier());
        assertEquals(0, promoted.level("affinity"));
        when(random.nextDouble()).thenReturn(0.59, 0.13, 0.8);
        when(random.nextBoolean()).thenReturn(true);
        var backcross = extended.detect(pair, 1, random).strain();
        assertEquals(PEER, backcross.species());
        assertEquals(2, backcross.level("affinity"));
        when(random.nextDouble()).thenReturn(0.60);
        assertNull(extended.detect(pair, 1, random));
    }

    @ParameterizedTest
    @CsvSource({"1,1,75", "1,2,30", "2,2,8"})
    void secondLevelCeilingMergesAllHigherRollsWithoutRemovingDowngrades(int left, int right, int first) {
        var source = extended.species(TWO).initial();
        var parents = pair(marked(source, Map.of("affinity", left)), marked(source, Map.of("affinity", right)));
        var random = mock(RandomGenerator.class);
        int[] counts = new int[2];
        for (int ticket = 0; ticket < 100; ticket++) {
            when(random.nextDouble()).thenReturn(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.99);
            when(random.nextInt(100)).thenReturn(ticket);
            var child = extended.detect(parents, 1, random);
            assertNotNull(child);
            assertEquals(0, child.strain().potential());
            counts[child.strain().level("affinity") - 1]++;
        }
        assertArrayEquals(new int[]{first, 100 - first}, counts);
    }

    @Test
    void weedsUseTheOriginalRindLevelAndKeepOnlyTheAllowedPotential() {
        var seed = new CropStrain(THREE, 12, 120, 101, 100, 100, Map.of("rooted", 2, "rind", 3));
        for (int i = 0; i < 80; i++) {
            var plant = new CropPlant(new UUID(1, i), seed, 0, null, seed.growthMillis(), 2, 0, 0, 0, seed);
            var restored = CropData.field(CropData.field(CropFieldState.empty(0).planted(plant)), extended, 0);
            assertEquals(20, restored.plant().lossPercent());
            assertEquals(6, restored.plant().retainedPotential());
            var child = restored.plant().degraded();
            assertEquals(6, child.potential());
            assertEquals(new CropStrain.Stats(33, 33, 33), child.components().require(CropStrain.STATS));
            var expected = new Random(i);
            assertEquals(expected.nextInt(20) < 4 ? 0 : 3, child.level("rind"));
            assertEquals(expected.nextInt(20) < 4 ? 0 : 2, child.level("rooted"));
        }
    }

    @Test
    void forecastCombinesTheTwoLevelCapAndTheLastRemainingPlantTrait() {
        var single = new CropStrain(THREE, 11, 120, 100, 99, 97, Map.of("twist", 2));
        var forecast = extended.forecast(pair(single, single)).get(THREE);
        assertTrue(forecast.breakthrough() > 0);
        // 二级上限将同名遗传的三级并回二级。受损后只可能从 8% 的一级或 92% 的二级脱落。
        double lost = 0.0775 * (0.08 + 0.92 * 0.20);
        assertEquals(1 - forecast.breakthrough() * lost, forecast.special(), 1e-12);
        var both = new CropStrain(THREE, 11, 120, 100, 99, 97, Map.of("twist", 2, "rind", 3));
        assertEquals(1, extended.forecast(pair(both, both)).get(THREE).special(), 1e-12);
    }

    /**
     * 测试用多阶作物族。一对允许多个目标，允许亲本顺序不同。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.6.0
     * @version MC-1.8.0
     */
    @CropTraitScope(trait = "woody", include = "test:two")
    @CropTraitScope(trait = "rind", include = "test:three")
    @CropTraitScope(trait = "twist", include = "test:three")
    @CropTraitTarget(trait = "spring", targets = "test:two")
    @CropTraitTarget(trait = "woody", targets = "test:three")
    private record Family(CropSpecies sample, HybridFormula formula) implements ICropFamily {
        @Override
        public List<CropSpecies> species() {
            return List.of(plant(ONE, 1), plant(TWO, 2), plant(PEER, 2), plant(THREE, 3), plant(SECOND, 3),
                    plant(FOUR, 4));
        }

        private CropSpecies plant(NamespacedKey key, int tier) {
            return new CropSpecies(new CropStrain(key, 0, 120, 4, 4, 3, Map.of()), key.getKey(), key.getKey(),
                    tier, 1.5, null, sample.product(), sample.form(), null, strain -> 0, strain -> 0, List.of(),
                    formula.base(tier));
        }

        @Override
        public List<CropCross> crosses() {
            var wheat = sample.initial().species();
            var flower = new NamespacedKey("teaneko", "dandelion_seedling");
            return List.of(new CropCross(NekoCrops.CAT_TAIL, flower, TWO),
                    new CropCross(ONE, wheat, NekoCrops.CAT_TAIL, null, (a, b) -> 80),
                    new CropCross(wheat, ONE, TWO),
                    new CropCross(wheat, ONE, THREE),
                    new CropCross(TWO, PEER, THREE),
                    new CropCross(PEER, TWO, SECOND),
                    new CropCross(wheat, TWO, THREE),
                    new CropCross(wheat, THREE, FOUR));
        }
    }

    /**
     * 只移除回弹，不改动目标配对或其他特性。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    @CropTraitScope(trait = "spring", exclude = "teaneko:cat_tail")
    private static final class NoSpring implements ICropFamily {
        @Override
        public List<CropSpecies> species() {
            return List.of();
        }
    }
}
