package org.zexnocs.teaneko.mc.feature.itembrowser;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.menu.FoliaLargeChestMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaPagedMenu;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiFunction;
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
 * @version MC-1.10.0
 */
record FoliaBrowserCategory(String name, Material icon, @Nullable NamespacedKey model, List<NamespacedKey> keys) {
    FoliaBrowserCategory {
        keys = List.copyOf(keys);
    }

    /** @return 分类图标和物品列表共用的标题 */
    Component title() {
        return Component.text(name, NamedTextColor.GOLD);
    }

    /**
     * 普通分页与增强检索共用本分类已筛选的物品及入口指定的动作。
     *
     * @param menus 当前窗口所属的菜单服务
     * @param names 注册时发布的公开名称快照
     * @param renderer 当前入口的物品按钮工厂
     * @param back 返回来源分类页的按钮
     * @return 按物品标识和公开名称检索的列表，未公开模型仅按标识检索
     */
    FoliaLargeChestMenu<NamespacedKey> listing(FoliaMenuService menus, Map<NamespacedKey, String> names,
            BiFunction<NamespacedKey, Integer, FoliaMenuButton> renderer, FoliaMenuButton back) {
        var pages = new FoliaPagedMenu<>(menus, FoliaMenu.DEFAULT_ROWS, title(), keys, renderer, back);
        return new FoliaLargeChestMenu<>(pages, key -> {
            var label = names.get(key);
            return label == null ? key.asString() : label + " " + key.asString();
        });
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
