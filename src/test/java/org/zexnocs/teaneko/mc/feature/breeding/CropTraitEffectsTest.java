package org.zexnocs.teaneko.mc.feature.breeding;

import com.google.common.io.ByteStreams;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 验证实际抽取、田间时间锚点、原格式读取、按比例修正及特性生效顺序。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
class CropTraitEffectsTest {
    private final CropBreeding rules = CropTestData.breeding();
    private final CropSpecies wheat = rules.species(rules.starter(Material.WHEAT_SEEDS).orElseThrow().species());

    private CropStrain strain(Map<String, Integer> traits) {
        return new CropStrain(wheat.initial().species(), 11, 120, 100, 100, 100, traits);
    }

    @Test
    void harvestTimesAndActualExtraRollsAgreeWithTheDisplayedRates() {
        var rich = strain(Map.of("early", 3, "plump", 3));
        assertEquals(78_960, rich.growthMillis());
        assertEquals(0.56, rich.extraYield(), 1e-12);
        assertEquals(0.428, strain(Map.of("sparse", 1, "plump", 3)).extraYield(), 1e-12);
        var tradeoff = strain(Map.of("leggy", 1, "seedy", 1));
        assertEquals(83_160, tradeoff.growthMillis());
        assertEquals(0.3, tradeoff.extraYield(), 1e-12);
        assertEquals(0.92, tradeoff.seedChance(), 1e-12);
        assertEquals(0.82, strain(Map.of("seedy", 1, "shriveled", 1)).seedChance(), 1e-12);
        assertEquals(1, strain(Map.of("seedy", 1, "fertile", 3)).seedChance());
        assertEquals(92_400, strain(Map.of("late", 1)).growthMillis());
        assertEquals(0, rich.weedChance());
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.5, 0.119, 0.8, 0.8);
        var success = CropHarvest.roll(wheat, rich, true, 0, false, random);
        assertEquals(2, success.products());
        assertEquals(0, success.seeds());
        when(random.nextDouble()).thenReturn(0.9, 0.12, 0.79, 0.79);
        assertEquals(1, CropHarvest.roll(wheat, rich, true, 0, false, random).products());
        when(random.nextDouble()).thenReturn(0.499, 0.9, 0.9);
        assertEquals(2, CropHarvest.roll(wheat, rich, true, 0, false, random).products());
        verify(random, times(11)).nextDouble();
    }

    @Test
    void shadeScalesTheLossAndKeepsEveryFractionAcrossChangesAndReloads() {
        var seed = strain(Map.of("shade", 3));
        var plant = CropPlant.start(wheat, seed, 100, null).affected(3, 100);
        assertEquals(120_100, plant.matureAt());
        assertEquals(50, plant.percent(60_100));
        var moved = plant.affected(1, 1001);
        assertEquals(901 * 14, moved.units());
        var state = CropFieldState.empty(0).planted(moved);
        var restored = CropData.field(CropData.field(state), rules, 1241).plant();
        assertEquals(moved, restored);
        var cleared = restored.affected(0, 1241);
        assertEquals(901 * 14 + 240 * 18, cleared.units());
        assertEquals(1241 + Math.ceilDiv(84_000 * 20 - cleared.units(), 20), cleared.matureAt());
        var tall = new CropStrain(seed.species(), 21, 120, 200, 200, 200, Map.of("shade", 3));
        var weed = new CropPlant(new UUID(0, 7), tall, 0, null, 54_000, 2, 0, 0, 3, tall);
        assertEquals(38_572, weed.weedAt());
        assertEquals(0, weed.weed(38_571));
        assertEquals(2, weed.weed(38_572));
        assertEquals(50, weed.stopped().percent(100_000));
    }

    @Test
    void fourthFormatKeepsPartialGrowthAndTheExactPendingPollinationTime() {
        var old = ByteStreams.newDataOutput();
        old.writeByte(4);
        old.writeBoolean(false);
        old.writeLong(0);
        old.writeLong(-1);
        old.writeLong(-1);
        old.writeBoolean(true);
        old.writeBoolean(false);
        old.writeLong(1);
        old.writeLong(2);
        old.writeLong(0);
        old.writeLong(84_000);
        old.writeByte(0);
        old.writeLong(10_000);
        old.writeLong(39_997);
        old.writeByte(3);
        old.write(CropData.seed(strain(Map.of())));
        var restored = CropData.field(old.toByteArray(), rules, 20_000);
        assertEquals(39_997 * 5, restored.plant().units());
        assertEquals(10_000 + 84_000 * 4 - 39_997, restored.plant().matureAt());
        assertEquals(restored, CropData.field(CropData.field(restored), rules, 30_000));
        var waiting = new CropFieldState(true, 10, 60, 8060, null);
        var oldRack = CropData.field(waiting);
        oldRack[0] = 4;
        assertEquals(waiting, CropData.field(oldRack, rules, 10_000));
    }

    @ParameterizedTest
    @CsvSource({"dew,12999,1", "dew,13000,2", "dew,22999,2", "dew,23000,1",
            "sunny,0,2", "sunny,11999,2", "sunny,12000,1", "sunny,23999,1"})
    void timeBonusesUseTheHarvestInstantAndNeverApplyToBreaking(String id, long time, int count) {
        var seed = strain(Map.of(id, 3));
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.9);
        assertEquals(count, CropHarvest.roll(wheat, seed, true, time, false, random).products());
        assertEquals(1, CropHarvest.roll(wheat, seed, false, time, false, random).products());
    }

    @Test
    void fieldOnlyBonusesHaveSeparateConditionsAndDoNotReplaceTheBaseProduct() {
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.9);
        var fruit = strain(Map.of("juicy", 1, "companion", 1));
        assertEquals(2, CropHarvest.roll(wheat, fruit, true, 0, false, random).products());
        assertEquals(3, CropHarvest.roll(wheat, fruit, true, 0, true, random).products());
        var pair = strain(Map.of("sugar", 1, "orchard", 1));
        assertEquals(List.of(Material.SUGAR, Material.APPLE),
                CropHarvest.roll(wheat, pair, true, 0, false, random).extras());
        assertTrue(CropHarvest.roll(wheat, pair, false, 0, false, random).extras().isEmpty());
        var branch = CropHarvest.roll(wheat, strain(Map.of("bark", 1, "cutting", 2)), true, 0, false, random);
        assertEquals(List.of(Material.PAPER), branch.extras());
        assertEquals(1, branch.seeds());
        assertEquals(2, CropHarvest.roll(wheat, strain(Map.of("fork", 1, "reserve", 1)),
                true, 0, false, random).seeds());
        when(random.nextDouble()).thenReturn(0.3, 0.9, 0.9);
        assertEquals(1, CropHarvest.roll(wheat, strain(Map.of("eyes", 1)), true, 0, false, random).seeds());
    }
}
