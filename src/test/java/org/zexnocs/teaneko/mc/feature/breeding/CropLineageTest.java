package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropLineage;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropForecast;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.LegacyBreeding;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.random.RandomGenerator;

import static java.util.Map.entry;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.breeding.api.CropLineage.Component.*;

/**
 * 回放起步组合的独立策划对照值，并用本次构建的全部种袋检验实际配对和采样。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.9.0
 */
class CropLineageTest {
    private static final NamespacedKey WHEAT = new NamespacedKey("teaneko", "wheat_seedling");
    private static final NamespacedKey FLOWER = new NamespacedKey("teaneko", "dandelion_seedling");
    private static final NamespacedKey BEET = new NamespacedKey("teaneko", "beetroot_seedling");
    private static final NamespacedKey PUMPKIN = new NamespacedKey("teaneko", "pumpkin_seedling");
    private static final NamespacedKey MELON = new NamespacedKey("teaneko", "melon_seedling");
    private static final NamespacedKey CARROT = new NamespacedKey("teaneko", "carrot_seedling");
    private static final NamespacedKey POTATO = new NamespacedKey("teaneko", "potato_seedling");
    private static final NamespacedKey MOSS = new NamespacedKey("teaneko", "night_moss");
    private static final NamespacedKey TWIN = NekoCrops.CAT_TAIL;
    private static final NamespacedKey FIRE = new NamespacedKey("teaneko", "fire_wheat");
    private static final NamespacedKey DAISY = new NamespacedKey("teaneko", "bone_daisy");
    private static final NamespacedKey GEL = new NamespacedKey("teaneko", "gel_flower");
    private static final List<NamespacedKey> PLANTS = List.of(WHEAT, FLOWER, BEET, PUMPKIN, MELON, CARROT,
            POTATO, MOSS, TWIN, FIRE, DAISY, GEL);

    // 只列出苗后有新物种的组合。其余异种平分，同种全部归回本种。
    private static final Map<Set<NamespacedKey>, Map<NamespacedKey, Double>> ROUTES = Map.ofEntries(
            entry(Set.of(WHEAT, FLOWER), Map.of(TWIN, 0.20)),
            entry(Set.of(WHEAT, BEET), Map.of(FIRE, 0.15)),
            entry(Set.of(WHEAT, PUMPKIN), Map.of(TWIN, 0.098)),
            entry(Set.of(WHEAT, CARROT), Map.of(FIRE, 0.096)),
            entry(Set.of(FLOWER, BEET), Map.of(DAISY, 0.15)),
            entry(Set.of(FLOWER, MELON), Map.of(GEL, 0.096)),
            entry(Set.of(FLOWER, CARROT), Map.of(DAISY, 0.096)),
            entry(Set.of(FLOWER, POTATO), Map.of(TWIN, 0.162)),
            entry(Set.of(FLOWER, MOSS), Map.of(GEL, 0.15)),
            entry(Set.of(BEET, PUMPKIN), Map.of(DAISY, 0.0735)),
            entry(Set.of(BEET, POTATO), Map.of(FIRE, 0.1215)),
            entry(Set.of(PUMPKIN, MELON), Map.of(GEL, 0.0735)),
            entry(Set.of(PUMPKIN, CARROT), Map.of(DAISY, 0.0735)),
            entry(Set.of(PUMPKIN, POTATO), Map.of(TWIN, 0.072)),
            entry(Set.of(PUMPKIN, MOSS), Map.of(GEL, 0.0735)),
            entry(Set.of(CARROT, POTATO), Map.of(FIRE, 0.096)),
            entry(Set.of(WHEAT, DAISY), Map.of(FIRE, 0.0735)),
            entry(Set.of(WHEAT, GEL), Map.of(TWIN, 0.072)),
            entry(Set.of(FLOWER, FIRE), Map.of(TWIN, 0.098)),
            entry(Set.of(BEET, TWIN), Map.of(FIRE, 0.054)),
            entry(Set.of(BEET, GEL), Map.of(DAISY, 0.054)),
            entry(Set.of(PUMPKIN, FIRE), Map.of(TWIN, 0.032, DAISY, 0.0135)),
            entry(Set.of(MELON, TWIN), Map.of(GEL, 0.024)),
            entry(Set.of(MELON, DAISY), Map.of(GEL, 0.0135)),
            entry(Set.of(CARROT, TWIN), Map.of(FIRE, 0.054)),
            entry(Set.of(CARROT, GEL), Map.of(DAISY, 0.024)),
            entry(Set.of(POTATO, DAISY), Map.of(FIRE, 0.054)),
            entry(Set.of(POTATO, GEL), Map.of(TWIN, 0.05)),
            entry(Set.of(TWIN, DAISY), Map.of(FIRE, 0.0135)),
            entry(Set.of(FIRE, GEL), Map.of(TWIN, 0.018)));

