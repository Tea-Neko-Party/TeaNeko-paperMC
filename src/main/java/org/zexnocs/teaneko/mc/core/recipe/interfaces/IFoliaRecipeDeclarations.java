package org.zexnocs.teaneko.mc.core.recipe.interfaces;

import org.zexnocs.teaneko.mc.core.initializer.api.IFoliaInitializerDependency;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeProvider;

import java.util.List;

/**
 * 配方服务在初始化时读取的配方工厂集合。收集时不调用工厂，物品注册完成后才生成配方。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@FunctionalInterface
public interface IFoliaRecipeDeclarations extends IFoliaInitializerDependency {
    /**
     * @return 本次初始化发布的配方工厂只读列表
     * @throws IllegalStateException 提供者尚未就绪或已关闭
     */
    List<IFoliaRecipeProvider> recipeProviders();
}
