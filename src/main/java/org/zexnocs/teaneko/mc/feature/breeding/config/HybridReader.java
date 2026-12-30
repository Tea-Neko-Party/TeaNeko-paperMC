package org.zexnocs.teaneko.mc.feature.breeding.config;

import org.bukkit.NamespacedKey;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 一次读取的规则装配。按原字节计算摘要，在进入运行期之前校验关联、血统及实物声明。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
public final class HybridReader {
    private static final List<String> COMPONENTS = List.of("GRAIN", "FLUFF", "RED", "PULP",
            "TIDE", "NECTAR", "SPORE", "GLOW", "SHADE", "WOOD");
    private static final List<String> ORIGINAL_COMPONENTS = COMPONENTS.subList(0, 4);
    private static final List<String> NINE_COMPONENTS = COMPONENTS.subList(0, 9);

    private HybridReader() {
    }

    /**
     * @param bytes 从单次读取获得的原始字节，摘要不经过 JSON 重排
     * @return 通过格式、公式和声明一致性检查的只读输入
     * @throws IllegalArgumentException 配置格式有误
     */
    public static HybridConfig parse(byte[] bytes) {
        return document(HybridNode.read(bytes), digest(bytes));
    }

    /**
     * @param current 当前规则
     * @param bytes 一次性读取的候选文件
     * @return 同摘要复用原对象，否则返回解析后的候选
     */
    public static HybridConfig updated(HybridConfig current, byte[] bytes) {
        var next = digest(bytes);
        return current.rulesSha256().equals(next) ? current : document(HybridNode.read(bytes), next);
    }

    private static String digest(byte[] bytes) {
        try {
            var hash = MessageDigest.getInstance("SHA-256").digest(bytes);
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("运行环境缺少 SHA-256。", failure);
        }
    }

    /** 物种、语言键和产品共用同一份身份校验。 */
    private static HybridConfig document(HybridNode root, String digest) {
        root.fields("schema", "release", "channel", "components", "labels", "rules", "relations", "species");
        String schema = root.get("schema").oneOf("teaneko.hybrid/1", "teaneko.hybrid/2", "teaneko.hybrid/3");
        boolean diversity = !schema.equals("teaneko.hybrid/1");
        String release = root.get("release").text();
        String channel = root.get("channel").oneOf("official", "proposal", "fixture");
        var names = root.get("components");
        // 旧输入不能借用新列。按声明选择全套词表，漏填的比例仍按零处理。
        // 按版本限定列数。旧文件不能借用新增列，也不能用新版公式解释旧版列。
        var components = switch (names.node().size()) {
            case 4 -> !diversity ? ORIGINAL_COMPONENTS : null;
            case 9 -> NINE_COMPONENTS;
            case 10 -> diversity ? COMPONENTS : null;
            default -> null;
        };
        if (!names.node().isArray() || components == null) {
            throw names.error(diversity ? "多目标规则须按契约顺序给出完整九项或十项成分。"
                    : "成分表须按契约顺序给出原四项或扩展后的完整九项。");
        }
        for (int i = 0; i < components.size(); i++) {
            names.at(i).oneOf(components.get(i));
        }
        var rules = rules(root.get("rules"), schema, components);
        var language = root.get("labels");
        language.fields("zh_cn");
        var labels = new LinkedHashMap<NamespacedKey, String>();
        var table = language.get("zh_cn");
        for (var name : table.keys()) {
            var item = table.get(name);
            labels.put(item.key(name), item.text());
        }
        var entries = root.get("species");
        if (!entries.node().isArray() || entries.node().isEmpty()) {
            throw entries.error("需要非空物种数组。");
        }
        var species = new LinkedHashMap<NamespacedKey, HybridConfig.Species>();
        var products = new HashMap<NamespacedKey, HybridConfig.Product>();
        var starters = new HashSet<NamespacedKey>();
        var recipes = new HashSet<NamespacedKey>();
        for (int i = 0; i < entries.node().size(); i++) {
            var row = entries.at(i);
            var type = species(row, rules, components);
            if (species.putIfAbsent(type.id(), type) != null) {
                throw row.get("id").error("物种标识重复：" + type.id());
            }
            var binding = type.binding();
            if (binding.starter() != null && !starters.add(binding.starter())) {
                throw row.get("binding").get("starter").error("原版播种物重复：" + binding.starter());
            }
            if (binding.firstRecipe() != null && !recipes.add(binding.firstRecipe())) {
                throw row.get("binding").get("firstRecipe").error("首粒配方重复：" + binding.firstRecipe());
            }
            var product = binding.product();
            if (product != null && product.kind().equals("paper")) {
                var previous = products.putIfAbsent(product.id(), product);
                if (previous != null && !previous.equals(product)) {
                    throw row.get("binding").get("product").error("同一产品的声明不一致：" + product.id());
                }
            }
        }
        var identities = new HashSet<>(species.keySet());
        for (var id : products.keySet()) {
            if (!identities.add(id)) {
                throw entries.error("产品与种袋标识冲突：" + id);
            }
        }
        if (!identities.equals(labels.keySet())) {
            var mismatch = new HashSet<>(labels.keySet());
            mismatch.removeAll(identities);
            identities.removeAll(labels.keySet());
            throw table.error("名称表与登记不一致，缺少 " + identities + "，多出 " + mismatch);
        }
        var relations = root.get("relations");
        relations.fields("auto", "extra");
        relations.get("auto").oneOf("lineage");
        var additional = relations.get("extra");
        if (!additional.node().isArray()) {
            throw additional.error("附加路线必须是数组。");
        }
        var routes = new ArrayList<HybridConfig.Extra>();
        for (int i = 0; i < additional.node().size(); i++) {
            routes.add(route(additional.at(i), species, rules));
        }
        return new HybridConfig(release, channel, digest, rules, labels, species, routes);
    }

