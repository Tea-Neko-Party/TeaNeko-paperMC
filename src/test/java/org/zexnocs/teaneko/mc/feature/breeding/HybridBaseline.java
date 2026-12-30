package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridConfig;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * 复用包内物种登记回放旧版公式。十二种的历史亲本范围由当期策划表确定。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
public enum HybridBaseline {
    R2("MC-1.8.0-r2", "bde2fef31f3db8330472074ed47521fd363c81effebfd9fe4a4cd9df4d8c4ff9"),
    PROPOSAL("MC-1.8.0-proposal-1", "f042be39980a25b71a77c2bcf9c9519d089cb204fe43ea57cd5688f30ad0cefc"),
    Y01("MC-1.8.0-fixture-Y01", "196388e9dd89f2fb43e118a999573bfe48677cc8db16400dd269ee8ee691f326"),
    CROPS_29("MC-1.8.0-crops-29", "ff328280541b3cbafe37165d7940cf659793d1bc437b355884d466b9936439cb");

    static final Path INPUT = Path.of("docs/plan/hybrid-probabilities");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<NamespacedKey> IDS = readIds();
    private final String release;
    private final String digest;

    HybridBaseline(String release, String digest) {
        this.release = release;
        this.digest = digest;
    }

    /** Y01 与改过血统的试验件共用版本名，正式渠道也已有多份发布输入。 */
    boolean matches(HybridConfig config) {
        return release.equals(config.release()) && digest.equals(config.rulesSha256());
    }

    private static Set<NamespacedKey> readIds() {
        var result = new HashSet<NamespacedKey>();
        try (var rows = Files.lines(INPUT.resolve("initial-pairs.csv"))) {
            rows.skip(1).map(row -> row.split(",", 3)).forEach(row -> {
                result.add(Objects.requireNonNull(NamespacedKey.fromString(row[0])));
                result.add(Objects.requireNonNull(NamespacedKey.fromString(row[1])));
            });
        } catch (IOException failure) {
            throw new UncheckedIOException("无法读取历史配对表。", failure);
        }
        return Set.copyOf(result);
    }

    static Set<NamespacedKey> ids() {
        return IDS;
    }

    /** 每次从包内取独立副本，避免不同用例共享可变的公式树。 */
    private static ObjectNode bundled() {
        try (var input = HybridBaseline.class.getResourceAsStream("/breeding/hybrid.json")) {
            return (ObjectNode) JSON.readTree(Objects.requireNonNull(input));
        } catch (IOException failure) {
            throw new UncheckedIOException("无法读取构建内置的育种配置。", failure);
        }
    }

    /** @return 已发布的 35 种原始外置文件，用于回放旧算法和跨代升级 */
    public static byte[] diversity35() {
        try (var input = HybridBaseline.class.getResourceAsStream("/breeding/diversity-35.json")) {
            return Objects.requireNonNull(input).readAllBytes();
        } catch (IOException failure) {
            throw new UncheckedIOException("无法读取旧版育种输入。", failure);
        }
    }

    /** @return 只含原二十九种和对应收成的九成分输入，供旧外置登记对照，不发布到当前服务 */
    public static ObjectNode diversity29() {
        var root = (ObjectNode) JSON.readTree(diversity35());
        root.put("release", "MC-1.9.0-diversity-29");
        var columns = root.withArray("components");
        if (columns.size() == 10) {
            columns.remove(9);
            root.withObject("rules").withObject("expansion").remove("WOOD");
        }
        var labels = root.withObject("labels").withObject("zh_cn");
        var species = root.withArray("species");
        for (int i = species.size() - 1; i >= 0; i--) {
            var row = species.get(i);
            if (row.required("tier").asInt() > 1) {
                labels.remove(row.required("id").asString());
                labels.remove(row.required("binding").required("product").required("id").asString());
                species.remove(i);
            }
        }
        return root;
    }

    /** @return 旧版二十九种输入的语义副本，序列化摘要与当期发布原件不同 */
    public static ObjectNode legacy29() {
        var root = diversity29();
        root.put("release", CROPS_29.release);
        restoreLegacyRules(root);
        return root;
    }

