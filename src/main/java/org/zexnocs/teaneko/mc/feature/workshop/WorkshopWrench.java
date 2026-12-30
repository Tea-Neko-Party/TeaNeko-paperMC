package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeProvider;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopMachine;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.GOLD;
import static net.kyori.adventure.text.format.NamedTextColor.GRAY;
import static net.kyori.adventure.text.format.NamedTextColor.WHITE;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers.material;

/**
 * 猫猫科技扳手的正式物品与工作台配方。沿用无耐久的回响碎片，工具身份由物品注册表区分。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.12.0
 * @version MC-1.12.0
 */
@Component
@FoliaItemModel(value = "teaneko:tools/wrench", category = "tools", recipeCategory = "tools",
        menuFallback = Material.ECHO_SHARD)
final class WorkshopWrench implements IFoliaItemDefinition, IFoliaRecipeProvider {
    static final NamespacedKey KEY = WorkshopMachine.WRENCH;
    private final FoliaMessages messages;

    WorkshopWrench(@Value("${teaneko.mc.data-directory}") String dataDirectory) {
        messages = FoliaMessages.load(Path.of(dataDirectory), "workshop-items");
    }

    /** {@inheritDoc} */
    @Override
    public NamespacedKey key() {
        return KEY;
    }

    /** {@inheritDoc} */
    @Override
    public ItemStack createStack() {
        var stack = ItemStack.of(Material.ECHO_SHARD);
        if (!stack.editMeta(meta -> {
            meta.itemName(text(messages.text("item.teaneko.wrench.name"), GOLD));
            meta.lore(List.of(
                    text(messages.text("item.teaneko.wrench.story"), GRAY).decoration(ITALIC, false),
                    text(messages.text("item.teaneko.wrench.use"), WHITE).decoration(ITALIC, false)));
        })) {
            throw new IllegalStateException("无法写入猫猫科技扳手说明。");
        }
        return stack;
    }

    /** {@inheritDoc} */
    @Override
    public List<FoliaStationRecipe> recipes(IFoliaItemRegistry items) {
        return List.of(FoliaStationRecipe.shaped(KEY, items.create(KEY, 1),
                Map.of('S', material(Material.STICK), 'C', material(Material.COPPER_INGOT)),
                "S", "C").workbenchOnly());
    }
}
