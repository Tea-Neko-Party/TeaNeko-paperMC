package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropGenes;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropForecast;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 用策划中的两代亲本和混种案例核对实际传递、联合概率、形态与基础数值隔离。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.2.0
 */
class CropGenesTest {
    private final CropBreeding breeding = new CropBreeding(List.of(new NekoCrops()));
    private final CropStrain wheat = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
    private final CropStrain flower = breeding.starter(Material.DANDELION).orElseThrow();
    private final CropStrain twin = breeding.species(NekoCrops.CAT_TAIL).initial();

    @Test
    void allFourLociComeFromTheSameSelectedPairEvenAfterReturningToAParentSpecies() {
        assertEquals("GG yy RR tt", wheat.genes().notation());
        assertEquals("gg YY rr TT", flower.genes().notation());
        var parents = List.of(new CropParent(0, wheat, 0), new CropParent(8, flower, 0), new CropParent(7, flower, 0));
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.5);
        var child = breeding.breed(parents, random);
        assertEquals("Gg Yy Rr Tt", child.strain().genes().notation());
        var curled = new CropStrain(twin.species(), 5, 5, 5, twin.traits(), wheat.genes());
        var backcross = List.of(new CropParent(1, flower, 0), new CropParent(3, curled, 0));
        when(random.nextBoolean()).thenReturn(true);
        var daughter = breeding.breed(backcross, random).strain();
        assertEquals(flower.species(), daughter.species());
        assertEquals("Gg Yy Rr Tt", daughter.genes().notation());
        assertEquals(flower.traits(), daughter.traits());
        var predicted = breeding.forecast(backcross).get(flower.species());
        assertEquals(0.5, predicted.chance());
        assertEquals(0.5, predicted.form().carrier());
        assertEquals(1, predicted.form().carrier() / predicted.chance());
    }

    @Test
    void all256IndependentTransmissionsMatchTheSecondGenerationForecast() {
        var pair = List.of(new CropParent(0, twin, 0), new CropParent(1, twin, 0));
        var random = mock(RandomGenerator.class);
        var bits = new AtomicInteger();
        when(random.nextBoolean()).thenAnswer(call -> (bits.getAndUpdate(value -> value >>> 1) & 1) != 0);
        when(random.nextDouble()).thenReturn(0.5);
        var combinations = new HashMap<CropGenes, Integer>();
        int curled = 0;
        int carrier = 0;
        int cumulativeAndCurled = 0;
        for (int mask = 0; mask < 256; mask++) {
            bits.set(mask);
            var child = breeding.breed(pair, random).strain();
            combinations.merge(child.genes(), 1, Integer::sum);
            if (child.genes().form() == CropGenes.Pair.RECESSIVE) {
                curled++;
                if (child.genes().yield() == CropGenes.Pair.RECESSIVE) {
                    cumulativeAndCurled++;
                }
            } else if (child.genes().form() == CropGenes.Pair.CARRIER) {
                carrier++;
            }
        }
        assertEquals(81, combinations.size());
        assertEquals(64, curled);
        assertEquals(128, carrier);
        assertEquals(16, cumulativeAndCurled);
        var forecast = breeding.forecast(pair).get(twin.species());
        assertEquals(1, forecast.chance());
        assertEquals(new CropForecast.Distribution(0.25, 0.5, 0.25), forecast.form());
        assertEquals(forecast.form(), forecast.growth());
        assertEquals(forecast.form(), forecast.yield());
        assertEquals(forecast.form(), forecast.resistance());
    }

    @Test
    void previewWeightsEachPairBeforeCombiningSpeciesOrNormalizing() {
        var pure = new CropStrain(twin.species(), 5, 5, 5, twin.traits(), CropGenes.parse("GG YY RR TT"));
        var three = List.of(new CropParent(0, twin, 0), new CropParent(1, twin, 0), new CropParent(5, pure, 0));
        var odds = breeding.forecast(three).get(twin.species());
        assertEquals(1.0 / 12, odds.form().recessive(), 1e-12);
        assertEquals(0.5, odds.form().carrier(), 1e-12);
        assertEquals(5.0 / 12, odds.form().dominant(), 1e-12);
        var mixed = List.of(three.get(0), three.get(1), new CropParent(5, flower, 0));
        var partial = breeding.forecast(mixed).get(twin.species());
        assertEquals(2.0 / 3, partial.chance(), 1e-12);
        assertEquals(1.0 / 12, partial.form().recessive(), 1e-12);
        assertEquals(0.125, partial.form().recessive() / partial.chance(), 1e-12);
    }

    @Test
    void selectedTailForecastCombinesRoundingFluctuationAndFormPerPair() {
        var six = new CropStrain(twin.species(), 5, 5, 5, Map.of("spring", 6), twin.genes());
        var first = new CropParent(0, six, 0);
        var same = breeding.forecast(List.of(first, new CropParent(1, six, 0))).get(twin.species());
        assertEquals(0.2171875, same.curledAtLeast(8), 1e-12);
        assertEquals(0.25, same.curledAtLeast(0), 1e-12);
        var half = breeding.forecast(List.of(first, new CropParent(1, twin, 0))).get(twin.species());
        assertEquals(0.25 * (0.86875 + 0.21875) / 2, half.curledAtLeast(8), 1e-12);
        var clamped = new CropStrain(twin.species(), 5, 5, 5, Map.of("spring", 10), wheat.genes());
        var full = breeding.forecast(List.of(new CropParent(0, clamped, 0), new CropParent(3, clamped, 0)));
        assertEquals(1.0, full.get(twin.species()).curledAtLeast(10), 1e-12);
    }

    @Test
    void lowFluctuationOnlyHalvesBothTraitTailsOfTheChildAtBirth() {
        var pair = List.of(new CropParent(0, twin, 0), new CropParent(8, twin, 0));
        var random = mock(RandomGenerator.class);
        when(random.nextBoolean()).thenReturn(false);
        when(random.nextDouble()).thenReturn(0.075, 0.1, 0.8, 0.1);
        var child = breeding.breed(pair, random).strain();
        assertEquals("gg yy rr tt", child.genes().notation());
        assertEquals(5, child.traits().get("spring"));
        assertEquals(4, child.growth());
        assertEquals(6, child.yield());
        assertEquals(4, child.resistance());
        when(random.nextDouble()).thenReturn(0.0749);
        assertEquals(4, breeding.breed(pair, random).strain().traits().get("spring"));
        when(random.nextDouble()).thenReturn(0.8749);
        assertEquals(5, breeding.breed(pair, random).strain().traits().get("spring"));
        when(random.nextDouble()).thenReturn(0.875);
        assertEquals(6, breeding.breed(pair, random).strain().traits().get("spring"));
        when(random.nextBoolean()).thenReturn(true);
        when(random.nextDouble()).thenReturn(0.1);
        assertEquals(4, breeding.breed(pair, random).strain().traits().get("spring"));
    }

    @Test
    void curledLeafAndTailOnlyAdjustCurrentUseNotInheritedValues() {
        var six = new CropStrain(wheat.species(), 4, 6, 4, Map.of("tillers", 6), wheat.genes());
        var type = breeding.species(wheat.species());
        assertEquals(4, type.seedCount(six));
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.5);
        var pair = List.of(new CropParent(1, six, 0), new CropParent(2, flower, 0));
        assertEquals(6, breeding.breed(pair, random).strain().traits().get("spring"));
        var curled = new CropStrain(twin.species(), 5, 5, 5, Map.of("spring", 9), wheat.genes());
        var ears = breeding.species(twin.species());
        assertEquals(10, ears.express(curled, 2).traits().get("spring"));
        assertEquals(9, curled.traits().get("spring"));
        assertNotEquals(ears.model(twin), ears.model(curled));
        assertEquals("直尾 · 携带卷尾", ears.appearance(twin));
        assertEquals("卷尾", ears.appearance(curled));
    }

    @Test
    void tuftedFlowersRecalculateEveryContributionWhenAnotherPlantMatures() {
        var tuft = new CropStrain(flower.species(), 6, 4, 6, Map.of("fluff", 6), CropGenes.parse("gg YY rr tt"));
        assertEquals(114, tuft.growthSeconds());
        var first = new CropParent(0, tuft, 0);
        var second = new CropParent(1, wheat, 0);
        var plot = new CropFieldState(false, 0, 0, null);
        assertEquals(44_000, PollenWindow.calculate(plot, List.of(first, second), 0, breeding).due());
        var third = new CropParent(2, twin, 40_000);
        var mixed = List.of(first, second, third);
        assertEquals(40_000, PollenWindow.calculate(plot, mixed, 0, breeding).next());
        assertEquals(52_000, PollenWindow.calculate(plot, mixed, 70_000, breeding).due());
        var late = new CropParent(2, twin, 45_000);
        assertEquals(44_000, PollenWindow.calculate(plot, List.of(first, second, late), 70_000, breeding).due());
        var normal = new CropParent(3, flower, 40_000);
        assertEquals(48_000, PollenWindow.calculate(plot, List.of(first, second, normal), 50_000, breeding).due());
    }

    @Test
    void seedIdentityIncludesHiddenGenesAndNormalizesEitherParentOrder() {
        var swapped = new CropStrain(twin.species(), 5, 5, 5, twin.traits(), CropGenes.parse("gG yY rR tT"));
        var pure = new CropStrain(twin.species(), 5, 5, 5, twin.traits(), CropGenes.parse("Gg Yy Rr TT"));
        assertEquals(swapped, twin);
        assertArrayEquals(CropData.seed(twin), CropData.seed(swapped));
        assertNotEquals(twin, pure);
        assertNotEquals(twin, CropData.seed(CropData.seed(pure), twin.species(), breeding));
        assertThrows(IllegalArgumentException.class, () -> CropGenes.parse("Gg Rr Yy Tt"));
        assertThrows(IllegalArgumentException.class, () -> CropGenes.parse("Gg Yy Rr"));
    }
}
