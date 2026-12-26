package org.zexnocs.teaneko.mc.feature.itembrowser;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

/**
 * 浏览器分类的不可变快照。只保存图标声明和有序物品标识，物品实例留到当前页渲染时创建。
 *
 * @param name 分类展示名称
 * @param icon 图标材料
 * @param model 可选的贴图模型
 * @param keys 本分类的有序物品标识
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
record FoliaBrowserCategory(String name, Material icon, @Nullable NamespacedKey model, List<NamespacedKey> keys) {
    FoliaBrowserCategory {
        keys = List.copyOf(keys);
    }

    /**
     * 一次校验两个目录共用的分类外观，不在这里填入各自的物品。
     *
     * @param declarations 扩展声明的分类图标
     * @param resolve 从语言表解析注解中的文案引用
     * @return 按分类标识索引的外观
     * @throws IllegalArgumentException 分类重复、模型无效或材料不能作为物品
     */
    static Map<String, FoliaBrowserCategory> appearances(Map<Class<?>, FoliaItemCategory> declarations,
                                                         UnaryOperator<String> resolve) {
        Map<String, FoliaBrowserCategory> icons = new HashMap<>();
        String other = resolve.apply("i18n:item-browser:browser.teaneko.category.other");
        declarations.forEach((type, category) -> {
            var model = FoliaItemModelUtils.categoryModel(type, category);
            String id = category.value();
            var icon = category.icon();
            if (!icon.isItem() || icon.isAir()) {
                throw new IllegalArgumentException("分类图标必须是非空物品：" + type.getName());
            }
            String fallback = FoliaItemModel.DEFAULT_CATEGORY.equals(id) ? other : id;
            String name = category.name().isBlank() ? fallback : resolve.apply(category.name());
            var entry = new FoliaBrowserCategory(name, icon, model, List.of());
            if (icons.putIfAbsent(id, entry) != null) {
                throw new IllegalArgumentException("物品分类图标重复声明：" + id);
            }
        });

        icons.putIfAbsent(FoliaItemModel.DEFAULT_CATEGORY,
                new FoliaBrowserCategory(other, Material.STONE, null, List.of()));
        return Map.copyOf(icons);
    }

    /**
     * 同一份目录声明同时决定分类和全部物品的可见范围。
     *
     * @param items 当前目录收录的注册物品及所属分类
     * @param icons 共用的分类外观
     * @param allName 全部物品入口名称
     * @return 全部物品入口和按标识排序的非空分类
     */
    static List<FoliaBrowserCategory> collect(Map<NamespacedKey, String> items,
                                              Map<String, FoliaBrowserCategory> icons, String allName) {
        var all = items.keySet().stream().sorted(Comparator.comparing(NamespacedKey::asString)).toList();
        Map<String, List<NamespacedKey>> groups = new TreeMap<>();
        for (var key : all) {
            groups.computeIfAbsent(items.get(key), ignored -> new ArrayList<>()).add(key);
        }
        var result = new ArrayList<FoliaBrowserCategory>();
        result.add(new FoliaBrowserCategory(allName, Material.CHEST, null, all));
        groups.forEach((id, keys) -> {
            var declared = icons.get(id);
            result.add(declared == null ? new FoliaBrowserCategory(id, Material.STONE, null, keys)
                    : new FoliaBrowserCategory(declared.name(), declared.icon(), declared.model(), keys));
        });
        return List.copyOf(result);
    }
}
