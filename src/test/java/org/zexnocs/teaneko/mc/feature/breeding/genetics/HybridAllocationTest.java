package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.zexnocs.teaneko.mc.feature.breeding.HybridBaseline;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridConfig;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridReader;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 将策划给出的合成分数和定向系数直接送入实际公式与两级限额，避免虚构已登记的高阶作物。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
class HybridAllocationTest {
    private static final HybridConfig LEGACY = HybridReader.parse(
            JsonMapper.builder().build().writeValueAsBytes(HybridBaseline.legacy29()));

    @TestFactory
    List<DynamicTest> candidateLayers() throws IOException {
        var cases = JsonMapper.builder().build().readTree(
                Files.readAllBytes(Path.of("docs/plan/hybrid-probabilities/cases.json"))).get("synthetic");
        var tests = new ArrayList<DynamicTest>();
        assertEquals(18, cases.size());
        for (var sample : cases) {
            var label = sample.get("case").asString() + " " + sample.get("note").asString();
            tests.add(DynamicTest.dynamicTest(label, () -> compare(sample)));
        }
        return tests;
    }

    private void compare(JsonNode sample) {
        // X01～X18 的历史组限与本轮不同。共用相同的分层算法和阶位公式，隔离输入额度。
        var current = LEGACY.rules();
        var rules = new HybridConfig.Rules(current.maxTierStep(), current.threshold(), current.shareCap(),
                current.firstShare(), current.pools(), Map.of("intro", 0.10, "first", 0.05, "upper", 0.01),
                1, Map.of(), current.formula(), Map.of(), 0, 0);
        var formula = rules.formula();
        var effects = sample.get("effects");
        int first = sample.get("tiers").get(0).asInt();
        int second = sample.get("tiers").get(1).asInt();
        int parent = Math.max(first, second);
        int gap = Math.abs(first - second);
        int affinity = gap == 0 ? effects.path("affinity").asInt(0) : 0;
        boolean bloom = effects.path("bloom").asInt(0) > 0;
        double rate = formula.sprout(effects.path("L").asInt(0), affinity, false, bloom);
        var expected = sample.get("candidate");
        assertEquals(expected.get("empty").asDouble(), 1 - rate, 1e-12);
        var allocation = new HybridAllocation(rate, rules, false);
        var targets = new ArrayList<Target>();
        for (var entry : sample.get("targets").properties()) {
            int tier = entry.getValue().get(0).asInt();
            double score = entry.getValue().get(1).asDouble();
            if (tier == 0 || tier - parent > rules.maxTierStep() || score <= rules.threshold()) {
                continue;
            }
            var key = entry.getKey().contains(":") ? NamespacedKey.fromString(entry.getKey())
                    : new NamespacedKey("test", entry.getKey());
            var type = LEGACY.species().get(key);
            targets.add(new Target(key, tier, score, entry.getValue().get(2).asDouble(),
                    type == null ? formula.base(tier) : type.base(),
                    type == null ? (tier == 1 ? "first" : "upper") : type.pool()));
        }
        targets.sort(Comparator.comparingDouble(Target::score).reversed().thenComparing(t -> t.key.toString()));
        double best = targets.getFirst().score;
        int count = (int) targets.stream().filter(t -> t.score == best).count();
        double bonus = formula.mutable(effects.path("mutable").asInt(0), count);
        for (var target : targets) {
            double factor = formula.fitness(target.score, rules.threshold());
            double q = formula.weight(target.base, target.base, target.boost, target.score == best ? bonus : 0, factor);
            double retain = formula.retention(target.tier > parent && gap > 0, factor, gap);
            allocation.add(target.key, target.pool, target.score, q, retain, formula.bloom(bloom));
        }
        var actual = allocation.distribute(0).targets();
        assertEquals(expected.get("new").size(), actual.size(), actual.toString());
        var groups = new TreeMap<String, Double>();
        double total = 0;
        for (var target : targets) {
            var id = target.key.getNamespace().equals("test") ? target.key.getKey() : target.key.toString();
            double value = actual.getOrDefault(target.key, 0.0);
            total += value;
            groups.merge(target.pool, value * rate, Double::sum);
            assertEquals(expected.get("new").has(id), actual.containsKey(target.key), id);
            assertEquals(expected.get("new").path(id).asDouble(0), value * rate, 1e-12, id);
        }
        groups.forEach((pool, amount) -> assertTrue(amount <= rules.limits().get(pool), groups.toString()));
        assertTrue(total <= rules.shareCap());
        assertEquals(expected.get("eachParent").asDouble(), rate * (1 - total) / 2, 1e-12);
    }

