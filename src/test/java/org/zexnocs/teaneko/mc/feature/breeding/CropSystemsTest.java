package org.zexnocs.teaneko.mc.feature.breeding;

import com.google.common.io.ByteStreams;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.esc.EscComponent;
import org.zexnocs.teaneko.core.esc.EscSystem;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropAttribute;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropGenes;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropPlant;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.breeding.CropExtensionFixture.LEVEL;
import static org.zexnocs.teaneko.mc.feature.breeding.CropExtensionFixture.LOCUS;

/**
 * 以独立作物族检查扩展系统对预测、真实出苗、亲本历史和旧版存档的影响。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.3.2
 * @version MC-1.9.0
 */
class CropSystemsTest {
    private final NekoCrops crops = new NekoCrops(CropTestData.LABELS);
    private final CropExtensionFixture extension = new CropExtensionFixture();
    private final CropBreeding rules = new CropBreeding(List.of(extension, crops));
    private final CropStrain wheat = rules.starter(Material.WHEAT_SEEDS).orElseThrow();
    private final CropStrain flower = rules.starter(Material.DANDELION).orElseThrow();

    @Test
    void parentEffectsRespectTheBundledIntroPoolLimit() {
        // 使用当前渠道组限，单独测起步目标，不让后续同组的物种参与限额分配。
        HybridBaseline.select(rules, false);
        var parents = List.of(new CropParent(0, wheat.with(LEVEL, 3), 0),
                new CropParent(8, flower.with(LEVEL, 5), 0));
        var config = rules.snapshot().config();
        var twin = config.species().get(NekoCrops.CAT_TAIL);
        var limit = config.rules().limits().getOrDefault(twin.pool(), 1.0);
        var actual = rules.forecast(parents).get(NekoCrops.CAT_TAIL);
        double expected = Math.min((twin.base() + 0.08) / 2, limit);
        assertEquals(expected, actual.perCheck(), 1e-12);
        assertEquals(expected * 2, actual.chance(), 1e-12);
    }

    @Test
    void bothParentEffectsReachTheForecastAndActualDrawInDeclarationOrder() {
        HybridBaseline.restore(rules);
        var left = new CropParent(0, wheat.with(LEVEL, 3).with(LOCUS, CropGenes.Pair.DOMINANT), 0);
        var right = new CropParent(8, flower.with(LEVEL, 5).with(LOCUS, CropGenes.Pair.RECESSIVE), 0);
        var parents = List.of(right, left);
        var odds = rules.forecast(parents);
        assertEquals(odds, rules.forecast(List.of(left, right)));
        assertEquals(0.28, odds.get(NekoCrops.CAT_TAIL).chance(), 1e-12);
        var capped = new CropParent(0, wheat.with(LEVEL, 20), 0);
        assertEquals(0.30, rules.forecast(List.of(capped, right)).get(NekoCrops.CAT_TAIL).chance(), 1e-12);
        assertEquals(0.36, odds.get(wheat.species()).chance(), 1e-12);
        assertEquals(0.36, odds.get(flower.species()).chance(), 1e-12);
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.1, 0.279, 0.5);
        var child = rules.detect(parents, 1, random);
        assertEquals(NekoCrops.CAT_TAIL, child.strain().species());
        assertEquals(CropGenes.Pair.CARRIER, child.strain().components().require(LOCUS));
        assertFalse(child.strain().components().has(LEVEL));
        assertEquals(left, child.pedigree().first());
        assertEquals(right, child.pedigree().second());
        assertEquals(0, child.strain().potential());
        assertFalse(child.strain().components().has(CropStrain.HISTORY));
        var plant = CropPlant.start(rules.species(child.strain().species()), child.strain(), 10, child.pedigree());
        var field = CropFieldState.empty(0).planted(plant);
        assertEquals(field, CropData.field(CropData.field(field), rules, 0));

