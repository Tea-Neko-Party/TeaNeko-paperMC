package org.zexnocs.teaneko.mc.feature.itembrowser;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 浏览器分类的不可变快照。只保存图标声明和有序物品标识，物品实例留到当前页渲染时创建。
 *
 * @param name 分类展示名称
 * @param icon 图标材料
 * @param model 可选的贴图模型
 * @param keys 本分类的有序物品标识
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.0.0
 * @version MC-1.6.0
 */
record FoliaBrowserCategory(String name, Material icon, @Nullable NamespacedKey model, List<IFoliaRecipeItem> keys) {
    FoliaBrowserCategory {
        keys = List.copyOf(keys);
    }

    /**
     * 先按物品标识排序，再按分类分组。全部物品视图独立于扩展的分类标识，不占用业务名称。
     *
     * @param items 注册表已确认的模型物品与分类
     * @param declarations 扩展声明的分类图标
     * @param resolve 从语言表解析注解中的文案引用
     * @return 全部物品入口和按标识排序的非空分类
     * @throws IllegalArgumentException 分类重复、模型无效或材料不能作为物品
     */
    static List<FoliaBrowserCategory> collect(Map<NamespacedKey, String> items,
                                              Map<Class<?>, FoliaItemCategory> declarations,
                                              UnaryOperator<String> resolve) {
        var all = registered(items.keySet());
        Map<String, List<IFoliaRecipeItem>> groups = new TreeMap<>();
        for (var key : all) {
            groups.computeIfAbsent(items.get(key.key()), ignored -> new ArrayList<>()).add(key);
        }
        Map<String, FoliaBrowserCategory> icons = new HashMap<>();
        declarations.forEach((type, category) -> {
            var model = FoliaItemModelUtils.categoryModel(type, category);
            String id = category.value();
            var icon = category.icon();
            if (!icon.isItem() || icon.isAir()) {
                throw new IllegalArgumentException("分类图标必须是非空物品：" + type.getName());
            }
            String name = category.name().isBlank() ? id : resolve.apply(category.name());
            var entry = new FoliaBrowserCategory(name, icon, model, groups.getOrDefault(id, List.of()));
            if (icons.putIfAbsent(id, entry) != null) {
                throw new IllegalArgumentException("物品分类图标重复声明：" + id);
            }
        });

        var result = new ArrayList<FoliaBrowserCategory>();
        result.add(new FoliaBrowserCategory("全部物品", Material.CHEST, null, all));
        groups.forEach((id, keys) -> {
            var declared = icons.get(id);
            result.add(declared != null ? declared : new FoliaBrowserCategory(id, Material.STONE, null, keys));
        });
        return List.copyOf(result);
    }

    /** 注册物品按标识排序，浏览器创建目录时不实例化任何样品。 */
    private static List<IFoliaRecipeItem> registered(Set<NamespacedKey> keys) {
        return keys.stream().sorted(Comparator.comparing(NamespacedKey::asString))
                .<IFoliaRecipeItem>map(IFoliaRecipeItem.Registered::new).toList();
    }

    /** 玩家图鉴补充无模型的注册物品和声明涉及的普通材料，不改变管理员模型预览的范围。 */
    static List<FoliaBrowserCategory> forRecipes(List<FoliaBrowserCategory> models, Set<NamespacedKey> keys,
                                                 List<IFoliaRecipeItem> vanilla) {
        var missing = new HashSet<>(keys);
        var all = models.getFirst();
        all.keys().forEach(item -> missing.remove(item.key()));
        if (missing.isEmpty() && vanilla.isEmpty()) {
            return models;
        }
        var categories = new ArrayList<>(models);
        var everything = new ArrayList<>(registered(keys));
        everything.addAll(vanilla);
        categories.set(0, new FoliaBrowserCategory(all.name(), all.icon(), all.model(), everything));
        if (!missing.isEmpty()) {
            categories.add(new FoliaBrowserCategory("无模型物品", Material.PAPER, null, registered(missing)));
        }
        if (!vanilla.isEmpty()) {
            categories.add(new FoliaBrowserCategory("原版材料与产物", Material.CRAFTING_TABLE, null, vanilla));
        }
        return List.copyOf(categories);
    }
}
