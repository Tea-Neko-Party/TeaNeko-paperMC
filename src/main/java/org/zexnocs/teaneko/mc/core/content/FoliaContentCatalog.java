package org.zexnocs.teaneko.mc.core.content;

import org.bukkit.NamespacedKey;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.content.api.IFoliaContentModule;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeProvider;

import java.util.*;

/**
 * 在初始化阶段收集模块与独立声明，并一次性发布内容目录。
 * 构造期间只保存 Spring 提供器，不提前创建定义，允许定义反向注入尚未初始化的运行服务。
 * 物品、方块和配方的语义校验继续由各自服务负责，运行期查询不再访问容器。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@TeaNekoInitializer(priority = 800)
public final class FoliaContentCatalog implements ITeaNekoInitializer {
    private final ObjectProvider<IFoliaContentModule> modules;
    private final ObjectProvider<IFoliaItemDefinition> items;
    private final ObjectProvider<IFoliaBlockDefinition> blocks;
    private final ObjectProvider<IFoliaRecipeProvider> recipes;
    private volatile @Nullable Snapshot snapshot;

    /**
     * @param modules 模块声明提供器，初始化前不展开
     * @param items 独立物品定义提供器
     * @param blocks 独立方块定义提供器
     * @param recipes 独立配方声明提供器
     */
    public FoliaContentCatalog(ObjectProvider<IFoliaContentModule> modules,
                               ObjectProvider<IFoliaItemDefinition> items,
                               ObjectProvider<IFoliaBlockDefinition> blocks,
                               ObjectProvider<IFoliaRecipeProvider> recipes) {
        this.modules = modules;
        this.items = items;
        this.blocks = blocks;
        this.recipes = recipes;
    }

    /**
     * 在 Global 生命周期中收集声明，任一模块失败时不发布部分目录。
     * 此阶段只保留配方工厂，实际规则在物品服务就绪后创建。
     *
     * @param plugin 当前插件
     * @throws IllegalStateException 已初始化、模块标识重复或声明包含空值时抛出
     * @throws NullPointerException 模块未提供标识时抛出
     */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (snapshot != null) {
            throw new IllegalStateException("内容目录已经初始化。");
        }
        List<IFoliaItemDefinition> collectedItems = new ArrayList<>(items.orderedStream().toList());
        List<IFoliaBlockDefinition> collectedBlocks = new ArrayList<>(blocks.orderedStream().toList());
        List<IFoliaRecipeProvider> collectedRecipes = new ArrayList<>(recipes.orderedStream().toList());
        Set<NamespacedKey> moduleKeys = new HashSet<>();
        for (IFoliaContentModule module : modules.orderedStream().toList()) {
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
        snapshot = new Snapshot(List.copyOf(collectedItems), List.copyOf(collectedBlocks),
                List.copyOf(collectedRecipes), Set.copyOf(moduleKeys));
    }

    /** @return 独立声明与模块共同贡献的不可变物品定义列表 */
    public List<IFoliaItemDefinition> itemDefinitions() {
        return requireReady().items();
    }

    /** @return 独立声明与模块共同贡献的不可变方块定义列表 */
    public List<IFoliaBlockDefinition> blockDefinitions() {
        return requireReady().blocks();
    }

    /** @return 独立提供器与模块配方工厂组成的不可变列表 */
    public List<IFoliaRecipeProvider> recipeProviders() {
        return requireReady().recipes();
    }

    /** @return 已收集模块的唯一标识集合 */
    public Set<NamespacedKey> moduleKeys() {
        return requireReady().moduleKeys();
    }

    /** 清理发布的目录；定义资源由拥有其运行生命周期的服务释放。 */
    @Override
    public synchronized void close() {
        snapshot = null;
    }

    /** @return 已发布的完整目录，未初始化或关闭时明确报告不可用 */
    private Snapshot requireReady() {
        Snapshot current = snapshot;
        if (current == null) {
            throw new IllegalStateException("内容目录尚未初始化或已经关闭。");
        }
        return current;
    }

    /**
     * 同一次初始化完整收集的声明，列表内容在发布后不再变动。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Snapshot(List<IFoliaItemDefinition> items, List<IFoliaBlockDefinition> blocks,
                            List<IFoliaRecipeProvider> recipes, Set<NamespacedKey> moduleKeys) {
    }
}
