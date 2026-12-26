package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropGenes;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropForecast;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 对照策划给出的精确案例，验证普通品系的起始潜力、三维补正、特性继承及实际出苗。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.1.0
 * @version MC-1.9.0
 */
class CropGenesTest {
    private final CropBreeding breeding = new CropBreeding(List.of(new NekoCrops(CropTestData.LABELS)));
    private final CropStrain wheat = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
    private final CropStrain flower = breeding.starter(Material.DANDELION).orElseThrow();
    private final CropStrain twin = breeding.species(NekoCrops.CAT_TAIL).initial();

    private CropForecast forecast(CropStrain a, CropStrain b) {
        return breeding.forecast(List.of(new CropParent(0, a, 0), new CropParent(8, b, 0))).get(a.species());
    }

    @Test
    void firstWheatHasExactlyTheCalibratedBreakthroughAndCurledLeafChances() {
        var same = breeding.forecast(List.of(new CropParent(0, wheat, 0), new CropParent(8, wheat, 0)));
        var first = same.get(wheat.species());
        assertEquals(0.5, same.values().stream().mapToDouble(CropForecast::perCheck).sum(), 1e-12);
        assertTrue(first.perCheck() < 0.5);
        assertEquals(0.244, first.breakthrough(), 1e-12);
        assertEquals(0.12784, first.special(), 1e-12);
        assertEquals(Map.of(0, 1.0), first.levels());
        var pair = List.of(new CropParent(0, wheat, 0), new CropParent(8, flower, 0));
        var species = breeding.forecast(pair);
        double fresh = species.entrySet().stream()
                .filter(entry -> !entry.getKey().equals(wheat.species()) && !entry.getKey().equals(flower.species()))
                .mapToDouble(entry -> entry.getValue().chance()).sum();
        assertTrue(fresh > 0.20);
        assertEquals((1 - fresh) / 2, species.get(wheat.species()).chance(), 1e-12);
        assertEquals((1 - fresh) / 2, species.get(flower.species()).chance(), 1e-12);
        var child = species.get(twin.species());
        assertEquals(child.growth(), species.get(wheat.species()).growth());
        assertEquals(child.yield(), species.get(flower.species()).yield());
        assertEquals(0.20, child.chance(), 1e-12);
        assertEquals(0.10, child.perCheck(), 1e-12);
        assertEquals(0.04, child.special(), 1e-12);
        assertEquals(0, child.breakthrough());
        assertEquals(5, child.growth().low());
        assertEquals(3, child.yield().low());
        assertEquals(3, child.resistance().low());
        assertEquals(0.28733, child.growth().plusOne(), 0.00001);
        assertEquals(0.27506, child.yield().minusOne(), 0.00001);
        assertEquals(0.7834, 1 - (1 - child.growth().down()) * (1 - child.yield().down())
                * (1 - child.resistance().down()), 0.0001);
    }

    @Test
    void chanceOfSproutingWeightsEachPairBeforeNormalizingTheSpeciesAndItsPotential() {
        var high = new CropStrain(twin.species(), 3, 189, 20, 20, 20, Map.of());
        var parents = List.of(new CropParent(0, wheat, 0), new CropParent(3, flower, 0), new CropParent(8, high, 0));
        var all = breeding.forecast(parents);
        assertEquals(1.0 / 3, all.values().stream().mapToDouble(CropForecast::perCheck).sum(), 1e-12);
        var tail = all.get(twin.species());
        // 只有后两对能沿用高亲潜力。三对的出苗率之和为 0.5 + 0.25 + 0.25。
        double retained = forecast(high, wheat).perCheck() + forecast(high, flower).perCheck();
        assertEquals(0.10 + retained, tail.chance(), 1e-12);
        assertEquals((0.10 + retained) / 3, tail.perCheck(), 1e-12);
        double equal = Math.pow(1 - 3.0 / 9, 2) * Math.pow(0.75, 9);
        assertEquals(retained * equal / (0.10 + retained), tail.levels().get(3), 1e-12);
        assertEquals(1, tail.levels().values().stream().mapToDouble(Double::doubleValue).sum(), 1e-12);
    }