    private final NekoCrops crops = new NekoCrops(CropTestData.LABELS);
    private final CropBreeding breeding = new CropBreeding(List.of(crops));

    private static List<CropParent> pair(CropBreeding rules, NamespacedKey first, NamespacedKey second) {
        return List.of(new CropParent(0, rules.species(first).initial(), 0),
                new CropParent(8, rules.species(second).initial(), 0));
    }

    @Test
    void allSeventyEightPairsMatchBothProbabilityColumnsInEitherOrder() {
        HybridBaseline.restore(breeding);
        assertEquals(Set.copyOf(PLANTS), HybridBaseline.ids());
        assertTrue(breeding.seedKeys().containsAll(PLANTS));
        assertEquals(breeding.seedKeys(), HybridFile.bundled().species().keySet());
        var counts = new HashMap<NamespacedKey, Integer>();
        int productive = 0;
        for (int i = 0; i < PLANTS.size(); i++) {
            var first = PLANTS.get(i);
            for (var second : PLANTS.subList(i, PLANTS.size())) {
                var parents = pair(breeding, first, second);
                var odds = breeding.forecast(parents);
                String label = first + " × " + second;
                assertEquals(odds, breeding.forecast(parents.reversed()), label);
                var keys = Set.copyOf(List.of(first, second));
                var expected = new HashMap<>(ROUTES.getOrDefault(keys, Map.of()));
                if (!expected.isEmpty()) {
                    productive++;
                    expected.keySet().forEach(child -> counts.merge(child, 1, Integer::sum));
                }
                double share = (1 - expected.values().stream().mapToDouble(Double::doubleValue).sum()) / keys.size();
                keys.forEach(parent -> expected.put(parent, share));
                assertEquals(expected.keySet(), odds.keySet(), label);
                expected.forEach((child, chance) -> {
                    assertEquals(chance, odds.get(child).chance(), 1e-12, label + " → " + child);
                    assertEquals(chance / 2, odds.get(child).perCheck(), 1e-12, label + " → " + child);
                });
            }
        }
        assertEquals(30, productive);
        assertEquals(Map.of(TWIN, 9, FIRE, 9, DAISY, 7, GEL, 6), counts);
    }

    @Test
    void craftedOrchidCanSupplyPollenAndReturnAsAParentButCannotBeCreatedByACross(@TempDir Path directory)
            throws IOException {
        var orchid = new NamespacedKey("teaneko", "spider_orchid");
        var pod = new NamespacedKey("teaneko", "foldstar_pod");
        try (var legacy = LegacyBreeding.open(directory, List.of(crops))) {
            for (String name : List.of("nether_wart_seedling", "mushroom_seedling", "candlecap")) {
                var partner = new NamespacedKey("teaneko", name);
                var parents = pair(breeding, TWIN, partner);
                var result = legacy.forecast(parents);
                assertFalse(result.containsKey(orchid));
                assertFalse(breeding.forecast(parents).containsKey(orchid));
                if (name.equals("mushroom_seedling")) {
                    assertEquals(Set.of(TWIN, partner), result.keySet());
                    assertEquals(0.25, result.get(TWIN).perCheck());
                    assertEquals(0.25, result.get(partner).perCheck());
                }
            }
            var pure = pair(breeding, orchid, orchid);
            assertEquals(Set.of(orchid), legacy.forecast(pure).keySet());
            assertEquals(1, legacy.forecast(pure).get(orchid).chance());
            assertTrue(breeding.forecast(pure).get(orchid).chance() < 1);
            var mixed = pair(breeding, orchid, BEET);
            assertEquals(0.0144, legacy.forecast(mixed).get(pod).perCheck(), 1e-12);
            var current = breeding.forecast(mixed);
            assertTrue(current.get(pod).perCheck() > 0);
            assertEquals(20 * current.get(orchid).perCheck(), current.get(BEET).perCheck(), 1e-12);
        }

        var extension = mock(ICropFamily.class);
        doReturn(List.of(new CropCross(WHEAT, BEET, orchid))).when(extension).crosses();
        var failure = assertThrows(IllegalArgumentException.class, () -> new CropBreeding(List.of(crops, extension)));
        assertTrue(failure.getMessage().contains(orchid.asString()), failure.getMessage());
    }

