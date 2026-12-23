package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropGenes;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 以首批真实物种核对田间时间轴、配对概率、品系遗传和持久状态，随机边界由确定输入覆盖。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.3.1
 */
class CropBreedingTest {
    private final NekoCrops crops = new NekoCrops();
    private final CropBreeding breeding = new CropBreeding(List.of(crops));
    private final CropStrain wheat = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
    private final CropStrain flower = breeding.starter(Material.DANDELION).orElseThrow();
    private final CropGenes firstGeneration = CropGenes.parse("Gg Yy Rr Tt");
    private final NamespacedKey twin = crops.crosses().getFirst().child();
    private final CropParent northWest = new CropParent(0, wheat, 126_000);
    private final CropParent southEast = new CropParent(8, flower, 114_000);

    private static Map<NamespacedKey, Double> chances(CropBreeding rules, List<CropParent> parents) {
        var species = new HashMap<NamespacedKey, Double>();
        rules.forecast(parents).forEach((key, forecast) -> species.put(key, forecast.chance()));
        return species;
    }

    @Test
    void diagonalsGiveFirstEarsInThePlannedTimeAndNeverRequireACardinalParent() {
        var field = CropFieldState.empty(0);
        var pair = List.of(northWest, southEast);
        var waiting = PollenWindow.calculate(field, pair, 115_000, breeding);
        assertEquals(-1, waiting.start());
        assertEquals(126_000, waiting.next());
        var ready = PollenWindow.calculate(field, pair, 126_000, breeding);
        assertEquals(126_000, ready.start());
        assertEquals(174_000, ready.due());
        assertEquals(Map.of(twin, 1.0), chances(breeding, ready.parents()));
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.5, 0.9, 0.8, 0.1, 0.6);
        var child = breeding.breed(ready.parents(), random);
        assertEquals(new CropStrain(twin, 6, 4, 5, Map.of("spring", 6), firstGeneration), child.strain());
        assertEquals(new CropStrain(twin, 5, 5, 5, Map.of("spring", 5), firstGeneration), child.pedigree().baseline());
        var plant = new CropPlant(UUID.randomUUID(), child.strain(), ready.due(), child.pedigree());
        assertEquals(288_000, plant.matureAt());
        var saved = new CropFieldState(false, 0, -1, plant);
        assertEquals(saved, CropData.field(CropData.field(saved), breeding));
        assertEquals(2, breeding.species(twin).seedCount(child.strain()));
        assertEquals(3, breeding.species(wheat.species()).seedCount(wheat));
    }

    @Test
    void allTwentyEightPairsAreReachableAndRepeatedSpeciesAreAggregated() {
        var eight = new ArrayList<CropParent>();
        for (int i = 0; i <= 8; i++) {
            if (i != 4) {
                eight.add(new CropParent(i, i < 4 ? wheat : flower, 0));
            }
        }
        var seen = new HashSet<Set<Integer>>();
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.5);
        for (int i = 0; i < 28; i++) {
            when(random.nextInt(28)).thenReturn(i);
            var birth = breeding.breed(eight, random).pedigree();
            assertTrue(seen.add(Set.of(birth.first().slot(), birth.second().slot())));
        }
        assertEquals(28, seen.size());
        var odds = chances(breeding, eight);
        assertEquals(16.0 / 28, odds.get(twin), 1e-12);
        assertEquals(6.0 / 28, odds.get(flower.species()), 1e-12);
        assertEquals(6.0 / 28, odds.get(wheat.species()), 1e-12);
        assertThrows(IllegalArgumentException.class, () -> chances(breeding, List.of(northWest, northWest)));
        assertTrue(chances(breeding, List.of(northWest)).isEmpty());
    }

    @Test
    void unselectedPlantsAffectCommonValuesButNeverContributeTheirExclusiveTrait() {
        var extra = new CropStrain(wheat.species(), 8, 8, 8, Map.of("tillers", 10), wheat.genes());
        var plants = List.of(northWest, southEast, new CropParent(1, extra, 0));
        var odds = chances(breeding, plants);
        assertEquals(2.0 / 3, odds.get(twin), 1e-12);
        assertEquals(1.0 / 3, odds.get(wheat.species()), 1e-12);
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.5);
        var child = breeding.breed(plants, random);
        assertEquals(new CropStrain(twin, 6, 6, 6, Map.of("spring", 5), firstGeneration), child.strain());
        var backcross = List.of(southEast, new CropParent(6, child.strain(), 0));
        assertEquals(Map.of(flower.species(), 0.5, twin, 0.5), chances(breeding, backcross));
        assertEquals(Map.of("spring", 5), breeding.breed(backcross, random).strain().traits());
    }

    @Test
    void fractionalResistanceDeterminesTheBoundaryIndependentlyOfRoundingAndClipping() {
        var a = new CropStrain(wheat.species(), 0, 10, 0, Map.of("tillers", 4), wheat.genes());
        var b = new CropStrain(wheat.species(), 0, 10, 1, Map.of("tillers", 5), wheat.genes());
        var parents = List.of(new CropParent(0, a, 0), new CropParent(5, b, 0));
        var random = mock(RandomGenerator.class);
        when(random.nextInt(2)).thenReturn(0, 1);
        when(random.nextDouble()).thenReturn(0.24, 0.01, 0.75, 0.75);
        var child = breeding.breed(parents, random);
        assertEquals(0.5, child.pedigree().resistance());
        assertEquals(0, child.pedigree().baseline().resistance());
        assertEquals(5, child.strain().traits().get("tillers"));
        assertEquals(0, child.strain().growth());
        assertEquals(10, child.strain().yield());
        assertEquals(1, child.strain().resistance());
        assertEquals(50, child.strain().extraYieldPercent());
    }

    @Test
    void aNewRuleCanMapSeveralTraitsAndAdjustChanceEvenWhenTheParentsAreReversed() {
        var key = new NamespacedKey("test", "different");
        var type = new CropSpecies(new CropStrain(key, 1, 1, 1, Map.of("a", 1, "b", 2), firstGeneration),
                "测试作物", "测试种苗", null,
                new CropSpecies.Product("测试产物", "份", (items, count) -> items.create(key, count)),
                new CropSpecies.Form("开", "合", "a", count -> 2, key, twin),
                Map.of("a", new CropSpecies.Trait("甲", String::valueOf),
                        "b", new CropSpecies.Trait("乙", String::valueOf)), ignored -> 0, ignored -> 2, List.of());
        var family = mock(ICropFamily.class);
        doReturn(List.of(type)).when(family).species();
        var sources = new CropCross.Sources("spring", "fluff");
        var cross = new CropCross(twin, flower.species(), key,
                (parent, other) -> 0.10 + parent.traits().get("spring") * 0.02, Map.of("a", sources, "b", sources));
        doReturn(List.of(cross)).when(family).crosses();
        var rules = new CropBreeding(List.of(family, crops));
        var parents = List.of(southEast, new CropParent(3, breeding.species(twin).initial(), 0));
        assertEquals(Map.of(key, 0.2, twin, 0.4, flower.species(), 0.4), chances(rules, parents));
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.19, 0.5);
        var child = rules.breed(parents, random);
        assertEquals(key, child.strain().species());
        assertEquals(Map.of("a", 6, "b", 6), child.strain().traits());
        assertEquals(3, child.pedigree().first().slot());
        doReturn(List.of(cross, cross)).when(family).crosses();
        assertThrows(IllegalArgumentException.class, () -> new CropBreeding(List.of(family, crops)));
    }

    @Test
    void pollinationKeepsElapsedTimeUsesTheBestFlowerAndIgnoresLateArrivals() {
        var state = new CropFieldState(false, 100_000, 126_000, null);
        var best = new CropStrain(flower.species(), 0, 0, 0, Map.of("fluff", 10), flower.genes());
        var third = new CropParent(2, best, 168_000);
        var three = List.of(northWest, southEast, third);
        var early = PollenWindow.calculate(state, three, 130_000, breeding);
        assertEquals(168_000, early.next());
        assertEquals(174_000, early.due());
        var advanced = PollenWindow.calculate(state, three, 500_000, breeding);
        assertEquals(168_000, advanced.due());
        assertEquals(3, advanced.parents().size());
        var late = List.of(northWest, southEast, new CropParent(2, best, 175_000));
        var recovered = PollenWindow.calculate(state, late, 600_000, breeding);
        assertEquals(174_000, recovered.due());
        assertEquals(2, recovered.parents().size());
        var replaced = List.of(northWest, new CropParent(5, wheat, 140_000));
        assertEquals(186_000, PollenWindow.calculate(state, replaced, 141_000, breeding).due());
        assertEquals(-1, PollenWindow.calculate(state, List.of(northWest), 150_000, breeding).start());
        var reset = CropFieldState.empty(600_000);
        assertEquals(648_000, PollenWindow.calculate(reset, late.subList(0, 2), 600_000, breeding).due());
    }

    @Test
    void seedAndFieldDataAreVersionedAndNeverFallBackToUnrelatedSpecies() {
        byte[] seed = CropData.seed(wheat);
        assertArrayEquals(seed, CropData.seed(CropData.seed(seed, wheat.species(), breeding)));
        assertThrows(IllegalArgumentException.class, () -> CropData.seed(seed, twin, breeding));
        assertThrows(IllegalArgumentException.class, () ->
                CropData.seed(Arrays.copyOf(seed, seed.length - 1), wheat.species(), breeding));
        assertThrows(IllegalArgumentException.class, () ->
                CropData.seed(Arrays.copyOf(seed, seed.length + 1), wheat.species(), breeding));
        seed[0]++;
        assertThrows(IllegalArgumentException.class, () -> CropData.seed(seed, wheat.species(), breeding));
        var state = new CropFieldState(false, 1, 2, null);
        assertEquals(state, CropData.field(CropData.field(state), breeding));
        assertThrows(IllegalArgumentException.class, () ->
                new CropStrain(twin, 11, 0, 0, Map.of("spring", 0), firstGeneration));
        assertThrows(IllegalArgumentException.class, () -> new CropBreeding(List.of(crops, crops)));
    }
}