    @Test
    void allRealLevelCombinationsNormalizeWithoutRoundingAwayTheRareTails() {
        for (int a = 0; a <= 21; a++) {
            for (int b = a; b <= 21; b++) {
                var first = new CropStrain(wheat.species(), a, 120, 4, 5, 2, Map.of());
                var second = new CropStrain(wheat.species(), b, 120, 4, 5, 2, Map.of());
                var forecast = forecast(first, second);
                assertEquals(forecast, forecast(second, first));
                assertEquals(1, forecast.levels().values().stream().mapToDouble(Double::doubleValue).sum(), 1e-12);
                assertEquals(b - a < 9, forecast.levels().containsKey(b));
                if (b - a >= 9 || b == 21) {
                    assertEquals(0, forecast.breakthrough());
                }
                if (a == 0 && b == 9) {
                    assertEquals(0.0000005, forecast.levels().get(8), 1e-16);
                    assertEquals(0.9887895, forecast.levels().get(3) + forecast.levels().get(4), 1e-12);
                }
            }
        }
    }

    @Test
    void previewKeepsEachLevelIncludingTheOneInTwoMillionBranch() {
        var high = new CropStrain(wheat.species(), 9, 120, 80, 80, 80, Map.of());
        var result = forecast(wheat, high);
        var points = result.growth().baselines();
        assertEquals(result.levels().keySet(), points.keySet());
        assertEquals(new CropForecast.Baseline(5, 5), points.get(0));
        assertEquals(new CropForecast.Baseline(11, 11), points.get(3));
        assertEquals(new CropForecast.Baseline(15, 15), points.get(4));
        assertEquals(new CropForecast.Baseline(31, 31), points.get(8));
        assertEquals(5, result.growth().low());
        assertEquals(31, result.growth().high());
        assertThrows(UnsupportedOperationException.class, points::clear);
    }

    @Test
    void previewCombinesOnlyActualBaselinesOfTheSameLevelAndWeightsEveryPair() {
        var slow = new CropStrain(wheat.species(), 0, 120, 1, 5, 2, Map.of());
        var fast = new CropStrain(wheat.species(), 0, 120, 5, 5, 2, Map.of());
        var all = breeding.forecast(List.of(new CropParent(0, slow, 0), new CropParent(1, slow, 0),
                new CropParent(8, fast, 0))).get(wheat.species());
        assertEquals(Map.of(0, new CropForecast.Baseline(1, 3)), all.growth().baselines());
        assertEquals(Map.of(0, new CropForecast.Baseline(5, 5)), all.yield().baselines());
        double odds = (forecast(slow, slow).growth().up() + 2 * forecast(slow, fast).growth().up()) / 3;
        assertEquals(odds, all.growth().up(), 1e-14);
    }

    @Test
    void fullAndBalancedWheatShareOnlyTheirConditionalBreakthroughRate() {
        var balanced = new CropStrain(wheat.species(), 11, 120, 100, 99, 97, Map.of());
        var full = new CropStrain(wheat.species(), 11, 120, 100, 100, 100, Map.of());
        var boosted = new CropStrain(wheat.species(), 11, 120, 100, 100, 100, Map.of("limit", 3));
        var late = new CropStrain(wheat.species(), 20, 120, 190, 189, 187, Map.of());
        assertEquals(0.01929375, forecast(balanced, balanced).breakthrough(), 1e-12);
        assertEquals(589.0 / 124875, forecast(late, late).breakthrough(), 1e-12);
        var same = forecast(full, full);
        assertEquals(0.10 * same.chance(), same.perCheck(), 1e-12);
        assertEquals(0.04384, same.breakthrough(), 0.00001);
        assertEquals(1.3 * same.breakthrough(), forecast(full, boosted).breakthrough(), 1e-12);
        assertEquals(forecast(full, boosted).breakthrough(), forecast(boosted, boosted).breakthrough(), 1e-12);
        var other = new CropStrain(flower.species(), 11, 100, 100, 100, 100, Map.of());
        assertEquals(same.breakthrough() / 1.1, forecast(other, other).breakthrough(), 1e-12);
    }

