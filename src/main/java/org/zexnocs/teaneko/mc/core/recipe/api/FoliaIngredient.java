package org.zexnocs.teaneko.mc.core.recipe.api;

import java.util.Objects;

/**
 * 配方中一项可跨槽合并的物品需求。催化剂也占用匹配数量，但在成功提交后保留。
 *
 * @param matcher 可接受的物品条件
 * @param amount 一次加工所需数量
 * @param consumed 成功加工后是否扣除这项需求
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaIngredient(IFoliaIngredientMatcher matcher, int amount, boolean consumed) {
    /** @throws IllegalArgumentException 数量小于一时抛出 */
    public FoliaIngredient {
        Objects.requireNonNull(matcher, "原料条件不能为空。");
        if (amount <= 0) {
            throw new IllegalArgumentException("原料需求数量必须为正数。");
        }
    }
}
