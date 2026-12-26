package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.TextComponent;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.inventory.ItemType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.aop.framework.ProxyFactory;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTrait;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTraitConflict;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTraitScope;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTraitTarget;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 通过作物族装配、田块与种子入口验证范围、权重、停用项和历史组合。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.6.0
 * @version MC-1.8.0
 */
class CropTraitRulesTest {
    private final NekoCrops crops = new NekoCrops(CropTestData.LABELS);
    private final CropBreeding base = new CropBreeding(List.of(crops));
    private final CropStrain wheat = base.starter(Material.WHEAT_SEEDS).orElseThrow();

    @Test
    void onlyBoundTraitsAreOfferedAndAllCommonWeightsHaveTheExpectedSize() {
        var definitions = crops.traits();
        assertEquals(40, definitions.size());
        assertEquals(40, definitions.stream().map(CropTrait::id).distinct().count());
        var rates = Map.ofEntries(Map.entry("limit", 40), Map.entry("reserve", 45), Map.entry("legacy", 45),
                Map.entry("clean", 35), Map.entry("early", 30), Map.entry("plump", 30), Map.entry("shade", 30),
                Map.entry("late", 65), Map.entry("sparse", 65), Map.entry("pollen_poor", 65),
                Map.entry("shriveled", 65), Map.entry("affinity", 45), Map.entry("rooted", 45));
        for (var trait : definitions) {
            assertEquals(rates.getOrDefault(trait.id(), 50), trait.inheritance(), trait.id());
        }
        var declarations = HybridFile.bundled().species();
        assertEquals(declarations.keySet(), base.seedKeys());
        for (var key : base.seedKeys()) {
            var rules = base.species(key).traits();
            var declaration = declarations.get(key);
            boolean existing = declaration.binding().kind().equals("existing");
            boolean affinity = declaration.tier() == 2;
            boolean rooted = declaration.tier() == 3;
            assertEquals(19 + (existing ? 1 : 0) + (affinity || rooted ? 1 : 0), rules.enabled().size());
            assertEquals(existing ? 1 : 0, rules.plants().size());
            assertTrue(rules.boosts().isEmpty());
            assertEquals(existing ? 0.4 : 0, rules.specialChance(Map.of()));
            assertEquals(60, rules.enabled().stream().filter(t -> t.pool() == CropTrait.Pool.COMMON)
                    .mapToInt(CropTrait::weight).sum());
            assertEquals(affinity, rules.get("affinity") != null);
            assertEquals(rooted, rules.get("rooted") != null);
            assertNull(rules.get("twist"));
            assertThrows(UnsupportedOperationException.class, rules.enabled()::clear);
        }
        var rules = base.species(wheat.species()).traits();
        var random = mock(RandomGenerator.class);
        when(random.nextInt(100)).thenReturn(0);
        var weights = new HashMap<String, Integer>();
        for (long ticket = 0; ticket < 60; ticket++) {
            when(random.nextLong(60)).thenReturn(ticket);
            weights.merge(rules.draw(random).id(), 1, Integer::sum);
        }
        assertEquals(Map.ofEntries(Map.entry("mutable", 7), Map.entry("limit", 4), Map.entry("spirit", 6),
                Map.entry("fertile", 7), Map.entry("reserve", 5), Map.entry("legacy", 5), Map.entry("clean", 3),
                Map.entry("early", 2), Map.entry("plump", 2), Map.entry("shade", 2), Map.entry("shriveled", 3),
                Map.entry("late", 2), Map.entry("sparse", 2), Map.entry("pollen_poor", 1), Map.entry("locked", 3),
                Map.entry("leggy", 2), Map.entry("seedy", 2), Map.entry("bloom", 1), Map.entry("bold", 1)), weights);
    }

