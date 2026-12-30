package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridConfig;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropForecast;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.HybridSnapshot;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 用定稿表逐对核对成熟起始亲本。报告只写田间预览和图鉴反查所得的每检原值。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.9.0
 * @version MC-1.13.0
 */
class HybridDiversityVectorsTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path TABLES = Path.of("docs/schema/crop-diversity");
    private static final Path REPORT = Path.of("build/reports/hybrid/diversity-35.json");
    private static final double CSV_TOLERANCE = 5.1e-13;

    /** 正式快照覆盖所有同种和异种亲本，逐项核对返亲、三池总量和每个新种的原值。 */
    @Test
    void maturePairsAndReverseLeadersMatchTheWoodTables() throws IOException {
        var report = JSON.createObjectNode();
        var rows = report.putArray("rows");
        var lines = Files.readAllLines(TABLES.resolve("wood-35.csv"));
        var columns = List.of(lines.getFirst().split(","));
        try (var breeding = CropTestData.breeding()) {
            var snapshot = breeding.snapshot();
            var species = snapshot.config().species();
            assertEquals(35, breeding.seedKeys().size());
            var targets = new LinkedHashMap<NamespacedKey, Integer>();
            for (var type : species.values()) {
                if (type.tier() > 0 && type.binding().firstRecipe() == null) {
                    int column = columns.indexOf(type.id().asString());
                    assertTrue(column >= 8, type.id().asString());
                    targets.put(type.id(), column);
                } else {
                    assertTrue(snapshot.recommendations(type.id()).isEmpty(), type.id().asString());
                }
            }
            assertEquals(16, targets.size());
            var seen = new HashSet<Set<NamespacedKey>>();
            int increases = 0;
            int routes = 0;
            int positive = 0;
            for (var line : lines.subList(1, lines.size())) {
                var cells = line.split(",", -1);
                var a = NamespacedKey.fromString(cells[0]);
                var b = NamespacedKey.fromString(cells[1]);
                var parents = new LinkedHashSet<>(List.of(a, b));
                var label = cells[0] + " × " + cells[1];
                assertTrue(seen.add(parents), label);
                var first = breeding.species(a).initial();
                var second = new CropParent(8, breeding.species(b).initial(), 0);
                var odds = breeding.forecast(List.of(new CropParent(0, first, 0), second), snapshot);
                var row = rows.addObject();
                row.putArray("parents").add(a.asString()).add(b.asString());
                var back = row.putObject("returns");
                for (var id : parents) {
                    double chance = odds.get(id).perCheck();
                    assertEquals(Double.parseDouble(cells[id.equals(a) ? 3 : 4]), chance, CSV_TOLERANCE, label);
                    back.put(id.asString(), chance);
                }
                var enhanced = withMutable(breeding, snapshot, first, second);
                var mutations = row.putObject("new");
                var maximum = row.putObject("enhanced");
                double mutableTotal = 0;
                var pools = new HashMap<String, Double>();
                int count = 0;
                double total = 0;
                for (var entry : targets.entrySet()) {
                    var child = entry.getKey();
                    var result = odds.get(child);
                    double value = result == null || parents.contains(child) ? 0 : result.perCheck();
                    double expected = Double.parseDouble(cells[entry.getValue()]);
                    assertEquals(expected, value, expected == 0 ? 0 : CSV_TOLERANCE, label + " → " + child);
                    mutations.put(child.asString(), value);
                    if (value > 0) {
                        double actual = enhanced.get(child).perCheck();
                        assertTrue(actual >= value && actual <= Math.nextUp(value * 1.3), label + " → " + child);
                        if (actual > value) {
                            increases++;
                        }
                        maximum.put(child.asString(), actual);
                        mutableTotal += actual;
                        count++;
                        total += value;
                        pools.merge(species.get(child).pool(), value, Double::sum);
                    }
                }
                assertEquals(odds.size(), count + parents.size(), label);
                routes += count;
                positive += odds.size();
                double none = 1 - odds.values().stream().mapToDouble(value -> value.perCheck()).sum();
                double ordinary = pools.getOrDefault("first", 0.0);
                assertEquals(Double.parseDouble(cells[2]), none, CSV_TOLERANCE, label);
                assertEquals(Double.parseDouble(cells[5]), pools.getOrDefault("intro", 0.0), CSV_TOLERANCE, label);
                assertEquals(Double.parseDouble(cells[6]), ordinary, CSV_TOLERANCE, label);
                assertEquals(Double.parseDouble(cells[7]), pools.getOrDefault("upper", 0.0), CSV_TOLERANCE, label);
                row.put("none", none).put("total", total).put("ordinary", ordinary)
                        .put("mutable3", mutableTotal).put("count", count);
            }
            assertEquals(630, seen.size());
            assertEquals(35, seen.stream().filter(pair -> pair.size() == 1).count());
            assertEquals(6810, routes);
            assertEquals(6805, increases);
            assertEquals(8035, positive);
            verifyWoodBestRoutes(snapshot, targets.keySet(), report.putObject("reverse"));
        }
        Files.createDirectories(REPORT.getParent());
        Files.write(REPORT, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(report));
    }

    /** 分别检验不限阶和两株均低于目标阶位的最佳路线，按原值取全并列项。 */
    private static void verifyWoodBestRoutes(HybridSnapshot snapshot, Set<NamespacedKey> targets,
                                             ObjectNode reverse) throws IOException {
        var lines = Files.readAllLines(TABLES.resolve("wood-35-best.csv"));
        var expected = lines.stream().skip(1).map(line -> line.split(",", -1))
                .collect(Collectors.groupingBy(row -> NamespacedKey.fromString(row[0])));
        assertEquals(targets, expected.keySet());
        var species = snapshot.config().species();
        for (var child : targets) {
            var rows = expected.get(child);
            int tier = species.get(child).tier();
            assertEquals(Integer.parseInt(rows.getFirst()[1]), tier);
            var all = snapshot.recommendations(child);
            for (boolean lower : List.of(false, true)) {
                var ranking = lower ? all.stream().filter(route -> species.get(route.first()).tier() < tier
                        && species.get(route.second()).tier() < tier).toList() : all;
                int offset = lower ? 9 : 4;
                assertEquals(Integer.parseInt(rows.getFirst()[lower ? 3 : 2]), ranking.size(), child.asString());
                double best = ranking.getFirst().perCheck();
                var pairs = ranking.stream().takeWhile(route -> route.perCheck() == best)
                        .map(route -> List.of(route.first().asString(), route.second().asString())).toList();
                assertEquals(rows.size(), pairs.size(), child.asString());
                for (var row : rows) {
                    var pair = Stream.of(row[offset], row[offset + 1]).sorted().toList();
                    assertTrue(pairs.contains(pair), child.asString());
                    assertEquals(Double.parseDouble(row[offset + 2]), best, CSV_TOLERANCE, child.asString());
                }
                if (!lower) {
                    var result = reverse.putObject(child.asString());
                    result.put("count", ranking.size()).put("best", best);
                    result.set("pairs", JSON.valueToTree(pairs));
                }
            }
        }
    }

    /** 只给第一株附加易变三级，同一入口分别核对旧表合计与新版逐目标增益。 */
    private static Map<NamespacedKey, CropForecast> withMutable(CropBreeding breeding, HybridSnapshot snapshot,
                                                               CropStrain first, CropParent second) {
        var mutable = new CropStrain(first.species(), first.components().with(CropStrain.TRAITS,
                new CropStrain.Traits(Map.of("mutable", 3))));
        return breeding.forecast(List.of(new CropParent(0, mutable, 0), second), snapshot);
    }

    /** 二十九种回放只检查当期亲本的结果，不写出正式报告。 */
    @Test
    void replayMatchesTheAdoptedTableForTheOriginalParents() throws IOException {
        var lines = Files.readAllLines(TABLES.resolve("adopted-29.csv"));
        var columns = List.of(lines.getFirst().split(","));
        try (var breeding = CropTestData.breeding()) {
            var snapshot = breeding.snapshot().prepare(JSON.writeValueAsBytes(HybridBaseline.replay29()));
            var config = snapshot.config();
            assertTrue(config.rules().diversity());
            var ids = new HashMap<String, NamespacedKey>();
            var targets = new LinkedHashMap<NamespacedKey, Integer>();
            var pollen = new HashMap<NamespacedKey, Set<String>>();
            var demand = new HashMap<NamespacedKey, Set<String>>();
            for (var species : config.species().values()) {
                if (species.tier() > 1) {
                    continue;
                }
                var id = species.id();
                var name = config.labels().get(id);
                assertNull(ids.put(name, id));
                pollen.put(id, support(config, species.pollen()));
                if (species.tier() > 0 && species.binding().firstRecipe() == null) {
                    targets.put(id, columns.indexOf(name + "新种"));
                    demand.put(id, support(config, species.target()));
                } else {
                    assertTrue(snapshot.recommendations(id).isEmpty(), name);
                }
            }
            assertEquals(29, ids.size());
            assertEquals(10, targets.size());
            var seen = new HashSet<Set<NamespacedKey>>();
            var peaks = new HashMap<NamespacedKey, Set<List<String>>>();
            int routes = 0;
            int zeroPairs = 0;
            int zeroRoutes = 0;
            double none = 1 - snapshot.sprout(0, 0, false, false);
            for (String line : lines.subList(1, lines.size())) {
                var cells = line.split(",", -1);
                var a = ids.get(cells[0]);
                var b = ids.get(cells[1]);
                var parents = new LinkedHashSet<>(List.of(a, b));
                var label = cells[0] + " × " + cells[1];
                assertTrue(seen.add(parents), label);
                var first = breeding.species(a).initial();
                var second = new CropParent(8, breeding.species(b).initial(), 0);
                var odds = breeding.forecast(List.of(new CropParent(0, first, 0), second), snapshot);
                for (var id : parents) {
                    double chance = odds.get(id).perCheck();
                    assertEquals(percent(cells[id.equals(a) ? 3 : 4]), chance, CSV_TOLERANCE, label);
                }

                double total = 0;
                double ordinary = 0;
                int zeros = 0;
                for (var column : targets.entrySet()) {
                    var child = column.getKey();
                    double value = parents.contains(child) ? 0 : odds.get(child).perCheck();
                    double expected = percent(cells[column.getValue()]);
                    assertEquals(expected, value, CSV_TOLERANCE, label + " → " + child);
                    if (parents.contains(child)) {
                        continue;
                    }
                    assertTrue(value > 0, label);
                    total += value;
                    if (!child.equals(NekoCrops.CAT_TAIL)) {
                        ordinary += value;
                    }
                    if (Collections.disjoint(pollen.get(a), demand.get(child))
                            && Collections.disjoint(pollen.get(b), demand.get(child))) {
                        zeros++;
                    }
                    if (expected == (child.equals(NekoCrops.CAT_TAIL) ? 0.1 : 0.03275)) {
                        peaks.computeIfAbsent(child, ignored -> new HashSet<>())
                                .add(Stream.of(a.asString(), b.asString()).sorted().toList());
                    }
                }
                if (zeros > 0) {
                    zeroPairs++;
                    zeroRoutes += zeros;
                }
                int count = odds.size() - parents.size();
                routes += count;
                double mutable3 = withMutable(breeding, snapshot, first, second).entrySet().stream()
                        .filter(entry -> !parents.contains(entry.getKey()))
                        .mapToDouble(entry -> entry.getValue().perCheck()).sum();
                assertEquals(percent(cells[2]), none, CSV_TOLERANCE, label);
                assertEquals(percent(cells[5]), total, CSV_TOLERANCE, label);
                assertEquals(percent(cells[6]), ordinary, CSV_TOLERANCE, label);
                assertEquals(Integer.parseInt(cells[17]), count, label);
                assertEquals(percent(cells[21]), mutable3, CSV_TOLERANCE, label);
            }
            assertEquals(435, seen.size());
            assertEquals(4060, routes);
            assertEquals(36, zeroPairs);
            assertEquals(39, zeroRoutes);

            verifyHistoricalBestRoutes(snapshot, peaks, Set.copyOf(ids.values()));
        }
    }

    /** 反查按未取整的每检概率取出全部并列第一，再与定稿表给出的最佳亲本逐项核对。 */
    private static void verifyHistoricalBestRoutes(HybridSnapshot snapshot,
                                                   Map<NamespacedKey, Set<List<String>>> peaks,
                                                   Set<NamespacedKey> parents) {
        assertEquals(10, peaks.size());
        for (var child : peaks.keySet()) {
            var ranking = snapshot.recommendations(child).stream()
                    .filter(r -> parents.contains(r.first()) && parents.contains(r.second())).toList();
            assertEquals(406, ranking.size(), child.asString());
            double best = ranking.getFirst().perCheck();
            var pairs = ranking.stream().takeWhile(route -> route.perCheck() == best)
                    .map(route -> List.of(route.first().asString(), route.second().asString())).toList();
            assertEquals(child.equals(NekoCrops.CAT_TAIL) ? 0.1 : 0.03275, best, CSV_TOLERANCE);
            assertEquals(peaks.get(child).size(), pairs.size(), child.asString());
            assertEquals(peaks.get(child), Set.copyOf(pairs), child.asString());
        }
    }

    /** 只检查一次展开后哪些成分非零，独立识别完全没有交集的供需。 */
    private static Set<String> support(HybridConfig config, Map<String, Integer> source) {
        var components = new HashSet<String>();
        source.forEach((key, amount) -> {
            if (amount > 0) {
                var row = config.rules().expansion().getOrDefault(key, Map.of(key, 100));
                row.forEach((id, weight) -> {
                    if (weight > 0) {
                        components.add(id);
                    }
                });
            }
        });
        return components;
    }

    private static double percent(String value) {
        return new BigDecimal(value.substring(0, value.length() - 1)).movePointLeft(2).doubleValue();
    }
}
