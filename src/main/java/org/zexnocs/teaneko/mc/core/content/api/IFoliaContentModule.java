package org.zexnocs.teaneko.mc.core.content.api;

import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipe;

import java.util.Collection;
import java.util.List;

/**
 * 由一个 Spring Bean 贡献一组相关内容，参数化定义可共享注入的服务与行为实现。
 * 模块只声明内容，不创建另一套容器或自行注册监听器；模块标识不限制内容的命名空间。
 * 定义及行为应保持稳定，并允许多个区域并发使用。已经由模块返回的定义无需再声明为独立 Bean。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
public interface IFoliaContentModule {
    /** @return 模块的唯一标识 */
    NamespacedKey key();

    /**
     * 在内容目录初始化时收集物品声明，此时物品运行服务尚未就绪。
     *
     * @return 不为 null 且不含 null 的物品声明集合，未贡献物品时返回空集合
     */
    default Collection<IFoliaItemDefinition> items() {
        return List.of();
    }

    /**
     * 在内容目录初始化时收集方块声明，回调中的运行服务由后续初始化器准备。
     *
     * @return 不为 null 且不含 null 的方块声明集合，未贡献方块时返回空集合
     */
    default Collection<IFoliaBlockDefinition> blocks() {
        return List.of();
    }

    /**
     * 延迟到配方服务初始化时生成工作站配方与机器加工规则，此时可创建已注册的物品作为产物。
     *
     * @param items 已初始化的物品注册表
     * @return 不为 null 且不含 null 的配方声明集合，未贡献配方时返回空集合
     */
    default Collection<? extends IFoliaRecipe> recipes(IFoliaItemRegistry items) {
        return List.of();
    }
}
