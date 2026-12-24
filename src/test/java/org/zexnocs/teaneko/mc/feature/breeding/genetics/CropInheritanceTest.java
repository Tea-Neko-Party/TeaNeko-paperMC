package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.zexnocs.teaneko.mc.feature.breeding.CropTestData;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;

import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 精确核对单方入选、分支内互斥、两槽竞争与传承。预览和实际杂交另走选育服务。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
class CropInheritanceTest {
    // 最小非零门槛是升到 2 级回落 4 点的概率，恰好为八百万分之一。
    private static final int TICKETS = 8_000_000;
    private final CropBreeding breeding = CropTestData.breeding();
    private final CropSpecies wheat = breeding.species(breeding.starter(Material.WHEAT_SEEDS).orElseThrow().species());

    private CropStrain strain(Map<String, Integer> traits) {
        return new CropStrain(wheat.initial().species(), 11, 120, 100, 100, 100, traits);
    }

    @Test
    void fourDifferentRatesOnlyShareTheSlotsOfTheirOwnBranch() {
        var left = strain(Map.of("limit", 2, "reserve", 1));
        var right = strain(Map.of("fertile", 2, "clean", 1));
        var distribution = new CropInheritance(wheat, left, right).outcomes;
        assertEquals(distribution, new CropInheritance(wheat, right, left).outcomes);
        double[] slots = new double[3];
        distribution.forEach((traits, chance) -> slots[traits.size()] += chance);
        assertArrayEquals(new double[]{0.10725, 0.32425, 0.5685}, slots, 1e-12);
        assertEquals(0.10908333333333334, distribution.get(Map.of("limit", 2, "fertile", 2)), 1e-12);
        var two = new CropInheritance(wheat, strain(Map.of("limit", 2)), strain(Map.of("fertile", 2)));
        assertEquals(0.20, two.outcomes.get(Map.of("limit", 2, "fertile", 2)), 1e-12);
    }

    @Test
    void eachOppositePairIsResolvedBeforeTakingTwoSlots() {
        var early = Map.of("early", 3);
        var late = Map.of("late", 1);
        var pair = new CropInheritance(wheat, strain(early), strain(late)).outcomes;
        assertEquals(0.245, pair.get(Map.of()), 1e-12);
        assertEquals(0.2025, pair.get(early), 1e-12);
        assertEquals(0.5525, pair.get(late), 1e-12);
        var both = new CropInheritance(wheat, strain(Map.of("early", 3, "fertile", 1)),
                strain(Map.of("late", 1, "shriveled", 1))).outcomes;
        assertEquals(9, both.size());
        assertEquals(0.245 * 0.175, both.get(Map.of()), 1e-12);
        assertEquals(0.2025 * 0.3375, both.get(Map.of("early", 3, "fertile", 1)), 1e-12);
        assertEquals(0.5525 * 0.3375, both.get(Map.of("late", 1, "fertile", 1)), 1e-12);
        assertEquals(0.2025 * 0.4875, both.get(Map.of("early", 3, "shriveled", 1)), 1e-12);
        assertEquals(0.5525 * 0.4875, both.get(Map.of("late", 1, "shriveled", 1)), 1e-12);
    }

    @Test
    void protectionWorksEvenWhenTheLegacyTraitDoesNotGetTheSecondSlot() {
        var left = strain(Map.of("legacy", 1, "early", 3));
        var right = strain(Map.of("legacy", 1, "late", 1));
        var tied = new CropInheritance(wheat, left, right);
        assertEquals(Map.of(left.traits(), 0.5, right.traits(), 0.5), tied.outcomes);
        var single = new CropInheritance(wheat, left, strain(Map.of("late", 1, "clean", 1))).outcomes;
        assertEquals(3, single.size());
        assertEquals(0.3575, single.get(Map.of("early", 3)), 1e-12);
        assertEquals(0.37125, single.get(left.traits()), 1e-12);
        assertEquals(0.27125, single.get(Map.of("early", 3, "clean", 1)), 1e-12);
    }