    /** 用当前实物装配重放二十九种算例。保留完整登记，仅关闭升到二阶及以上的新种。 */
    static ObjectNode replay29() {
        var root = (ObjectNode) JSON.readTree(diversity35());
        root.put("release", "test-29-current-bindings");
        for (var row : root.required("species")) {
            if (row.required("tier").asInt() > 1) {
                ((ObjectNode) row).put("base", 0);
            }
        }
        return root;
    }

    /**
     * @return 与当前实物相符的旧算法测试输入。高阶行只保留登记，旧版不认识木，供需占位不参与历史亲本配对。
     */
    public static ObjectNode legacyForCurrentBindings() {
        if (!HybridFile.bundled().rules().diversity()) {
            return bundled();
        }
        var root = replay29();
        root.put("release", "test-legacy-current-bindings");
        var columns = root.withArray("components");
        if (columns.size() == 10) {
            columns.remove(9);
        }
        for (var row : root.required("species")) {
            if (row.required("tier").asInt() > 1) {
                var item = (ObjectNode) row;
                // 旧版即使基础率为零，扩展仍可为合格路线加成。九列都要供粉，旧亲本两株最多覆盖六列。
                var target = item.putObject("target");
                for (var column : columns) {
                    target.put(column.asString(), column.asString().equals("GRAIN") ? 12 : 11);
                }
                item.putObject("pollen").put("GRAIN", 100);
            }
        }
        restoreLegacyRules(root);
        return root;
    }

    /** 仅还原旧版独有的规则。两版的原有物种、基础率、出苗及特性表达式相同。 */
    private static void restoreLegacyRules(ObjectNode root) {
        root.put("schema", "teaneko.hybrid/1");
        var rules = root.withObject("rules");
        rules.remove("sameSpecies");
        rules.remove("expansion");
        rules.put("threshold", 50).put("firstShare", 0.5);
        var formula = rules.withObject("formula");
        var shared = Set.of("x", "r0", "r", "B", "U", "q", "h");
        Set.copyOf(formula.propertyNames()).stream().filter(key -> !shared.contains(key)).forEach(formula::remove);
        formula.set("F", JSON.readTree("""
                ["pow",["/",["-","S","threshold"],["-",100,"threshold"]],2]
                """));
        formula.set("R", JSON.readTree("""
                ["if","higherGap",["/","F",["+","F",["pow",["/","d",2],["/",["ln",9],["ln",1.5]]]]],1]
                """));
    }

    /** 用原十二种的实际身份、血统和特性回放 r2，同时保留新增物种的登记。 */
    static void restore(CropBreeding breeding) {
        select(breeding, true);
    }

    /** 隔离历史亲本，按用例要求保留当前公式或显式回放 r2。 */
    static void select(CropBreeding breeding, boolean original) {
        var before = breeding.snapshot();
        var config = HybridFile.bundled();
        if (R2.matches(config) || !original && config.species().keySet().equals(IDS)) {
            return;
        }
        var root = original ? legacyForCurrentBindings() : bundled();
        excludeLaterTargets(root);
        if (original) {
            // 发布渠道不代表公式版本。历史断言固定使用 r2 的组限、阶位公式和二进制计算顺序。
            var rules = (ObjectNode) root.get("rules");
            var pools = rules.withObject("pools");
            Set.copyOf(pools.propertyNames()).forEach(pools::putNull);
            rules.withObject("formula").set("B", JSON.readTree("""
                    ["/",["*",0.6,["+","t",2]],["+",["-",["*",["*",7,"t"],"t"],["*",9,"t"]],14]]
                    """));
        }
        var next = before.prepare(JSON.writeValueAsBytes(root));
        if (next != before) {
            breeding.publish(before, next);
        }
    }

    /** 只用于固定场景，避免下一批作物参与旧版的分配竞争。 */
    static void excludeLaterTargets(ObjectNode root) {
        for (var item : root.get("species")) {
            var id = NamespacedKey.fromString(item.get("id").asString());
            if (!IDS.contains(id) && item.get("tier").asInt() > 0) {
                ((ObjectNode) item).put("base", 0);
            }
        }
        for (var route : root.get("relations").get("extra")) {
            if (!IDS.contains(NamespacedKey.fromString(route.get("child").asString()))) {
                ((ObjectNode) route).put("base", 0);
            }
        }
    }
}
