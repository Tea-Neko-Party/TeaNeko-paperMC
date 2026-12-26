package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.api.FoliaMenuIcons;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;

/**
 * 田间地图和接粉预测共用的菜单图标。所有按钮只保留本次查看的图像和文字快照。
 *
 * @param textured 当前连接是否已加载服务器资源包
 * @param labels 本次启动的育种文案和颜色
 * @param items 本次启动登记的种袋图标与产品工厂
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.3.1
 * @version MC-1.8.0
 */
@FoliaMenuIcons(value = "teaneko:crops/journal/bed", focus = CropItemModels.FOCUS, numbered = {
        "teaneko:crops/journal/hourglass", "teaneko:crops/journal/basket", "teaneko:crops/journal/shield"
})
record CropJournal(boolean textured, CropLabels labels, IFoliaItemRegistry items) {
    /**
     * 专用菜单图标及无包替代物。扩展特性没有专属图标时仍可用通用基因图。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.3.1
     * @version MC-1.7.0
     */
    enum Icon {
        HOURGLASS(Material.CLOCK),
        SPROUT(Material.WHEAT_SEEDS),
        GENES(Material.ENCHANTED_BOOK),
        BASKET(Material.CHEST),
        BED(Material.FARMLAND),
        BACK(Material.ARROW),
        HOE(Material.IRON_HOE),
        SHEARS(Material.SHEARS),
        SHIELD(Material.SHIELD),
        FIELD_BLANK(Material.LIGHT_GRAY_STAINED_GLASS_PANE),
        FIELD_DIVIDER(Material.CYAN_STAINED_GLASS_PANE),
        FIELD_RAIL(Material.CYAN_STAINED_GLASS_PANE),
        FIELD_RACK(Material.OAK_FENCE_GATE),
        FIELD_POLLEN(Material.HONEYCOMB),
        WEED_WARNING(Material.YELLOW_DYE),
        FAMILY(Material.WRITABLE_BOOK),
        ACTION_CONFIRM(Material.RED_CONCRETE),
        ACTION_REAP(Material.GOLDEN_HOE),
        ACTION_REMOVE(Material.OAK_FENCE_GATE),
        ACTION_UPROOT(Material.LEATHER),
        TRAIT_MUTABLE(Material.CHORUS_FRUIT),
        TRAIT_LIMIT(Material.GOLD_NUGGET),
        TRAIT_SPIRIT(Material.AMETHYST_SHARD),
        TRAIT_FERTILE(Material.BONE_MEAL),
        TRAIT_RESERVE(Material.WHEAT_SEEDS),
        TRAIT_LEGACY(Material.WRITTEN_BOOK),
        TRAIT_LOCKED(Material.IRON_BARS),
        TRAIT_CLEAN(Material.HONEY_BOTTLE),
        TRAIT_SHRIVELED(Material.DEAD_BUSH),
        TRAIT_TILLERS(Material.WHEAT),
        TRAIT_FLUFF(Material.FEATHER),
        TRAIT_SPRING(Material.SLIME_BALL),
        TRAIT_EARLY(Material.CLOCK),
        TRAIT_PLUMP(Material.GOLDEN_CARROT),
        TRAIT_SHADE(Material.OAK_LEAVES),
        TRAIT_LATE(Material.COBWEB),
        TRAIT_SPARSE(Material.DRIED_KELP),
        TRAIT_POLLEN_POOR(Material.GRAY_DYE),
        TRAIT_LEGGY(Material.VINE),
        TRAIT_SEEDY(Material.MELON_SEEDS),
        TRAIT_BLOOM(Material.PINK_PETALS),
        TRAIT_BOLD(Material.FIRE_CHARGE),
        TRAIT_AFFINITY(Material.HONEYCOMB),
        TRAIT_ROOTED(Material.HANGING_ROOTS),
        TRAIT_SUGAR(Material.SUGAR),
        TRAIT_RIND(Material.PUMPKIN),
        TRAIT_JUICY(Material.MELON_SLICE),
        TRAIT_FORK(Material.CARROT),
        TRAIT_EYES(Material.POTATO),
        TRAIT_DEW(Material.GHAST_TEAR),
        TRAIT_SUNNY(Material.SUNFLOWER),
        TRAIT_COMPANION(Material.OXEYE_DAISY),
        TRAIT_STICKY(Material.SLIME_BLOCK),
        TRAIT_TWIST(Material.STRING),
        TRAIT_WOODY(Material.OAK_LOG),
        TRAIT_JOINTING(Material.BAMBOO),
        TRAIT_ORCHARD(Material.APPLE),
        TRAIT_BARK(Material.PAPER),
        TRAIT_PETALS(Material.CHERRY_SAPLING),
        TRAIT_CUTTING(Material.STICK);

        private static final Map<String, Icon> TRAITS;
        private final Material fallback;
        private final NamespacedKey model;

        static {
            var traits = new HashMap<String, Icon>();
            for (var icon : values()) {
                if (icon.name().startsWith("TRAIT_")) {
                    traits.put(icon.name().substring("TRAIT_".length()).toLowerCase(Locale.ROOT), icon);
                }
            }
            TRAITS = Map.copyOf(traits);
        }

