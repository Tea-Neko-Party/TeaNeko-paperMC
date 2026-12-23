package org.zexnocs.teaneko.mc.core.content;

import org.bukkit.NamespacedKey;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.block.interfaces.IFoliaBlockDeclarations;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.interfaces.IFoliaItemDeclarations;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeProvider;
import org.zexnocs.teaneko.mc.core.recipe.interfaces.IFoliaRecipeDeclarations;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 物品、方块和配方服务的只读声明来源。目录只持有已发布的不可变快照，
 * 不参与收集扩展或调度初始化，构造时不需要任何运行服务。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@Component
public final class FoliaContentCatalog implements AutoCloseable,
        IFoliaItemDeclarations, IFoliaBlockDeclarations, IFoliaRecipeDeclarations {
    private final RegistrationSlot<Snapshot> declarations = new RegistrationSlot<>("内容目录");

    /** 在收集前认领登记，避免模块回调重入加载器。只有同包加载器可发布目录。 */
    void publish(Supplier<Snapshot> collect) {
        declarations.register(collect);
    }

    /** @return 独立声明与模块共同贡献的不可变物品定义列表 */
    @Override
    public List<IFoliaItemDefinition> itemDefinitions() {
        return declarations.requireReady().items();
    }

    /** @return 独立声明与模块共同贡献的不可变方块定义列表 */
    @Override
    public List<IFoliaBlockDefinition> blockDefinitions() {
        return declarations.requireReady().blocks();
    }

    /** @return 独立提供器与模块配方工厂组成的不可变列表 */
    @Override
    public List<IFoliaRecipeProvider> recipeProviders() {
        return declarations.requireReady().recipes();
    }

    /** @return 已收集模块的唯一标识集合 */
    public Set<NamespacedKey> moduleKeys() {
        return declarations.requireReady().moduleKeys();
    }

    /** 清理发布的目录；定义资源由拥有其运行生命周期的服务释放。 */
    @Override
    public void close() {
        declarations.close();
    }

    /**
     * 同一次初始化完整收集的声明，列表内容在发布后不再变动。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    record Snapshot(List<IFoliaItemDefinition> items, List<IFoliaBlockDefinition> blocks,
                    List<IFoliaRecipeProvider> recipes, Set<NamespacedKey> moduleKeys) {
        Snapshot {
            items = List.copyOf(items);
            blocks = List.copyOf(blocks);
            recipes = List.copyOf(recipes);
            moduleKeys = Set.copyOf(moduleKeys);
        }
    }
}
