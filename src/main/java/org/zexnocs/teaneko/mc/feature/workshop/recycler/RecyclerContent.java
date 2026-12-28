package org.zexnocs.teaneko.mc.feature.workshop.recycler;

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

import java.nio.file.Path;
import java.util.List;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.GOLD;
import static net.kyori.adventure.text.format.NamedTextColor.GRAY;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers.*;
import static org.zexnocs.teaneko.mc.feature.workshop.recycler.RecyclerRecords.*;

/**
 * 芽珀是回收机独有的可堆叠产物。工作台只登记造机配方，三个可替换格分别保留自己的用途索引。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.9.0
 * @version MC-1.11.0
 */
@Component
@FoliaItemModel(value = "teaneko:machines/parts/bud_amber", category = "neko_tech",
        recipeCategory = "materials", menuFallback = Material.HONEYCOMB)
final class RecyclerContent implements IFoliaItemDefinition, IFoliaRecipeProvider {
    final FoliaMessages messages;

    RecyclerContent(@Value("${teaneko.mc.data-directory}") String dataDirectory) {
        messages = FoliaMessages.load(Path.of(dataDirectory), "workshop-recycler", "workshop", "breeding");
    }

    /** {@inheritDoc} */
    @Override
    public NamespacedKey key() {
        return AMBER;
    }

    /** {@inheritDoc} */
    @Override
    public ItemStack createStack() {
        var stack = ItemStack.of(Material.PAPER);
        if (!stack.editMeta(meta -> {
            meta.itemName(text(messages.text("item.teaneko.bud_amber.name"), GOLD));
            meta.lore(List.of(text(messages.text("item.teaneko.bud_amber.story"), GRAY).decoration(ITALIC, false)));
        })) {
            throw new IllegalStateException("无法写入芽珀物品说明。");
        }
        return stack;
    }

    /** {@inheritDoc} */
    @Override
    public List<FoliaStationRecipe> recipes(IFoliaItemRegistry items) {
        return List.of(FoliaStationRecipe.shapeless(MACHINE, items.create(MACHINE, 1),
                custom(new NamespacedKey("teaneko", "paddle_wheel")), custom(new NamespacedKey("teaneko", "reed")),
                plain(Material.COMPOSTER), plain(Material.HOPPER),
                custom(new NamespacedKey("teaneko", "fire_ear")), custom(new NamespacedKey("teaneko", "bone_tuft")),
                anyOf(custom(new NamespacedKey("teaneko", "spruce_core")),
                        custom(new NamespacedKey("teaneko", "jungle_core"))),
                anyOf(custom(new NamespacedKey("teaneko", "air_bladder")),
                        custom(new NamespacedKey("teaneko", "dream_cocoon"))),
                anyOf(custom(new NamespacedKey("teaneko", "brine_sugar")),
                        custom(new NamespacedKey("teaneko", "gel_bead")))).workbenchOnly());
    }
}
