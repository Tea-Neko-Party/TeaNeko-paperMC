package org.zexnocs.teaneko.mc.feature.modeltest;

import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;

import java.util.List;

import static net.kyori.adventure.text.Component.text;

/**
 * 用同一张猫猫抹茶贴图验证分类图标和物品模型。使用纸作为载体，不提供饮用效果。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
@Component
@FoliaItemModel(value = MatchaKittenItem.MODEL, category = MatchaKittenItem.CATEGORY)
@FoliaItemCategory(value = MatchaKittenItem.CATEGORY, name = "模型测试", icon = Material.PAPER,
        model = MatchaKittenItem.MODEL)
final class MatchaKittenItem implements IFoliaItemDefinition {
    static final String MODEL = "teaneko:icons/matcha_kitten";
    static final String CATEGORY = "model_test";
    private static final NamespacedKey KEY = new NamespacedKey("teaneko", "matcha_kitten");

    /** {@inheritDoc} */
    @Override
    public NamespacedKey key() {
        return KEY;
    }

    /**
     * @return 带名称和描述的独立样品，模型与身份由物品注册表写入
     * @throws IllegalStateException 无法设置样品的展示信息
     */
    @Override
    public ItemStack createStack() {
        var cup = ItemStack.of(Material.PAPER);
        if (!cup.editMeta(meta -> {
            meta.itemName(text("猫猫抹茶", NamedTextColor.GREEN));
            meta.lore(List.of(text("请勿搅拌，奶泡正在打呼噜。", NamedTextColor.GRAY)
                    .decoration(TextDecoration.ITALIC, false)));
        })) {
            throw new IllegalStateException("无法设置猫猫抹茶的名称和描述。");
        }
        return cup;
    }
}
