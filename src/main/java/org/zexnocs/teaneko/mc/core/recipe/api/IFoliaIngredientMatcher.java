package org.zexnocs.teaneko.mc.core.recipe.api;

import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;

import java.util.List;

/**
 * 判断一个物品能否用于输入需求。扩展实现须可被不同区域并发读取，
 * 不修改收到的物品，不在匹配时访问世界、玩家或外部存储。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
@FunctionalInterface
public interface IFoliaIngredientMatcher {
    /**
     * @param stack 非空的物品快照
     * @param items 当前物品注册表
     * @return 是否满足本需求的物品条件
     */
    boolean matches(ItemStack stack, IFoliaItemRegistry items);

    /**
     * 初始化时列出浏览用的代表物品。只有显式列出的特殊物品身份可以通过该原料条件，
     * 实际投入时仍会调用匹配逻辑。无样品的自定义条件仅适用于普通原料的机器加工。
     *
     * @param items 已初始化的物品注册表
     * @return 独立的样品副本，数量由配方需求决定
     */
    default List<ItemStack> examples(IFoliaItemRegistry items) {
        return List.of();
    }

    /**
     * 初始化时验证扩展引用，失败时阻止本次配方表发布。
     *
     * @param items 已初始化的物品注册表
     */
    default void validate(IFoliaItemRegistry items) {
    }
}
