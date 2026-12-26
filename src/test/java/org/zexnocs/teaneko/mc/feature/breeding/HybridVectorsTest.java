package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTraitScope;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridConfig;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridReader;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.HybridSnapshot;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 从真实种袋取亲本。验收表只作独立期望，正向和反向读数全部由当前构建计算。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.9.0
 */
class HybridVectorsTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path INPUT = HybridBaseline.INPUT;
    private static final Path OUTPUT = Path.of("build/reports/hybrid");
    private static final double TOLERANCE = 1e-12;
    private static final Comparator<Row> ORDER = Comparator.comparingDouble(Row::perCheck).reversed()
            .thenComparing(Row::a).thenComparing(Row::b);
    private final NekoCrops crops = new NekoCrops(CropTestData.LABELS);
    private final HybridConfig config = HybridFile.bundled();
    private final boolean historicalTrial = HybridBaseline.PROPOSAL.matches(config) || HybridBaseline.Y01.matches(config);

    @Test
    void allInitialPairsAndReverseRanksMatchAcrossParentOrder() throws IOException {
        var reference = new ArrayList<Row>();
        int column = historicalTrial ? 7 : 5;
        var lines = Files.readAllLines(INPUT.resolve("initial-pairs.csv"));
        assertEquals(176, lines.size());
        for (String line : lines.subList(1, lines.size())) {
            var row = line.split(",");
            reference.add(new Row(row[0], row[1], row[2], Double.parseDouble(row[column]),
                    Double.parseDouble(row[column + 1])));
        }
        try (var breeding = new CropBreeding(List.of(crops))) {
            assertTrue(breeding.snapshot().portable());
            var ids = breeding.seedKeys();
            assertEquals(config.species().keySet(), ids);
            var current = pairs(breeding, breeding.snapshot(), ids);
            write(config.channel(), breeding.snapshot(), current);
            assertEquals((long) ids.size() * (ids.size() + 1) / 2, current.stream().map(Row::parents).distinct().count());
            assertEquals(ids.size(), current.stream().filter(row -> row.a.equals(row.b) && !row.mutation()).count());
            verifyRecommendations(breeding.snapshot(), current, ids);
            if (HybridBaseline.Y01.matches(config)) {
                expansion(breeding, current, reference);
            }
            if (config.rules().diversity() || HybridBaseline.CROPS_29.matches(config)) {
                var legacy = current;
                if (config.rules().diversity()) {
                    var historicalIds = HybridReader.parse(JSON.writeValueAsBytes(HybridBaseline.legacy29()))
                            .species().keySet();
                    var rules = JSON.writeValueAsBytes(HybridBaseline.legacyForCurrentBindings());
                    var snapshot = breeding.snapshot().prepare(rules);
                    legacy = pairs(breeding, snapshot, historicalIds);
                    verifyRecommendations(snapshot, legacy, historicalIds);
                }
                assertEquals(435, legacy.stream().map(Row::parents).distinct().count());
                assertEquals(962, legacy.size());
                assertEquals(121, legacy.stream().filter(Row::mutation).count());
                assertEquals(119, legacy.stream().filter(Row::mutation).map(Row::parents).distinct().count());
                // 相对 r2 核对未屏蔽新作物的真实旧亲本结果，保留路线与降低概率分别计数。
                var old = legacy.stream().filter(row -> HybridBaseline.ids().contains(NamespacedKey.fromString(row.a))
                        && HybridBaseline.ids().contains(NamespacedKey.fromString(row.b)) && row.mutation()).toList();
                assertEquals(31, old.size());
                int reduced = 0;
                for (var route : old) {
                    var prior = reference.stream().filter(row -> row.parents().equals(route.parents())
                            && row.id.equals(route.id)).findFirst().orElseThrow();
                    assertTrue(route.perCheck <= prior.perCheck + TOLERANCE);
                    if (prior.perCheck - route.perCheck > TOLERANCE) {
                        reduced++;
                    }
                }
                assertEquals(22, reduced);
            }

            // 历史表只比较表内的十二种。当前全部物种及其新增竞争已经独立验证和输出。
            HybridBaseline.select(breeding, !historicalTrial);
            var actual = pairs(breeding, breeding.snapshot(), HybridBaseline.ids());
            assertEquals(78, actual.stream().map(Row::parents).distinct().count());
            assertEquals(175, actual.size());
            assertEquals(31, actual.stream().filter(Row::mutation).count());
            assertEquals(30, actual.stream().filter(Row::mutation).map(Row::parents).distinct().count());
            assertEquals(12, actual.stream().filter(row -> row.a.equals(row.b)).count());
            var compare = Comparator.comparing(Row::a).thenComparing(Row::b).thenComparing(Row::id);
            actual.sort(compare);
            reference.sort(compare);
            for (int i = 0; i < reference.size(); i++) {
                var expected = reference.get(i);
                var value = actual.get(i);
                assertEquals(0, compare.compare(expected, value), expected.toString());
                assertEquals(expected.chance, value.chance, TOLERANCE, expected.toString());
                assertEquals(expected.perCheck, value.perCheck, TOLERANCE, expected.toString());
            }
            for (var id : HybridBaseline.ids()) {
                assertEquals(ranks(reference, id.toString()), ranks(actual, id.toString()), id.toString());
            }
        }
    }

    /** 从每检原值重排正查结果，逐一对照图鉴的全部反查项，包括空结果和相同概率的顺序。 */
    private static void verifyRecommendations(HybridSnapshot snapshot, List<Row> rows, Set<NamespacedKey> parents) {
        for (var id : snapshot.config().species().keySet()) {
            var groups = ranks(rows, id.toString());
            var routes = rows.stream().filter(row -> row.mutation() && row.id.equals(id.toString()))
                    .sorted(ORDER).map(row -> new HybridSnapshot.Recommendation(
                            NamespacedKey.fromString(row.a), NamespacedKey.fromString(row.b), row.perCheck)).toList();
            assertEquals(routes.size(), groups.stream().mapToLong(List::size).sum());
            // 关闭高阶新种不影响其供粉资格，历史对照须同时限定反查中的两株亲本。
            var recommendations = snapshot.recommendations(id).stream()
                    .filter(route -> parents.contains(route.first()) && parents.contains(route.second())).toList();
            assertEquals(routes, recommendations, id.toString());
        }
    }

    /** 对每一个无序对用两种格序调用正式预览，不以表中列出的结果限定候选。 */
    private static List<Row> pairs(CropBreeding breeding, HybridSnapshot snapshot, Set<NamespacedKey> parentsToCheck) {
        var ids = parentsToCheck.stream().sorted(Comparator.comparing(NamespacedKey::toString)).toList();
        var rows = new ArrayList<Row>();
        for (int i = 0; i < ids.size(); i++) {
            var a = ids.get(i);
            for (var b : ids.subList(i, ids.size())) {
                var parents = List.of(new CropParent(0, breeding.species(a).initial(), 0),
                        new CropParent(8, breeding.species(b).initial(), 0));
                var odds = breeding.forecast(parents, snapshot);
                assertEquals(odds, breeding.forecast(parents.reversed(), snapshot));
                double total = 0;
                double chance = 0;
                for (var entry : odds.entrySet()) {
                    var value = entry.getValue();
                    assertTrue(value.perCheck() > 0 && value.chance() > 0);
                    total += value.perCheck();
                    chance += value.chance();
                    rows.add(new Row(a.toString(), b.toString(), entry.getKey().toString(),
                            value.perCheck(), value.chance()));
                }
                assertEquals(0.5, 1 - total, TOLERANCE);
                assertEquals(1, chance, TOLERANCE);
            }
        }
        return rows;
    }

    /** 不使用格式化百分比或容差做并列判定。空列表表示没有新育出路线。 */
    private static List<List<List<String>>> ranks(List<Row> rows, String id) {
        var groups = new TreeMap<Double, List<List<String>>>(Comparator.reverseOrder());
        rows.stream().filter(row -> row.id.equals(id) && row.mutation()).sorted(ORDER).forEach(row ->
                groups.computeIfAbsent(row.perCheck, ignored -> new ArrayList<>()).add(row.parents()));
        return List.copyOf(groups.values());
    }

    /** 输出仅供本次 Java 与独立计算器复核，不会打入插件、资源包或网页。 */
    private static void write(String name, HybridSnapshot snapshot, List<Row> outcomes) throws IOException {
        var rules = snapshot.config();
        var ranking = new TreeMap<String, List<List<List<String>>>>();
        rules.species().keySet().forEach(id -> ranking.put(id.toString(), ranks(outcomes, id.toString())));
        // 潜力、亲和、少粉、繁花依次展开。跨端也核对非零潜力，避免分段条件在公式末位分叉。
        var rates = new ArrayList<Double>();
        for (int potential = 0; potential <= CropStrain.Cultivation.MAX; potential++) {
            for (int mask = 0; mask < (snapshot.maxAffinity() + 1) * 4; mask++) {
                var rate = snapshot.sprout(potential, mask >>> 2, (mask & 2) != 0, (mask & 1) != 0);
                assertEquals(rules.rules().formula().sprout(potential, mask >>> 2, (mask & 2) != 0, (mask & 1) != 0), rate);
                rates.add(rate);
            }
        }
        var result = new TreeMap<>(Map.of("release", rules.release(), "channel", rules.channel(),
                "rulesSha256", rules.rulesSha256(), "algorithm", rules.rules().formula().algorithm(),
                "outcomes", outcomes, "reverseRanks", ranking, "rates", rates));
        Files.createDirectories(OUTPUT);
        Files.write(OUTPUT.resolve(name + ".json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(result));
    }

    /** 三次试验各从刚打包的 Y01 出发，仅替换指定列。 */
    private static void expansion(CropBreeding breeding, List<Row> initial, List<Row> reference) throws IOException {
        var expansion = JSON.readTree(Files.readAllBytes(INPUT.resolve("cases.json"))).get("expansion");
        var id = expansion.get("id").asString();
        assertEquals(13, breeding.seedKeys().size());
        assertEquals(91, initial.stream().map(Row::parents).distinct().count());
        var source = Files.readAllBytes(Path.of("src/main/resources", HybridConfig.RESOURCE));
        var baseline = breeding.snapshot();
        for (var example : expansion.get("sets")) {
            String label = example.get("case").asString();
            var snapshot = baseline;
            if (!label.equals("Y01")) {
                var root = JSON.readTree(source);
                var key = label.equals("Y02") ? "target" : "pollen";
                for (var row : root.get("species")) {
                    if (row.get("id").asString().equals(id)) {
                        var values = ((ObjectNode) row).putObject(key);
                        for (int i = 0; i < 4; i++) {
                            int amount = example.get(key).get(i).asInt();
                            if (amount > 0) {
                                values.put(expansion.get("order").get(i).asString(), amount);
                            }
                        }
                    }
                }
                var bytes = JSON.writeValueAsBytes(root);
                snapshot = baseline.prepare(bytes);
                Files.write(OUTPUT.resolve(label + "-rules.json"), bytes);
            }
            var actual = snapshot == baseline ? initial : pairs(breeding, snapshot, breeding.seedKeys());
            write(label, snapshot, actual);
            var changes = actual.stream().filter(r -> !r.a.equals(id) && !r.b.equals(id))
                    .filter(r -> reference.stream().noneMatch(old -> old.parents().equals(r.parents())
                            && old.id.equals(r.id) && Math.abs(old.perCheck - r.perCheck) <= TOLERANCE))
                    .map(Row::parents).distinct().count();
            assertEquals(example.get("changedOldPairs").asInt(), changes, label);
            for (var entry : example.get("reverse").properties()) {
                String key = entry.getKey();
                var expected = entry.getValue();
                var reverse = actual.stream().filter(row -> row.id.equals(key) && row.mutation()).sorted(ORDER).toList();
                assertEquals(expected.get("count").asInt(), reverse.size(), label);
                assertEquals(expected.get("peak").asDouble(), reverse.getFirst().perCheck, TOLERANCE, label);
                assertEquals(expected.get("best"), JSON.valueToTree(ranks(actual, key).getFirst()), label);
            }
            for (var probe : example.get("probes")) {
                var pair = List.of(probe.get("parents").get(0).asString(), probe.get("parents").get(1).asString())
                        .stream().sorted().toList();
                var matches = actual.stream().filter(r -> r.parents().equals(pair)).toList();
                assertEquals(probe.get("new").size() + probe.get("parent").size(), matches.size(), label);
                for (var row : matches) {
                    var value = probe.get(row.mutation() ? "new" : "parent").get(row.id);
                    assertNotNull(value, label + row);
                    assertEquals(value.asDouble(), row.perCheck, TOLERANCE, label + row);
                }
            }
        }
    }

    @TestFactory
    List<DynamicTest> fieldCasesCompareEachOriginBeforeCombiningSpecies() throws IOException {
        var cases = JSON.readTree(Files.readAllBytes(INPUT.resolve("cases.json"))).get("field");
        var tests = new ArrayList<DynamicTest>();
        assertEquals(24, cases.size());
        for (var sample : cases) {
            tests.add(DynamicTest.dynamicTest(sample.get("case").asString() + " " + sample.get("note").asString(),
                    () -> field(sample)));
        }
        return tests;
    }

    /** 分解每对，分别核对回交与新育出，同名结果最后合并再与整批预览比较。 */
    private void field(JsonNode sample) {
        List<ICropFamily> families = sample.has("disabled") ? List.of(crops, new Disabled()) : List.of(crops);
        try (var breeding = new CropBreeding(families)) {
            HybridBaseline.select(breeding, !historicalTrial);
            var parents = new ArrayList<CropParent>();
            for (var entry : sample.get("parents")) {
                var id = NamespacedKey.fromString(entry.get("id").asString());
                var seed = breeding.species(id).initial();
                var traits = new HashMap<String, Integer>();
                entry.get("traits").properties().forEach(e -> traits.put(e.getKey(), e.getValue().asInt()));
                var strain = new CropStrain(id, entry.get("potential").asInt(), seed.baseSeconds(),
                        seed.growth(), seed.yield(), seed.resistance(), traits);
                int i = parents.size();
                parents.add(new CropParent(i < 4 ? i : i + 1, strain, 0));
            }
            if (sample.has("disabled")) {
                var original = parents.getFirst().strain();
                var effective = breeding.species(original.species()).traits().effective(original);
                assertEquals(1, original.level("locked"));
                assertEquals(0, effective.level("locked"));
                assertEquals(1, effective.level("bloom"));
            }
            var expected = sample.get(historicalTrial ? "candidate" : "r2");
            int pairs = parents.size() * (parents.size() - 1) / 2;
            var mutations = new TreeMap<String, Double>();
            var returns = new TreeMap<String, Double>();
            for (int i = 0; i < parents.size(); i++) {
                for (int j = i + 1; j < parents.size(); j++) {
                    var a = parents.get(i);
                    var b = parents.get(j);
                    var odds = breeding.forecast(List.of(a, b));
                    odds.forEach((id, result) -> {
                        var target = id.equals(a.strain().species()) || id.equals(b.strain().species())
                                ? returns : mutations;
                        target.merge(id.toString(), result.perCheck() / pairs, Double::sum);
                    });
                }
            }
            compare(expected.get("new"), mutations);
            compare(expected.get("parent"), returns);
            var merged = new TreeMap<>(returns);
            mutations.forEach((id, chance) -> merged.merge(id, chance, Double::sum));
            double empty = expected.get("empty").asDouble();
            var actual = breeding.forecast(parents);
            assertEquals(merged.size(), actual.size());
            actual.forEach((key, odds) -> {
                double weight = merged.get(key.toString());
                assertEquals(weight, odds.perCheck(), TOLERANCE);
                assertEquals(weight / (1 - empty), odds.chance(), TOLERANCE);
            });
            double sum = actual.values().stream().mapToDouble(value -> value.perCheck()).sum();
            assertEquals(empty, 1 - sum, TOLERANCE);
        }
    }

    private static void compare(JsonNode expected, Map<String, Double> actual) {
        assertEquals(expected.size(), actual.size(), actual.toString());
        for (var entry : expected.properties()) {
            assertTrue(actual.containsKey(entry.getKey()), actual.toString());
            assertEquals(entry.getValue().asDouble(), actual.get(entry.getKey()), TOLERANCE, entry.getKey());
        }
    }

    /**
     * 独立记录每种物种的未格式化读数，禁止用参考值构造实际输出。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Row(String a, String b, String id, double perCheck, double chance) {
        List<String> parents() {
            return List.of(a, b);
        }

        boolean mutation() {
            return !a.equals(id) && !b.equals(id);
        }
    }

    /**
     * 只停用样例小麦的锁变，保留其可读品系。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @CropTraitScope(trait = "locked", exclude = "teaneko:wheat_seedling")
    private static final class Disabled implements ICropFamily {
        @Override
        public List<CropSpecies> species() {
            return List.of();
        }
    }
}
