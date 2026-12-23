package org.zexnocs.teaneko.mc.core.item.interfaces;

import org.zexnocs.teaneko.mc.core.initializer.api.IFoliaInitializerDependency;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;

import java.util.List;

/**
 * 物品服务在初始化时读取的物品定义集合。声明顺序由提供者确定，标识与内容由消费方校验。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@FunctionalInterface
public interface IFoliaItemDeclarations extends IFoliaInitializerDependency {
    /**
     * @return 本次初始化发布的物品定义只读列表
     * @throws IllegalStateException 提供者尚未就绪或已关闭
     */
    List<IFoliaItemDefinition> itemDefinitions();
}
