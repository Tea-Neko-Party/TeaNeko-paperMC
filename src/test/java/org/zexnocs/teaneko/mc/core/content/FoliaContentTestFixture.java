package org.zexnocs.teaneko.mc.core.content;

import org.bukkit.plugin.java.JavaPlugin;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.content.api.IFoliaContentModule;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeProvider;

import java.util.Arrays;
import java.util.List;

import static org.mockito.Mockito.mock;

/**
 * 通过生产收集器构建已初始化的内容目录，供各运行服务的入口测试复用。
 *
 * @author zExNocs
 * @date 2026/12/20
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
        var loader = loader(declarations);
        loader.initialize(mock(JavaPlugin.class));
        return loader.publication();
    }

    /** 按传入顺序提供独立声明与模块，允许同一对象实现多个接口。 */
    static FoliaContentLoader loader(Object... declarations) {
        return new FoliaContentLoader(new FoliaContentCatalog(),
                definitions(declarations, IFoliaContentModule.class),
                definitions(declarations, IFoliaItemDefinition.class),
                definitions(declarations, IFoliaBlockDefinition.class),
                definitions(declarations, IFoliaRecipeProvider.class));
    }

    private static <T> List<T> definitions(Object[] declarations, Class<T> type) {
        return Arrays.stream(declarations).filter(type::isInstance).map(type::cast).toList();
    }
}