    @Test
    void changingOnlyTheCompetingTraitChangesBothAppearanceAndForecast() {
        var left = strain(Map.of("tillers", 1, "locked", 1));
        var right = strain(Map.of("bloom", 1, "early", 3));
        var parents = List.of(new CropParent(1, left, 0), new CropParent(3, right, 0));
        double expected = 0.5 * (0.60 + 0.325 * 2 / 3 + 0.075 / 2);
        assertEquals(expected, new CropTraits(wheat, left, right).specialChance(0), 1e-12);
        var young = new CropStrain(left.species(), 11, 120, 10, 10, 10, left.traits());
        var other = new CropStrain(right.species(), 11, 120, 10, 10, 10, right.traits());
        var peaceful = List.of(new CropParent(1, young, 0), new CropParent(3, other, 0));
        assertEquals(expected, breeding.forecast(peaceful).get(left.species()).special(), 1e-12);
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.0, 0.0, 0.0, 0.0, 0.0, Math.nextDown(1.0), 0.99);
        var actual = breeding.detect(parents, 1, random);
        assertNotNull(actual);
        assertEquals(2, actual.strain().traits().size());
    }

    @ParameterizedTest
    @CsvSource({
            "1,1,75,25,0", "1,2,30,68,2", "1,3,10,40,50",
            "2,2,8,84,8", "2,3,0,25,75", "3,3,0,12,88"
    })
    void matchedLevelsUseEveryTicketOnceAndDoNotDependOnParentOrder(int low, int high, int first, int second,
                                                                    int third) {
        var left = strain(Map.of("tillers", low));
        var right = strain(Map.of("tillers", high));
        for (var pair : List.of(new CropInheritance(wheat, left, right), new CropInheritance(wheat, right, left))) {
            assertEquals(Map.of(Map.of("tillers", high), 1.0), pair.outcomes);
            var random = mock(RandomGenerator.class);
            int[] tickets = new int[3];
            for (int i = 0; i < 100; i++) {
                when(random.nextInt(100)).thenReturn(i);
                int level = pair.levels(Map.of("tillers", high), random).get("tillers");
                tickets[level - 1]++;
            }
            assertArrayEquals(new int[]{first, second, third}, tickets);
        }
    }

    @Test
    void legacyProtectsItsOwnLevelButDoesNotGuaranteeTheOtherParentsHigherRank() {
        var low = strain(Map.of("tillers", 1, "legacy", 1));
        var high = strain(Map.of("tillers", 3, "legacy", 1));
        var random = mock(RandomGenerator.class);
        var selected = Map.of("tillers", 3);
        var one = new CropInheritance(wheat, low, strain(selected));
        var other = new CropInheritance(wheat, strain(Map.of("tillers", 1)), high);
        var both = new CropInheritance(wheat, low, high);
        assertEquals(1, one.levels(selected, random).get("tillers"));
        assertEquals(3, other.levels(selected, random).get("tillers"));
        assertEquals(high.traits(), both.levels(high.traits(), random));
        var middle = strain(Map.of("tillers", 2, "legacy", 1));
        var protectedPair = new CropInheritance(wheat, middle, middle);
        assertEquals(2, protectedPair.levels(middle.traits(), random).get("tillers"));
        when(random.nextInt(100)).thenReturn(92);
        assertEquals(3, protectedPair.levels(middle.traits(), random).get("tillers"));
    }

    @Test
    void reinforcementOnlyChoosesAnEligibleSlotAndNeverPromotesTwice() {
        var one = strain(Map.of("early", 1, "plump", 1));
        var pair = new CropTraits(wheat, one, one);
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.0, 0.30, 0.0, 0.30, 0.0, 0.30);
        when(random.nextInt(100)).thenReturn(90, 95, 90, 50, 0);
        when(random.nextInt(TICKETS)).thenReturn(TICKETS - 1);
        int[] stats = {101, 102, 103};
        assertEquals(Map.of("early", 2, "plump", 2), pair.draw(stats, 12, random));
        assertArrayEquals(new int[]{102, 102, 103}, stats);
        assertEquals(Map.of("early", 2, "plump", 2), pair.draw(stats, 12, random));
        assertArrayEquals(new int[]{102, 102, 103}, stats);
        var uneven = new CropTraits(wheat, strain(Map.of("early", 1)), strain(Map.of("early", 3)));
        assertEquals(Map.of("early", 2), uneven.draw(stats, 12, random));
        verify(random, times(5)).nextInt(100);
    }

    @Test
    void everyPotentialLevelTransfersSixQuartersOfAPointFromGrowthToLossAndSetback() {
        var one = strain(Map.of("tillers", 1));
        var pair = new CropTraits(wheat, one, one);
        for (int level = 1; level <= CropStrain.Cultivation.MAX; level++) {
            int[] results = new int[5];
            for (int ticket = 0; ticket < 400; ticket++) {
                int[] points = {4, 5, 1};
                var traits = pair.draw(points, level, new Ticket((ticket + 0.5) / 400, TICKETS - 1));
                if (traits.containsKey("mutable")) {
                    results[0]++;
                } else if (traits.getOrDefault("tillers", 0) == 2) {
                    results[1]++;
                } else if (!traits.containsKey("tillers")) {
                    results[2]++;
                } else if (points[0] == 5) {
                    results[3]++;
                } else {
                    assertArrayEquals(new int[]{3, 4, 1}, points);
                    results[4]++;
                }
            }
            int steps = level - 1;
            assertArrayEquals(new int[]{100, 60, 20 + steps, 180 - 6 * steps, 40 + 5 * steps}, results);
            // 实抽固定继承为一级。预览还要计入升为二级的四分之一，其中只有五分之一会脱落。
            assertEquals(1 - 0.80 * results[2] / 400.0, pair.specialChance(level), 1e-12);
        }
    }

    @ParameterizedTest
    @CsvSource({
            "1,1,0.062", "1,2,0.033852", "1,3,0.0155",
            "2,2,0.019468", "2,3,0.0062", "3,3,0.004588"
    })
    void onlyLosingTheLastPlantTraitRemovesTheSpecialShape(int low, int high, double lost) {
        var id = wheat.initial().species();
        var left = new CropStrain(id, 11, 120, 100, 99, 97, Map.of("tillers", low));
        var right = new CropStrain(id, 11, 120, 100, 99, 97, Map.of("tillers", high));
        var pair = new CropTraits(wheat, left, right);
        assertEquals(1, pair.specialChance(0), 1e-12);
        assertEquals(1 - lost, pair.specialChance(12), 1e-12);
        assertEquals(1 - lost, new CropTraits(wheat, right, left).specialChance(12), 1e-12);
        var forecast = breeding.forecast(List.of(new CropParent(1, left, 0), new CropParent(3, right, 0))).get(id);
        assertEquals(0.01929375, forecast.breakthrough(), 1e-12);
        assertEquals(1 - 0.01929375 * lost, forecast.special(), 1e-12);
    }

    @Test
    void damageUsesTheInheritedLevelAndChangesAtMostOneRankWithoutChangingPoints() {
        var one = strain(Map.of("tillers", 1));
        var three = strain(Map.of("tillers", 3));
        var promoted = new CropTraits(wheat, one, one);
        var mature = new CropTraits(wheat, three, three);
        var random = mock(RandomGenerator.class);
        // 两株一级先升到二级，两株三级先保级、再抽一次遗传降级。边界值归入降一级。
        when(random.nextInt(100)).thenReturn(75, 75, 99, 99, 0);
        when(random.nextDouble()).thenReturn(0.0, 0.72, Math.nextDown(0.20), 0.0, 0.72, 0.20,
                0.0, 0.72, Math.nextDown(0.04), 0.0, 0.72, 0.04, 0.0, 0.72, 0.20);
        int[] points = {104, 100, 100};
        assertTrue(promoted.draw(points, 12, random).isEmpty());
        assertEquals(one.traits(), promoted.draw(points, 12, random));
        assertTrue(mature.draw(points, 12, random).isEmpty());
        assertEquals(Map.of("tillers", 2), mature.draw(points, 12, random));
        assertEquals(one.traits(), mature.draw(points, 12, random));
        assertArrayEquals(new int[]{104, 100, 100}, points);
    }

    @Test
    void damageSharesTwoUnprotectedSlotsAndNeverTargetsTheOneProtectedByLegacy() {
        var both = strain(Map.of("tillers", 3, "early", 3));
        var shared = new CropTraits(wheat, both, both);
        assertEquals(1 - 0.004588 / 2, shared.specialChance(12), 1e-12);
        var random = mock(RandomGenerator.class);
        when(random.nextInt(100)).thenReturn(99);
        when(random.nextInt(2)).thenReturn(0, 1);
        when(random.nextDouble()).thenReturn(0.0, 0.72, 0.5, 0.0, 0.72, 0.5, 0.0, 0.72, 0.0, 0.72);
        int[] points = {104, 100, 100};
        assertEquals(Map.of("tillers", 3, "early", 2), shared.draw(points, 12, random));
        assertEquals(Map.of("tillers", 2, "early", 3), shared.draw(points, 12, random));

        var protectedParent = strain(Map.of("legacy", 1, "tillers", 3));
        var protectedPair = new CropTraits(wheat, protectedParent, protectedParent);
        assertEquals(1, protectedPair.specialChance(12), 1e-12);
        assertEquals(Map.of("tillers", 3), protectedPair.draw(points, 12, random));
        assertArrayEquals(new int[]{104, 100, 100}, points);
        var protectedBoth = new CropTraits(wheat, protectedParent, strain(Map.of("legacy", 1, "early", 3)));
        assertEquals(both.traits(), protectedBoth.draw(points, 12, random));
        assertArrayEquals(new int[]{100, 96, 96}, points);
        verify(random).nextInt(TICKETS);
    }

    @Test
    void allLevelsUseTheSameDrawForNestedThresholdsAndProtectTheLowerBound() {
        var full = strain(Map.of("reserve", 1, "clean", 1));
        var pair = new CropTraits(wheat, full, full);
        for (int level = 1; level <= CropStrain.Cultivation.MAX; level++) {
            double x = (level - 1) / 20.0;
            for (boolean gain : List.of(true, false)) {
                double share = gain ? 1 : 1.0 / 3;
                double[] thresholds = {0.60 * x, 0.09 * x * x, 0.003 * x * x * x};
                for (int i = 0; i < thresholds.length; i++) {
                    int edge = (int) Math.round(TICKETS * thresholds[i] * share);
                    for (int draw : new int[]{Math.max(0, edge - 1), edge}) {
                        int amount = level == 1 ? 1 : i + (draw < edge ? 2 : 1);
                        int[] points = {5, 3, 1};
                        assertEquals(full.traits(), pair.draw(points, level, new Ticket(gain ? 0.5 : 0.99, draw)));
                        int[] expected = gain ? new int[]{5 + amount, 3, 1}
                                : new int[]{5 - amount, Math.max(1, 3 - amount), 1};
                        assertArrayEquals(expected, points, "新潜力 " + level + "，抽签 " + draw);
                    }
                }
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"0.10,0", "0.30,1", "0.50,2"})
    void unavailableAdditionAndReinforcementUseTheNormalGainAndNeverRedistribute(double branch, int axis) {
        var full = strain(Map.of("reserve", 1, "clean", 1));
        var pair = new CropTraits(wheat, full, full);
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.0, branch);
        when(random.nextInt(3)).thenReturn(axis);
        int[] points = {14, 11, 9};
        int[] expected = {14, 11, 9};
        expected[axis] = Math.min(15, expected[axis] + 4);
        assertEquals(full.traits(), pair.draw(points, 2, random));
        assertArrayEquals(expected, points);
        verify(random).nextInt(3);
        verify(random).nextInt(TICKETS);
    }

    @ParameterizedTest
    @CsvSource({"0.72", "0.95"})
    void missingDamageTargetAndDirectSetbackShareOneDrawForAllThreePoints(double branch) {
        var empty = strain(Map.of());
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.0, branch);
        when(random.nextInt(TICKETS)).thenReturn(8_000);
        int[] points = {2, 17, 9};
        assertTrue(new CropTraits(wheat, empty, empty).draw(points, 12, random).isEmpty());
        assertArrayEquals(new int[]{1, 14, 6}, points);
        verify(random).nextInt(TICKETS);
        verify(random, never()).nextInt(3);
    }

    @Test
    void highestPotentialStillLeavesOnePercentForPointsWithSpiritAndBold() {
        var first = strain(Map.of("spirit", 3, "bold", 1));
        var pair = new CropTraits(wheat, first, first);
        int[] values = {190, 190, 190};
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.0, 0.465, 0.0, 0.48, 0.0, 0.58);
        when(random.nextInt(TICKETS)).thenReturn(TICKETS - 1);
        when(random.nextInt(100)).thenReturn(90);
        assertEquals(first.traits(), pair.draw(values, 21, random));
        assertArrayEquals(new int[]{191, 190, 190}, values);
        assertEquals(1, pair.draw(values, 21, random).size());
        assertArrayEquals(new int[]{191, 190, 190}, values);
        assertEquals(first.traits(), pair.draw(values, 21, random));
        assertArrayEquals(new int[]{190, 189, 189}, values);
    }

    /**
     * 将突破分支与点数幅度独立固定。其余整数取零，保证分蘖保级且新增时取得易变。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private record Ticket(double roll, int magnitude) implements RandomGenerator {
        @Override
        public int nextInt(int bound) {
            return bound == TICKETS ? magnitude : 0;
        }

        @Override
        public long nextLong() {
            return 0;
        }

        @Override
        public double nextDouble() {
            return roll;
        }
    }

    @Test
    void hittingAnOppositeNeverReplacesOrRedrawsAndOnlyABreakthroughAddsPoints() {
        var mother = strain(Map.of("late", 1));
        var pair = new CropTraits(wheat, mother, mother);
        var random = mock(RandomGenerator.class);
        when(random.nextLong(60)).thenReturn(37L);
        int[] stats = {101, 102, 103};
        assertEquals(mother.traits(), CropTraits.direct(wheat, mother, random).traits());
        assertEquals(mother.traits(), pair.draw(stats, 0, random));
        assertArrayEquals(new int[]{101, 102, 103}, stats);
        assertEquals(mother.traits(), pair.draw(stats, 12, random));
        assertArrayEquals(new int[]{105, 102, 103}, stats);
        verify(random).nextInt(TICKETS);
        verify(random, times(3)).nextLong(60);
    }
}