    @Test
    void legacyParentsRespectCapsTiedModifiersPotentialAndPairSelection(@TempDir Path directory) throws IOException {
        try (var legacy = LegacyBreeding.open(directory, List.of(crops))) {
            checkLegacyParents(legacy);
        }
    }

    private static void checkLegacyParents(CropBreeding breeding) {
        var glow = new NamespacedKey("teaneko", "glowstone_sprout");
        var candle = new NamespacedKey("teaneko", "candlecap");
        var rose = new NamespacedKey("teaneko", "wither_rose_seedling");
        var sun = new NamespacedKey("teaneko", "sunflower_seedling");
        var kelp = new NamespacedKey("teaneko", "kelp_seedling");
        var floating = new NamespacedKey("teaneko", "float_wheat");
        var mutable = new CropParent(0, new CropStrain(glow, 0, 180, 4, 4, 3, Map.of("mutable", 3)), 0);
        var mushroom = breeding.species(new NamespacedKey("teaneko", "mushroom_seedling")).initial();
        var wart = breeding.species(new NamespacedKey("teaneko", "nether_wart_seedling")).initial();
        assertEquals(0.04, breeding.forecast(List.of(mutable, new CropParent(8, mushroom, 0)))
                .get(candle).perCheck(), 1e-12);
        assertEquals(0.01872, breeding.forecast(List.of(mutable, new CropParent(8, wart, 0)))
                .get(candle).perCheck(), 1e-12);
        var tied = breeding.forecast(List.of(
                new CropParent(0, new CropStrain(rose, 0, 180, 4, 4, 3, Map.of("mutable", 3)), 0),
                new CropParent(8, breeding.species(sun).initial(), 0)));
        for (String target : List.of("dusk_lily", "mirror_sunflower")) {
            assertEquals(0.0115, tied.get(new NamespacedKey("teaneko", target)).perCheck(), 1e-12);
        }
        var high = new CropParent(0, new CropStrain(WHEAT, 9, 120, 4, 5, 2, Map.of()), 0);
        var sea = new CropParent(2, breeding.species(kelp).initial(), 0);
        assertEquals(0.008805296984007675, breeding.forecast(List.of(high, sea)).get(floating).perCheck(), 1e-12);
        var three = new ArrayList<>(pair(breeding, WHEAT, FLOWER));
        three.add(sea);
        var mixed = breeding.forecast(three);
        assertEquals(0.1 / 3, mixed.get(TWIN).perCheck(), 1e-12);
        assertEquals(0.04 / 3, mixed.get(floating).perCheck(), 1e-12);
    }