    @Test
    void scopesMergeAcrossSpringProxiesAndAllPoolFallbacksKeepTheirProbability() {
        var additions = new ExtraSpecies(crops.species().getFirst());
        var extra = (ICropFamily) new ProxyFactory(additions).getProxy();
        var left = new CropBreeding(List.of(extra, crops, new Exclusions()));
        var right = new CropBreeding(List.of(new Exclusions(), crops, extra));
        for (var key : left.seedKeys()) {
            var a = left.species(key).traits();
            var b = right.species(key).traits();
            assertEquals(a.enabled().stream().map(CropTrait::id).toList(),
                    b.enabled().stream().map(CropTrait::id).toList());
            assertEquals(a.boosts(), b.boosts());
        }
        var all = left.species(new NamespacedKey("test", "all")).traits();
        var plant = left.species(new NamespacedKey("test", "plant")).traits();
        var tier = left.species(new NamespacedKey("test", "tier")).traits();
        var common = left.species(NekoCrops.CAT_TAIL).traits();
        assertEquals(0.35, all.specialChance(Map.of()));
        assertEquals(0.40, plant.specialChance(Map.of()));
        assertEquals(0, tier.specialChance(Map.of()));
        assertEquals(0, common.specialChance(Map.of()));
        assertEquals(Map.of("spring", 30), all.boosts());
        assertNull(all.get("spring"));
        assertEquals(2, all.plants().size());
        var random = mock(RandomGenerator.class);
        when(random.nextInt(100)).thenReturn(94, 95, 95, 94, 95, 99);
        assertEquals(CropTrait.Pool.PLANT, all.draw(random).pool());
        assertEquals("affinity", all.draw(random).id());
        assertEquals("twist", plant.draw(random).id());
        assertEquals(CropTrait.Pool.COMMON, tier.draw(random).pool());
        assertEquals("affinity", tier.draw(random).id());
        assertEquals(CropTrait.Pool.COMMON, common.draw(random).pool());
        assertNull(common.get("mutable"));
        assertEquals(53, common.enabled().stream().mapToInt(CropTrait::weight).sum());
        assertNotNull(base.species(NekoCrops.CAT_TAIL).traits().get("spring"));
    }

    @Test
    void excludedTraitSurvivesRoundTripWithoutEffectsAndRecoversOnTheOriginalSeed() {
        var seed = new CropStrain(NekoCrops.CAT_TAIL, 0, 180, 3, 4, 5, Map.of("spring", 3, "legacy", 1));
        var bytes = CropData.seed(seed);
        var disabled = new CropBreeding(List.of(crops, new ExtraSpecies(crops.species().getFirst()), new Exclusions()));
        var type = disabled.species(seed.species());
        var read = CropData.seed(bytes, seed.species(), disabled);
        assertEquals(seed, read);
        assertArrayEquals(bytes, CropData.seed(read));
        assertEquals(type.form().normalModel(), type.model(read));
        var lines = CropTestData.LABELS.seedLore(type, read);
        assertTrue(lines.stream().anyMatch(line -> ((TextComponent) line).content().contains("已停用")));
        var plant = CropPlant.start(type, read, 0, null);
        var field = CropFieldState.empty(0).planted(plant);
        assertEquals(field, CropData.field(CropData.field(field), disabled, 0));
        var parents = List.of(new CropParent(1, read, 0), new CropParent(3, read, 0));
        assertEquals(0, disabled.forecast(parents).get(seed.species()).special());
        var random = new Random(131);
        for (var child : disabled.systems().seeds(plant, 32, random).keySet()) {
            assertEquals(0, child.level("spring"));
        }
        assertEquals(0, disabled.detect(parents, 1000, random).strain().level("spring"));
        var restored = CropData.seed(bytes, seed.species(), base);
        assertEquals(3, restored.level("spring"));
        assertEquals(type.form().curledModel(), base.species(seed.species()).model(restored));
        assertEquals(1, base.forecast(parents).get(seed.species()).special());
    }

    @Test
    void removingEarlyKeepsTheSownClockButChangesTheNextCycle() {
        var type = base.species(wheat.species());
        var seed = new CropStrain(wheat.species(), 11, 120, 100, 100, 100, Map.of("early", 3, "plump", 3));
        var plant = CropPlant.start(type, seed, 1, null).affected(2, 1000);
        var bytes = CropData.field(CropFieldState.empty(0).planted(plant));
        var limited = new CropBreeding(List.of(crops, new ExtraSpecies(type), new Exclusions()));
        var read = CropData.field(bytes, limited, 2000);
        assertArrayEquals(bytes, CropData.field(read));
        assertEquals(plant.matureAt(), read.plant().matureAt());
        assertEquals(plant.duration(), read.plant().duration());
        assertEquals(plant.units(), read.plant().units());
        assertEquals(seed, read.plant().strain());
        assertEquals(Map.of("plump", 3), read.plant().active().traits());
        var next = CropPlant.start(limited.species(seed.species()), read.plant().strain(), 3000, null);
        assertEquals(84_000, next.duration());
        assertEquals(78_960, plant.duration());
        assertEquals(plant, CropData.field(bytes, base, 2000).plant());
    }

