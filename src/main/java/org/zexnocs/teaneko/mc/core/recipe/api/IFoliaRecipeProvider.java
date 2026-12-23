package org.zexnocs.teaneko.mc.core.recipe.api;

import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;

import java.util.Collection;

/**
 * 由 Spring 扩展统一声明工作站配方和机器加工规则，在物品服务完成初始化后读取一次。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
@FunctionalInterface
public interface IFoliaRecipeProvider {
    /**
     * @param items 已初始化的物品注册表，可用于构造自定义产物
     * @return 此扩展声明的 {@link FoliaProcessingRecipe} 和 {@link FoliaStationRecipe}
     */
    Collection<? extends IFoliaRecipe> recipes(IFoliaItemRegistry items);
}