    @Test
    void eachPublishedMutationCanBeDrawnInsideItsForecastInterval() {
        var keys = List.copyOf(breeding.seedKeys());
        assertEquals(HybridFile.bundled().species().keySet(), Set.copyOf(keys));
        for (int i = 0; i < keys.size(); i++) {
            var first = keys.get(i);
            for (var second : keys.subList(i, keys.size())) {
                var parents = pair(breeding, first, second);
                var odds = breeding.forecast(parents);
                var label = first + " × " + second;
                assertEquals(odds, breeding.forecast(parents.reversed()), label);
                int left = breeding.species(first).tier();
                int right = breeding.species(second).tier();
                int ceiling = left == right ? left + 1 : Math.max(left, right);
                double lower = 0;
                for (var entry : odds.entrySet()) {
                    var target = entry.getKey();
                    if (target.equals(first) || target.equals(second)) {
                        continue;
                    }
                    assertNotEquals("teaneko:spider_orchid", target.asString(), label);
                    assertTrue(breeding.species(target).tier() <= ceiling, label + " → " + target);
                    double share = entry.getValue().chance();
                    assertTrue(share > 0, label);
                    var random = mock(RandomGenerator.class);
                    when(random.nextDouble()).thenReturn(0.0, lower + share / 2, 0.5);
                    var result = breeding.detect(parents, 1, random);
                    assertNotNull(result, label);
                    assertEquals(target, result.strain().species(), label);
                    assertEquals(0, result.strain().potential(), label);
                    lower += share;
                }
                assertTrue(lower > 0, label);
                if (left != right) {
                    var high = left > right ? first : second;
                    var low = left > right ? second : first;
                    double share = 1 / (1 + Math.pow(20, Math.abs(left - right)));
                    assertEquals((1 - lower) * share, odds.get(high).chance(), 1e-14, label);
                    assertEquals((1 - lower) * (1 - share), odds.get(low).chance(), 1e-14, label);
                    // 先跳过全部新种，再从回亲分界两侧各抽一次，换序后仍以高亲份额为界。
                    var random = mock(RandomGenerator.class);
                    when(random.nextDouble()).thenReturn(0.0, 0.9, share * 0.999, 0.5);
                    assertEquals(high, breeding.detect(parents, 1, random).strain().species(), label);
                    when(random.nextDouble()).thenReturn(0.0, 0.9, share * 1.001, 0.5);
                    assertEquals(low, breeding.detect(parents.reversed(), 1, random).strain().species(), label);
                }
            }
        }
    }

    @Test
    void allInitialHybridsAreReachableFromVanillaStartersEvenWithoutTheDrop() {
        HybridBaseline.restore(breeding);
        var reachable = new HashSet<NamespacedKey>();
        for (var material : List.of(Material.WHEAT_SEEDS, Material.DANDELION, Material.BEETROOT_SEEDS,
                Material.PUMPKIN_SEEDS, Material.MELON_SEEDS, Material.CARROT, Material.POTATO)) {
            reachable.add(breeding.starter(material).orElseThrow().species());
        }
        assertEquals(Set.of(WHEAT, FLOWER, BEET, PUMPKIN, MELON, CARROT, POTATO), reachable);
        int previous;
        do {
            var current = List.copyOf(reachable);
            previous = current.size();
            for (int i = 0; i < previous; i++) {
                for (var second : current.subList(i + 1, previous)) {
                    breeding.forecast(pair(breeding, current.get(i), second)).forEach((child, forecast) -> {
                        if (forecast.perCheck() > 0) {
                            reachable.add(child);
                        }
                    });
                }
            }
        } while (reachable.size() > previous);
        assertFalse(reachable.contains(MOSS));
        reachable.add(MOSS);
        assertEquals(HybridBaseline.ids(), reachable);
    }