    @Test
    void legacyFirstAndUpperPoolsShareTiesAndReduceOnlyHigherCrossTierTargets() {
        var rules = LEGACY.rules();
        var formula = rules.formula();
        var left = new NamespacedKey("test", "left");
        var right = new NamespacedKey("test", "right");
        double rate = formula.sprout(0, 0, false, false);
        assertEquals(0.5, rate);
        assertEquals(0.08, formula.base(1));
        assertEquals(0.016, formula.base(2), 1e-12);
        for (int tier : List.of(1, 2)) {
            String pool = tier == 1 ? "first" : "upper";
            var allocation = new HybridAllocation(rate, rules, false);
            for (var target : List.of(left, right)) {
                allocation.add(target, pool, 100, formula.base(tier), 1, 1);
            }
            var shares = allocation.distribute(0).targets();
            double expected = tier == 1 ? 0.02 : 0.004;
            assertEquals(expected, shares.get(left) * rate, 1e-12);
            assertEquals(expected, shares.get(right) * rate, 1e-12);
        }
        var gap = new HybridAllocation(rate, rules, false);
        gap.add(left, "upper", 100, formula.base(2), formula.retention(true, 1, 1), 1);
        assertEquals(0.007817287713791523, gap.distribute(0).targets().get(left) * rate, 1e-12);
    }

    @Test
    void exactPoolAndShareExhaustionBothLeaveNoLastLayer() {
        var a = new NamespacedKey("test", "top");
        var b = new NamespacedKey("test", "left");
        var c = new NamespacedKey("test", "right");
        var last = new NamespacedKey("test", "last");
        for (boolean grouped : List.of(true, false)) {
            var rules = new HybridConfig.Rules(1, 50, grouped ? 0.3 : 0.1, 0.5, LEGACY.rules().pools(),
                    grouped ? Map.of("first", 0.05) : Map.of(), 1, Map.of(), LEGACY.rules().formula(), Map.of(), 0, 0);
            var allocation = new HybridAllocation(0.5, rules, false);
            allocation.add(a, "first", 100, 0.03, 1, 1);
            allocation.add(b, "first", 75, 0.01, 1, 1);
            allocation.add(c, "first", 75, 0.06, 1, 1);
            allocation.add(last, "first", 60, 0.0032, 1, 1);
            assertEquals(Map.of(a, 0.03, b, 0.01, c, 0.06), allocation.distribute(0).targets());
        }
    }

    @Test
    void residualCorrectionKeepsEveryTiedRatioAndNeverTrimsUnrelatedSmallValues() {
        var rules = new HybridConfig.Rules(1, 50, 0.3, 0.5, LEGACY.rules().pools(),
                Map.of("first", 0.1), 1, Map.of(), LEGACY.rules().formula(), Map.of(), 0, 0);
        var tied = new HybridAllocation(0.6, rules, false);
        for (int i = 0; i < 1024; i++) {
            tied.add(new NamespacedKey("test", "a" + i), "first", 80, 0.2, 1, 1);
        }
        var result = tied.distribute(0).targets();
        assertEquals(1024, result.size());
        assertEquals(1, result.values().stream().distinct().count());
        double accumulated = 0;
        for (double share : result.values()) {
            accumulated += share * 0.6;
        }
        assertTrue(accumulated <= 0.1);
        assertEquals(0.1, accumulated, 1e-12);

        var tiny = new HybridAllocation(0.5, rules, false);
        var id = new NamespacedKey("test", "small");
        tiny.add(id, "first", 60, 1e-21, 1, 1);
        assertEquals(1e-21, tiny.distribute(0).targets().get(id));
    }

    /**
     * 单个合成目标的输入，不声明任何可用于游戏的物品或配方。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Target(NamespacedKey key, int tier, double score, double boost, double base, String pool) {
    }
}
