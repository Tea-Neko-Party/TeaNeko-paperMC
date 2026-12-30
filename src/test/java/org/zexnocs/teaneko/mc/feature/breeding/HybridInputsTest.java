package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridConfig;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridReader;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 对实际装配验证输入、单次计算与发布的边界。并发部分模拟两个独立田块的计算，不启动游戏。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
class HybridInputsTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String WHEAT = "teaneko:wheat_seedling";
    private static final String FLOWER = "teaneko:dandelion_seedling";
    private static final String BEET = "teaneko:beetroot_seedling";
    private static final String TWIN = "teaneko:cat_tail";
    private static final String MOSS = "teaneko:night_moss";
    private static final String FIRE = "teaneko:fire_wheat";
    private static final String DAISY = "teaneko:bone_daisy";
    private static final String GEL = "teaneko:gel_flower";
    private static final String ORCHID = "teaneko:spider_orchid";
    private final CropBreeding breeding = new CropBreeding(List.of(new NekoCrops(CropTestData.LABELS)));
    private final List<CropParent> pair = List.of(
            new CropParent(0, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), 0),
            new CropParent(1, breeding.starter(Material.DANDELION).orElseThrow(), 0));
    private final byte[] bytes;

    HybridInputsTest() throws IOException {
        bytes = Files.readAllBytes(Path.of("src/main/resources", HybridConfig.RESOURCE));
    }

    @AfterEach
    void close() {
        breeding.close();
    }

    @Test
    void installOnlyWhenAbsentAndPreserveEveryByteWhenExternalFileCannotLoad(@TempDir Path folder) throws IOException {
        var path = folder.resolve(HybridConfig.RESOURCE);
        assertSame(HybridFile.bundled(), HybridFile.install(path));
        assertArrayEquals(bytes, Files.readAllBytes(path));
        var changed = update(root -> root.put("release", "local"));
        Files.write(path, changed);
        assertEquals("local", HybridFile.install(path).release());
        assertArrayEquals(changed, Files.readAllBytes(path));
        Files.writeString(path, "{");
        assertThrows(IllegalArgumentException.class, () -> HybridFile.install(path));
        assertEquals("{", Files.readString(path));
        var before = breeding.snapshot();
        assertSame(before, before.prepare(bytes));
        var spaced = before.prepare((new String(bytes, StandardCharsets.UTF_8) + "\n").getBytes(StandardCharsets.UTF_8));
        assertNotEquals(before.config().rulesSha256(), spaced.config().rulesSha256());
        assertEquals(breeding.forecast(pair), breeding.forecast(pair, spaced));
    }

    @Test
    void originalColumnsAreReadableButAnOldInstallationCannotReplaceNewRegistrations(@TempDir Path folder)
            throws IOException {
        var old = HybridBaseline.legacy29();
        old.put("release", "four-component-sample");
        old.putArray("components").add("GRAIN").add("FLUFF").add("RED").add("PULP");
        var plants = old.withArray("species");
        var labels = old.putObject("labels").putObject("zh_cn");
        var current = breeding.snapshot();
        for (int i = plants.size() - 1; i >= 0; i--) {
            var id = NamespacedKey.fromString(plants.get(i).get("id").asString());
            if (HybridBaseline.ids().contains(id)) {
                labels.put(id.asString(), current.config().labels().get(id));
            } else {
                plants.remove(i);
            }
        }
        var path = folder.resolve(HybridConfig.RESOURCE);
        Files.createDirectories(path.getParent());
        byte[] input = JSON.writeValueAsBytes(old);
        Files.write(path, input);
        var loaded = HybridFile.install(path);
        assertEquals(HybridBaseline.ids(), loaded.species().keySet());
        assertEquals(current.config().species().get(NekoCrops.CAT_TAIL).pollen(),
                loaded.species().get(NekoCrops.CAT_TAIL).pollen());
        assertThrows(IllegalArgumentException.class, () -> loaded.requireBindings(current.config()));
        assertThrows(IllegalArgumentException.class, () -> current.prepare(input));
        assertArrayEquals(input, Files.readAllBytes(path));
        var shortColumns = old.deepCopy();
        shortColumns.put("schema", "teaneko.hybrid/2");
        shortColumns.set("rules", JSON.readTree(bytes).get("rules"));
        rules(shortColumns).putObject("expansion");
        assertThrows(IllegalArgumentException.class, () -> HybridReader.parse(JSON.writeValueAsBytes(shortColumns)));
        // 即使显式写零，旧列集也不能借用新成分；列集增删、重排或重复均无法发布。
        species(old, WHEAT).withObject("target").put("TIDE", 0);
        assertThrows(IllegalArgumentException.class, () -> HybridReader.parse(JSON.writeValueAsBytes(old)));
        reject(root -> root.withArray("components").remove(8));
        reject(root -> root.withArray("components").add("WOOD"));
        reject(root -> root.withArray("components").set(8, "GLOW"));
        reject(root -> root.withArray("components").set(4, "NECTAR").set(5, "TIDE"));
        reject(root -> species(root, TWIN).withObject("pollen").put("UNKNOWN", 0));
        assertSame(current, breeding.snapshot());
    }

    /** 旧列集可供独立读取，不能越过列声明借用第十种成分。 */
    @Test
    void woodIsAvailableOnlyInTheTenComponentDiversityInput() {
        var original = HybridBaseline.legacy29();
        var previous = HybridBaseline.diversity29();
        for (var root : List.of(original, previous)) {
            var loaded = HybridReader.parse(JSON.writeValueAsBytes(root));
            assertEquals(29, loaded.species().size());
            assertEquals(root == previous, loaded.rules().diversity());
            var invalid = root.deepCopy();
            species(invalid, WHEAT).putObject("pollen").put("WOOD", 100);
            assertThrows(IllegalArgumentException.class, () -> HybridReader.parse(JSON.writeValueAsBytes(invalid)));
        }
        original.withArray("components").add("WOOD");
        assertThrows(IllegalArgumentException.class, () -> HybridReader.parse(JSON.writeValueAsBytes(original)));
        var expansion = rules(previous).withObject("expansion");
        expansion.putObject("WOOD").put("GRAIN", 100);
        assertThrows(IllegalArgumentException.class, () -> HybridReader.parse(JSON.writeValueAsBytes(previous)));
        expansion.remove("WOOD");
        expansion.putObject("GRAIN").put("WOOD", 100);
        assertThrows(IllegalArgumentException.class, () -> HybridReader.parse(JSON.writeValueAsBytes(previous)));
        var current = breeding.snapshot().config();
        assertEquals(35, current.species().size());
        assertEquals(80, current.rules().expansion().get("WOOD").get("WOOD"));
    }

    @Test
    void firstRecipeCannotBeBypassedAndRecommendationsFollowThePublishedGeneration() {
        var current = breeding.snapshot();
        var orchid = NamespacedKey.fromString(ORCHID);
        var candle = NamespacedKey.fromString("teaneko:candlecap");
        assertEquals("teaneko:spider_orchid_seed",
                current.config().species().get(orchid).binding().firstRecipe().asString());
        assertTrue(current.recommendations(orchid).isEmpty());
        reject(root -> species(root, ORCHID).remove("base"));
        reject(root -> species(root, ORCHID).put("base", 0.01));
        reject(root -> species(root, ORCHID).withObject("binding").put("starter", "minecraft:fermented_spider_eye"));
        reject(root -> species(root, ORCHID).withObject("binding").remove("firstRecipe"));
        reject(root -> species(root, ORCHID).withObject("binding").put("firstRecipe", "teaneko:other"));
        reject(legacy(root -> extra(root, TWIN, "teaneko:mushroom_seedling", ORCHID).put("base", 0.4)));
        reject(legacy(root -> extra(root, BEET, WHEAT, ORCHID)));
        assertSame(current, breeding.snapshot());
        assertFalse(current.recommendations(candle).isEmpty());
        var disabled = current.prepare(update(root -> species(root, candle.asString()).put("base", 0)));
        assertTrue(disabled.recommendations(candle).isEmpty());
        assertNull(disabled.config().species().get(candle).binding().firstRecipe());
        breeding.publish(current, disabled);
        assertSame(disabled, breeding.snapshot());
        assertFalse(current.recommendations(candle).isEmpty());
        assertEquals(current.recommendations(candle), disabled.prepare(bytes).recommendations(candle));
    }

    @Test
    void malformedOrNonPortableInputsCannotChangeEvenOneTable() {
        var before = breeding.snapshot();
        String raw = new String(bytes, StandardCharsets.UTF_8);
        for (var broken : List.of(raw + "{}", "\uFEFF" + raw, raw.replace("\n", "\r\n"),
                raw.replaceFirst("\\{", "{\"schema\":\"copy\","), raw.replace("GRAIN", "grain"))) {
            assertThrows(IllegalArgumentException.class,
                    () -> before.prepare(broken.getBytes(StandardCharsets.UTF_8)));
        }
        assertThrows(IllegalArgumentException.class, () -> before.prepare(new byte[]{(byte) 0xff}));
        reject(root -> root.put("other", 1));
        reject(root -> root.put("channel", "wrong"));
        reject(root -> root.put("channel", before.config().channel().equals("fixture") ? "official" : "fixture"));
        reject(legacy(root -> rules(root).put("threshold", 100)));
        reject(root -> rules(root).put("shareCap", 1.01));
        reject(legacy(root -> rules(root).put("firstShare", 0.75)));
        reject(root -> rules(root).put("maxTierStep", -1));
        reject(root -> species(root, TWIN).put("pool", "absent"));
        reject(root -> species(root, TWIN).put("tier", 0));
        reject(root -> species(root, TWIN).put("model", "teaneko:../other"));
        reject(root -> species(root, WHEAT).put("id", FLOWER));
        reject(root -> species(root, WHEAT).putObject("target").put("GRAIN", 99));
        reject(root -> species(root, WHEAT).putObject("pollen").put("PULP", 101));
        reject(root -> species(root, TWIN).putObject("boosts").put("locked", 0.3));
        reject(root -> ((ObjectNode) root.get("labels").get("zh_cn")).put(TWIN, "更名"));
        reject(legacy(root -> extra(root, WHEAT, FLOWER, TWIN)));
        reject(legacy(root -> extra(root, BEET, WHEAT, "teaneko:unknown")));
        reject(legacy(root -> extra(root, BEET, WHEAT, TWIN).put("score", 50)));
        reject(legacy(root -> extra(root, BEET, WHEAT, TWIN).put("score", 51.25)));
        reject(legacy(root -> {
            extra(root, BEET, WHEAT, TWIN);
            extra(root, WHEAT, BEET, TWIN);
        }));
        assertSame(before, breeding.snapshot());
        assertEquals(1, breeding.snapshot().generation());
    }

    /** 逐项改变正式规则，避免用另一版的未知字段掩盖输入非法的原因。 */
    @Test
    void diversityRequiresItsOwnSchemaAndValidExpansionBeforePublishing() {
        var current = breeding.snapshot();
        reject(root -> root.put("schema", "teaneko.hybrid/1"));
        reject(legacy(root -> root.put("schema", "teaneko.hybrid/2")));
        reject(root -> rules(root).put("threshold", 50));
        reject(root -> rules(root).put("maxTierStep", 2));
        reject(root -> rules(root).put("sameSpecies", -0.01));
        reject(root -> rules(root).put("sameSpecies", 1.01));
        reject(root -> formula(root).put("highShare", 0.4));
        reject(root -> formula(root).put("direct", "s"));
        reject(root -> formula(root).put("F", 1));
        reject(legacy(root -> formula(root).put("intro", 1)));
        reject(root -> rules(root).withObject("pools").putNull("intro"));
        reject(root -> rules(root).withObject("pools").remove("upper"));
        reject(root -> species(root, TWIN).put("pool", "upper"));
        assertThrows(IllegalArgumentException.class,
                () -> HybridReader.parse(update(root -> species(root, FIRE).put("tier", 2))));
        reject(root -> root.put("schema", "teaneko.hybrid/2"));
        reject(root -> rules(root).put("minReserve", 0.11));
        reject(root -> formula(root).put("q", "U"));
        reject(root -> formula(root).put("U", "N"));
        reject(root -> formula(root).put("U", 0.1));
        reject(root -> rules(root).remove("expansion"));
        reject(root -> rules(root).withObject("expansion").putObject("UNKNOWN").put("GRAIN", 100));
        reject(root -> rules(root).withObject("expansion").putObject("GRAIN").put("UNKNOWN", 100));
        reject(root -> rules(root).withObject("expansion").putObject("GRAIN").put("GRAIN", 99));
        reject(root -> rules(root).withObject("expansion").putObject("GRAIN")
                .put("GRAIN", 80.5).put("FLUFF", 19.5));
        reject(root -> rules(root).withObject("expansion").putObject("GRAIN")
                .put("GRAIN", 80).put("FLUFF", 21).put("RED", -1));

        // 无展开行时小麦只供谷，同种两株和双尾麦的吻合度为一半。
        var identity = current.prepare(update(root -> rules(root).putObject("expansion")));
        var wheat = List.of(pair.getFirst(), new CropParent(8, pair.getFirst().strain(), 0));
        assertEquals(0.000415234375, breeding.forecast(wheat, identity).get(NekoCrops.CAT_TAIL).perCheck(), 1e-15);
        assertSame(current, breeding.snapshot());
    }

    /** 分子差恰好为 4000。若先做 0.8 减 0.6，舍入后会错误越过 0.2 分界。 */
    @Test
    void exactGapAndNonMonotonicWeightsKeepTheirOriginalTargets() {
        Consumer<ObjectNode> setup = root -> {
            rules(root).putObject("expansion");
            for (var item : root.get("species")) {
                if (item.get("tier").asInt() > 0) {
                    ((ObjectNode) item).put("base", 0);
                }
            }
            species(root, FIRE).put("base", 0.08).putObject("target").put("GRAIN", 80).put("RED", 20);
            species(root, DAISY).put("base", 0.08).putObject("target").put("GRAIN", 60).put("RED", 40);
            species(root, GEL).put("base", 0.08).putObject("target").put("GRAIN", 30).put("RED", 70);
            // 三个定向权重分别为 0.1、1、0.5，分段后应按目标原序返回 1、22、7 份。
            formula(root).put("focus", 1).put("search", 0).set("direct", JSON.readTree("""
                    ["if",["<=","gap",0.2],["if",["<=","gap",0],0.1,1],0.5]
                    """));
        };
        var prior = (ObjectNode) JSON.readTree(HybridBaseline.diversity35());
        setup.accept(prior);
        var candidate = breeding.snapshot().prepare(JSON.writeValueAsBytes(prior));
        var wheat = List.of(pair.getFirst(), new CropParent(8, pair.getFirst().strain(), 0));
        var odds = breeding.forecast(wheat, candidate);
        assertEquals(0.01 / 30, odds.get(NekoCrops.FIRE_SEED).perCheck(), 1e-15);
        assertEquals(0.01 * 22 / 30, odds.get(NamespacedKey.fromString(DAISY)).perCheck(), 1e-15);
        assertEquals(0.01 * 7 / 30, odds.get(NamespacedKey.fromString(GEL)).perCheck(), 1e-15);

        // 第三版取九个固定参考，权重分别为 0.1、1 和七个 0.5，保留同一临界差额。
        var extended = breeding.snapshot().prepare(update(root -> {
            setup.accept(root);
            var vectors = rules(root).withObject("reference").withArray("1");
            vectors.set(0, species(root, FIRE).get("target"));
            vectors.set(1, species(root, DAISY).get("target"));
        }));
        var fresh = breeding.forecast(wheat, extended);
        assertEquals(0.01 * 2 / 180, fresh.get(NekoCrops.FIRE_SEED).perCheck(), 1e-15);
        assertEquals(0.01 * 101 / 180, fresh.get(NamespacedKey.fromString(DAISY)).perCheck(), 1e-15);
        assertEquals(0.01 * 11 / 180, fresh.get(NamespacedKey.fromString(GEL)).perCheck(), 1e-15);
    }

    /** 同种亲本可以声明零分路线，装配时仍须与按血统生成的候选去重。 */
    @Test
    void diversityExtraRoutesCannotDuplicateOrBypassEligibleTargets() {
        var current = breeding.snapshot();
        var duplicate = update(root -> extra(root, WHEAT, WHEAT, TWIN).put("score", 0));
        assertEquals(0, HybridReader.parse(duplicate).extra().getFirst().score());
        reject(duplicate);
        var exact = update(root -> extra(root, WHEAT, FLOWER, TWIN).put("score", 0.145));
        assertEquals(0.145, HybridReader.parse(exact).extra().getFirst().score());
        for (double score : List.of(-0.01, 0.146, 100.01)) {
            var invalid = update(root -> extra(root, WHEAT, FLOWER, TWIN).put("score", score));
            assertThrows(IllegalArgumentException.class, () -> HybridReader.parse(invalid));
        }
        reject(root -> extra(root, TWIN, WHEAT, TWIN));
        reject(root -> extra(root, BEET, FLOWER, WHEAT));
        reject(root -> extra(root, BEET, WHEAT, ORCHID));
        reject(root -> {
            rules(root).put("maxTierStep", 0);
            extra(root, BEET, WHEAT, TWIN);
        });
        assertThrows(IllegalArgumentException.class, () -> HybridReader.parse(update(root -> {
            species(root, FIRE).put("tier", 2).put("pool", "upper");
            extra(root, WHEAT, TWIN, FIRE);
        })));
        assertSame(current, breeding.snapshot());
    }

    @Test
    void keysAndValuesMustContainTextAndCompleteUnicodeScalars() {
        var before = breeding.snapshot();
        for (String invalid : List.of("", " ", "\u00A0", " \u3000\uFEFF", "组\t名", "行\n尾", "\u0085")) {
            reject(root -> root.put("release", invalid));
            reject(legacy(root -> rules(root).withObject("pools").putNull(invalid)));
        }
        for (String escape : List.of("\\ud800", "\\udfff")) {
            for (var document : List.of(update(root -> root.put("release", "UNPAIRED")),
                    legacy(root -> rules(root).withObject("pools").putNull("UNPAIRED")))) {
                var raw = new String(document, StandardCharsets.UTF_8).replace("UNPAIRED", escape);
                assertThrows(IllegalArgumentException.class, () -> before.prepare(raw.getBytes(StandardCharsets.UTF_8)));
            }
        }
        var valid = before.prepare(legacy(root -> {
            root.put("release", "试种\uD83C\uDF3E");
            rules(root).withObject("pools").putNull("组\uD83C\uDF3E");
        }));
        assertEquals("试种\uD83C\uDF3E", valid.config().release());
        assertSame(before, breeding.snapshot());
    }

    @Test
    void rejectReachableOverflowAtLoadIncludingNonzeroPotentialAndUngroupedTotals() {
        var before = breeding.snapshot();
        var failure = assertThrows(IllegalArgumentException.class, () -> before.prepare(legacy(root -> {
            highWeights(root);
            var rate = formula(root).putArray("r").add("if");
            rate.addArray().add("<=").add("r0").add(0.26);
            rate.add(1).add(0.5);
        })));
        for (var field : List.of(HybridConfig.RESOURCE, "$.rules.formula.q", "组 first", WHEAT, MOSS, "100.0", "潜力 3")) {
            assertTrue(failure.getMessage().contains(field), failure.getMessage());
        }
        var total = assertThrows(IllegalArgumentException.class, () -> before.prepare(legacy(root -> {
            highWeights(root);
            rules(root).withObject("pools").putNull("first");
        })));
        assertTrue(total.getMessage().contains("总限"), total.getMessage());
        assertSame(before, breeding.snapshot());
        assertEquals(1, before.generation());
    }

    @Test
    void finiteGroupScalingAndMutuallyExclusivePeaksDoNotRejectTheWholeRuleSet() {
        var before = breeding.snapshot();
        var parents = List.of(pair.getFirst(), new CropParent(1, breeding.species(NekoCrops.MOSS_SEED).initial(), 0));
        var limited = before.prepare(legacy(HybridInputsTest::highWeights));
        var odds = breeding.forecast(parents, limited);
        var daisy = NamespacedKey.fromString(DAISY);
        assertEquals(0.025, odds.get(daisy).perCheck(), 1e-12);
        assertEquals(odds.get(daisy).perCheck(), odds.get(NekoCrops.FIRE_SEED).perCheck());
        // 两条路线分别在易变为零和非零时达到峰值。同一对不能取到两个独立的最大值。
        var exclusive = before.prepare(legacy(root -> {
            highWeights(root);
            formula(root).put("r", 1);
            var branch = formula(root).putArray("q").add("if");
            branch.addArray().add("<=").add("B").add(0.01);
            var left = branch.addArray().add("if");
            left.addArray().add("<=").add("U").add(0);
            left.add(1e308).add(0);
            var right = branch.addArray().add("if");
            right.addArray().add("<=").add("B").add(0.02);
            var test = right.addArray().add("if");
            test.addArray().add("<=").add("U").add(0);
            test.add(0).add(1e308);
            right.add(0.08);
        }));
        assertEquals(0.05, breeding.forecast(parents, exclusive).get(NekoCrops.FIRE_SEED).perCheck(), 1e-12);
        assertFalse(breeding.forecast(parents, exclusive).containsKey(daisy));
        assertSame(before, breeding.snapshot());
    }

    /** 仅用两条新路线触发同组同层上界。零潜下组限缩放后总限仍有余量。 */
    private static void highWeights(ObjectNode root) {
        rules(root).withObject("pools").put("first", 0.05);
        formula(root).put("r", 0.5);
        extra(root, WHEAT, MOSS, FIRE).put("base", 0.01);
        extra(root, WHEAT, MOSS, DAISY).put("base", 0.02);
        var test = formula(root).putArray("q").add("if");
        test.addArray().add("<=").add("B").add(0.02);
        test.add(1e308).add(0.08);
    }

    @Test
    void branchesAndRanksUseTheSameTranscendentalResultsAsTheSharedContract() {
        var before = breeding.snapshot();
        var potato = new CropParent(0, breeding.starter(Material.POTATO).orElseThrow(), 0);
        var beet = new CropParent(1, breeding.starter(Material.BEETROOT_SEEDS).orElseThrow(), 0);
        var branch = before.prepare(legacy(root -> {
            HybridBaseline.excludeLaterTargets(root);
            formula(root).set("F", JSON.readTree("""
                    ["if",["<=",["pow",["/",["-","S","threshold"],["-",100,"threshold"]],4],0.6561],0,1]
                    """));
            formula(root).set("r", JSON.readTree("""
                    ["if",["<=","r0",0.25],0.25,0.5]
                    """));
        }));
        assertFalse(breeding.forecast(List.of(potato, beet), branch).containsKey(NekoCrops.FIRE_SEED));
        assertFalse(breeding.forecast(List.of(potato, pair.getLast()), branch).containsKey(NekoCrops.CAT_TAIL));
        assertEquals(0.25, branch.config().rules().formula().sprout(3, 0, false, false));

        var rank = before.prepare(legacy(root -> {
            HybridBaseline.excludeLaterTargets(root);
            species(root, FIRE).put("base", 0.08);
            formula(root).set("F", JSON.readTree("""
                    ["if",["<=","S",95],["pow",["/",["-","S","threshold"],["-",100,"threshold"]],4],0.6561]
                    """));
        }));
        for (var other : List.of(potato, pair.getFirst())) {
            var result = breeding.forecast(List.of(other, beet), rank).get(NekoCrops.FIRE_SEED);
            assertEquals(0.026244, result.perCheck());
            assertEquals(0.052488, result.chance());
        }
        assertSame(before, breeding.snapshot());
    }

    @Test
    void invalidArithmeticCannotPublishAndLaterPotentialsCheckTheFinalPerCheckProbability() {
        var before = breeding.snapshot();
        reject(root -> formula(root).putArray("r").add("pow").add(2).add(-1075));
        reject(root -> formula(root).putArray("q").add("pow").add(0).add(-1));
        reject(legacy(root -> formula(root).putArray("F").add("pow").add(-2).add(0.5)));
        reject(root -> formula(root).putArray("r").add("*").add(1e-300).add(1e-300));
        reject(root -> formula(root).putArray("q").add("/").add(1e-300).add(1e200));
        reject(root -> formula(root).put("r", Double.MIN_VALUE));
        reject(legacy(root -> {
            formula(root).put("q", 1e-200);
            formula(root).put("R", 1e-200);
        }));
        reject(root -> {
            formula(root).put("q", 1e-200);
            formula(root).put("h", 1e-200);
        });
        reject(legacy(root -> {
            formula(root).put("q", 1e300);
            rules(root).put("shareCap", 1e-300);
            rules(root).withObject("pools").putNull("intro");
        }));
        var later = legacy(root -> {
            rules(root).withObject("pools").put("first", 0.05);
            formula(root).put("q", "H").put("h", 1);
            formula(root).set("r", JSON.readTree("""
                    ["if",["<=","r0",0.25],0.5,1]
                    """));
            extra(root, WHEAT, MOSS, FIRE).put("base", Double.MIN_VALUE);
        });
        var failure = assertThrows(IllegalArgumentException.class, () -> before.prepare(later));
        for (var detail : List.of("潜力 3", "first", "下溢", FIRE)) {
            assertTrue(failure.getMessage().contains(detail), failure.getMessage());
        }
        var template = new String(update(root -> formula(root).put("r", "LITERAL")), StandardCharsets.UTF_8);
        for (String literal : List.of("1e-400", "1e400")) {
            var raw = template.replace("\"LITERAL\"", literal).getBytes(StandardCharsets.UTF_8);
            assertThrows(IllegalArgumentException.class, () -> before.prepare(raw));
        }
        assertSame(before, breeding.snapshot());
        assertEquals(1, before.generation());
    }

    @ParameterizedTest
    @CsvSource({
            "0.01, 0.35999999999999993, 1.3877787807814457e-17",
            "0.042, 0.23199999999999998, 2e-18",
            "0.03339999999999999, 0.2664, 3.469446951953614e-18"
    })
    void keepDecimalRemaindersIncludingBalancesThatRoundToZero(double first, double next, double expected) {
        var parents = List.of(pair.getFirst(), new CropParent(1, breeding.species(NekoCrops.MOSS_SEED).initial(), 0));
        for (boolean pool : List.of(true, false)) {
            var candidate = breeding.snapshot().prepare(legacy(root -> {
                HybridBaseline.excludeLaterTargets(root);
                var groups = rules(root).withObject("pools");
                if (pool) {
                    groups.put("first", 0.05);
                } else {
                    groups.putNull("first");
                    rules(root).put("shareCap", 0.1);
                }
                extra(root, WHEAT, MOSS, FIRE).put("base", first);
                extra(root, WHEAT, MOSS, DAISY).put("score", 75).put("base", next);
                extra(root, WHEAT, MOSS, GEL).put("score", 60).put("base", 0.08);
            }));
            var actual = breeding.forecast(parents, candidate);
            assertEquals(expected, actual.get(NamespacedKey.fromString(GEL)).perCheck());
        }
    }

    @Test
    void adjacentPositiveValuesKeepTheirOrderAndRemainReachable() {
        var snapshot = breeding.snapshot().prepare(legacy(root -> {
            HybridBaseline.excludeLaterTargets(root);
            extra(root, WHEAT, MOSS, FIRE).put("base", 1e-220);
            extra(root, WHEAT, "teaneko:melon_seedling", FIRE).put("base", Math.nextUp(1e-220));
            extra(root, WHEAT, MOSS, GEL).put("score", 60).put("base", 5e-299);
        }));
        var melon = new CropParent(1, breeding.starter(Material.MELON_SEEDS).orElseThrow(), 0);
        var moss = new CropParent(1, breeding.species(NekoCrops.MOSS_SEED).initial(), 0);
        var smaller = breeding.forecast(List.of(pair.getFirst(), moss), snapshot);
        var larger = breeding.forecast(List.of(pair.getFirst(), melon), snapshot);
        assertEquals(1e-300, smaller.get(NamespacedKey.fromString(GEL)).perCheck());
        assertEquals(5e-221, smaller.get(NekoCrops.FIRE_SEED).perCheck());
        assertEquals(Math.nextUp(5e-221), larger.get(NekoCrops.FIRE_SEED).perCheck());
    }

    @Test
    void decimalExhaustionRemovesOnlyTheUnfundedLayer() {
        var modified = breeding.snapshot().prepare(legacy(root -> {
            HybridBaseline.excludeLaterTargets(root);
            rules(root).withObject("pools").put("first", 0.05);
            extra(root, WHEAT, MOSS, FIRE).put("base", 0.01);
            extra(root, WHEAT, MOSS, DAISY).put("score", 75).put("base", 0.36);
            extra(root, WHEAT, MOSS, GEL).put("score", 60).put("base", 0.08);
        }));
        var parents = List.of(pair.getFirst(), new CropParent(1, breeding.species(NekoCrops.MOSS_SEED).initial(), 0));
        var forecast = breeding.forecast(parents, modified);
        assertFalse(forecast.containsKey(NamespacedKey.fromString(GEL)));
        assertEquals(0.005, forecast.get(NekoCrops.FIRE_SEED).perCheck());
        assertEquals(0.045, forecast.get(NamespacedKey.fromString(DAISY)).perCheck());
    }

    @Test
    void expressionsAreTypedAndLazyButAllReachableLevelsAreCheckedBeforePublication() {
        reject(root -> formula(root).remove("r"));
        reject(root -> formula(root).put("r", "D"));
        reject(root -> formula(root).put("r", "bloom"));
        reject(root -> formula(root).put("h", 2));
        reject(root -> formula(root).put("q", -0.01));
        reject(root -> formula(root).putArray("r").add("random").add(1));
        reject(root -> formula(root).putArray("B").add("*").add(1));
        reject(root -> formula(root).putArray("q").add("if").add("F").add("H").add("B"));
        reject(legacy(root -> formula(root).putArray("F").add("ln").add(0)));
        reject(root -> formula(root).putArray("U").add("/").add(1).add(0));
        reject(legacy(root -> formula(root).putArray("R").add("pow").add(1e300).add(2)));
        reject(root -> {
            var branch = formula(root).putArray("x").add("if");
            branch.addArray().add("<=").add("L").add(20);
            branch.add("L").addArray().add("/").add(1).add(0);
        });
        var valid = breeding.snapshot().prepare(update(root -> {
            var branch = formula(root).putArray("x").add("if");
            branch.addArray().add("<=").add("L").add(21);
            branch.add("L").addArray().add("/").add(1).add(0);
        }));
        assertEquals(breeding.forecast(pair), breeding.forecast(pair, valid));
    }

    @Test
    void formulaPollenDemandAndExplicitRouteEachControlTheRealForecast() {
        var current = breeding.snapshot();
        breeding.publish(current, current.prepare(JSON.writeValueAsBytes(HybridBaseline.legacyForCurrentBindings())));
        var original = breeding.snapshot();
        assertFalse(original.config().rules().diversity());
        assertEquals(0.1, breeding.forecast(pair).get(NekoCrops.CAT_TAIL).perCheck(), 1e-12);
        var reduced = original.prepare(legacy(root -> formula(root).put("r", 0.25)));
        assertEquals(0.05, breeding.forecast(pair, reduced).get(NekoCrops.CAT_TAIL).perCheck(), 1e-12);
        var pollen = original.prepare(legacy(root -> species(root, WHEAT).putObject("pollen").put("RED", 100)));
        assertFalse(breeding.forecast(pair, pollen).containsKey(NekoCrops.CAT_TAIL));
        var target = original.prepare(legacy(root -> species(root, TWIN).putObject("target").put("RED", 100)));
        assertFalse(breeding.forecast(pair, target).containsKey(NekoCrops.CAT_TAIL));
        var extra = original.prepare(legacy(root -> {
            HybridBaseline.excludeLaterTargets(root);
            extra(root, WHEAT, BEET, TWIN).put("base", 0.08);
        }));
        var beet = new CropParent(1, breeding.species(NamespacedKey.fromString(BEET)).initial(), 0);
        var parents = List.of(pair.getFirst(), beet);
        assertFalse(breeding.forecast(parents).containsKey(NekoCrops.CAT_TAIL));
        var routes = breeding.forecast(parents, extra);
        assertEquals(routes, breeding.forecast(parents.reversed(), extra));
        assertEquals(0.04, routes.get(NekoCrops.CAT_TAIL).perCheck(), 1e-12);
        assertTrue(routes.containsKey(NamespacedKey.fromString("teaneko:fire_wheat")));
        assertSame(original, breeding.snapshot());
    }

    @Test
    void twoIndependentWindowsUseTheCapturedRulesThroughEveryOfflineSegment() throws Exception {
        byte[] never = update(root -> formula(root).put("r", 0));
        byte[] always = update(root -> formula(root).put("r", 1));
        var start = breeding.snapshot();
        breeding.publish(start, start.prepare(never));
        var third = new CropParent(2, pair.getFirst().strain(), 15_000);
        var parents = List.of(pair.getFirst(), pair.getLast(), third);
        var step = new CyclicBarrier(3);
        int iterations = 24;
        Callable<Integer> calculate = () -> {
            var random = new SplittableRandom(3);
            int born = 0;
            for (int round = 0; round < iterations; round++) {
                var captured = breeding.snapshot();
                step.await(5, TimeUnit.SECONDS);
                step.await(5, TimeUnit.SECONDS);
                assertNotSame(captured, breeding.snapshot());
                var window = PollenWindow.calculate(CropFieldState.rack(0), parents, 1_000_002,
                        breeding, captured, random);
                var forecast = breeding.forecast(parents, captured);
                if (round % 2 == 0) {
                    assertTrue(forecast.isEmpty());
                    assertNull(window.state().plant());
                    assertTrue(window.next() > 1_000_002);
                    assertNull(breeding.detect(parents, Long.MAX_VALUE, random, captured));
                } else {
                    assertEquals(1, forecast.values().stream().mapToDouble(v -> v.perCheck()).sum(), 1e-12);
                    assertNotNull(window.state().plant());
                    assertEquals(10_000, window.state().plant().plantedAt());
                    assertEquals(1, breeding.detect(parents, Long.MAX_VALUE, random, captured).attempt());
                    born++;
                }
            }
            return born;
        };
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var left = executor.submit(calculate);
            var right = executor.submit(calculate);
            for (int round = 0; round < iterations; round++) {
                var before = breeding.snapshot();
                var next = before.prepare(round % 2 == 0 ? always : never);
                step.await(5, TimeUnit.SECONDS);
                breeding.publish(before, next);
                step.await(5, TimeUnit.SECONDS);
            }
            assertEquals(iterations / 2, left.get(6, TimeUnit.SECONDS));
            assertEquals(iterations / 2, right.get(6, TimeUnit.SECONDS));
        }
    }

    @Test
    void publicationIsSingleUseAndLateCallbacksCannotReopenAClosedService() throws Exception {
        var before = breeding.snapshot();
        var next = before.prepare(update(root -> root.put("release", "second")));
        var signals = new AtomicInteger();
        try (var handle = breeding.watchRules(signals::incrementAndGet)) {
            breeding.publish(before, next);
            assertThrows(IllegalStateException.class, () -> breeding.publish(before, next));
            assertEquals(1, signals.get());
            assertSame(next, breeding.snapshot());
        }
        var last = next.prepare(bytes);
        breeding.close();
        assertThrows(IllegalStateException.class, () -> breeding.publish(next, last));
        assertEquals(1, signals.get());
        assertSame(next, breeding.snapshot());
        assertFalse(breeding.forecast(pair, next).isEmpty());
    }

    private byte[] update(Consumer<ObjectNode> change) {
        var candidate = (ObjectNode) JSON.readTree(bytes);
        change.accept(candidate);
        return JSON.writeValueAsBytes(candidate);
    }

    /** 旧分层限额、显式路线和旧表达式的用例保持原有输入语义。 */
    private static byte[] legacy(Consumer<ObjectNode> change) {
        var candidate = HybridBaseline.legacyForCurrentBindings();
        change.accept(candidate);
        return JSON.writeValueAsBytes(candidate);
    }

    private void reject(Consumer<ObjectNode> change) {
        reject(update(change));
    }

    private void reject(byte[] candidate) {
        var failure = assertThrows(IllegalArgumentException.class, () -> breeding.snapshot().prepare(candidate));
        assertTrue(failure.getMessage().contains(HybridConfig.RESOURCE), failure.getMessage());
    }

    private static ObjectNode rules(ObjectNode root) {
        return (ObjectNode) root.get("rules");
    }

    private static ObjectNode formula(ObjectNode root) {
        return (ObjectNode) rules(root).get("formula");
    }

    private static ObjectNode species(ObjectNode root, String id) {
        for (var row : root.get("species")) {
            if (row.get("id").asString().equals(id)) {
                return (ObjectNode) row;
            }
        }
        throw new AssertionError("缺少种袋：" + id);
    }

    private static ObjectNode extra(ObjectNode root, String first, String second, String target) {
        var row = ((ObjectNode) root.get("relations")).withArray("extra").addObject();
        row.putArray("parents").add(first).add(second);
        return row.put("child", target).put("score", 100);
    }
}