    @Test
    void eightDifferentStartersCanShowAllTwelveSpeciesWithoutOpeningDirectedTargets() {
        HybridBaseline.restore(breeding);
        var parents = new ArrayList<CropParent>();
        for (int slot : List.of(0, 1, 2, 3, 5, 6, 7, 8)) {
            var type = breeding.species(PLANTS.get(parents.size()));
            assertEquals(0, type.tier());
            parents.add(new CropParent(slot, type.initial(), 0));
        }
        var odds = breeding.forecast(parents);
        assertEquals(HybridBaseline.ids(), odds.keySet());
        assertEquals(1, odds.values().stream().mapToDouble(CropForecast::chance).sum(), 1e-12);
        assertEquals(0.5, odds.values().stream().mapToDouble(CropForecast::perCheck).sum(), 1e-12);
        assertEquals(0.0095, odds.get(TWIN).perCheck(), 1e-12);
        assertEquals(0.4635 / 56, odds.get(FIRE).perCheck(), 1e-12);
        assertEquals(0.393 / 56, odds.get(DAISY).perCheck(), 1e-12);
        assertEquals(0.393 / 56, odds.get(GEL).perCheck(), 1e-12);
        for (var key : odds.keySet()) {
            var boosts = breeding.species(key).traits().boosts();
            assertFalse(boosts.containsKey("spring"));
            assertFalse(boosts.containsKey("sticky"));
        }
    }

    @Test
    void eachPairContributesItsOwnSproutRateBeforeCombiningSpecies() {
        HybridBaseline.restore(breeding);
        var parents = new ArrayList<>(pair(breeding, WHEAT, FLOWER));
        var beet = breeding.species(BEET).initial();
        parents.add(new CropParent(2, new CropStrain(BEET, 11, beet.baseSeconds(), beet.growth(),
                beet.yield(), beet.resistance(), Map.of()), 0));
        var odds = breeding.forecast(parents);
        assertEquals(7.0 / 30, odds.values().stream().mapToDouble(CropForecast::perCheck).sum(), 1e-12);
        assertEquals(1.0 / 30, odds.get(TWIN).perCheck(), 1e-12);
        assertEquals(1.0 / 7, odds.get(TWIN).chance(), 1e-12);
        assertEquals(0.005, odds.get(FIRE).perCheck(), 1e-12);
        assertEquals(0.005, odds.get(DAISY).perCheck(), 1e-12);
    }

