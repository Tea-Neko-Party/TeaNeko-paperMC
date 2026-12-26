package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropForecast;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.HybridSnapshot;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.zexnocs.teaneko.mc.feature.breeding.NekoCrops.CAT_TAIL;

/**
 * 保留当前实物登记，关闭后续高阶新种，重放二十九种时期的双亲和多株边界。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
class HybridBoundariesTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path INPUT = Path.of("docs/schema/crop-diversity/boundaries.json");
    private static final Path REPORT = Path.of("build/reports/hybrid/boundaries-29-replay.json");
    private static final List<String> POOLS = List.of("intro", "first", "upper");
    private static final double EPSILON = 1e-12;

    /** 用两份未发布的回放快照核对是否封顶，避免限额遮蔽易变受益者。 */
    @Test
    void registeredCropsMatchBoundaryExamples() throws IOException {
        var input = JSON.readTree(Files.readAllBytes(INPUT));
        var report = JSON.createObjectNode();
        try (var breeding = CropTestData.breeding()) {
            var current = breeding.snapshot();
            var copy = HybridBaseline.replay29();
            var active = current.prepare(JSON.writeValueAsBytes(copy));
            var config = active.config();
            assertEquals(input.required("poolOrder"), JSON.valueToTree(POOLS));
            report.put("note", "历史回放，只在测试快照中关闭二阶及以上新种。");
            report.put("referenceRelease", input.required("release").asString());
            report.put("bundledSha256", current.config().rulesSha256());
            report.put("release", config.release()).put("rulesSha256", config.rulesSha256());
            report.set("poolOrder", JSON.valueToTree(POOLS));

            var rules = (ObjectNode) copy.required("rules");
            rules.put("shareCap", 1);
            var limits = (ObjectNode) rules.required("pools");
            POOLS.forEach(pool -> limits.put(pool, 1));
            var uncapped = active.prepare(JSON.writeValueAsBytes(copy));
            var control = report.putObject("control");
            control.put("note", "仅 beforeCaps 和 mutableTargets 使用未发布副本，易变受益者以去掉双亲易变后对照。");
            control.put("rulesSha256", uncapped.config().rulesSha256());
            control.put("shareCap", uncapped.config().rules().shareCap());
            control.set("pools", JSON.valueToTree(uncapped.config().rules().limits()));
            report.put("shareCap", config.rules().shareCap());
            report.set("pools", JSON.valueToTree(config.rules().limits()));

            var rows = report.putArray("cases29");
            var cases = new HashSet<String>();
            for (var sample : input.required("cases29")) {
                var id = sample.required("id").asString();
                assertTrue(cases.add(id), id);
                var row = rows.addObject();
                row.put("id", id);
                row.set("plants", sample.required("plants"));
                var parents = parents(breeding, sample, "");
                var forecast = breeding.forecast(parents, active);
                sameProbabilities(id, forecast, breeding.forecast(parents.reversed(), active));
                checkOrigins(id, breeding, active, parents, forecast, sample, row);
                if (sample.has("mutableTargets")) {
                    checkMutable(id, breeding, uncapped, parents, sample, row);
                }
                if (id.equals("P6")) {
                    var window = PollenWindow.calculate(CropFieldState.rack(0), parents, 0, breeding, active,
                            new Random(29));
                    double seconds = window.state().pollenDue() / 1000.0;
                    row.put("intervalSeconds", seconds);
                    assertEquals(sample.required("intervalSeconds").asDouble(), seconds, id);
                }
                if (id.equals("P8")) {
                    sameProbabilities(id, forecast, breeding.forecast(parents(breeding, sample, "spring"), active));
                }
                if (id.equals("M4") || id.equals("P9")) {
                    checkDraws(id, breeding, active, parents, row);
                }
            }
            assertEquals(Set.of("P1", "P2", "P3", "P4", "P5", "P6", "P7", "P8", "P9", "M1", "M2", "M3", "M4"),
                    cases);
            assertSame(current, breeding.snapshot());
        }
        Files.createDirectories(REPORT.getParent());
        Files.write(REPORT, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(report));
    }

    /** 同种的不同植株占用不同邻格。对照组只移除指定特性，其余参数保持原样。 */
    private static List<CropParent> parents(CropBreeding breeding, JsonNode sample, String omitted) {
        var parents = new ArrayList<CropParent>();
        for (var plant : sample.required("plants")) {
            var id = plant.required("id").asString();
            var type = breeding.species(Objects.requireNonNull(NamespacedKey.fromString(id)));
            var seed = type.initial();
            var traits = new HashMap<String, Integer>();
            for (var entry : plant.required("traits").properties()) {
                traits.put(entry.getKey(), entry.getValue().asInt());
            }
            traits.remove(omitted);
            var strain = new CropStrain(seed.species(), plant.required("potential").asInt(), seed.baseSeconds(),
                    seed.growth(), seed.yield(), seed.resistance(), traits);
            type.validate(strain);
            parents.add(new CropParent(parents.size(), strain, 0));
        }
        return parents;
    }

    /** 从双亲预测区分新种和回亲，再与整架预测对照。同一物种的各潜力按每检贡献加权。 */
    private static void checkOrigins(String id, CropBreeding breeding, HybridSnapshot active, List<CropParent> parents,
                                     Map<NamespacedKey, CropForecast> forecast, JsonNode sample, ObjectNode row) {
        double sprout = forecast.values().stream().mapToDouble(CropForecast::perCheck).sum();
        row.put("sprout", sprout).put("empty", 1 - sprout);
        assertEquals(sample.required("sprout").asDouble(), sprout, EPSILON, id);
        assertEquals(sample.required("empty").asDouble(), 1 - sprout, EPSILON, id);
        var fresh = new HashMap<NamespacedKey, Double>();
        var retained = new HashMap<NamespacedKey, Double>();
        var levels = new TreeMap<Integer, Double>();
        int count = parents.size() * (parents.size() - 1) / 2;
        var pairs = JSON.createArrayNode();
        for (int i = 0; i < parents.size(); i++) {
            for (int j = i + 1; j < parents.size(); j++) {
                var pair = List.of(parents.get(i), parents.get(j));
                var outcomes = count == 1 ? forecast : breeding.forecast(pair, active);
                var values = new double[3];
                outcomes.forEach((key, result) -> {
                    boolean parent = pair.stream().anyMatch(plant -> plant.strain().species().equals(key));
                    double contribution = result.perCheck() / count;
                    (parent ? retained : fresh).merge(key, contribution, Double::sum);
                    if (!parent) {
                        assertEquals(Map.of(0, 1.0), result.levels(), id);
                        assertEquals(0.0, result.breakthrough(), id);
                    }
                    values[0] += result.perCheck();
                    if (key.equals(CAT_TAIL)) {
                        values[parent ? 2 : 1] = result.perCheck();
                        result.levels().forEach((level, share) ->
                                levels.merge(level, share * contribution, Double::sum));
                    }
                });
                if (count > 1) {
                    checkVector(id, sample.required("pairs").required(pairs.size()), values);
                    pairs.addArray().add(values[0]).add(values[1]).add(values[2]);
                }
            }
        }
        if (count > 1) {
            row.set("pairs", pairs);
            var tail = forecast.get(CAT_TAIL);
            assertEquals(levels.keySet(), tail.levels().keySet(), id);
            levels.forEach((level, weight) ->
                    assertEquals(weight / tail.perCheck(), tail.levels().get(level), EPSILON, id));
            row.set("catTailLevels", JSON.valueToTree(tail.levels()));
        }
        var pools = new double[POOLS.size()];
        fresh.forEach((key, value) -> pools[POOLS.indexOf(active.config().species().get(key).pool())] += value);
        row.set("pools", JSON.valueToTree(pools));
        checkVector(id, sample.required("pools"), pools);
        var keys = new HashSet<>(fresh.keySet());
        keys.addAll(retained.keySet());
        assertEquals(keys, forecast.keySet(), id);
        var results = row.putObject("results");
        for (var key : active.config().species().keySet()) {
            var result = forecast.get(key);
            if (result == null && !sample.required("results").has(key.asString())) {
                continue;
            }
            double mutation = fresh.getOrDefault(key, 0.0);
            double inheritance = retained.getOrDefault(key, 0.0);
            double perCheck = result == null ? 0 : result.perCheck();
            double perSprout = result == null ? 0 : result.chance();
            assertEquals(mutation + inheritance, perCheck, EPSILON, id + " " + key);
            assertEquals(perCheck / sprout, perSprout, EPSILON, id + " " + key);
            results.putObject(key.asString()).put("fresh", mutation).put("retained", inheritance)
                    .put("perCheck", perCheck).put("perSprout", perSprout);
        }
        for (var entry : sample.required("results").properties()) {
            var key = entry.getKey();
            for (var value : entry.getValue().properties()) {
                assertEquals(value.getValue().asDouble(), results.required(key).required(value.getKey()).asDouble(),
                        EPSILON, id + " " + key + " " + value.getKey());
            }
        }
    }

    /** 比较两次限额前预测，剔除回亲余量变化，只保留正向变化的新种。 */
    private static void checkMutable(String id, CropBreeding breeding, HybridSnapshot uncapped,
                                     List<CropParent> parents, JsonNode sample, ObjectNode row) {
        var before = breeding.forecast(parents, uncapped);
        var without = breeding.forecast(parents(breeding, sample, "mutable"), uncapped);
        var targets = new TreeSet<String>();
        var pools = new double[POOLS.size()];
        before.forEach((key, result) -> {
            if (parents.stream().noneMatch(plant -> plant.strain().species().equals(key))) {
                pools[POOLS.indexOf(uncapped.config().species().get(key).pool())] += result.perCheck();
                if (!without.containsKey(key) || result.perCheck() > without.get(key).perCheck() + EPSILON) {
                    targets.add(key.asString());
                }
            }
        });
        var expected = new HashSet<String>();
        sample.required("mutableTargets").forEach(target -> expected.add(target.asString()));
        assertEquals(expected, targets, id);
        row.set("mutableTargets", JSON.valueToTree(targets));
        if (sample.has("beforeCaps")) {
            checkVector(id, sample.required("beforeCaps"), pools);
            row.set("beforeCaps", JSON.valueToTree(pools));
        }
    }

    /** 固定随机序列只找实际出生样例，不用抽样频率代替精确概率。 */
    private static void checkDraws(String id, CropBreeding breeding, HybridSnapshot active,
                                   List<CropParent> parents, ObjectNode row) {
        var random = new Random(29);
        var draws = row.putObject("draws");
        for (int i = 0; i < 4096 && draws.size() < 2; i++) {
            var child = breeding.detect(parents, 1, random, active);
            if (child == null || id.equals("M4") && !child.strain().species().equals(CAT_TAIL)) {
                continue;
            }
            var origin = child.pedigree();
            var key = child.strain().species();
            boolean retained = key.equals(origin.first().strain().species())
                    || key.equals(origin.second().strain().species());
            if (!retained) {
                assertEquals(0, child.strain().potential(), id);
            } else if (id.equals("M4") && origin.baseline().potential() == 0) {
                continue;
            }
            var draw = draws.putObject(retained ? "retained" : "fresh");
            draw.put("id", key.asString()).put("potential", child.strain().potential());
            draw.putArray("slots").add(origin.first().slot()).add(origin.second().slot());
        }
        assertTrue(draws.has("fresh") && draws.has("retained"), id);
    }

    private static void sameProbabilities(String id, Map<NamespacedKey, CropForecast> predictions,
                                          Map<NamespacedKey, CropForecast> other) {
        assertEquals(predictions.keySet(), other.keySet(), id);
        predictions.forEach((key, result) -> {
            assertEquals(result.perCheck(), other.get(key).perCheck(), EPSILON, id);
            assertEquals(result.chance(), other.get(key).chance(), EPSILON, id);
        });
    }

    private static void checkVector(String id, JsonNode expected, double[] values) {
        assertEquals(expected.size(), values.length, id);
        for (int index = 0; index < values.length; index++) {
            assertEquals(expected.required(index).asDouble(), values[index], EPSILON, id + " 第 " + (index + 1) + " 列");
        }
    }
}
