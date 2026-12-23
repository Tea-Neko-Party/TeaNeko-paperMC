package org.zexnocs.teaneko.mc.core.recipe.api;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;

/**
 * 配方检索的两类物品。使用不同的值类型区分注册身份和普通材料，即使标识同名也不会混入对方的结果。
 * 各种具体组件要求仍由原料条件判断，并在详情中展示原样品。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
public sealed interface IFoliaRecipeItem {
    /** @return 用于排序与展示的物品标识 */
    NamespacedKey key();

    /**
     * @param items 构造带身份物品的注册表
     * @return 单件目录图标，调用方可独立修改
     */
    ItemStack icon(IFoliaItemRegistry items);

    /**
     * 只按注册身份检索，不索引对应载体。
     *
     * @param key 注册表中的物品标识
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.1.0
     * @version MC-1.1.0
     */
    record Registered(NamespacedKey key) implements IFoliaRecipeItem {
        /** {@inheritDoc} */
        @Override
        public ItemStack icon(IFoliaItemRegistry items) {
            return items.create(key, 1);
        }
    }

    /**
     * 按材料归类不携带平台身份的样品。
     *
     * @param material 原料或产物的普通材料
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.1.0
     * @version MC-1.1.0
     */
    record Vanilla(Material material) implements IFoliaRecipeItem {
        /** {@inheritDoc} */
        @Override
        public NamespacedKey key() {
            return material.getKey();
        }

        /** {@inheritDoc} */
        @Override
        public ItemStack icon(IFoliaItemRegistry items) {
            return ItemStack.of(material);
        }
    }
}