        Icon(Material fallback) {
            this.fallback = fallback;
            model = new NamespacedKey("teaneko", "crops/journal/" + name().toLowerCase(Locale.ROOT));
        }

        static Icon trait(String id) {
            return TRAITS.getOrDefault(id, GENES);
        }
    }

    /** 九宫格按北上排布，空位和分隔带不弹提示。 */
    Map<Integer, FoliaMenuButton> frame() {
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        var blank = decoration(Icon.FIELD_BLANK);
        for (int slot : List.of(0, 1, 2, 9, 11, 18, 19, 20)) {
            buttons.put(slot, blank);
        }
        var rail = decoration(Icon.FIELD_RAIL);
        buttons.put(3, rail);
        buttons.put(12, decoration(Icon.FIELD_DIVIDER));
        buttons.put(21, rail);
        return buttons;
    }

    private FoliaMenuButton decoration(Icon icon) {
        var item = ItemStack.of(textured ? Material.PAPER : icon.fallback);
        if (!item.editMeta(meta -> {
            if (textured) {
                meta.setItemModel(icon.model);
            }
            meta.setHideTooltip(true);
        })) {
            throw new IllegalStateException("无法绘制育种面板分隔图标：" + icon.model);
        }
        return new FoliaMenuButton(item);
    }

    /** 只在没有四角定位图的客户端额外标注本田。 */
    Component focus(String name) {
        return text(textured ? name : labels.field("focus", Map.of("name", name)), labels.name);
    }

    Component line(String key) {
        return text(labels.field(key), labels.body);
    }

    Component line(String key, Map<String, ?> values) {
        return text(labels.field(key, values), labels.body);
    }

    FoliaMenuButton button(Icon icon, Component name, Component... lines) {
        var model = icon == Icon.BED ? FoliaItemModelUtils.menuIcon(icon.model, true) : icon.model;
        return picture(ItemStack.of(textured ? Material.PAPER : icon.fallback), textured ? model : null,
                name, List.of(lines));
    }

    /** 静态窗口标题下的生长百分比，未加载资源包时仍能从状态名称读取。 */
    FoliaMenuButton progress(String title, int percent) {
        return FoliaMenuButton.numbered(Icon.HOURGLASS.model, Material.CLOCK, textured, percent,
                text(title, labels.name), List.of(line("progress", Map.of("progress", percent))));
    }

    /** 同一个有效点数同时用于图标和名称，预测与等待供粉继续使用普通图标。 */
    FoliaMenuButton stat(Icon icon, String key, int points, Component... lines) {
        var name = text(labels.field("stat.name", Map.of("stat", labels.field("stat." + key), "points", points)),
                labels.name);
        return FoliaMenuButton.numbered(icon.model, icon.fallback, textured, points, name, lore(List.of(lines)));
    }

    /** 植株图标只取原始阶段贴图，不使用种子袋，也不附加种子数据。 */
    FoliaMenuButton plant(CropSpecies type, CropPlant plant, long now, boolean center, Component name,
                          List<Component> lore) {
        int grade = plant.weed(now);
        if (grade > 0) {
            var weed = CropVisuals.WEEDS.get(grade - 1);
            return picture(ItemStack.of(textured ? Material.PAPER : Material.DEAD_BUSH),
                    textured ? FoliaItemModelUtils.menuIcon(weed, center) : null, name, lore);
        }
        var stage = FoliaItemModelUtils.stage(type.model(plant.strain()), plant.matureAt() <= now ? 7 : 5);
        return crop(type, FoliaItemModelUtils.menuIcon(stage, center), name, lore);
    }

    /** 植株和种袋只取图案。无包且没有原版种源时借用种袋声明的替代图，不把样品品系带到按钮。 */
    FoliaMenuButton crop(CropSpecies type, NamespacedKey model, Component name, List<Component> lines) {
        if (textured) {
            return picture(ItemStack.of(Material.PAPER), model, name, lines);
        }
        if (type.starter() != null) {
            return picture(ItemStack.of(type.starter()), null, name, lines);
        }
        var seed = items.create(type.initial().species(), 1);
        return picture(ItemStack.of(Material.TORCHFLOWER_SEEDS), items.menuFallback(seed).orElse(null), name, lines);
    }

    /** 保留产物的登记身份，缺包时由菜单服务按该物品声明的原版图标回退。 */
    FoliaMenuButton product(CropSpecies.Product product, Component line) {
        var sample = product.factory().apply(items, 1);
        return picture(sample, null, text(product.name(), labels.name), List.of(line));
    }

    /** 本次绘制独占物品。只对菜单物品隐藏原版工具属性。 */
    private static FoliaMenuButton picture(ItemStack item, @Nullable NamespacedKey model, Component name,
                                           List<Component> lines) {
        if (!item.editMeta(meta -> {
            if (model != null) {
                meta.setItemModel(model);
            }
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            meta.itemName(name);
            meta.lore(lore(lines));
        })) {
            throw new IllegalStateException("无法绘制育种面板图标：" + item.getType());
        }
        return new FoliaMenuButton(item);
    }

    private static List<Component> lore(List<Component> lines) {
        return lines.stream().map(line -> line.decoration(ITALIC, false)).toList();
    }
}