    @Test
    void existingConflictingSeedsSurviveButNewChildrenMustResolveConflicts() {
        var type = base.species(wheat.species());
        var seed = new CropStrain(wheat.species(), 0, 120, 4, 5, 2, Map.of("fertile", 2, "shriveled", 1));
        var decoded = CropData.seed(CropData.seed(seed), wheat.species(), base);
        assertEquals(wheat.seedChance(), decoded.seedChance(), 1e-12);
        var plant = CropPlant.start(type, decoded, 1, null);
        var random = new Random(62);
        assertEquals(Map.of(seed, 8), base.systems().seeds(plant, 8, random));
        var parents = List.of(new CropParent(1, seed, 0), new CropParent(3, seed, 0));
        for (int i = 0; i < 100; i++) {
            var traits = base.detect(parents, 1000, random).strain().traits();
            assertFalse(traits.keySet().containsAll(Set.of("fertile", "shriveled")));
        }
        for (var traits : List.of(Map.of("early", 1, "late", 1), Map.of("bold", 2),
                Map.of("never", 1), Map.of("spring", 1))) {
            var invalid = new CropStrain(wheat.species(), 0, 120, 4, 5, 2, traits);
            assertThrows(IllegalArgumentException.class, () -> CropData.seed(CropData.seed(invalid),
                    wheat.species(), base));
        }
    }

    @Test
    void oldLanguageAndColorsRemainValidWhenNewTraitsUseBuiltInDefaults(@TempDir Path folder) throws IOException {
        FoliaMenuTypeFixture.initialize();
        var icon = mock(ItemType.class);
        for (var item : List.of(Material.WHEAT_SEEDS, Material.WRITABLE_BOOK, Material.ENCHANTED_BOOK)) {
            doReturn(icon).when(Registry.ITEM).get(item.getKey());
        }
        var guide = Files.createDirectories(folder.resolve("i18n/zh_cn")).resolve("breeding-guide.json");
        Files.writeString(guide, """
                {"guide.teaneko.trait.spring.effect":"旧服的回弹说明"}
                """);
        var style = Files.createDirectories(folder.resolve("styles")).resolve("breeding.json");
        String original = """
                {
                  "colors":{"name":"#FFFFFF","story":"#FFFFFF","body":"#FFFFFF"},
                  "panel":{"action":"#FFFFFF","warning":"#FFFFFF","danger":"#FFFFFF"},
                  "traitGroups":[{"line":"seed.teaneko.trait.positive","colors":{"spring":"#123456"}}]
                }
                """;
        Files.writeString(style, original);
        var labels = new CropLabels(folder.toString());
        var cat = base.species(NekoCrops.CAT_TAIL);
        assertEquals("#123456", labels.trait(cat, "spring", 3).color().asHexString());
        assertEquals(CropTestData.LABELS.trait(cat, "shade", 2), labels.trait(cat, "shade", 2));
        assertEquals(original, Files.readString(style));
        assertEquals("旧服的回弹说明", labels.messages.text("guide.teaneko.trait.spring.effect"));
        var spring = cat.traits().get("spring");
        assertNotNull(spring);
        assertFalse(base.hasTraitTarget(spring.id()));
        var extended = new CropBreeding(List.of(crops, new ExtraSpecies(cat)));
        assertTrue(extended.hasTraitTarget(spring.id()));
        assertFalse(extended.species(NekoCrops.CAT_TAIL).traits().boosts().containsKey(spring.id()));
        var directed = new CropTutorial(extended, labels).volumes().get(1).chapters().stream()
                .filter(page -> page.title().equals("双尾麦 · 回弹")).findFirst().orElseThrow();
        assertFalse(directed.body().contains("all"));
        assertTrue(directed.body().contains("配对本就能育出目标时"));
        assertTrue(directed.body().contains("按基础率增 90%"));
        assertEquals("按基础率增 90%", labels.messages.format("guide.teaneko.trait.directed.effect",
                spring.parameters().apply(3)));
    }