    /** 固定参考与当前实物无关，不能从候选列表回填缺行或按旧算法推断新参数。 */
    private static HybridConfig.Rules rules(HybridNode root, String schema, List<String> components) {
        boolean diversity = !schema.equals("teaneko.hybrid/1");
        boolean extension = schema.equals("teaneko.hybrid/3");
        var reference = new LinkedHashMap<Integer, List<Map<String, Integer>>>();
        double minReserve = 0;
        double maxReserve = 0;
        var pools = root.get("pools");
        double threshold = 0;
        double sameSpecies = 1;
        var expansion = new LinkedHashMap<String, Map<String, Integer>>();
        if (diversity) {
            if (extension) {
                root.fields("maxTierStep", "shareCap", "sameSpecies", "pools", "expansion", "formula",
                        "reference", "minReserve", "maxReserve");
                minReserve = root.get("minReserve").probability();
                maxReserve = root.get("maxReserve").probability();
                if (minReserve > maxReserve) {
                    throw root.get("minReserve").error("最低预留倍率不能高于最高预留倍率。");
                }
                var vectors = root.get("reference");
                vectors.fields("1", "2", "3");
                for (var entry : Map.of(1, 9, 2, 2, 3, 4).entrySet()) {
                    var group = vectors.get(entry.getKey().toString());
                    if (!group.node().isArray() || group.node().size() != entry.getValue()) {
                        throw group.error("需要 " + entry.getValue() + " 行固定需求。");
                    }
                    var rows = new ArrayList<Map<String, Integer>>();
                    for (int i = 0; i < entry.getValue(); i++) {
                        rows.add(lineage(group.at(i), components));
                    }
                    reference.put(entry.getKey(), rows);
                }
            } else {
                root.fields("maxTierStep", "shareCap", "sameSpecies", "pools", "expansion", "formula");
            }
            sameSpecies = root.get("sameSpecies").probability();
            pools.fields("intro", "first", "upper");
            var table = root.get("expansion");
            for (var source : table.keys()) {
                if (!components.contains(source)) {
                    throw table.get(source).error("未知的展开来源：" + source);
                }
                expansion.put(source, lineage(table.get(source), components));
            }
        } else {
            root.fields("maxTierStep", "threshold", "shareCap", "firstShare", "pools", "formula");
            threshold = root.get("threshold").number();
            if (threshold >= 100) {
                throw root.get("threshold").error("吻合门槛必须小于 100。");
            }
            if (root.get("firstShare").probability() != 0.5) {
                throw root.get("firstShare").error("旧版要求两亲平分回交份额。");
            }
        }
        int step = root.get("maxTierStep").integer(0, diversity ? 1 : Integer.MAX_VALUE);
        double shareCap = root.get("shareCap").probability();
        var limits = new HashMap<String, Double>();
        var names = diversity ? Set.of("intro", "first", "upper") : pools.keys();
        for (String name : names) {
            var value = pools.get(name);
            if (diversity || !value.node().isNull()) {
                limits.put(name, value.probability());
            }
        }
        var formula = new HybridFormula(root.get("formula"), diversity, extension);
        return new HybridConfig.Rules(step, threshold, shareCap, 0.5, names, limits, sameSpecies, expansion,
                formula, reference, minReserve, maxReserve);
    }

    /** 所有基础率在装配时求出，热更后不读旧物品声明中的数值。 */
    private static HybridConfig.Species species(HybridNode root, HybridConfig.Rules rules, List<String> components) {
        root.fields("id", "tier", "target", "pollen", "model", "binding", "pool", "base", "boosts");
        var id = root.get("id").id();
        int tier = root.get("tier").integer(0, Integer.MAX_VALUE);
        String pool = null;
        double base = 0;
        if (tier == 0) {
            if (root.node().has("pool") || root.node().has("base")) {
                throw root.error("零阶不允许设置组名或基础率。");
            }
        } else {
            pool = root.get("pool").text();
            if (!rules.pools().contains(pool)) {
                throw root.get("pool").error("未知的分配组：" + pool);
            }
            if (rules.diversity() && (tier > 1) != pool.equals("upper")) {
                throw root.get("pool").error("一阶只能使用 intro 或 first，二阶及以上必须使用 upper。");
            }
            base = rules.formula().base(tier);
            if (root.node().has("base")) {
                base = root.get("base").probability();
            }
        }
        var boosts = new LinkedHashMap<String, Double>();
        if (root.node().has("boosts")) {
            var table = root.get("boosts");
            for (String key : table.keys()) {
                boosts.put(key, table.get(key).number());
            }
        }
        var binding = binding(root.get("binding"));
        if (binding.firstRecipe() != null && (binding.starter() != null || !root.node().has("base") || base != 0)) {
            throw root.get("binding").get("firstRecipe").error("合成首粒须无原版种源且显式设置 base 为零。");
        }
        return new HybridConfig.Species(id, tier, root.get("model").id(), binding,
                lineage(root.get("target"), components), lineage(root.get("pollen"), components), pool, base, boosts);
    }

