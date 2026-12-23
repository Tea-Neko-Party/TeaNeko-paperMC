package org.zexnocs.teaneko.mc.core.block.interfaces;

import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.initializer.api.IFoliaInitializerDependency;

import java.util.List;

/**
 * 方块服务在初始化时读取的方块定义集合。声明顺序由提供者确定，标识与内容由消费方校验。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@FunctionalInterface
public interface IFoliaBlockDeclarations extends IFoliaInitializerDependency {
    /**
     * @return 本次初始化发布的方块定义只读列表
     * @throws IllegalStateException 提供者尚未就绪或已关闭
     */
    List<IFoliaBlockDefinition> blockDefinitions();
}
