package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 用真实物种验证田间时间轴、每次检测与每次出苗的分母，以及旧等待和新存档的隔离。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.1.0
 * @version MC-1.9.0
 */
class CropBreedingTest {
    private final NekoCrops crops = new NekoCrops(CropTestData.LABELS);
    private final CropBreeding breeding = new CropBreeding(List.of(crops));
    private final CropStrain wheat = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
    private final CropStrain flower = breeding.starter(Material.DANDELION).orElseThrow();
    private final CropParent northWest = new CropParent(0, wheat, 117_231);
    private final CropParent southEast = new CropParent(8, flower, 97_143);

    @Test
    void diagonalsOnlyPollinateARackAndDisassemblyStopsTheClock() {
        assertEquals(northWest.matureAt(), wheat.growthMillis());
        assertEquals(southEast.matureAt(), flower.growthMillis());
        var parents = List.of(northWest, southEast);
        var random = mock(RandomGenerator.class);
        var empty = CropFieldState.empty(0);
        assertSame(empty, PollenWindow.calculate(empty, parents, 999_000, breeding, breeding.snapshot(), random).state());
        var rack = CropFieldState.rack(0);
        assertEquals(117_231, PollenWindow.calculate(rack, parents, 110_000, breeding, breeding.snapshot(), random).next());
        var first = PollenWindow.calculate(rack, parents, 120_000, breeding, breeding.snapshot(), random);
        assertEquals(117_231, first.state().pollenSince());
        assertEquals(127_231, first.next());
        verifyNoInteractions(random);
        when(random.nextDouble()).thenReturn(0.50, 0.499, 0.199, 0.5);
        var failed = PollenWindow.calculate(first.state(), parents, first.next(), breeding, breeding.snapshot(), random);
        assertNull(failed.state().plant());
        assertEquals(137_231, failed.next());
        var born = PollenWindow.calculate(failed.state(), parents, failed.next(), breeding, breeding.snapshot(), random).state();
        assertTrue(born.supported());
        assertEquals(NekoCrops.CAT_TAIL, born.plant().strain().species());
        assertEquals(137_231, born.plant().plantedAt());
        assertEquals(-1, born.pollenSince());
        assertSame(born, PollenWindow.calculate(born, parents, Long.MAX_VALUE / 2, breeding, breeding.snapshot(), random).state());
        assertEquals(210_000, PollenWindow.calculate(CropFieldState.rack(200_000), parents, 201_000,
                breeding, breeding.snapshot(), random).next());
    }

