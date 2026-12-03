package org.zexnocs.teaneko.mc.core.content;

import org.bukkit.plugin.java.JavaPlugin;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.content.api.IFoliaContentModule;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeProvider;

import static org.mockito.Mockito.mock;

/**
 * 通过真实 Spring 类型提供器构建已初始化的内容目录，供各运行服务的入口测试复用。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class FoliaContentTestFixture {
    private FoliaContentTestFixture() {
    }

    /**
     * @param declarations 模块、独立定义或配方提供器
     * @return 使用真实类型收集流程初始化的目录
     */
    public static FoliaContentCatalog catalog(Object... declarations) {
        var beans = new DefaultListableBeanFactory();
        for (int index = 0; index < declarations.length; index++) {
            beans.registerSingleton("declaration" + index, declarations[index]);
        }
        var catalog = new FoliaContentCatalog(beans.getBeanProvider(IFoliaContentModule.class),
                beans.getBeanProvider(IFoliaItemDefinition.class), beans.getBeanProvider(IFoliaBlockDefinition.class),
                beans.getBeanProvider(IFoliaRecipeProvider.class));
        catalog.initialize(mock(JavaPlugin.class));
        return catalog;
    }
}
