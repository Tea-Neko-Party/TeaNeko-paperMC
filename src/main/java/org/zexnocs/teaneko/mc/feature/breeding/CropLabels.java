package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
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

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;

/**
 * 一次启动共用的育种文案与样式。物品工厂、背包更新和田间面板只读同一份快照。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.6.0
 * @version MC-1.11.0
 */
@Service
public final class CropLabels {
    private static final List<String> DIRECTIONS = List.of("nw", "n", "ne", "w", "", "e", "sw", "s", "se");
    final FoliaMessages messages;
    final TextColor name;
    final TextColor story;
    final TextColor body;
    final TextColor action;
    final TextColor warning;
    final TextColor danger;
    private final Map<String, TraitStyle> styles;
    private final Set<NamespacedKey> standardItems;

    /** 在 Spring 启动配置阶段载入，物品注册必须看到完整的名称、提示和分组。 */
    CropLabels(@Value("${teaneko.mc.data-directory}") String dataDirectory) {
        var directory = Path.of(dataDirectory);
        messages = FoliaMessages.load(directory, "breeding", "breeding-panel", "breeding-guide");
        // 实物和文案随构建固定。这里不反查依赖本服务的物品工厂。
        var shared = new HashSet<NamespacedKey>();
        for (var row : HybridFile.bundled().species().values()) {
            if (row.binding().kind().equals("standard")) {
                shared.add(row.id());
                var product = Objects.requireNonNull(row.binding().product());
                if (product.kind().equals("paper")) {
                    shared.add(product.id());
                }
            }
        }
        standardItems = Set.copyOf(shared);
        String file = "styles/breeding.json";
        var external = directory.resolve(file);
        var mapper = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
        try (var input = CropLabels.class.getResourceAsStream("/" + file)) {
            if (input == null) {
                throw new IllegalStateException("插件缺少育种样式文件：" + file);
            }
            var defaults = mapper.readTree(input);
            var root = defaults;
            var traits = readStyles(defaults);
            if (Files.exists(external)) {
                try (var override = Files.newInputStream(external)) {
                    root = mapper.readTree(override);
                }
                traits.putAll(readStyles(root));
            }
            var colors = root.required("colors");
            name = color(colors.required("name").asString());
            story = color(colors.required("story").asString());
            body = color(colors.required("body").asString());
            var panel = root.required("panel");
            action = color(panel.required("action").asString());
            warning = color(panel.required("warning").asString());
            danger = color(panel.required("danger").asString());
            styles = Map.copyOf(traits);
        } catch (IOException failure) {
            throw new UncheckedIOException("读取育种样式失败：" + file, failure);
        }
    }

    /** 服主旧样式未列出的新特性使用内置分组和颜色，不改写外部文件。 */
    private Map<String, TraitStyle> readStyles(JsonNode root) {
        var traits = new HashMap<String, TraitStyle>();
        int index = 0;
        for (var group : root.required("traitGroups")) {
            String line = group.required("line").asString();
            messages.format(line, Map.of("trait", ""));
            for (var entry : group.required("colors").properties()) {
                var style = new TraitStyle(index, line, color(entry.getValue().asString()));
                if (traits.putIfAbsent(entry.getKey(), style) != null) {
                    throw new IllegalArgumentException("重复的育种特性样式：" + entry.getKey());
                }
            }
            index++;
        }
        return traits;
    }

    String field(String key) {
        return messages.text("field.teaneko." + key);
    }

    String field(String key, Map<String, ?> values) {
        return messages.format("field.teaneko." + key, values);
    }

    String direction(int slot) {
        return field(DIRECTIONS.get(slot));
    }

    String weed(int grade) {
        return field(switch (grade) {
            case 1 -> "weed.common";
            case 2 -> "weed.vine";
            case 3 -> "weed.bramble";
            default -> throw new IllegalArgumentException("未知的杂草等级：" + grade);
        });
    }

    /** 极小概率以实际分母显示，分母缩写有损精度时用近似标记。 */
    String odds(double probability) {
        if (probability == 0 || probability >= 0.00005) {
            return field("potential.percent", Map.of("chance", CropText.percent(probability)));
        }
        double denominator = 1 / probability;
        double unit = denominator >= 1e12 ? 1e12 : denominator >= 1e8 ? 1e8 : 1e4;
        String value = CropText.decimal(denominator / unit, 2);
        boolean exact = Math.abs(Double.parseDouble(value) * unit - denominator) <= 4 * Math.ulp(denominator);
        String key = unit == 1e12 ? "tiny" : unit == 1e8 ? "veryRare" : "ratio";
        return field("potential." + key + (exact ? "" : ".approx"), Map.of("count", value));
    }

    private static TextColor color(String hex) {
        var value = TextColor.fromHexString(hex);
        if (value == null) {
            throw new IllegalArgumentException("育种样式色值无效：" + hex);
        }
        return value;
    }