    @Test
    void noRetroactiveFluffAndNewParentsAreEligibleAtTheDeadline() {
        var fast = new CropStrain(flower.species(), 0, 100, 5, 2, 4, Map.of("fluff", 3));
        var third = new CropParent(2, fast, 122_000);
        var all = List.of(northWest, southEast, third);
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.9);
        var pending = PollenWindow.calculate(CropFieldState.rack(0), all, 126_000, breeding, breeding.snapshot(), random);
        assertEquals(127_231, pending.next());
        var failed = PollenWindow.calculate(pending.state(), all, pending.next(), breeding, breeding.snapshot(), random);
        assertEquals(134_231, failed.next());
        assertTrue(failed.parents().contains(third));
        var fewer = PollenWindow.calculate(failed.state(), List.of(northWest, southEast), 128_000, breeding, breeding.snapshot(), random);
        assertEquals(134_231, fewer.next());
        var gone = PollenWindow.calculate(fewer.state(), List.of(southEast), 131_000, breeding, breeding.snapshot(), random);
        assertEquals(-1, gone.state().pollenSince());
        var resumed = PollenWindow.calculate(gone.state(), all, 132_000, breeding, breeding.snapshot(), random);
        assertEquals(138_000, resumed.next());
    }

    @Test
    void absenceSkipsFailuresAndOnlyTheFirstSuccessfulOffspringOccupiesTheRack() {
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.8, 0.4, 0.1, 0.5);
        var born = PollenWindow.calculate(CropFieldState.rack(0), List.of(northWest, southEast),
                14_000_000_000L, breeding, breeding.snapshot(), random).state();
        assertEquals(147_231, born.plant().plantedAt());
        assertEquals(NekoCrops.CAT_TAIL, born.plant().strain().species());
        assertEquals(born, CropData.field(CropData.field(born), breeding, 15_000_000_000L));
        assertEquals(born, PollenWindow.calculate(born, List.of(), 16_000_000_000L, breeding, breeding.snapshot(), random).state());
    }

    @Test
    void allTwentyEightPairsAreReachableAndRepeatedSpeciesAreAggregated() {
        var parents = new ArrayList<CropParent>();
        for (int slot = 0; slot < 9; slot++) {
            if (slot != 4) {
                parents.add(new CropParent(slot, slot < 4 ? wheat : flower, 0));
            }
        }
        var odds = breeding.forecast(parents);
        // 四株各自组成六对同种，另有十六对异种。三类配对的起始出苗率均为一半。
        double fromWheat = breeding.forecast(parents.subList(0, 2)).get(NekoCrops.CAT_TAIL).chance();
        double fromFlower = breeding.forecast(parents.subList(4, 6)).get(NekoCrops.CAT_TAIL).chance();
        assertTrue(fromWheat > 0 && fromFlower > 0);
        assertEquals((16 * 0.20 + 6 * (fromWheat + fromFlower)) / 28, odds.get(NekoCrops.CAT_TAIL).chance(), 1e-12);
        assertEquals(0.5, odds.values().stream().mapToDouble(value -> value.perCheck()).sum(), 1e-12);
        var pairs = new HashSet<Set<Integer>>();
        var random = mock(RandomGenerator.class);
        for (int i = 0; i < 28; i++) {
            when(random.nextInt(28)).thenReturn(i);
            var record = breeding.detect(parents, 1, random).pedigree();
            pairs.add(Set.of(record.first().slot(), record.second().slot()));
        }
        assertEquals(28, pairs.size());
        assertThrows(IllegalArgumentException.class, () -> breeding.forecast(List.of(northWest, northWest)));
        assertThrows(IllegalArgumentException.class, () -> breeding.detect(List.of(northWest), 1, random));
    }

    @Test
    void unselectedPlantsNeverChangeTheSelectedPairOrItsResistance() {
        var strong = new CropStrain(wheat.species(), 21, 120, 200, 200, 200, Map.of("limit", 3));
        var pair = List.of(northWest, southEast);
        var group = List.of(northWest, southEast, new CropParent(1, strong, 0));
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.1);
        var only = breeding.detect(pair, 1, random);
        assertEquals(only, breeding.detect(group, 1, random));
        assertEquals(3, only.pedigree().resistance());
        assertEquals(0, only.strain().level("limit"));
    }

    @Test
    void duplicateAndUnknownCrossesAreRejectedBeforePublication() {
        var cross = new CropCross(flower.species(), wheat.species(), NekoCrops.CAT_TAIL);
        var family = mock(ICropFamily.class);
        doReturn(List.of(cross)).when(family).crosses();
        assertThrows(IllegalArgumentException.class, () -> new CropBreeding(List.of(crops, family)));
        assertThrows(IllegalArgumentException.class, () -> new CropBreeding(List.of(family)));
        assertThrows(IllegalArgumentException.class, () -> new CropCross(cross.first(), cross.second(), cross.first()));
        assertThrows(IllegalArgumentException.class, () -> new CropCross(cross.first(), cross.second(), cross.second()));
    }

    @Test
    void seedAndFieldDataAreVersionedAndNeverFallBackToUnrelatedSpecies() {
        var strain = new CropStrain(wheat.species(), 21, 120, 200, 145, 101, Map.of("tillers", 3, "spirit", 2));
        var seed = CropData.seed(strain);
        assertEquals(strain, CropData.seed(seed, wheat.species(), breeding));
        assertArrayEquals(seed, CropData.seed(new CropStrain(wheat.species(), 21, 120, 200, 145, 101,
                Map.of("spirit", 2, "tillers", 3))));
        assertThrows(IllegalArgumentException.class, () -> CropData.seed(seed, flower.species(), breeding));
        assertThrows(IllegalArgumentException.class, () ->
                CropData.seed(Arrays.copyOf(seed, seed.length + 1), wheat.species(), breeding));
        var other = new CropStrain(wheat.species(), 0, 120, 1, 1, 1, Map.of("spring", 1));
        assertThrows(IllegalArgumentException.class, () -> CropData.seed(CropData.seed(other), wheat.species(), breeding));
        var field = CropData.field(CropFieldState.empty(0).planted(CropPlant.start(
                breeding.species(strain.species()), strain, 0, null)));
        assertThrows(IllegalArgumentException.class, () ->
                CropData.field(Arrays.copyOf(field, field.length - 1), breeding, 0));
        assertThrows(IllegalArgumentException.class, () -> CropData.field(seed, breeding, 0));
        assertThrows(IllegalArgumentException.class, () -> CropData.seed(field, wheat.species(), breeding));
    }
}
