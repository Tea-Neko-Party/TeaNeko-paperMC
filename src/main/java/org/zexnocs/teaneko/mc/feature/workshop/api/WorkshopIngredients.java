package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaIngredientMatcher;

import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers.anyOf;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers.custom;

/**
 * 工坊配方共用的木芯候选。每个原料格独立匹配登记物品，同阶可以混用。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.13.0
 * @version MC-1.13.0
 */
public final class WorkshopIngredients {
    public static final IFoliaIngredientMatcher SECOND_CORE = anyOf(
            custom(new NamespacedKey("teaneko", "spruce_core")),
            custom(new NamespacedKey("teaneko", "jungle_core")));
    public static final IFoliaIngredientMatcher THIRD_CORE = anyOf(
            custom(new NamespacedKey("teaneko", "oak_core")),
            custom(new NamespacedKey("teaneko", "birch_core")), custom(new NamespacedKey("teaneko", "cherry_core")),
            custom(new NamespacedKey("teaneko", "poplar_core")));

    private WorkshopIngredients() {
    }
}