    @Test
    void twoTargetsUseTheSameIntervalsInForecastAndDetection() {
        HybridBaseline.restore(breeding);
        var parents = pair(breeding, PUMPKIN, FIRE);
        var odds = breeding.forecast(parents);
        assertEquals(List.of(TWIN, DAISY, PUMPKIN, FIRE), List.copyOf(odds.keySet()));
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.0, 0.031999, 0.5);
        assertEquals(TWIN, breeding.detect(parents, 1, random).strain().species());
        when(random.nextDouble()).thenReturn(0.0, 0.032001, 0.5);
        assertEquals(DAISY, breeding.detect(parents.reversed(), 1, random).strain().species());
        when(random.nextDouble()).thenReturn(0.0, 0.045501, 0.5);
        when(random.nextBoolean()).thenReturn(true);
        assertEquals(PUMPKIN, breeding.detect(parents, 1, random).strain().species());
        int seconds = parents.getFirst().strain().baseSeconds();
        var mutable = new CropStrain(PUMPKIN, 0, seconds, 4, 4, 3, Map.of("mutable", 3));
        var adjusted = breeding.forecast(List.of(new CropParent(0, mutable, 0), parents.getLast()));
        assertEquals(0.0208, adjusted.get(TWIN).perCheck(), 1e-12);
        assertEquals(0.00675, adjusted.get(DAISY).perCheck(), 1e-12);
        var locked = new CropStrain(PUMPKIN, 0, seconds, 4, 4, 3, Map.of("locked", 1));
        var blocked = List.of(new CropParent(0, locked, 0), parents.getLast());
        assertEquals(Set.of(PUMPKIN, FIRE), breeding.forecast(blocked).keySet());
        when(random.nextDouble()).thenReturn(0.0);
        assertEquals(PUMPKIN, breeding.detect(blocked, 1, random).strain().species());
    }

    @Test
    void columnsAreIndependentImmutableAndValidatedBeforeRegistration() {
        var proportions = new HashMap<>(Map.of(GRAIN, 100));
        var target = Map.of(FLUFF, 100);
        var lineage = new CropLineage(target, proportions);
        proportions.clear();
        assertEquals(Map.of(GRAIN, 100), lineage.pollen());
        assertEquals(target, lineage.target());
        assertThrows(UnsupportedOperationException.class, () -> lineage.pollen().clear());
        assertThrows(UnsupportedOperationException.class, () -> lineage.target().clear());
        assertThrows(IllegalArgumentException.class, () -> new CropLineage(Map.of(), target));
        assertThrows(IllegalArgumentException.class, () -> new CropLineage(target, Map.of(PULP, 99)));
        assertThrows(IllegalArgumentException.class, () -> new CropLineage(Map.of(GRAIN, 70, RED, 31), target));
        assertThrows(IllegalArgumentException.class, () -> new CropLineage(target, Map.of(RED, -1, PULP, 101)));
        var extra = mock(ICropFamily.class);
        when(extra.lineages()).thenReturn(Map.of(WHEAT, lineage));
        assertThrows(IllegalArgumentException.class, () -> new CropBreeding(List.of(extra, crops)));
        when(extra.lineages()).thenReturn(Map.of(new NamespacedKey("test", "missing"), lineage));
        assertThrows(IllegalArgumentException.class, () -> new CropBreeding(List.of(crops, extra)));
    }

    private CropSpecies sample(String id) {
        var template = breeding.species(WHEAT);
        var strain = new CropStrain(new NamespacedKey("test", id), 0, 120, 4, 4, 3, Map.of());
        return new CropSpecies(strain, id, id, 0, 1, null, template.product(), template.form(), null,
                ignored -> 0, ignored -> 0, List.of());
    }

    @Test
    void everyComponentMustReachHalfItsDemandWithoutRoundingTheScore() {
        var extra = mock(ICropFamily.class);
        var sample = sample("fluff");
        var key = sample.initial().species();
        doReturn(List.of(sample)).when(extra).species();
        for (int amount : List.of(49, 50, 51)) {
            var line = new CropLineage(Map.of(RED, 100), Map.of(FLUFF, amount, PULP, 100 - amount));
            when(extra.lineages()).thenReturn(Map.of(key, line));
            var rules = new CropBreeding(List.of(extra, crops));
            var reversed = new CropBreeding(List.of(crops, extra));
            HybridBaseline.restore(rules);
            HybridBaseline.restore(reversed);
            var parents = pair(rules, WHEAT, key);
            var odds = rules.forecast(parents);
            assertEquals(odds, reversed.forecast(parents.reversed()));
            switch (amount) {
                case 49 -> assertFalse(odds.containsKey(TWIN));
                case 50 -> assertEquals(0.05, odds.get(TWIN).chance(), 1e-12);
                case 51 -> assertEquals(0.05202, odds.get(TWIN).chance(), 1e-12);
            }
        }
    }

    @Test
    void exactlyFiftyPointsLeavesThePairFreeOnlyInLegacyRules(@TempDir Path directory) throws IOException {
        var first = sample("first");
        var second = sample("second");
        var left = first.initial().species();
        var right = second.initial().species();
        var extra = mock(ICropFamily.class);
        doReturn(List.of(first, second)).when(extra).species();
        when(extra.lineages()).thenReturn(Map.of(
                left, new CropLineage(Map.of(RED, 100), Map.of(GRAIN, 50, PULP, 50)),
                right, new CropLineage(Map.of(RED, 100), Map.of(FLUFF, 50, RED, 50))));
        var rules = new CropBreeding(List.of(crops, extra));
        var parents = pair(rules, left, right);
        assertTrue(rules.forecast(parents).get(TWIN).perCheck() > 0);
        try (var legacy = LegacyBreeding.open(directory, List.of(crops, extra))) {
            assertFalse(legacy.forecast(parents).containsKey(TWIN));
        }
        var route = new CropCross(right, left, TWIN, (a, b) -> a.species().equals(right) ? 0.12 : 0);
        doReturn(List.of(route)).when(extra).crosses();
        assertThrows(IllegalArgumentException.class, () -> new CropBreeding(List.of(extra, crops)));
        try (var explicit = LegacyBreeding.open(directory, List.of(extra, crops))) {
            assertEquals(0.12, explicit.forecast(parents).get(TWIN).chance(), 1e-12);
        }
    }
}
