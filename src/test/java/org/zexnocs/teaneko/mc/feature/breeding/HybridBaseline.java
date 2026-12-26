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
 * 隔离十二种的历史断言。用策划表确定亲本范围，不另存一份物种清单。
 * 只在历史用例的独立实例上禁止后续物种参与竞争。当前登记另做全量正反查。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
enum HybridBaseline {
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
        ObjectNode root;
        try (var input = HybridBaseline.class.getResourceAsStream("/breeding/hybrid.json")) {
            root = (ObjectNode) JSON.readTree(Objects.requireNonNull(input));
        } catch (IOException failure) {
            throw new UncheckedIOException("无法读取构建内置的育种配置。", failure);
        }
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