    @Test
    void mutationsResetPotentialEvenWhenBothParentsAreAtTheCeilingAndHaveExclusiveTraits() {
        var a = new CropStrain(wheat.species(), 21, 120, 200, 200, 200, Map.of("tillers", 2, "mutable", 3));
        var b = new CropStrain(flower.species(), 21, 100, 200, 200, 200, Map.of("fluff", 3, "mutable", 2));
        var parents = List.of(new CropParent(0, a, 0), new CropParent(1, b, 0));
        var odds = breeding.forecast(parents);
        var child = odds.get(twin.species());
        double other = odds.entrySet().stream().filter(entry -> !entry.getKey().equals(twin.species())
                        && !entry.getKey().equals(a.species()) && !entry.getKey().equals(b.species()))
                .mapToDouble(entry -> entry.getValue().chance()).sum();
        assertTrue(other > 0.04);
        assertEquals(0.30 - other, child.chance(), 1e-12);
        assertEquals(Map.of(0, 1.0), child.levels());
        assertEquals(0, child.breakthrough());
        assertEquals(5, child.growth().high());
        assertEquals(0.10, child.growth().down(), 1e-12);
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.0, child.chance() / 2, 0.9999);
        when(random.nextInt(100)).thenReturn(25);
        var seed = breeding.detect(parents, 1, random).strain();
        assertEquals(twin.species(), seed.species());
        assertEquals(0, seed.potential());
        assertEquals(Map.of("mutable", 3), seed.traits());
        assertEquals(5, seed.growth());
        assertEquals(5, seed.resistance());
        assertEquals(171, seed.baseSeconds());
    }

    /** 穷举四张等概率时长签，使用高潜力亲本区分新种遗传结果与模板三维。 */
    @ParameterizedTest
    @CsvSource({
            "wood_grass,   fire_wheat,   gel_flower,   228,240,252",
            "bamboo_grass, fire_wheat,   brine_reed,   228,240,252",
            "oak_sapling,  wood_grass,   wood_grass,   266,280,294",
            "birch_sapling,wood_grass,   bamboo_grass, 266,280,294",
            "cherry_sapling,wood_grass,  bamboo_grass, 266,280,294",
            "willow_sapling,wood_grass,  bamboo_grass, 266,280,294"
    })
    void woodOffspringDrawOneOfFourDurationTicketsAndInheritStats(
            String species, String first, String second, int fast, int standard, int slow) {
        var target = new NamespacedKey("teaneko", species);
        var parents = List.of(woodParent(0, first), woodParent(8, second));
        var odds = breeding.forecast(parents);
        var result = odds.get(target);
        assertNotNull(result, species);
        assertEquals(Map.of(0, 1.0), result.levels());
        assertEquals(0.0, result.breakthrough());
        double lower = odds.entrySet().stream().takeWhile(entry -> !entry.getKey().equals(target))
                .mapToDouble(entry -> entry.getValue().chance()).sum();
        double selection = lower + result.chance() / 2;
        var seconds = List.of(fast, standard, standard, slow);
        for (int ticket = 0; ticket < seconds.size(); ticket++) {
            var random = mock(RandomGenerator.class);
            when(random.nextDouble()).thenReturn(0.0, selection, Math.nextDown(1.0));
            when(random.nextInt(4)).thenReturn(ticket);
            var birth = breeding.detect(parents, 1, random);
            assertNotNull(birth, species);
            var seed = birth.strain();
            assertEquals(target, seed.species());
            assertEquals(seconds.get(ticket), seed.baseSeconds());
            assertEquals(0, seed.potential());
            assertEquals(new CropStrain.Stats(5, 5, 5), seed.components().require(CropStrain.STATS));
            breeding.species(target).validate(seed);
        }
    }

    private CropParent woodParent(int slot, String species) {
        var initial = breeding.species(new NamespacedKey("teaneko", species)).initial();
        var high = new CropStrain(initial.species(), 3, initial.baseSeconds(), 20, 20, 20, Map.of());
        return new CropParent(slot, high, 0);
    }

    @Test
    void legacyProtectionTakesPriorityOverSharedTraitsAndOnlyAppliesWithinTheTargetFamily() {
        HybridBaseline.restore(breeding);
        var left = new CropStrain(twin.species(), 0, 189, 4, 4, 3, Map.of("legacy", 1, "spring", 2));
        var right = new CropStrain(twin.species(), 0, 171, 4, 4, 3, Map.of("legacy", 1, "reserve", 1));
        assertEquals(1, forecast(left, right).special());
        var random = new Random(12);
        var parents = List.of(new CropParent(0, left, 0), new CropParent(8, right, 0));
        for (int i = 0; i < 128; i++) {
            var child = breeding.detect(parents, 1000, random).strain();
            assertEquals(2, child.traits().size());
            assertTrue(child.level("spring") >= 2);
            assertEquals(1, child.level("reserve"));
            assertTrue(Set.of(171, 189).contains(child.baseSeconds()));
        }
        var locked = new CropStrain(wheat.species(), 0, 120, 1, 1, 1, Map.of("locked", 1, "mutable", 3));
        var pair = List.of(new CropParent(0, locked, 0), new CropParent(5, flower, 0));
        assertFalse(breeding.forecast(pair).containsKey(twin.species()));
        assertEquals(0, forecast(locked, flower).special());
    }

    @Test
    void singleSidedInheritanceAndSharedUpgradeUseTheSameSpecialAppearance() {
        var marked = new CropStrain(twin.species(), 21, 180, 4, 4, 3, Map.of("spring", 1));
        var plain = new CropStrain(twin.species(), 21, 180, 4, 4, 3, Map.of());
        var type = breeding.species(twin.species());
        assertEquals(0.52, forecast(marked, plain).special(), 1e-12);
        var pair = List.of(new CropParent(0, marked, 0), new CropParent(1, marked, 0));
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.5);
        when(random.nextInt(100)).thenReturn(74);
        var unchanged = breeding.detect(pair, 1000, random).strain();
        when(random.nextInt(100)).thenReturn(75);
        var upgraded = breeding.detect(pair, 1000, random).strain();
        assertEquals(1, unchanged.level("spring"));
        assertEquals(2, upgraded.level("spring"));
        assertEquals(type.model(unchanged), type.model(upgraded));
        assertEquals("直尾", type.appearance(plain));
        assertEquals("卷尾", type.appearance(upgraded));
        assertEquals(type.model(marked), type.model(upgraded));
        assertNotEquals(type.model(plain), type.model(marked));
    }

    @ParameterizedTest
    @CsvSource({
            "0,0.10,1,1,0", "0,0.30,2,0,0", "0,0.60,1,0,1", "0,0.87,0,0,0", "0,0.97,1,0,-1",
            "3,0.75,1,0,1", "3,0.81,0,0,0", "3,0.87,1,0,-1",
            "11,0.60,1,0,1", "11,0.75,0,0,0", "11,0.77,1,0,-1"
    })
    void breakthroughChoosesOneChangeUsingTheNewLevel(int level, double change, int tillers, int mutable, int delta) {
        int limit = CropStrain.Cultivation.limit(level);
        var seed = new CropStrain(wheat.species(), level, 120, limit, limit, limit, Map.of("tillers", 1));
        var child = breakthrough(seed, seed, change, 0);
        assertEquals(level + 1, child.potential());
        assertEquals(tillers, child.level("tillers"));
        assertEquals(mutable, child.level("mutable"));
        assertEquals(limit + 4 + delta, child.growth());
        assertEquals(limit + 4 + Math.min(0, delta), child.yield());
        assertEquals(child.yield(), child.resistance());
    }

    @ParameterizedTest
    @CsvSource({
            "0,2639999,101,98,101,true", "0,2640000,100,98,101,false",
            "1,217799,99,101,101,true", "1,217800,99,100,101,false",
            "2,0,99,98,105,false"
    })
    void resistanceCanTriggerBreakthroughButOnlyFinalGrowthAndYieldCauseRisk(
            int axis, int ticket, int growth, int yield, int resistance, boolean risk) {
        var parent = new CropStrain(wheat.species(), 11, 120, 99, 98, 97, Map.of());
        var parents = List.of(new CropParent(0, parent, 0), new CropParent(8, parent, 0));
        var random = mock(RandomGenerator.class);
        // 只有抗性先越界到 101。升到 12 级后，生长须再加 2 点、产量须再加 3 点才有变草风险。
        when(random.nextDouble()).thenReturn(0.0, 0.9, 0.0, 0.5, 0.5, Math.nextDown(1.0), 0.0, 0.0, 0.5);
        when(random.nextInt(3)).thenReturn(axis);
        when(random.nextInt(8_000_000)).thenReturn(ticket);
        var result = breeding.detect(parents, 1, random);
        assertNotNull(result);
        var child = result.strain();
        assertEquals(12, child.potential());
        assertEquals(new CropStrain.Stats(growth, yield, resistance), child.components().require(CropStrain.STATS));
        assertEquals(risk, child.weedChance() > 0);
        assertEquals(parent, result.pedigree().baseline());
        assertEquals(parent, result.pedigree().first().strain());
        assertEquals(parent, result.pedigree().second().strain());
    }

    @ParameterizedTest
    @CsvSource({
            "1,0.5,15,14", "11,0.5,108,104", "11,0.99,100,100", "20,0.5,198,194", "21,0.5,200,200"
    })
    void theFirstThreeCropsKeepTheirFinalStatsAndOriginalPedigreeAfterReload(
            int level, double branch, int growth, int other) {
        for (var source : List.of(wheat, flower, twin)) {
            int limit = CropStrain.Cultivation.limit(level);
            var parent = new CropStrain(source.species(), level, source.baseSeconds(), limit, limit, limit, Map.of());
            var parents = List.of(new CropParent(0, parent, 0), new CropParent(8, parent, 0));
            var random = mock(RandomGenerator.class);
            double high = Math.nextDown(1.0);
            when(random.nextDouble()).thenReturn(0.0, 0.9, 0.0, high, high, high, 0.0, 0.0, branch);
            var result = breeding.detect(parents, 1, random);
            assertNotNull(result);
            var child = result.strain();
            assertEquals(Math.min(21, level + 1), child.potential());
            assertEquals(new CropStrain.Stats(growth, other, other), child.components().require(CropStrain.STATS));
            assertEquals(parent, result.pedigree().baseline());
            verify(random, times(level == 21 ? 0 : 1)).nextInt(8_000_000);
            var plant = CropPlant.start(breeding.species(child.species()), child, 1, result.pedigree());
            var field = CropFieldState.rack(0).planted(plant);
            assertEquals(field, CropData.field(CropData.field(field), breeding, 2));
            assertEquals(child, CropData.seed(CropData.seed(child), child.species(), breeding));
        }
    }

    @Test
    void boldAddsToTheHigherLimitBonusAndTransfersEightPointsFromGrowthToSetback() {
        var plain = new CropStrain(wheat.species(), 11, 120, 100, 100, 100, Map.of());
        var bold = new CropStrain(wheat.species(), 11, 120, 100, 100, 100, Map.of("limit", 3, "bold", 1));
        var normal = new CropStrain(wheat.species(), 11, 120, 100, 100, 100, Map.of("limit", 3));
        double base = forecast(plain, plain).breakthrough();
        assertEquals(1.5 * base, forecast(bold, normal).breakthrough(), 1e-12);
        assertEquals(1.5 * base, forecast(bold, bold).breakthrough(), 1e-12);
        assertEquals(105, breakthrough(normal, normal, 0.63, 0).growth());
        var lost = breakthrough(bold, bold, 0.63, 0);
        assertEquals(1, lost.traits().size());
        assertEquals(104, lost.growth());
        var reduced = breakthrough(bold, bold, 0.70, 12);
        assertEquals(12, reduced.potential());
        assertEquals(bold.traits(), reduced.traits());
        assertEquals(new CropStrain.Stats(103, 103, 103), reduced.components().require(CropStrain.STATS));
    }

    @Test
    void firstBreakthroughGuaranteeLockAndProtectedLossEachHaveOneOutcome() {
        var plain = new CropStrain(wheat.species(), 0, 120, 5, 5, 5, Map.of());
        var first = breakthrough(plain, plain, 0.99, 60);
        assertEquals(Map.of("tillers", 1), first.traits());
        assertEquals(9, first.growth());
        var lock = new CropStrain(wheat.species(), 0, 120, 5, 5, 5, Map.of("locked", 1));
        var child = breakthrough(lock, plain, 0.01, 60);
        assertEquals(1, child.potential());
        assertTrue(child.traits().isEmpty());
        assertEquals(10, child.growth());
        var left = new CropStrain(wheat.species(), 0, 120, 5, 5, 5, Map.of("legacy", 1, "tillers", 2));
        var right = new CropStrain(wheat.species(), 0, 120, 5, 5, 5, Map.of("legacy", 1, "reserve", 1));
        var protectedSeed = breakthrough(left, right, 0.88, 60);
        assertEquals(Map.of("tillers", 2, "reserve", 1), protectedSeed.traits());
        assertEquals(1, protectedSeed.potential());
        assertEquals(new CropStrain.Stats(8, 8, 8), protectedSeed.components().require(CropStrain.STATS));
    }

    /** 固定为两株同族满点亲本，三项均补正四点并命中突破，单独控制突破变化。 */
    private CropStrain breakthrough(CropStrain left, CropStrain right, double change, int choice) {
        var parents = List.of(new CropParent(0, left, 0), new CropParent(8, right, 0));
        var random = mock(RandomGenerator.class);
        double plusFour = Math.nextDown(1.0);
        var draws = when(random.nextDouble()).thenReturn(0.0);
        if (breeding.forecast(parents).size() > 1) {
            draws = draws.thenReturn(0.9);
        }
        draws.thenReturn(0.0, plusFour, plusFour, plusFour, 0.0, 0.0, change);
        when(random.nextInt(100)).thenReturn(choice);
        when(random.nextInt(8_000_000)).thenReturn(7_999_999);
        var result = breeding.detect(parents, 1, random);
        assertNotNull(result);
        assertEquals(left.potential(), result.pedigree().baseline().potential());
        return result.strain();
    }

    @Test
    void oldNotationRemainsReadableButNoOrdinarySeedRequiresLoci() {
        assertEquals("Gg Yy Rr Tt", CropGenes.parse("gG yY rR tT").notation());
        assertThrows(IllegalArgumentException.class, () -> CropGenes.parse("invalid"));
        assertFalse(wheat.components().has(CropStrain.HISTORY));
        assertTrue(wheat.traits().isEmpty());
        assertThrows(IllegalArgumentException.class, () ->
                new CropStrain(wheat.species(), 0, 120, 6, 1, 1, Map.of()));
        assertThrows(IllegalArgumentException.class, () ->
                new CropStrain(wheat.species(), 21, 120, 201, 1, 1, Map.of()));
        assertThrows(IllegalArgumentException.class, () ->
                new CropStrain(wheat.species(), 1, 120, 1, 1, 1, Map.of("a", 1, "b", 1, "c", 1)));
    }
}