        when(random.nextDouble()).thenReturn(0.1, 0.281, 0.5);
        when(random.nextBoolean()).thenReturn(true);
        assertEquals(wheat.species(), rules.detect(parents, 1, random).strain().species());
        var invalid = List.of(new CropParent(0, wheat.with(LEVEL, 101), 0), right);
        assertThrows(IllegalArgumentException.class, () -> rules.forecast(invalid));
        assertThrows(IllegalArgumentException.class, () -> rules.detect(invalid, 1, random));
    }

    @Test
    void legacyBackcrossCanFavorOneParentWithoutInventingANewSpecies() {
        HybridBaseline.restore(rules);
        var marked = new CropParent(0, wheat.with(LEVEL, 25), 0);
        var other = new CropParent(8, rules.species(NekoCrops.CAT_TAIL).initial(), 0);
        var pair = List.of(other, marked);
        var odds = rules.forecast(pair);
        assertEquals(0.75, odds.get(wheat.species()).chance());
        assertEquals(0.25, odds.get(NekoCrops.CAT_TAIL).chance());
        assertEquals(odds, rules.forecast(pair.reversed()));
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.1, 0.249, 0.5);
        assertEquals(NekoCrops.CAT_TAIL, rules.detect(pair, 1, random).strain().species());
        when(random.nextDouble()).thenReturn(0.1, 0.25, 0.5);
        assertEquals(wheat.species(), rules.detect(pair, 1, random).strain().species());
        var pure = List.of(other, new CropParent(0, wheat.with(LEVEL, 50), 0));
        assertEquals(Set.of(wheat.species()), rules.forecast(pure).keySet());
        var same = List.of(marked, new CropParent(8, wheat, 0));
        assertEquals(1.0, rules.forecast(same).get(wheat.species()).chance());

        var bad = mock(ICropFamily.class);
        var invalid = new EscSystem<CropStrain, CropCross.Partner, CropCross.Chances>("test:invalid", 0, Set.of(),
                (strain, partner, chances) -> new CropCross.Chances(1, 0.5));
        doReturn(List.of(invalid)).when(bad).chanceSystems();
        var invalidRules = new CropBreeding(List.of(crops, bad));
        HybridBaseline.restore(invalidRules);
        assertThrows(IllegalArgumentException.class, () -> invalidRules.forecast(pair));
        assertThrows(IllegalArgumentException.class, () -> new CropCross.Chances(0, Double.NaN));
    }

    /** 未触限的同种组合中，两株的扩展加成分别进入每个目标，再应用同种倍率。 */
    @Test
    void sameSpeciesStillApplyBothParentsToEveryMutation() {
        var ordinary = List.of(new CropParent(0, wheat, 0), new CropParent(8, wheat, 0));
        var marked = List.of(new CropParent(0, wheat.with(LEVEL, 3), 0),
                new CropParent(8, wheat.with(LEVEL, 5), 0));
        var before = rules.forecast(ordinary);
        var after = rules.forecast(marked);
        assertTrue(before.size() > 2);
        assertEquals(before.keySet(), after.keySet());
        var types = rules.snapshot().config().species();
        for (var key : before.keySet()) {
            if (key.equals(wheat.species())) {
                continue;
            }
            double base = types.get(key).base();
            assertEquals(before.get(key).chance() * (base + 0.08) / base, after.get(key).chance(), 1e-12,
                    key.asString());
        }
        var random = mock(RandomGenerator.class);
        double oldChance = before.get(NekoCrops.CAT_TAIL).chance();
        double newChance = after.get(NekoCrops.CAT_TAIL).chance();
        double ticket = (oldChance + newChance) / 2;
        when(random.nextDouble()).thenReturn(0.0, ticket, 0.5);
        assertNotEquals(NekoCrops.CAT_TAIL, rules.detect(ordinary, 1, random).strain().species());
        when(random.nextDouble()).thenReturn(0.0, ticket, 0.5);
        assertEquals(NekoCrops.CAT_TAIL, rules.detect(marked, 1, random).strain().species());
        HybridBaseline.restore(rules);
        assertEquals(Set.of(wheat.species()), rules.forecast(marked).keySet());
    }

    @Test
    void normalCropsKeepTheOriginalDrawSequenceEvenWhenOtherFamiliesProvideSystems() {
        var ordinary = new CropBreeding(List.of(crops));
        var parents = List.of(new CropParent(0, wheat, 0), new CropParent(8, flower, 0));
        assertEquals(ordinary.forecast(parents), rules.forecast(parents));
        var original = new Random(45);
        var extended = new Random(45);
        assertEquals(ordinary.detect(parents, 1000, original), rules.detect(parents, 1000, extended));
        var plant = CropPlant.start(rules.species(wheat.species()), wheat, 30, null);
        assertEquals(Map.of(wheat, 3), ordinary.systems().seeds(plant, 3, original));
        assertEquals(Map.of(wheat, 3), rules.systems().seeds(plant, 3, extended));
        assertEquals(original.nextLong(), extended.nextLong());
    }

    @Test
    void aSpeciesUsesItsDeclaredDefaultsAndOptionalEffectsOnlyWhenPresent() {
        var base = rules.species(wheat.species());
        var harvest = new CropSpecies.Effect(2, List.of(new EscSystem<>("test:extra", 0,
                Set.of(LOCUS), (entity, event, count) -> count + 1)));
        var pollen = new CropSpecies.Effect(0, List.of(new EscSystem<>("test:bonus", 0,
                Set.of(LEVEL), (entity, event, current) -> current + entity.components().require(LEVEL))));
        var type = new CropSpecies(wheat.with(LEVEL, 5), base.name(), base.seedName(), 0, 1, base.starter(),
                base.product(),
                base.form(), null, pollen, harvest, base.hints());
        var family = mock(ICropFamily.class);
        doReturn(List.of(type)).when(family).species();
        doReturn(crops.traits()).when(family).traits();
        assertThrows(IllegalArgumentException.class, () -> new CropBreeding(List.of(family)));
        doReturn(List.of(LEVEL)).when(family).attributes();
        assertThrows(IllegalArgumentException.class, () -> new CropBreeding(List.of(family)));
        doReturn(List.of(LEVEL, LOCUS)).when(family).attributes();
        var custom = new CropBreeding(List.of(family));
        var initial = custom.starter(Material.WHEAT_SEEDS).orElseThrow();
        assertEquals(5, initial.components().require(LEVEL));
        assertEquals(2, type.bonusSeedPercent().applyAsInt(initial));
        assertEquals(3, type.bonusSeedPercent().applyAsInt(initial.with(LOCUS, CropGenes.Pair.DOMINANT)));
        var parents = List.of(new CropParent(0, initial, 0), new CropParent(8, initial, 0));
        assertEquals(5_000, PollenWindow.calculate(CropFieldState.rack(0), parents, 0, custom,
                custom.snapshot(), new Random(12)).state().pollenDue());
        var child = custom.detect(parents, 1000, new Random(12));
        assertEquals(5, child.strain().components().require(LEVEL));
        assertEquals(wheat, CropData.seed(CropData.seed(wheat), wheat.species(), custom));
    }

    @Test
    void registeredComponentsRoundTripWhenALaterInstanceRebuildsTheRegistry() {
        var strain = wheat.with(LEVEL, 7).with(LOCUS, CropGenes.Pair.CARRIER);
        var reversed = wheat.with(LOCUS, CropGenes.Pair.CARRIER).with(LEVEL, 7);
        assertEquals(strain, reversed);
        assertEquals(List.of(LEVEL, LOCUS), strain.attributes());
        var encoded = CropData.seed(strain);
        assertEquals(3, encoded[0]);
        assertArrayEquals(encoded, CropData.seed(reversed));
        var reloaded = new CropBreeding(List.of(new NekoCrops(CropTestData.LABELS), new CropExtensionFixture()));
        var stored = CropData.seed(encoded, wheat.species(), reloaded);
        assertEquals(strain, stored);
        assertEquals("测试等级 7", LEVEL.describe(stored.components()));
        assertArrayEquals(encoded, CropData.seed(stored));
        assertThrows(IllegalArgumentException.class, () -> CropData.seed(encoded, wheat.species(),
                new CropBreeding(List.of(crops))));
        assertThrows(IllegalArgumentException.class, () -> CropData.seed(
                Arrays.copyOf(encoded, encoded.length - 1), wheat.species(), rules));
        assertThrows(IllegalArgumentException.class, () -> CropData.seed(encoded, flower.species(), rules));
    }

    @Test
    void aFieldKeepsParentalComponentsEvenWhenTheChildDoesNotCarryAny() {
        var first = new CropParent(0, wheat.with(LEVEL, 0), 0);
        var child = rules.detect(List.of(first, new CropParent(8, flower, 0)), 1000, new Random(3));
        assertFalse(child.strain().hasAttributes());
        var plant = CropPlant.start(rules.species(child.strain().species()), child.strain(), 1, child.pedigree());
        var state = CropFieldState.empty(0).planted(plant);
        var encoded = CropData.field(state);
        assertEquals(5, encoded[0]);
        var restored = CropData.field(encoded, rules, 0);
        assertEquals(state, restored);
        assertEquals(0, restored.plant().pedigree().first().strain().components().require(LEVEL));
        assertArrayEquals(encoded, CropData.field(restored));
        assertThrows(IllegalArgumentException.class, () ->
                CropData.field(encoded, new CropBreeding(List.of(crops)), 0));
    }

    @Test
    void existingWheatKeepsOriginalSeedBytesAndCurrentCycleWithoutReapplyingOldGenes() {
        var decoder = Base64.getDecoder();
        var seed = decoder.decode("AQAWdGVhbmVrbzp3aGVhdF9zZWVkbGluZwQGBAALR0cgeXkgUlIgdHQAAAABAAd0aWxsZXJzBA==");
        var field = decoder.decode("AgAAAAAAAAAAAP//////////AQAAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAFnRlYW5la286d2hl"
                + "YXRfc2VlZGxpbmcEBgQAC0dHIHl5IFJSIHR0AAAAAQAHdGlsbGVycwQ=");
        var original = CropData.seed(seed, wheat.species(), rules);
        assertNotEquals(wheat, original);
        assertEquals(1, original.potential());
        assertEquals(6, original.yield());
        assertEquals("GG yy RR tt", original.components().require(CropStrain.HISTORY).genes().notation());
        assertEquals(1, original.level("tillers"));
        assertArrayEquals(seed, CropData.seed(original));
        var migrated = CropData.field(field, rules, 20_000);
        assertEquals(original, migrated.plant().strain());
        assertEquals(new UUID(0, 1), migrated.plant().id());
        assertEquals(126_000, migrated.plant().matureAt());
        assertEquals(migrated, CropData.field(CropData.field(migrated), rules, 200_000));
        var saved = rules.systems().seeds(migrated.plant(), 1, new Random(1)).keySet().iterator().next();
        assertFalse(saved.components().has(CropStrain.HISTORY));
        assertEquals(6, saved.yield());
        assertEquals(1, saved.level("tillers"));
    }

    @Test
    void malformedOrUndeclaredComponentsAreNotSilentlyDropped() {
        var ordinary = Base64.getDecoder().decode(
                "AQAWdGVhbmVrbzp3aGVhdF9zZWVkbGluZwQGBAALR0cgeXkgUlIgdHQAAAABAAd0aWxsZXJzBA==");
        for (var entry : List.of(List.<String>of(), List.of("test:unknown", "3"), List.of(LEVEL.id(), "03"),
                List.of(LEVEL.id(), "3", LEVEL.id(), "4"), List.of(LOCUS.id(), "无效基因"))) {
            var output = ByteStreams.newDataOutput();
            output.writeByte(2);
            output.write(ordinary, 1, ordinary.length - 1);
            output.writeInt(entry.size() / 2);
            entry.forEach(output::writeUTF);
            assertThrows(IllegalArgumentException.class, () ->
                    CropData.seed(output.toByteArray(), wheat.species(), rules));
        }
        var empty = CropData.field(CropFieldState.empty(0));
        empty[0]++;
        assertThrows(IllegalArgumentException.class, () -> CropData.field(empty, rules, 0));
        var key = new CropAttribute<>("test:invalid", Integer.class, Set.of(),
                value -> "0", Integer::valueOf, String::valueOf);
        assertThrows(IllegalArgumentException.class, () -> CropData.seed(wheat.with(key, 2)));
        var incompatible = new CropAttribute<>("test:restricted", Integer.class, Set.of(flower.species()),
                String::valueOf, Integer::valueOf, String::valueOf);
        assertThrows(IllegalArgumentException.class, () -> wheat.with(incompatible, 3));
        assertThrows(IllegalArgumentException.class, () ->
                new CropStrain(wheat.species(), wheat.components().without(CropStrain.CULTIVATION)));
        assertThrows(IllegalArgumentException.class, () -> new CropStrain(wheat.species(),
                wheat.components().with(new EscComponent<>("test:transient", Integer.class), 2)));
    }

    @Test
    void rejectsConflictingOrMissingDeclarationsAtStartup() {
        assertThrows(IllegalArgumentException.class, () -> new CropBreeding(List.of(crops, extension, extension)));
        var bad = mock(ICropFamily.class);
        var unknown = new CropAttribute<>("test:missing", Integer.class, Set.of(new NamespacedKey("test", "other")),
                String::valueOf, Integer::valueOf, String::valueOf);
        doReturn(List.of(unknown)).when(bad).attributes();
        assertThrows(IllegalArgumentException.class, () -> new CropBreeding(List.of(crops, bad)));
        var reserved = new CropAttribute<>(CropStrain.CULTIVATION.id(), Integer.class, Set.of(),
                String::valueOf, Integer::valueOf, String::valueOf);
        doReturn(List.of(reserved)).when(bad).attributes();
        assertThrows(IllegalArgumentException.class, () -> new CropBreeding(List.of(crops, bad)));
        doReturn(List.of()).when(bad).attributes();
        doReturn(extension.chanceSystems()).when(bad).chanceSystems();
        assertThrows(IllegalArgumentException.class, () -> new CropBreeding(List.of(crops, bad)));
        assertThrows(IllegalArgumentException.class, () -> new CropBreeding(List.of(crops, extension, bad)));
    }

    @Test
    void seedSystemsCannotChangeForecastedBaseDataOrInventAnUnregisteredAttribute() {
        var alternative = new CropStrain(wheat.species(), 1, 120, 9, 9, 9, wheat.traits());
        var plant = CropPlant.start(rules.species(wheat.species()), wheat, 1, null);
        for (var invalid : List.of(flower, alternative, wheat.with(LEVEL, 5))) {
            var family = mock(ICropFamily.class);
            var system = new EscSystem<ICropPlant, ICropPlant.Seed, CropStrain>("test:invalid", 0,
                    Set.of(CropStrain.CULTIVATION), (parent, event, result) -> invalid);
            doReturn(List.of(system)).when(family).seedSystems();
            var breeding = new CropBreeding(List.of(crops, family));
            assertThrows(IllegalArgumentException.class, () ->
                    breeding.systems().seeds(plant, 3, new Random(3)));
        }
    }
}
