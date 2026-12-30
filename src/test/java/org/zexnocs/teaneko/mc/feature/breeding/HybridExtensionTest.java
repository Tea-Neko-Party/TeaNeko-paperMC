package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropLineage;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridReader;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropForecast;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 按扩种验收表核对逐对突变与整架预览，模拟种仅在对应样例中通过作物族接入。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.13.0
 * @version MC-1.13.0
 */
class HybridExtensionTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final double TOLERANCE = 1e-14;

    /** 正式目录共用一次装配，同权副本和模拟扩种各自隔离。 */
    @Test
    void extensionCasesMatchFieldForecasts() throws IOException {
        var path = Path.of("docs/schema/crop-diversity/extension-cases.json");
        var data = JSON.readTree(Files.readAllBytes(path));
        var published = HybridReader.parse(HybridBaseline.diversity35());
        assertEquals(data.required("basisSha256").asString(), published.rulesSha256());
        var crops = new NekoCrops(CropTestData.LABELS);
        var template = crops.species().getFirst();
        try (var baseline = new CropBreeding(List.of(crops))) {
            var config = baseline.snapshot().config();
            assertEquals(published.species(), config.species());
            assertEquals(JSON.valueToTree(config.rules().reference()), data.required("reference"));
            assertEquals(25, data.required("cases").size());
            for (var sample : data.required("cases")) {
                int additions = sample.required("catalog").asInt() - config.species().size();
                if (additions == 0 && !sample.has("duplicateTarget")) {
                    verify(baseline, sample);
                    continue;
                }
                var extra = new Fixtures(new ArrayList<>(), new HashMap<>());
                for (int i = 0; i < additions; i++) {
                    var row = data.required("fixtureOnly").required(i);
                    int tier = row.required("tier").asInt();
                    double base = row.has("base") ? row.get("base").asDouble() : config.rules().formula().base(tier);
                    var line = Map.of("target", row.required("target"), "pollen", row.required("pollen"));
                    extra.add(template, row.required("id").asString(), tier, base,
                            JSON.convertValue(line, CropLineage.class));
                }
                if (sample.has("duplicateTarget")) {
                    var id = NamespacedKey.fromString(sample.get("duplicateTarget").asString());
                    var target = config.species().get(id);
                    var line = Map.of("target", target.target(), "pollen", target.pollen());
                    extra.add(template, "fixture:copy", target.tier(), target.base(),
                            JSON.convertValue(line, CropLineage.class));
                }
                try (var extended = new CropBreeding(List.of(crops, extra))) {
                    verify(extended, sample);
                }
            }
        }
    }

    /** 去掉易变时保留其余特性与潜力。整架读数由预览独立提供，包括兼有回亲和突变的物种。 */
    private static void verify(CropBreeding breeding, JsonNode sample) {
        var label = sample.required("id").asString();
        var plants = new ArrayList<CropParent>();
        var ordinary = new ArrayList<CropParent>();
        for (var plant : sample.required("plants")) {
            var id = NamespacedKey.fromString(plant.required("id").asString());
            var seed = breeding.species(id).initial();
            var traits = new HashMap<String, Integer>();
            plant.required("traits").properties().forEach(e -> traits.put(e.getKey(), e.getValue().asInt()));
            var strain = new CropStrain(id, plant.required("potential").asInt(), seed.baseSeconds(),
                    seed.growth(), seed.yield(), seed.resistance(), traits);
            int slot = plants.size();
            plants.add(new CropParent(slot, strain, 0));
            traits.remove("mutable");
            var plain = strain.components().with(CropStrain.TRAITS, new CropStrain.Traits(traits));
            ordinary.add(new CropParent(slot, new CropStrain(id, plain), 0));
        }
        var forecast = breeding.forecast(plants);
        var fresh = mutations(breeding, plants);
        var plain = mutations(breeding, ordinary);
        double sprout = forecast.values().stream().mapToDouble(CropForecast::perCheck).sum();
        assertEquals(sample.required("sprout").asDouble(), sprout, TOLERANCE, label);
        assertEquals(sample.required("empty").asDouble(), 1 - sprout, TOLERANCE, label);
        double retained = sprout - fresh.values().stream().mapToDouble(Double::doubleValue).sum();
        assertEquals(sample.required("retained").asDouble(), retained, TOLERANCE, label);
        if (label.equals("P1")) {
            // 同一张签位于普通新种区间外、易变后的区间内。实抽必须与面板在同一边界切换。
            double before = plain.values().stream().mapToDouble(Double::doubleValue).sum();
            double ticket = (before + sprout - retained) / (2 * sprout);
            var random = mock(RandomGenerator.class);
            for (var pair : List.of(ordinary, plants)) {
                when(random.nextDouble()).thenReturn(0.0, ticket, 0.9);
                var child = breeding.detect(pair, 1, random).strain().species();
                assertEquals(pair == plants, fresh.containsKey(child));
            }
        }
        var pools = new HashMap<String, Double>();
        var species = breeding.snapshot().config().species();
        fresh.forEach((id, value) -> {
            var row = species.get(id);
            var pool = row != null ? row.pool() : breeding.species(id).tier() == 1 ? "first" : "upper";
            pools.merge(pool, value, Double::sum);
        });
        sample.required("pools").properties().forEach(entry -> assertEquals(entry.getValue().asDouble(),
                pools.getOrDefault(entry.getKey(), 0.0), TOLERANCE, label + " " + entry.getKey()));
        for (var entry : sample.required("selected").properties()) {
            var id = NamespacedKey.fromString(entry.getKey());
            var expected = entry.getValue();
            var actual = forecast.get(id);
            var target = label + " → " + id;
            double total = actual == null ? 0 : actual.perCheck();
            double mutation = fresh.getOrDefault(id, 0.0);
            assertEquals(expected.required("ordinaryFresh").asDouble(), plain.getOrDefault(id, 0.0), TOLERANCE, target);
            assertEquals(expected.required("fresh").asDouble(), mutation, TOLERANCE, target);
            assertEquals(expected.required("returned").asDouble(), total - mutation, TOLERANCE, target);
            assertEquals(expected.required("perCheck").asDouble(), total, TOLERANCE, target);
            assertEquals(expected.required("perSprout").asDouble(), actual == null ? 0 : actual.chance(),
                    TOLERANCE, target);
        }
    }

    /** 只有相对于当次入选的两株亲本才可区分突变与回亲，同种不同位置仍分别计数。 */
    private static Map<NamespacedKey, Double> mutations(CropBreeding breeding, List<CropParent> plants) {
        var fresh = new HashMap<NamespacedKey, Double>();
        int pairs = plants.size() * (plants.size() - 1) / 2;
        for (int i = 0; i < plants.size(); i++) {
            var a = plants.get(i);
            for (int j = i + 1; j < plants.size(); j++) {
                var b = plants.get(j);
                breeding.forecast(List.of(a, b)).forEach((id, odds) -> {
                    if (!id.equals(a.strain().species()) && !id.equals(b.strain().species())) {
                        fresh.merge(id, odds.perCheck() / pairs, Double::sum);
                    }
                });
            }
        }
        return fresh;
    }

    /**
     * 模拟种借用已有实物模板，供需、阶位和基础率由验收输入指定。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    private record Fixtures(List<CropSpecies> species, Map<NamespacedKey, CropLineage> lineages)
            implements ICropFamily {
        void add(CropSpecies template, String id, int tier, double base, CropLineage lineage) {
            var seed = new CropStrain(NamespacedKey.fromString(id), template.initial().components());
            species.add(new CropSpecies(seed, id, id, tier, template.difficulty(), null, template.product(),
                    template.form(), null, template.pollenSeconds(), template.bonusSeedPercent(), List.of(), base));
            lineages.put(seed.species(), lineage);
        }
    }
}
