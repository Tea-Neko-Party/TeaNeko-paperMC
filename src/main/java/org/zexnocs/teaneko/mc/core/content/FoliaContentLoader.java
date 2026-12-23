package org.zexnocs.teaneko.mc.core.content;

import org.bukkit.NamespacedKey;
import org.bukkit.plugin.java.JavaPlugin;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.content.api.IFoliaContentModule;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeProvider;

import java.util.*;

/**
 * 接收 Spring 按顺序装配的模块与独立定义，在 Global 初始化阶段校验并统一发布。
 * 运行服务只读取目录，因此扩展可以直接注入运行服务，构造时无需展开其他扩展。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@TeaNekoInitializer(priority = 800)
public final class FoliaContentLoader implements ITeaNekoInitializer {
    private final FoliaContentCatalog catalog;
    private final List<IFoliaContentModule> modules;
    private final List<IFoliaItemDefinition> items;
    private final List<IFoliaBlockDefinition> blocks;
    private final List<IFoliaRecipeProvider> recipes;

    /**
     * @param catalog 由运行服务共享的声明目录
     * @param modules 组合内容模块
     * @param items 独立物品定义
     * @param blocks 独立方块定义
     * @param recipes 独立配方提供器
     */
    public FoliaContentLoader(FoliaContentCatalog catalog, List<IFoliaContentModule> modules,
                              List<IFoliaItemDefinition> items, List<IFoliaBlockDefinition> blocks,
                              List<IFoliaRecipeProvider> recipes) {
        this.catalog = catalog;
        this.modules = List.copyOf(modules);
        this.items = List.copyOf(items);
        this.blocks = List.copyOf(blocks);
        this.recipes = List.copyOf(recipes);
    }

    /** @return 本初始化器负责发布的目录，物品、方块、配方声明共用同一就绪条件 */
    @Override
    public FoliaContentCatalog publication() {
        return catalog;
    }

    /**
     * 只收集配方工厂，配方内容等物品服务就绪后再创建。
     *
     * @param plugin 当前插件
     * @throws IllegalStateException 已初始化、模块标识重复或声明包含空值
     * @throws NullPointerException 模块未提供标识
     */
    @Override
    public void initialize(JavaPlugin plugin) {
        catalog.publish(this::collect);
    }

    /** @return 从本次模块回调收集的声明，配方工厂延迟到配方服务初始化时调用 */
    private FoliaContentCatalog.Snapshot collect() {
        List<IFoliaItemDefinition> collectedItems = new ArrayList<>(items);
        List<IFoliaBlockDefinition> collectedBlocks = new ArrayList<>(blocks);
        List<IFoliaRecipeProvider> collectedRecipes = new ArrayList<>(recipes);
        Set<NamespacedKey> moduleKeys = new HashSet<>();
        for (IFoliaContentModule module : modules) {
            NamespacedKey key = Objects.requireNonNull(module.key(), "内容模块标识不能为空。");
            if (!moduleKeys.add(key)) {
                throw new IllegalStateException("内容模块标识重复：" + key);
            }
            var declaredItems = module.items();
            if (declaredItems == null || declaredItems.stream().anyMatch(Objects::isNull)) {
                throw new IllegalStateException("内容模块的物品声明包含空值：" + key);
            }
            var declaredBlocks = module.blocks();
            if (declaredBlocks == null || declaredBlocks.stream().anyMatch(Objects::isNull)) {
                throw new IllegalStateException("内容模块的方块声明包含空值：" + key);
            }
            collectedItems.addAll(declaredItems);
            collectedBlocks.addAll(declaredBlocks);
            collectedRecipes.add(module::recipes);
        }
        return new FoliaContentCatalog.Snapshot(collectedItems, collectedBlocks, collectedRecipes, moduleKeys);
    }

    /** 撤回本次目录，运行资源由对应服务先行关闭。 */
    @Override
    public void close() {
        catalog.close();
    }
}
