package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridConfig;
import org.zexnocs.teaneko.mc.feature.breeding.HybridBaseline;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridReader;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 用离线供需数值检验逐阶公式和两级限额。试算行不进入物种登记、快照或发行资源。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.9.0
 * @version MC-1.13.0
 */
class HybridTierExamplesTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path TABLE = Path.of("docs/schema/crop-diversity/boundaries.json");
    private static final Path REPORT = Path.of("build/reports/hybrid/tiers-actual.json");
    private static final List<String> POOLS = List.of("intro", "first", "upper");
    private static final double EPSILON = 1e-12;

    /** 复用正式输入，额外数值仅从边界表读取。复制行只共享两列供需，按新阶位重算基础率。 */
    @Test
    void higherTiersAndProportionalCapsMatchOfflineExamples() throws IOException {
        var config = HybridReader.parse(HybridBaseline.diversity35());
        var rules = config.rules();
        var input = JSON.readTree(Files.readAllBytes(TABLE));
        var samples = input.required("testOnly");
        assertEquals(input.required("poolOrder"), JSON.valueToTree(POOLS));
        var expansion = rules.expansion();
        assertEquals(column(samples.required("expansion").required("WOOD")), expansion.get("WOOD"));
        var data = new TreeMap<NamespacedKey, Profile>(Comparator.comparing(NamespacedKey::asString));
        config.species().forEach((key, item) -> data.put(key, new Profile(item.tier(), item.pool(), item.base(),
                expand(item.target(), expansion), expand(item.pollen(), expansion))));
        for (var row : samples.required("extraSpecies")) {
            var key = Objects.requireNonNull(NamespacedKey.fromString(row.required("id").asString()));
            int tier = row.required("tier").asInt();
            var target = column(row.required("target"));
            var pollen = column(row.required("pollen"));
            var registered = config.species().get(key);
            if (registered == null) {
                assertEquals("teaneko:spinning_flower", key.asString());
                data.put(key, new Profile(tier, "upper", rules.formula().base(tier),
                        expand(target, expansion), expand(pollen, expansion)));
            } else {
                assertEquals(tier, registered.tier(), key.asString());
                assertEquals(target, registered.target(), key.asString());
                assertEquals(pollen, registered.pollen(), key.asString());
            }
        }
        for (var row : samples.required("copies")) {
            var key = Objects.requireNonNull(NamespacedKey.fromString(row.required("id").asString()));
            int tier = row.required("tier").asInt();
            var source = data.get(NamespacedKey.fromString(row.required("copy").asString()));
            data.put(key, new Profile(tier, "upper", rules.formula().base(tier), source.target, source.pollen));
        }
        assertEquals(45, data.size());
        var report = JSON.createObjectNode();
        report.put("note", "非正式环境的离线数值试算。六种木系取正式输入，仅纺线花与九行复制样本来自试算表。");
        report.put("referenceRelease", input.required("release").asString());
        report.put("release", config.release()).put("rulesSha256", config.rulesSha256());
        report.set("poolOrder", JSON.valueToTree(POOLS));
        var cases = report.putObject("testOnly").putArray("cases45");
        var ids = new HashSet<String>();
        for (var sample : samples.required("cases45")) {
            var id = sample.required("id").asString();
            assertTrue(ids.add(id), id);
            var row = cases.addObject().put("id", id);
            var plants = sample.required("plants");
            row.set("plants", plants);
            calculate(rules, data, plants, row);
            compare(id, sample, row);
        }
        assertEquals(Set.of("H0", "H1", "H2", "H3", "H4", "H5"), ids);
        var limits = input.required("limitsOnly");
        var result = report.putObject("limitsOnly");
        limitsOnly(rules, limits, result);
        compare("limitsOnly", limits, result);
        Files.createDirectories(REPORT.getParent());
        Files.write(REPORT, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(report));
    }

    private static Map<String, Integer> column(JsonNode source) {
        var values = new HashMap<String, Integer>();
        source.properties().forEach(value -> values.put(value.getKey(), value.getValue().asInt()));
        return values;
    }

    /** 所有供需均以正式展开表进行一次整数展开。 */
    private static Map<String, Integer> expand(Map<String, Integer> source, Map<String, Map<String, Integer>> table) {
        var expanded = new HashMap<String, Integer>();
        source.forEach((name, amount) -> table.getOrDefault(name, Map.of(name, 100))
                .forEach((key, percent) -> expanded.merge(key, amount * percent, Integer::sum)));
        return Map.copyOf(expanded);
    }

    /** 同阶分组只决定分母。易变看全部合格目标，提交分配器时恢复全局分数和标识顺序。 */
    private static void calculate(HybridConfig.Rules rules, Map<NamespacedKey, Profile> data,
                                  JsonNode plants, ObjectNode row) {
        var first = Objects.requireNonNull(NamespacedKey.fromString(plants.get(0).required("id").asString()));
        var second = Objects.requireNonNull(NamespacedKey.fromString(plants.get(1).required("id").asString()));
        var a = data.get(first);
        var b = data.get(second);
        var formula = rules.formula();
        int potential = 0;
        var traits = new HashMap<String, Integer>();
        for (var plant : plants) {
            potential = Math.max(potential, plant.required("potential").asInt());
            plant.required("traits").properties().forEach(entry ->
                    traits.merge(entry.getKey(), entry.getValue().asInt(), Math::max));
        }
        int affinity = a.tier == b.tier ? traits.getOrDefault("affinity", 0) : 0;
        double sprout = formula.sprout(potential, affinity, false, false);
        row.put("sprout", sprout).put("empty", 1 - sprout);
        var scores = new HashMap<NamespacedKey, Integer>();
        data.forEach((key, profile) -> {
            if (profile.base == 0 || key.equals(first) || key.equals(second)
                    || !rules.reachable(a.tier, b.tier, profile.tier)) {
                return;
            }
            int score = 0;
            for (var entry : profile.target.entrySet()) {
                int supply = a.pollen.getOrDefault(entry.getKey(), 0) + b.pollen.getOrDefault(entry.getKey(), 0);
                score += Math.min(supply, 2 * entry.getValue());
            }
            scores.put(key, score);
        });
        var ranked = scores.keySet().stream().sorted(Comparator.<NamespacedKey>comparingInt(scores::get).reversed()
                .thenComparing(NamespacedKey::asString)).toList();
        int best = scores.get(ranked.getFirst());
        int count = (int) ranked.stream().filter(key -> scores.get(key) == best).count();
        double mutable = formula.mutable(traits.getOrDefault("mutable", 0), count);
        var targets = new TreeSet<String>();
        var factors = new HashMap<NamespacedKey, Double>();
        var groups = new HashMap<Integer, List<NamespacedKey>>();
        for (var key : ranked) {
            var profile = data.get(key);
            if ("intro".equals(profile.pool)) {
                factors.put(key, formula.introduction(scores.get(key) / 20000.0));
            } else {
                groups.computeIfAbsent(profile.tier, ignored -> new ArrayList<>()).add(key);
            }
        }
        groups.forEach((tier, keys) -> {
            var shares = formula.shares(tier, keys.stream().mapToDouble(scores::get).toArray());
            for (int i = 0; i < keys.size(); i++) {
                factors.put(keys.get(i), shares[i]);
            }
        });
        var allocation = new HybridAllocation(sprout, rules, first.equals(second));
        double[] before = new double[POOLS.size()];
        double bloom = formula.bloom(false);
        for (var key : ranked) {
            var profile = data.get(key);
            double bonus = scores.get(key) == best ? mutable : 0;
            if (bonus > 0) {
                targets.add(key.asString());
            }
            double directed = key.asString().equals("teaneko:spinning_flower")
                    ? 0.30 * traits.getOrDefault("spring", 0) : 0;
            double weight = formula.weight(profile.base, profile.base, directed, bonus, factors.get(key));
            double multiplier = formula.tierMultiplier(a.tier, b.tier, profile.tier);
            before[POOLS.indexOf(profile.pool)] += weight * multiplier * bloom * sprout;
            allocation.add(key, profile.pool, scores.get(key), weight, multiplier, bloom);
        }
        row.set("beforeCaps", JSON.valueToTree(before));
        row.set("mutableTargets", JSON.valueToTree(targets));
        var fresh = allocation.distribute(0).targets();
        double[] pools = new double[POOLS.size()];
        double[] byTier = new double[6];
        double used = 0;
        for (var key : ranked) {
            var profile = data.get(key);
            double share = fresh.getOrDefault(key, 0.0);
            used += share;
            pools[POOLS.indexOf(profile.pool)] += share * sprout;
            byTier[profile.tier - 1] += share * sprout;
        }
        row.set("pools", JSON.valueToTree(pools));
        row.set("newByTier", JSON.valueToTree(byTier));
        double remaining = 1 - used;
        double high = remaining * formula.highShare(Math.abs(a.tier - b.tier));
        var retained = Map.of(first, a.tier >= b.tier ? high : remaining - high,
                second, a.tier >= b.tier ? remaining - high : high);
        var results = row.putObject("results");
        for (var key : data.keySet()) {
            double mutation = fresh.getOrDefault(key, 0.0);
            double parent = retained.getOrDefault(key, 0.0);
            if (mutation + parent > 0) {
                results.putObject(key.asString()).put("fresh", mutation * sprout).put("retained", parent * sprout)
                        .put("perCheck", (mutation + parent) * sprout).put("perSprout", mutation + parent);
            }
        }
    }

    /** 对同一组输入分别只施加三池限额、再施加全部限额。前者仅在局部规则副本中放宽总限。 */
    private static void limitsOnly(HybridConfig.Rules rules, JsonNode input, ObjectNode output) {
        double sprout = input.required("sprout").asDouble();
        var groups = input.required("groups");
        var before = input.required("beforeCaps");
        var control = new HybridConfig.Rules(rules.maxTierStep(), rules.threshold(), 1, rules.firstShare(),
                rules.pools(), rules.limits(), rules.sameSpecies(), rules.expansion(), rules.formula(), Map.of(), 0, 0);
        var pooled = new HybridAllocation(sprout, control, false);
        var full = new HybridAllocation(sprout, rules, false);
        var keys = new ArrayList<NamespacedKey>();
        for (int i = 0; i < groups.size(); i++) {
            var key = new NamespacedKey("sample", "limit_" + i);
            keys.add(key);
            double weight = before.get(i).asDouble() / sprout;
            pooled.add(key, groups.get(i).asString(), 0, weight, 1, 1);
            full.add(key, groups.get(i).asString(), 0, weight, 1, 1);
        }
        var partial = pooled.distribute(0).targets();
        var actual = full.distribute(0).targets();
        output.put("note", "仅 afterPoolCaps 的对照副本放宽总限至 1，最终分配采用正式上限。");
        output.put("sprout", sprout);
        output.set("groups", groups);
        output.set("beforeCaps", before);
        var poolCaps = output.putArray("afterPoolCaps");
        var totalCap = output.putArray("afterTotalCap");
        double used = 0;
        for (var key : keys) {
            poolCaps.add(partial.get(key) * sprout);
            totalCap.add(actual.get(key) * sprout);
            used += actual.get(key);
        }
        output.put("totalFactor", actual.get(keys.getFirst()) / partial.get(keys.getFirst()));
        output.put("retained", (1 - used) * sprout);
    }

    /** 定稿表仅列指定目标。零概率须严格为零，易变受益者按集合核对。 */
    private static void compare(String path, JsonNode expected, JsonNode actual) {
        if (expected.isObject()) {
            expected.properties().forEach(entry -> compare(path + "." + entry.getKey(), entry.getValue(),
                    actual.required(entry.getKey())));
        } else if (path.endsWith(".mutableTargets")) {
            var names = new TreeSet<String>();
            expected.forEach(item -> names.add(item.asString()));
            assertEquals(JSON.valueToTree(names), actual, path);
        } else if (expected.isArray()) {
            assertEquals(expected.size(), actual.size(), path);
            for (int i = 0; i < expected.size(); i++) {
                compare(path + "[" + i + "]", expected.get(i), actual.get(i));
            }
        } else if (expected.isNumber()) {
            assertEquals(expected.asDouble(), actual.asDouble(), expected.asDouble() == 0 ? 0 : EPSILON, path);
        } else {
            assertEquals(expected, actual, path);
        }
    }

    /**
     * 展开后的纯数值行。零阶亲本无新种分配组。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Profile(int tier, @Nullable String pool, double base, Map<String, Integer> target,
                           Map<String, Integer> pollen) {
    }
}