    /** 用量按配方写入，原版原料与成品交给客户端翻译，不覆盖铁砧设置的自定义名。 */
    ItemStack ordinary(NamespacedKey key, Material material, Map<String, ?> usage) {
        var stack = ItemStack.of(material);
        String prefix = "item." + key.getNamespace() + "." + key.getKey();
        String title = messages.text(prefix + ".name");
        boolean standard = standardItems.contains(key);
        String description = standard && !messages.contains(prefix + ".story")
                ? messages.format("product.standard.story", Map.of("product", title))
                : messages.text(prefix + ".story");
        var arguments = new HashMap<String, Object>();
        usage.forEach((name, value) -> arguments.put(name, value instanceof Component ? "{" + name + "}" : value));
        if (!stack.editMeta(meta -> {
            Component line = text(messages.format(standard ? "product.standard.use" : prefix + ".use", arguments), body);
            for (var entry : usage.entrySet()) {
                if (entry.getValue() instanceof Component item) {
                    line = line.replaceText(rule -> rule.matchLiteral("{" + entry.getKey() + "}").replacement(item));
                }
            }
            meta.itemName(text(title, name));
            meta.lore(List.of(text(description, story).decoration(ITALIC, false),
                    line.decoration(ITALIC, false)));
        })) {
            throw new IllegalStateException("无法写入育种物品说明：" + key);
        }
        return stack;
    }

    /**
     * 种袋和投料预览共用的两行属性。只处理展示，不从说明反推品系或计分。
     *
     * @param potential 潜力说明
     * @param stats 生长、产量和抗性说明
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    public record SeedLines(TextComponent potential, TextComponent stats) {
        /**
         * 只使用调用方已核验的数值，潜力上限沿用品系规则。
         *
         * @param messages 含育种文案的语言表
         * @param level 潜力等级
         * @param growth 生长点数
         * @param yield 产量点数
         * @param resistance 抗性点数
         * @param color 种袋或补充说明的文字颜色
         */
        public SeedLines(FoliaMessages messages, int level, int growth, int yield, int resistance, TextColor color) {
            this(text(messages.format("seed.teaneko.potential",
                            Map.of("potential", level, "cap", CropStrain.Cultivation.limit(level))), color),
                    text(messages.format("seed.teaneko.stats",
                            Map.of("growth", growth, "yield", yield, "resistance", resistance)), color));
        }

        /**
         * 旧种袋的说明可能只有特性。忽略颜色，逐项按整行比对，保留原样品的全部说明。
         *
         * @param seed 玩家域内的种袋图标
         * @param hints 待追加的菜单提示
         * @param compact 面板已有的简写，为空时直接补种袋原格式
         */
        public void appendMissing(ItemStack seed, List<Component> hints, @Nullable SeedLines compact) {
            var lore = seed.getItemMeta().lore();
            var lines = lore == null ? List.<String>of()
                    : lore.stream().map(PlainTextComponentSerializer.plainText()::serialize).toList();
            var fallback = compact == null ? this : compact;
            if (!lines.contains(potential.content()) && !lines.contains(fallback.potential.content())) {
                hints.add(fallback.potential);
            }
            if (!lines.contains(stats.content()) && !lines.contains(fallback.stats.content())) {
                hints.add(fallback.stats);
            }
        }
    }

    /** 只把当前种粒的实际属性写上种袋，额外组件的说明由声明它的扩展提供。 */
    List<Component> seedLore(CropSpecies species, CropStrain strain) {
        var lines = new ArrayList<Component>();
        var key = strain.species();
        String storyKey = "item." + key.getNamespace() + "." + key.getKey() + ".story";
        String description = standardItems.contains(key) && !messages.contains(storyKey)
                ? messages.format("seed.standard.story", Map.of("species", species.name()))
                : messages.text(storyKey);
        lines.add(text(description, story));
        var attributes = new SeedLines(messages, strain.potential(), strain.growth(), strain.yield(),
                strain.resistance(), body);
        lines.add(attributes.potential());
        lines.add(attributes.stats());
        for (var id : traits(strain)) {
            lines.add(trait(species, id, strain.level(id)));
        }
        for (var attribute : strain.attributes()) {
            lines.add(text(attribute.describe(strain.components()), body));
        }
        return lines.stream().map(line -> line.decoration(ITALIC, false)).toList();
    }

    /** 分组顺序只影响展示，同组按稳定标识排序，不能改变特性在遗传表中的权重。 */
    List<String> traits(CropStrain strain) {
        return strain.traits().keySet().stream().sorted(Comparator
                .comparingInt((String id) -> style(id).group()).thenComparing(Comparator.naturalOrder())).toList();
    }

    /**
     * @param id 稳定的特性标识
     * @return 图鉴、种袋与面板共用的特性名称
     */
    public String traitName(String id) {
        return messages.text("trait.teaneko." + id);
    }

    Component trait(CropSpecies species, String id, int level) {
        var trait = Objects.requireNonNull(species.traits().saved(id), "无法显示未声明的特性：" + id);
        String value = traitName(id);
        if (trait.max() > 1) {
            value = messages.format("seed.teaneko.trait.level", Map.of("name", value, "level", level));
        }
        if (species.traits().get(id) == null) {
            return text(messages.format("seed.teaneko.trait.inactive", Map.of("trait", value)), story);
        }
        var style = style(id);
        return text(messages.format(style.line(), Map.of("trait", value)), style.color());
    }

    private TraitStyle style(String id) {
        var value = styles.get(id);
        if (value == null) {
            throw new IllegalArgumentException("缺少育种特性样式：" + id);
        }
        return value;
    }

    /**
     * 每个特性在种袋和面板中使用相同的行模板、颜色和顺序。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private record TraitStyle(int group, String line, TextColor color) {
    }
}
