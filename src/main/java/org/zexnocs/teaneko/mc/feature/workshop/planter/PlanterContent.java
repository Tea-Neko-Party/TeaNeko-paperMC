package org.zexnocs.teaneko.mc.feature.workshop.planter;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.content.api.IFoliaContentModule;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.GOLD;
import static net.kyori.adventure.text.format.NamedTextColor.GRAY;
import static net.kyori.adventure.text.format.NamedTextColor.WHITE;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers.custom;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers.material;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers.plain;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe.shaped;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe.shapeless;
import static org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIngredients.SECOND_CORE;
import static org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIngredients.THIRD_CORE;

/**
 * 三档栽培盆按原有物品键分别登记实物。盆身、插件和除草剂的工作台配方同时供图鉴与客户端查询。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
@Service
final class PlanterContent implements IFoliaContentModule {
    static final NamespacedKey PLANTER = PlanterTier.BASIC.key();
    static final NamespacedKey POWERED = PlanterTier.POWERED.key();
    static final NamespacedKey AUTO = PlanterTier.AUTO.key();
    static final NamespacedKey FERTILIZER = new NamespacedKey("teaneko", "planter_fertilizer");
    static final NamespacedKey GLEANER = new NamespacedKey("teaneko", "planter_gleaner");
    static final NamespacedKey WEEDER = new NamespacedKey("teaneko", "planter_weeder");
    static final NamespacedKey COUNTER = new NamespacedKey("teaneko", "planter_counter");
    static final NamespacedKey JOINT = new NamespacedKey("teaneko", "planter_joint");
    static final NamespacedKey RESERVE = new NamespacedKey("teaneko", "planter_reserve");
    static final NamespacedKey HERBICIDE = new NamespacedKey("teaneko", "herbicide");
    static final NamespacedKey EAR = new NamespacedKey("teaneko", "cat_tail_ear");
    static final String PLANTER_MODEL = "teaneko:machines/planter/block";
    static final String POWERED_MODEL = "teaneko:machines/powered_planter/block";
    static final String AUTO_MODEL = "teaneko:machines/auto_planter/block";
    private static final String CHIP = "teaneko:machines/chip";
    private static final String CHIP_II = "teaneko:machines/panel/module_2";
    private static final String CATEGORY = "neko_tech";
    final FoliaMessages messages;
    private final List<IFoliaItemDefinition> definitions;

    PlanterContent(@Value("${teaneko.mc.data-directory}") String dataDirectory) {
        messages = FoliaMessages.load(Path.of(dataDirectory), "breeding", "breeding-panel", "workshop-items",
                "workshop-planter", "workshop-machines");
        definitions = List.of(new Planter(PLANTER, messages),
                new PoweredPlanter(POWERED, messages), new AutoPlanter(AUTO, messages),
                new Fertilizer(FERTILIZER, messages),
                new Gleaner(GLEANER, messages), new Weeder(WEEDER, messages), new Counter(COUNTER, messages),
                new Joint(JOINT, messages), new Reserve(RESERVE, messages), new Herbicide(HERBICIDE, messages));
    }

    /** {@inheritDoc} */
    @Override
    public NamespacedKey key() {
        return new NamespacedKey("teaneko", "workshop_planter");
    }

    /** {@inheritDoc} */
    @Override
    public List<IFoliaItemDefinition> items() {
        return definitions;
    }

    /**
     * 两个木芯格独立匹配同阶候选，剪刀须与全新原版样品完全一致。润滑蜡尚无来源，高级盆先用双芽珀。
     *
     * @param items 已完成注册的物品服务
     * @return 仅供手动工作台使用的配方
     */
    @Override
    public List<FoliaStationRecipe> recipes(IFoliaItemRegistry items) {
        var reed = custom(new NamespacedKey("teaneko", "reed"));
        var wheel = custom(new NamespacedKey("teaneko", "paddle_wheel"));
        var bladder = custom(new NamespacedKey("teaneko", "air_bladder"));
        var amber = custom(new NamespacedKey("teaneko", "bud_amber"));
        var shears = plain(Material.SHEARS);
        return List.of(
                shaped(PLANTER, items.create(PLANTER, 1), Map.of('E', custom(EAR), 'D', material(Material.DIRT),
                        'C', material(Material.COMPOSTER)), "E", "D", "C").workbenchOnly(),
                shapeless(POWERED, items.create(POWERED, 1), custom(PLANTER), wheel, reed,
                        SECOND_CORE, SECOND_CORE, bladder, bladder).workbenchOnly(),
                shapeless(AUTO, items.create(AUTO, 1), custom(POWERED), reed, reed, reed, reed,
                        THIRD_CORE, THIRD_CORE, amber, amber).workbenchOnly(),
                shapeless(FERTILIZER, items.create(FERTILIZER, 1), reed, material(Material.FLOWER_POT),
                        material(Material.COPPER_INGOT), material(Material.BONE_MEAL)).workbenchOnly(),
                shapeless(GLEANER, items.create(GLEANER, 1), reed, shears, material(Material.WHEAT)).workbenchOnly(),
                shapeless(WEEDER, items.create(WEEDER, 1), reed, shears, material(Material.GLASS_BOTTLE),
                        custom(HERBICIDE)).workbenchOnly(),
                shapeless(COUNTER, items.create(COUNTER, 1), reed, material(Material.REDSTONE_TORCH),
                        material(Material.STONE_BUTTON), material(Material.PAPER)).workbenchOnly(),
                shapeless(JOINT, items.create(JOINT, 1), wheel, reed, material(Material.PISTON), shears,
                        SECOND_CORE, SECOND_CORE, amber).workbenchOnly(),
                shapeless(RESERVE, items.create(RESERVE, 1), reed, material(Material.HOPPER),
                        material(Material.COPPER_INGOT), bladder, bladder, custom(new NamespacedKey("teaneko", "gel_bead")),
                        amber).workbenchOnly(),
                shapeless(HERBICIDE, items.create(HERBICIDE, 1), material(Material.FERMENTED_SPIDER_EYE),
                        material(Material.CHARCOAL), material(Material.BONE_MEAL), material(Material.GLASS_BOTTLE))
                        .workbenchOnly());
    }

    /**
     * 工厂只共享不可变名称和两行说明，每次创建新的独立物品。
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

        Product(NamespacedKey key, Material material, FoliaMessages labels, Map<String, String> arguments) {
            this.key = key;
            this.material = material;
            var prefix = "item.teaneko." + key.getKey();
            name = text(labels.text(prefix + ".name"), GOLD);
            lore = List.of(text(labels.text(prefix + ".story"), GRAY).decoration(ITALIC, false),
                    text(labels.format(prefix + ".use", arguments), WHITE).decoration(ITALIC, false));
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
                throw new IllegalStateException("无法写入栽培盆物品说明：" + key);
            }
            return stack;
        }
    }

    /**
     * 猫尾栽培盆的手持图标和安装后的机身。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemCategory(value = "machines", name = "i18n:item-browser:browser.teaneko.category.machines",
            icon = Material.COMPOSTER, model = "teaneko:machines/planter")
    @FoliaItemModel(value = "teaneko:machines/planter", variants = PLANTER_MODEL,
            category = CATEGORY, recipeCategory = "machines", menuFallback = Material.COMPOSTER)
    private static final class Planter extends Product {
        Planter(NamespacedKey key, FoliaMessages labels) {
            super(key, Material.GLASS, labels, Map.of());
        }
    }

    /**
     * 保留进阶盆的原有机身与手持图标，开放两槽用途和配方。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.9.0
     * @version MC-1.13.0
     */
    @FoliaItemModel(value = "teaneko:machines/powered_planter", variants = POWERED_MODEL,
            category = CATEGORY, recipeCategory = "machines", menuFallback = Material.FLOWER_POT)
    private static final class PoweredPlanter extends Product {
        PoweredPlanter(NamespacedKey key, FoliaMessages labels) {
            super(key, Material.GLASS, labels, Map.of());
        }
    }

    /**
     * 保留高级盆的原有机身与手持图标，开放三槽用途和配方。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.9.0
     * @version MC-1.13.0
     */
    @FoliaItemModel(value = "teaneko:machines/auto_planter", variants = AUTO_MODEL,
            category = CATEGORY, recipeCategory = "machines", menuFallback = Material.COMPOSTER)
    private static final class AutoPlanter extends Product {
        AutoPlanter(NamespacedKey key, FoliaMessages labels) {
            super(key, Material.GLASS, labels, Map.of());
        }
    }

    /**
     * 施肥插件，开轮扣取硝磷基肥。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = "teaneko:machines/panel/module/planter_fertilizer", iconTemplate = CHIP,
            category = CATEGORY, recipeCategory = "modules", menuFallback = Material.BONE_MEAL)
    private static final class Fertilizer extends Product {
        Fertilizer(NamespacedKey key, FoliaMessages labels) {
            super(key, Material.PAPER, labels,
                    Map.of("fertilizer", labels.text("item.teaneko.nitrophosphate.name")));
        }
    }

    /**
     * 仅在正常收获一件时生效的精收插件。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = "teaneko:machines/panel/module/planter_gleaner", iconTemplate = CHIP,
            category = CATEGORY, recipeCategory = "modules", menuFallback = Material.SHEARS)
    private static final class Gleaner extends Product {
        Gleaner(NamespacedKey key, FoliaMessages labels) {
            super(key, Material.PAPER, labels, Map.of());
        }
    }

    /**
     * 半程消耗除草剂的救治插件。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = "teaneko:machines/panel/module/planter_weeder", iconTemplate = CHIP,
            category = CATEGORY, recipeCategory = "modules", menuFallback = Material.IRON_HOE)
    private static final class Weeder extends Product {
        Weeder(NamespacedKey key, FoliaMessages labels) {
            super(key, Material.PAPER, labels,
                    Map.of("herbicide", labels.text("item.teaneko.herbicide.name")));
        }
    }

    /**
     * 按成功轮数停机的定量插件。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemCategory(value = "modules", name = "i18n:item-browser:browser.teaneko.category.modules",
            icon = Material.CLOCK, model = "teaneko:machines/panel/module/planter_counter")
    @FoliaItemModel(value = "teaneko:machines/panel/module/planter_counter", iconTemplate = CHIP,
            category = CATEGORY, recipeCategory = "modules", menuFallback = Material.CLOCK)
    private static final class Counter extends Product {
        Counter(NamespacedKey key, FoliaMessages labels) {
            super(key, Material.PAPER, labels, Map.of());
        }
    }

    /**
     * 按母种点数和空位决定每轮份数的联收插件。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    @FoliaItemModel(value = "teaneko:machines/panel/module/linked_2", iconTemplate = CHIP_II,
            category = CATEGORY, recipeCategory = "modules", menuFallback = Material.PISTON)
    private static final class Joint extends Product {
        Joint(NamespacedKey key, FoliaMessages labels) {
            super(key, Material.PAPER, labels, Map.of());
        }
    }

    /**
     * 为一种已启用用料增加备用格的补给插件。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    @FoliaItemModel(value = "teaneko:machines/panel/module/restock_2", iconTemplate = CHIP_II,
            category = CATEGORY, recipeCategory = "modules", menuFallback = Material.HOPPER)
    private static final class Reserve extends Product {
        Reserve(NamespacedKey key, FoliaMessages labels) {
            super(key, Material.PAPER, labels, Map.of());
        }
    }

    /**
     * 制作和使用除草插件时分别消耗的除草剂。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = "teaneko:supplies/herbicide", iconTemplate = "teaneko:supplies/vial",
            category = CATEGORY, recipeCategory = "supplies", menuFallback = Material.HONEY_BOTTLE)
    private static final class Herbicide extends Product {
        Herbicide(NamespacedKey key, FoliaMessages labels) {
            super(key, Material.PAPER, labels,
                    Map.of("weeder", labels.text("item.teaneko.planter_weeder.name")));
        }
    }
}