    private static Map<String, Integer> lineage(HybridNode root, List<String> components) {
        var values = new LinkedHashMap<String, Integer>();
        int sum = 0;
        for (String name : root.keys()) {
            if (!components.contains(name)) {
                throw root.get(name).error("未知的血统成分。");
            }
            int value = root.get(name).integer(0, 100);
            sum += value;
            if (value != 0) {
                values.put(name, value);
            }
        }
        if (sum != 100) {
            throw root.error("各成分之和必须为 100。");
        }
        return values;
    }

    private static HybridConfig.Binding binding(HybridNode root) {
        var kind = root.get("kind").oneOf("existing", "standard");
        if (kind.equals("existing")) {
            root.fields("kind");
            return new HybridConfig.Binding(kind, null, null, null, null, null, null, null);
        }
        root.fields("kind", "shape", "specialModel", "menuFallback", "starter", "firstRecipe", "initial", "product");
        var stats = root.get("initial");
        stats.fields("seconds", "growth", "yield", "resistance", "difficulty");
        var difficulty = stats.get("difficulty").number();
        if (difficulty == 0) {
            throw stats.get("difficulty").error("难度应大于零。");
        }
        var initial = new HybridConfig.Initial(stats.get("seconds").integer(1, Integer.MAX_VALUE),
                stats.get("growth").integer(1, 5), stats.get("yield").integer(1, 5),
                stats.get("resistance").integer(1, 5), difficulty);
        var output = root.get("product");
        String type = output.get("kind").oneOf("vanilla", "registered", "paper");
        boolean paper = type.equals("paper");
        if (paper) {
            output.fields("kind", "id", "model", "menuFallback");
        } else {
            output.fields("kind", "id");
        }
        var product = new HybridConfig.Product(type, type.equals("vanilla") ? output.get("id").vanilla()
                : output.get("id").id(), paper ? output.get("model").id() : null,
                paper ? output.get("menuFallback").vanilla() : null);
        var start = root.get("starter");
        return new HybridConfig.Binding(kind, root.get("shape").oneOf("cross", "rows"), root.get("specialModel").id(),
                root.get("menuFallback").vanilla(), start.node().isNull() ? null : start.vanilla(),
                root.node().has("firstRecipe") ? root.get("firstRecipe").id() : null, initial, product);
    }

    /** 固定配对遵守当前版本的阶位与精度限制，装配时再与自动路线核对重复项。 */
    private static HybridConfig.Extra route(HybridNode root, Map<NamespacedKey, HybridConfig.Species> species,
                                            HybridConfig.Rules rules) {
        root.fields("parents", "child", "score", "base");
        var parents = root.get("parents");
        if (!parents.node().isArray() || parents.node().size() != 2) {
            throw parents.error("固定路线需要两株亲本。");
        }
        var first = parents.at(0).id();
        var second = parents.at(1).id();
        var child = root.get("child").id();
        if (!species.keySet().containsAll(List.of(first, second, child))
                || first.equals(child) || second.equals(child)) {
            throw root.error("路线必须引用已登记物种，目标不能是亲本。");
        }
        if (!rules.diversity() && first.equals(second)) {
            throw root.error("旧版固定路线需要两种不同的亲本。");
        }
        if (species.get(child).binding().firstRecipe() != null) {
            throw root.get("child").error("首粒只能合成的物种不能作为附加路线目标：" + child);
        }
        int tier = species.get(child).tier();
        if (!rules.reachable(species.get(first).tier(), species.get(second).tier(), tier)) {
            throw root.get("child").error("路线违反阶位限制。");
        }
        var points = root.get("score");
        double score = points.number();
        if (rules.diversity()) {
            // 十进制原文中的一个分子单位是 0.005 分，转为双精度后再乘 200 可能偏离整数。
            var numerator = points.node().decimalValue().multiply(BigDecimal.valueOf(200));
            if (score > 100 || numerator.stripTrailingZeros().scale() > 0) {
                throw points.error("分数应在 0 至 100 之间，步长为 0.005 分。");
            }
        } else if (score <= rules.threshold() || score > 100 || score * 2 != Math.rint(score * 2)) {
            throw points.error("分数应超过门槛且不高于 100，步长为半分。");
        }
        return new HybridConfig.Extra(first, second, child, score,
                root.node().has("base") ? root.get("base").probability() : null);
    }

}
