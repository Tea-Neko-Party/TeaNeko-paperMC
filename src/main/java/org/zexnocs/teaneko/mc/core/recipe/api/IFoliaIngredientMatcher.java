package org.zexnocs.teaneko.mc.core.recipe.api;

import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;

/**
 * 判断一个物品能否用于输入需求。扩展实现须可被不同区域并发读取，
 * 不修改收到的物品，不在匹配时访问世界、玩家或外部存储。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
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
     * 初始化时验证扩展引用，失败时阻止本次配方表发布。
     *
     * @param items 已初始化的物品注册表
     */
    default void validate(IFoliaItemRegistry items) {
    }
}
