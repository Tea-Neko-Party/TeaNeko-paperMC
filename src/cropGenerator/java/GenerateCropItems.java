import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridConfig;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridReader;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.TreeMap;

/**
 * 在编译种袋之前提取注解常量与语言键。每次完整覆盖同一个源文件，
 * 由 Java 编译任务一并淘汰移除的嵌套类。共用插件配置解析器，不把概率或品系写进生成类。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class GenerateCropItems {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final String LANGUAGE = "i18n/zh_cn";
    private static final String HEADER = """
            package org.zexnocs.teaneko.mc.feature.breeding;

            import org.bukkit.Material;
            import org.bukkit.NamespacedKey;
            import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
            import org.zexnocs.teaneko.mc.core.item.api.FoliaMenuIcons;
            import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;
            import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
            import java.util.Map;
            import java.util.function.BiFunction;

            /**
             * 构建时生成的实物工厂。模型扫描与登记从同一份物种配置生成。
             *
             * @author zExNocs
             * @date 2026/12/26
             * @since MC-1.8.0
             * @version MC-1.8.0
             */
            final class GeneratedCropItems {
            """;
    private static final String RECORD_DOC = """

                /**
                 * %s 的物品与模型登记。
                 *
                 * @author zExNocs
                 * @date 2026/12/26
                 * @since MC-1.8.0
                 * @version MC-1.8.0
                 */
            """;

    /**
     * @param args 共享配置、生成源码根目录、生成资源根目录
     * @throws IOException 读取配置或写入生成结果失败
     * @throws IllegalArgumentException 登记或语言键不完整、重复或不安全
     */
    public static void main(String[] args) throws IOException {
        var file = Path.of(args[0]);
        var input = file.getParent().getParent().resolve(LANGUAGE);
        var messages = (ObjectNode) JSON.readTree(input.resolve("breeding.json"));
        var panel = (ObjectNode) JSON.readTree(input.resolve("breeding-panel.json"));
        var config = HybridReader.parse(Files.readAllBytes(file));
        var products = new TreeMap<NamespacedKey, HybridConfig.Product>();
        var source = new StringBuilder(HEADER);
        var seeds = new StringJoiner(",\n            ");
        for (var row : new TreeMap<>(config.species()).values()) {
            String id = row.id().asString();
            String name = "species." + id.replace(':', '.');
            // 旧版面板中已有的名称仍允许由原文件覆盖，新增物种一律写入育种语言表。
            label(panel.has(name) ? panel : messages, name, config.labels().get(row.id()));
            var binding = row.binding();
            if (binding.kind().equals("existing")) {
                continue;
            }
            var product = Objects.requireNonNull(binding.product());
            if (product.kind().equals("paper")) {
                products.put(product.id(), product);
            }
            String type = factory(seeds, row.id(), "Seed");
            source.append(RECORD_DOC.formatted(id)).append("""
                        @FoliaItemModel(value = "%s", variants = "%s",
                                category = CropItemModels.CATEGORY, recipeCategory = "seeds", iconTemplate = CropItemModels.PACKET,
                                stages = CropPlant.STAGES, stageTemplate = "teaneko:crops/%s", menuFallback = Material.%s)
                        @FoliaMenuIcons(stages = {5, 7}, focus = CropItemModels.FOCUS)
                        @FoliaViewModel(lift = 15f / 16)
                        private record %s(CropSpecies species, CropLabels labels) implements ICropSeedItem {
                        }
                    """.formatted(row.model(), binding.specialModel(), binding.shape(),
                    fallback(Objects.requireNonNull(binding.menuFallback())), type));
        }
        var harvests = new StringJoiner(",\n            ");
        for (var product : products.values()) {
            String id = product.id().asString();
            label(messages, "item." + id.replace(':', '.') + ".name", config.labels().get(product.id()));
            String type = factory(harvests, product.id(), "Product");
            source.append(RECORD_DOC.formatted(id)).append("""
                        @FoliaItemModel(value = "%s", category = CropItemModels.CATEGORY, recipeCategory = "products",
                                menuFallback = Material.%s)
                        private record %s(NamespacedKey key, CropLabels labels) implements ICropHarvest {
                        }
                    """.formatted(product.model(), fallback(Objects.requireNonNull(product.menuFallback())), type));
        }
        source.append("""

                    static final Map<NamespacedKey, BiFunction<CropSpecies, CropLabels, ICropSeedItem>> SEEDS =
                            Map.ofEntries(%s);
                    static final Map<NamespacedKey, BiFunction<NamespacedKey, CropLabels, ICropHarvest>> PRODUCTS =
                            Map.ofEntries(%s);
                }
                """.formatted(seeds, harvests));
        var directory = Files.createDirectories(Path.of(args[1], "org/zexnocs/teaneko/mc/feature/breeding"));
        Files.writeString(directory.resolve("GeneratedCropItems.java"), source);
        var target = Files.createDirectories(Path.of(args[2], LANGUAGE));
        Files.writeString(target.resolve("breeding.json"), JSON.writeValueAsString(messages));
        Files.writeString(target.resolve("breeding-panel.json"), JSON.writeValueAsString(panel));
    }

    /** 点号和斜杠都可以出现在合法物种键中，按字节生成类型名，避免两个物种得到同一类。 */
    private static String factory(StringJoiner entries, NamespacedKey id, String prefix) {
        String type = prefix + HexFormat.of().formatHex(id.asString().getBytes(StandardCharsets.UTF_8));
        entries.add("Map.entry(new NamespacedKey(\"%s\", \"%s\"), %s::new)"
                .formatted(id.getNamespace(), id.getKey(), type));
        return type;
    }

    /** 只允许原版材料枚举作为注解中的菜单替代物。 */
    private static String fallback(NamespacedKey id) {
        var material = Material.getMaterial(id.getKey().toUpperCase(Locale.ROOT));
        if (material == null || material == Material.AIR) {
            throw new IllegalArgumentException("hybrid.json 的菜单替代物无效：" + id);
        }
        return material.name();
    }

    /** 共享名称与其他文案的键冲突时中断构建，避免后写的名称覆盖旧物品。 */
    private static void label(ObjectNode bundle, String key, String name) {
        if (bundle.has(key) && !bundle.required(key).isNull()) {
            throw new IllegalArgumentException("hybrid.json 的名称与已有文案冲突：" + key);
        }
        bundle.put(key, name);
    }
}
