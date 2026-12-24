package org.zexnocs.teaneko.mc.build;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.api.FoliaMenuIcons;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 按声明生成菜单平面模型。图层只引用已校验的纹理，避免重复打包 PNG 或在运行时合图。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.6.0
 * @version MC-1.8.0
 */
final class MenuIconResources {
    private final Map<String, Object> generated = new TreeMap<>();
    private final Set<NamespacedKey> numbered = new LinkedHashSet<>();
    private boolean labels;

    /** 先展开明确的阶段或静态来源，再核对所有引用是否对应原图。 */
    void bind(Class<?> type, @Nullable FoliaMenuIcons icons, Set<NamespacedKey> bases, int count,
              List<FoliaViewModel> views, Set<NamespacedKey> textures) {
        // 基础层可以附带私有标牌，独立世界模型无需另外声明菜单图标。
        labels |= views.stream().anyMatch(view -> !view.value().isEmpty() && !view.detail());
        if (icons == null) {
            return;
        }
        var sources = new LinkedHashSet<NamespacedKey>();
        for (String id : icons.value()) {
            sources.add(FoliaItemModelUtils.parse(id, type.getName()));
        }
        for (int stage : icons.stages()) {
            if (stage < 0 || stage >= count) {
                throw new IllegalArgumentException(type.getName() + " 的菜单图标阶段未声明：" + stage);
            }
            for (var base : bases) {
                sources.add(FoliaItemModelUtils.stage(base, stage));
            }
        }
        var numbers = icons.numbered();
        for (String id : numbers) {
            var source = FoliaItemModelUtils.parse(id, type.getName());
            if (!textures.contains(source)) {
                throw new IllegalArgumentException(type.getName() + " 缺少数字图标贴图：" + source);
            }
            numbered.add(source);
        }
        if (sources.isEmpty() && numbers.length == 0) {
            for (var view : views) {
                if (!view.value().isEmpty()) {
                    sources.add(FoliaItemModelUtils.parse(view.value(), type.getName()));
                }
            }
        }
        if (sources.isEmpty()) {
            if (numbers.length == 0 || !icons.focus().isEmpty()) {
                throw new IllegalArgumentException(type.getName() + " 未提供普通或焦点菜单图标来源。");
            }
            return;
        }
        var focus = icons.focus().isEmpty() ? null : FoliaItemModelUtils.parse(icons.focus(), type.getName());
        if (focus != null && !textures.contains(focus)) {
            throw new IllegalArgumentException(type.getName() + " 缺少菜单焦点贴图：" + focus);
        }
        for (var source : sources) {
            if (!textures.contains(source)) {
                throw new IllegalArgumentException(type.getName() + " 缺少菜单图标贴图：" + source);
            }
            String layer = source.namespace() + ":item/" + source.value();
            add(FoliaItemModelUtils.menuIcon(source, false), Map.of("layer0", layer));
            if (focus != null) {
                add(FoliaItemModelUtils.menuIcon(source, true), Map.of("layer0", layer,
                        "layer1", focus.namespace() + ":item/" + focus.value()));
            }
        }
    }

    private void add(NamespacedKey key, Map<String, String> layers) {
        String root = "assets/" + key.namespace() + "/";
        String model = key.namespace() + ":item/" + key.value();
        var doc = Map.of("parent", "minecraft:item/generated", "textures", layers);
        var previous = generated.putIfAbsent(root + "models/item/" + key.value() + ".json", doc);
        if (previous != null && !previous.equals(doc)) {
            throw new IllegalArgumentException("菜单模型声明冲突：" + key);
        }
        generated.put(root + "items/" + key.value() + ".json",
                Map.of("model", Map.of("type", "minecraft:model", "model", model)));
    }

    void addModels(Map<String, Object> documents) {
        if (labels || !numbered.isEmpty()) {
            MenuNumberResources.generate(numbered, labels, generated);
        }
        generated.forEach((file, content) -> {
            if (documents.putIfAbsent(file, content) != null) {
                throw new IllegalArgumentException("菜单图标与已有模型冲突：" + file);
            }
        });
    }
}
