package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import io.papermc.paper.registry.keys.tags.ItemTypeTagKeys;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.content.api.IFoliaContentModule;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaIngredientMatcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers.*;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe.shapeless;

/**
 * 猫猫科技的物流零件、机器和工作台配方。簧片与栽培盆插件共用同一物品身份。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
@Service
final class LogisticsContent implements IFoliaContentModule {
    static final NamespacedKey PADDLE_WHEEL = new NamespacedKey("teaneko", "paddle_wheel");
    static final NamespacedKey REED = new NamespacedKey("teaneko", "reed");
    static final NamespacedKey COLLECTOR = new NamespacedKey("teaneko", "collector");
    static final NamespacedKey TRANSPORTER = new NamespacedKey("teaneko", "transporter");
    static final NamespacedKey SILO = new NamespacedKey("teaneko", "silo");
    static final NamespacedKey HUB = new NamespacedKey("teaneko", "workshop_hub");
    static final int SILO_STACKS = 64;
    static final String COLLECTOR_MODEL = "teaneko:machines/collector/block";
    static final String TRANSPORTER_MODEL = "teaneko:machines/transporter/block";
    static final String SILO_MODEL = "teaneko:machines/silo/block";
    static final String HUB_MODEL = "teaneko:machines/workshop_hub/block";
    static final String HUB_ONLINE = "teaneko:machines/workshop_hub/online";
    private static final String CATEGORY = "neko_tech";
    private final List<IFoliaItemDefinition> items;

    /** 初始化时解析物品文案，后续各执行域只读不可变组件。 */
    LogisticsContent(LogisticsText language) {
        var labels = language.messages;
        items = List.of(new PaddleWheel(PADDLE_WHEEL, labels), new Reed(REED, labels),
                new Collector(COLLECTOR, labels), new Transporter(TRANSPORTER, labels),
                new Silo(SILO, labels), new Hub(HUB, labels));
    }

    /** {@inheritDoc} */
    @Override
    public NamespacedKey key() {
        return new NamespacedKey("teaneko", "workshop_logistics");
    }

    /** {@inheritDoc} */
    @Override
    public List<IFoliaItemDefinition> items() {
        return items;
    }

    /**
     * 每份穗和簧片各占一格。初始化时展开普通告示牌标签，所有木种共用一条配方和图鉴索引。
     *
     * @param items 已初始化的物品注册表
     * @return 只在工作台开放的无序配方
     */
    @Override
    public List<FoliaStationRecipe> recipes(IFoliaItemRegistry items) {
        var ear = custom(new NamespacedKey("teaneko", "cat_tail_ear"));
        var reed = custom(REED);
        var signs = Registry.ITEM.getTagValues(ItemTypeTagKeys.SIGNS).stream()
                .map(ItemType::getKey)
                .map(Registry.MATERIAL::getOrThrow)
                .sorted()
                .map(FoliaIngredientMatchers::material)
                .toArray(IFoliaIngredientMatcher[]::new);
        return List.of(
                shapeless(PADDLE_WHEEL, items.create(PADDLE_WHEEL, 1),
                        ear, ear, ear, ear, ear, ear, ear, ear, material(Material.COPPER_INGOT)).workbenchOnly(),
                shapeless(REED, items.create(REED, 1),
                        ear, ear, ear, ear, ear, ear, material(Material.REDSTONE), material(Material.IRON_NUGGET))
                        .workbenchOnly(),
                shapeless(COLLECTOR, items.create(COLLECTOR, 1),
                        custom(PADDLE_WHEEL), material(Material.HOPPER), material(Material.BARREL)).workbenchOnly(),
                shapeless(TRANSPORTER, items.create(TRANSPORTER, 1),
                        custom(PADDLE_WHEEL), plain(Material.DROPPER)).workbenchOnly(),
                shapeless(SILO, items.create(SILO, 1),
                        ear, material(Material.BARREL), anyOf(signs)).workbenchOnly(),
                shapeless(HUB, items.create(HUB, 1),
                        reed, reed, material(Material.BOOK), material(Material.CHEST), material(Material.GLASS),
                        material(Material.REDSTONE_TORCH)).workbenchOnly());
    }

    /**
     * 共用物品样式和工厂。只保留不可变文案，反复创建时不共享物品堆或物品元数据。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private abstract static class Product implements IFoliaItemDefinition {
        private final NamespacedKey key;
        private final Material material;
        private final Component name;
        private final List<Component> lore;

        Product(NamespacedKey key, Material material, FoliaMessages labels, Component... usage) {
            this.key = key;
            this.material = material;
            var prefix = "item.teaneko." + key.getKey();
            name = text(labels.text(prefix + ".name"), GOLD);
            var lines = new ArrayList<Component>();
            lines.add(text(labels.text(prefix + ".story"), GRAY).decoration(ITALIC, false));
            for (var line : usage) {
                lines.add(line.color(WHITE).decoration(ITALIC, false));
            }
            lore = List.copyOf(lines);
        }

        /** {@inheritDoc} */
        @Override
        public NamespacedKey key() {
            return key;
        }

        /** {@inheritDoc} */
        @Override
        public ItemStack createStack() {
            var stack = ItemStack.of(material);
            if (!stack.editMeta(meta -> {
                meta.itemName(name);
                meta.lore(lore);
            })) {
                throw new IllegalStateException("无法写入工坊物流物品说明：" + key);
            }
            return stack;
        }
    }

    /**
     * 拨轮，同时提供图鉴的材料分类图标。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.8.0
     * @version MC-1.9.0
     */
    @FoliaItemCategory(value = "materials", name = "i18n:item-browser:browser.teaneko.category.materials",
            icon = Material.COPPER_GRATE, model = "teaneko:machines/parts/paddle_wheel")
    @FoliaItemModel(value = "teaneko:machines/parts/paddle_wheel",
            category = CATEGORY, recipeCategory = "materials", menuFallback = Material.COPPER_GRATE)
    private static final class PaddleWheel extends Product {
        PaddleWheel(NamespacedKey key, FoliaMessages labels) {
            super(key, Material.PAPER, labels, text(labels.text("item.teaneko.paddle_wheel.use")));
        }
    }

    /**
     * 工坊中枢与一级插件共用的簧片。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.8.0
     * @version MC-1.9.0
     */
    @FoliaItemModel(value = "teaneko:machines/parts/reed",
            category = CATEGORY, recipeCategory = "materials", menuFallback = Material.TRIPWIRE_HOOK)
    private static final class Reed extends Product {
        Reed(NamespacedKey key, FoliaMessages labels) {
            super(key, Material.PAPER, labels, text(labels.text("item.teaneko.reed.use")));
        }
    }

    /**
     * 收集器的手持图标与带出货箭头的机身。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = "teaneko:machines/collector", variants = COLLECTOR_MODEL,
            category = CATEGORY, recipeCategory = "machines", menuFallback = Material.HOPPER)
    private static final class Collector extends Product {
        Collector(NamespacedKey key, FoliaMessages labels) {
            super(key, Material.GLASS, labels, text(labels.text("item.teaneko.collector.use")));
        }
    }

    /**
     * 沿用原转运器机壳的物品身份和玻璃载体，已发出的旧物品仍可放置。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.9.0
     * @version MC-1.11.0
     */
    @FoliaItemModel(value = "teaneko:machines/transporter", variants = TRANSPORTER_MODEL,
            category = CATEGORY, recipeCategory = "machines", menuFallback = Material.HOPPER)
    private static final class Transporter extends Product {
        Transporter(NamespacedKey key, FoliaMessages labels) {
            super(key, Material.GLASS, labels, text(labels.text("item.teaneko.transporter.use")),
                    text(labels.text("item.teaneko.transporter.manual")));
        }
    }

    /**
     * 单品仓只在说明中标示组数，实际容量由定品后的堆叠上限决定。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = "teaneko:machines/silo", variants = SILO_MODEL,
            category = CATEGORY, recipeCategory = "machines", menuFallback = Material.BARREL)
    private static final class Silo extends Product {
        Silo(NamespacedKey key, FoliaMessages labels) {
            super(key, Material.GLASS, labels, text(labels.text("item.teaneko.silo.use")),
                    text(labels.format("item.teaneko.silo.capacity", Map.of("stacks", SILO_STACKS))));
        }
    }

    /**
     * 工坊中枢的机身和联网部件共用一个可制作的物品身份。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = "teaneko:machines/workshop_hub", variants = {HUB_MODEL, HUB_ONLINE},
            category = CATEGORY, recipeCategory = "machines", menuFallback = Material.COMPARATOR)
    private static final class Hub extends Product {
        Hub(NamespacedKey key, FoliaMessages labels) {
            super(key, Material.GLASS, labels, text(labels.format("item.teaneko.workshop_hub.use", Map.of(
                    "collector", labels.text("item.teaneko.collector.name"),
                    "silo", labels.text("item.teaneko.silo.name")))));
        }
    }
}
