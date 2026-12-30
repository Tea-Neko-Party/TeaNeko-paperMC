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
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaIngredientMatcher;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers.custom;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers.anyOf;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers.plain;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe.shapeless;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecipe.Machines.*;

/**
 * 加工机共用的工作台配方与文案。普通加工按份入图鉴，专线在机器内核对供株与现场。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.14.0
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
        recipes.add(shapeless(SMELTER, items.create(SMELTER, 1), custom(new NamespacedKey("teaneko", "paddle_wheel")),
                plain(Material.FURNACE), plain(Material.GLASS), plain(Material.IRON_INGOT)).workbenchOnly());
        var planks = Arrays.stream(Material.values()).filter(type -> type.name().endsWith("_PLANKS"))
                .map(FoliaIngredientMatchers::plain).toArray(IFoliaIngredientMatcher[]::new);
        recipes.add(shapeless(STORAGE_INTERFACE, items.create(STORAGE_INTERFACE, 1),
                custom(new NamespacedKey("teaneko", "reed")), plain(Material.IRON_INGOT), anyOf(planks)).workbenchOnly());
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
