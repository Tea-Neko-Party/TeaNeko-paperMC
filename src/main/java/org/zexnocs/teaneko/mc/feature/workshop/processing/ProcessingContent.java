package org.zexnocs.teaneko.mc.feature.workshop.processing;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeProvider;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers.custom;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers.plain;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe.shapeless;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecipe.Machines.*;

/**
 * 两台加工机共用的造机配方、加工范围及文案。机型沿用原实物键，各自绑定一条工坊生产规则。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@Service
final class ProcessingContent implements IFoliaRecipeProvider {
    final FoliaMessages messages;

    ProcessingContent(@Value("${teaneko.mc.data-directory}") String dataDirectory) {
        messages = FoliaMessages.load(Path.of(dataDirectory), "workshop-processing", "workshop-machines",
                "workshop", "breeding");
    }

    @Bean
    ProcessingCycle grinderProduction(IFoliaItemRegistry items) {
        return new ProcessingCycle(GRINDER, items);
    }

    @Bean
    ProcessingCycle extractorProduction(IFoliaItemRegistry items) {
        return new ProcessingCycle(EXTRACTOR, items);
    }

    /** 机器成品只在工作台制作。各单份加工配方按实物键分别进入做法与用途索引。 */
    @Override
    public List<IFoliaRecipe> recipes(IFoliaItemRegistry items) {
        var recipes = new ArrayList<IFoliaRecipe>();
        recipes.add(shapeless(GRINDER, items.create(GRINDER, 1), custom(ProcessingRecipe.CAT_TAIL_EAR.ingredient),
                plain(Material.GRINDSTONE), plain(Material.BARREL)).workbenchOnly());
        recipes.add(shapeless(EXTRACTOR, items.create(EXTRACTOR, 1), custom(new NamespacedKey("teaneko", "paddle_wheel")),
                custom(new NamespacedKey("teaneko", "reed")), plain(Material.HOPPER), plain(Material.GLASS),
                plain(Material.FLOWER_POT)).workbenchOnly());
        for (var recipe : ProcessingRecipe.values()) {
            recipes.add(recipe.declaration());
            if (recipe.handAmount > 0) {
                var key = new NamespacedKey("teaneko", "craft/" + recipe.ingredient.getKey());
                recipes.add(shapeless(key, ItemStack.of(recipe.output, recipe.handAmount), recipe));
            }
        }
        return List.copyOf(recipes);
    }
}
