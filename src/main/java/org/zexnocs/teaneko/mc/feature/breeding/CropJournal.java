package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;

/**
 * 田间观察与后代预测共用的图标和边框。只保存打开窗口时的资源包状态，不保存玩家和物品。
 *
 * @param textured 服务端资源包是否已由客户端确认加载
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.1
 * @version MC-1.3.2
 */
record CropJournal(boolean textured) {
    static final TextColor JADE = TextColor.color(0x83E6BE);
    static final TextColor HONEY = TextColor.color(0xFFD386);
    static final TextColor CORAL = TextColor.color(0xFF887A);
    static final TextColor CREAM = TextColor.color(0xFFF0CB);

    /**
     * 每种图标对应一张同名的菜单贴图和一种无包时可辨认的原版物品。菜单图标不注册物品身份。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.1
     * @version MC-1.3.2
     */
    enum Icon {
        COMPASS(Material.COMPASS),
        HOURGLASS(Material.CLOCK),
        POLLEN(Material.HONEY_BOTTLE),
        JOURNAL(Material.BOOK),
        SPROUT(Material.OAK_SAPLING),
        GENES(Material.ENCHANTED_BOOK),
        BASKET(Material.CHEST),
        PAW(Material.NAME_TAG),
        PLOT(Material.LIGHT_GRAY_STAINED_GLASS_PANE),
        BED(Material.FARMLAND),
        RAIL(Material.GREEN_STAINED_GLASS_PANE),
        SPINE(Material.CYAN_STAINED_GLASS_PANE),
        STUD(Material.ORANGE_STAINED_GLASS_PANE),
        BACK(Material.ARROW),
        CLOSE(Material.BARRIER),
        HOE(Material.IRON_HOE),
        SHEARS(Material.SHEARS),
        SHIELD(Material.SHIELD);

        private final Material fallback;
        private final NamespacedKey model;

        Icon(Material fallback) {
            this.fallback = fallback;
            model = new NamespacedKey("teaneko", "crops/journal/" + name().toLowerCase(Locale.ROOT));
        }
    }

    /**
     * 同一页的相同装饰共用一份只读按钮快照。边框没有物品提示，不遮住邻近的说明。
     *
     * @param divided 是否在中间分隔田间地图与右页
     * @return 留出导航和正文位置的可写布局
     */
    Map<Integer, FoliaMenuButton> frame(boolean divided) {
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        var rail = decoration(Icon.RAIL);
        var spine = decoration(Icon.SPINE);
        var stud = decoration(Icon.STUD);
        for (int slot : List.of(1, 3, 5, 7, 37, 39, 41, 42, 43)) {
            buttons.put(slot, rail);
        }
        for (int slot : List.of(9, 17, 18, 26, 27, 35)) {
            buttons.put(slot, spine);
        }
        for (int slot : List.of(0, 4, 8, 36, 40)) {
            buttons.put(slot, stud);
        }
        if (divided) {
            buttons.put(13, spine);
            buttons.put(22, spine);
            buttons.put(31, spine);
        }
        buttons.put(44, button(Icon.CLOSE, text("关闭手册", CORAL))
                .withPlayerAction((click, player) -> player.closeInventory()));
        return buttons;
    }

    /** @return 不带悬浮说明的边框，整页复用 */
    private FoliaMenuButton decoration(Icon icon) {
        var item = ItemStack.of(textured ? Material.PAPER : icon.fallback);
        if (!item.editMeta(meta -> {
            if (textured) {
                meta.setItemModel(icon.model);
            }
            meta.setHideTooltip(true);
        })) {
            throw new IllegalStateException("无法绘制田间手册的边框：" + icon.model);
        }
        return new FoliaMenuButton(item);
    }

    /** @return 使用当前玩家可见的图标绘制的手册按钮 */
    FoliaMenuButton button(Icon icon, Component name, Component... lines) {
        return picture(ItemStack.of(textured ? Material.PAPER : icon.fallback), textured ? icon.model : null,
                name, List.of(lines));
    }

    /**
     * 用种子袋模型表示品系，图标不包含可播种的品系数据。数量角标只用于展示保底收成。
     *
     * @param type 画面中的物种
     * @param model 与实际形态对应的种子袋
     * @param count 图标数量
     * @param name 位置、物种或预览名称
     * @param lines 该格的观察信息
     * @return 只读图标
     */
    FoliaMenuButton seed(CropSpecies type, NamespacedKey model, int count, Component name, List<Component> lines) {
        var fallback = type.starter() == null ? Material.TORCHFLOWER_SEEDS : type.starter();
        return picture(ItemStack.of(textured ? Material.PAPER : fallback, count), textured ? model : null, name, lines);
    }

    /**
     * 保留原版产物的纹理。无包时为使用自定义模型的产物和作物架换上原版示意图。
     *
     * @param item 此次预览独占的物品
     * @param fallback 自定义模型不可用时的替代材料
     * @param name 预览标题
     * @param lines 该物品的田间用途
     * @return 不修改背包和世界的按钮
     */
    FoliaMenuButton sample(ItemStack item, Material fallback, Component name, Component... lines) {
        if (!textured && item.getItemMeta().hasItemModel()) {
            item = ItemStack.of(fallback);
        }
        return picture(item, null, name, List.of(lines));
    }

    /** 图标归本次绘制独占，序列化前一次写完模型和说明。 */
    private static FoliaMenuButton picture(ItemStack item, @Nullable NamespacedKey model, Component name,
                                           List<Component> lines) {
        if (!item.editMeta(meta -> {
            if (model != null) {
                meta.setItemModel(model);
            }
            meta.itemName(name);
            meta.lore(lines.stream().map(line -> line.decoration(ITALIC, false)).toList());
        })) {
            throw new IllegalStateException("无法绘制田间手册图标：" + item.getType());
        }
        return new FoliaMenuButton(item);
    }
}
