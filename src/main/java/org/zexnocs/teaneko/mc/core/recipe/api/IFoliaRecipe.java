package org.zexnocs.teaneko.mc.core.recipe.api;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/**
 * 机器加工与原版工作站共用的声明。提供器使用相应的不可变配方类型，注册和浏览读取同一份数据。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
public interface IFoliaRecipe {
    /** @return 跨工作站和机器唯一的配方标识 */
    NamespacedKey id();

    /** @return 有序的原料与催化剂需求，有序合成按行跳过空格 */
    List<FoliaIngredient> inputs();

    /** @return 此次制作的全部产物副本 */
    List<ItemStack> outputs();
}