    @Test
    void declaredIconsHaveMatchingIdsAndUnknownIconsUseTheGeneSymbol() {
        for (var trait : crops.traits()) {
            var icon = CropJournal.Icon.trait(trait.id());
            assertEquals("TRAIT_" + trait.id().toUpperCase(java.util.Locale.ROOT), icon.name());
        }
        assertEquals(CropJournal.Icon.GENES, CropJournal.Icon.trait("unknown"));
    }

    @Test
    void invalidExtensionsAreRejectedWithoutChangingAnExistingRegistry() {
        for (ICropFamily family : List.of(new UnknownId(), new UnknownSpecies(), new InvalidTier(),
                new InvalidScope(), new Overlap(), new Duplicates(), new InvalidTarget())) {
            var failure = assertThrows(IllegalArgumentException.class, () -> new CropBreeding(List.of(crops, family)));
            assertTrue(failure.getMessage().contains(family.getClass().getName()), failure::getMessage);
        }
        assertEquals(HybridFile.bundled().species().keySet(), base.seedKeys());
        assertEquals(Set.of("spring"), base.species(NekoCrops.CAT_TAIL).traits().plants().stream()
                .map(CropTrait::id).collect(Collectors.toSet()));
    }

    /**
     * 用同一作物的物品工厂提供未上线的阶位样本，不注册任何正式内容。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    @CropTraitScope(trait = "twist", include = {"test:all", "test:plant", "test:tier"})
    @CropTraitScope(trait = "twist", include = "test:all")
    @CropTraitScope(trait = "woody", include = "test:all")
    @CropTraitTarget(trait = "spring", targets = "test:all")
    private record ExtraSpecies(CropSpecies source) implements ICropFamily {
        @Override
        public List<CropSpecies> species() {
            return List.of("all", "plant", "tier").stream().map(id -> new CropSpecies(
                    new CropStrain(new NamespacedKey("test", id), 0, 120, 5, 5, 5, Map.of()),
                    id, id, 2, 1, null, source.product(), source.form(), null,
                    strain -> 0, strain -> 0, List.of())).toList();
        }
    }

    /**
     * 只提供增量规则的作物族。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private abstract static class Rules implements ICropFamily {
        @Override
        public List<CropSpecies> species() {
            return List.of();
        }
    }

    /**
     * 从其他族分别排除公共、阶位与植物专属。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    @CropTraitScope(trait = "early", exclude = "teaneko:wheat_seedling")
    @CropTraitScope(trait = "mutable", exclude = "teaneko:cat_tail")
    @CropTraitScope(trait = "spring", exclude = "teaneko:cat_tail")
    @CropTraitScope(trait = "twist", exclude = "test:tier")
    @CropTraitScope(trait = "affinity", exclude = "test:plant")
    private static final class Exclusions extends Rules {
    }

    /**
     * 重复拥有同一份效果。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private static final class Duplicates extends Rules {
        @Override
        public List<CropTrait> traits() {
            return List.of(new CropTrait("early", CropTrait.Pool.COMMON, 1, 1, 30, n -> Map.of()));
        }
    }

    /**
     * 未登记的特性。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    @CropTraitScope(trait = "never", include = "teaneko:cat_tail")
    private static final class UnknownId extends Rules {
    }

    /**
     * 未登记的物种。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    @CropTraitScope(trait = "spring", include = "test:absent")
    private static final class UnknownSpecies extends Rules {
    }

    /**
     * 负数阶位。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    @CropTraitScope(trait = "rooted", tiers = -1)
    private static final class InvalidTier extends Rules {
    }

    /**
     * 将植物专属错误地按阶位开放。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    @CropTraitScope(trait = "spring", tiers = 1)
    private static final class InvalidScope extends Rules {
    }

    /**
     * 重复配对的互斥项。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    @CropTraitConflict({"early", "clean"})
    private static final class Overlap extends Rules {
    }

    /**
     * 没有定向效果的特性。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    @CropTraitTarget(trait = "early", targets = "teaneko:cat_tail")
    private static final class InvalidTarget extends Rules {
    }
}
