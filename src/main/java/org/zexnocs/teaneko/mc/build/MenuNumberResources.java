package org.zexnocs.teaneko.mc.build;

import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 数字图标只生成缩小后的底图和组合入口。所有命名空间共用原版字形的三个位置，每个位置十个模型。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
final class MenuNumberResources {
    private static final String SPRITE = "teaneko:menu/digits";
    private static final String FOLDER = "item/menu/digits/";

    private MenuNumberResources() {
    }

    /**
     * 将原版字形加入物品图集。按个位、十位、百位读取模型数据，负值落入空模型以隐藏前导零。
     *
     * @param sources 已核对存在且去重的原始贴图
     * @param output 本轮菜单生成的文档，由菜单生成器统一校验与物品模型的冲突
     */
    static void generate(Set<NamespacedKey> sources, Map<String, Object> output) {
        output.put("assets/minecraft/atlases/items.json", Map.of("sources", List.of(Map.of(
                "type", "minecraft:single", "resource", "minecraft:font/ascii", "sprite", SPRITE))));
        var positions = new ArrayList<Map<String, Object>>(3);
        for (int place = 0; place < 3; place++) {
            int x = 11 - 5 * place;
            var entries = new ArrayList<Map<String, Object>>(10);
            for (int digit = 0; digit < 10; digit++) {
                String path = FOLDER + place + "/" + digit;
                // ASCII 图集每格 8×8，数字所在行的纵坐标从 3 开始。每个字形取左上角 5×7。
                var uv = List.of(digit, 3, digit + 0.625, 3.875);
                output.put("assets/teaneko/models/" + path + ".json", model(SPRITE, List.of(
                        face(x + 0.65, 0, 9.5, 4, 5.6, uv, true),
                        face(x, 0.65, 10, 4, 5.6, uv, false))));
                var glyph = Map.of("type", "minecraft:model", "model", "teaneko:" + path,
                        "tints", List.of(Map.of("type", "minecraft:constant", "value", 0xFF000000)));
                entries.add(Map.of("threshold", digit, "model", glyph));
            }
            positions.add(Map.of("type", "minecraft:range_dispatch", "property", "minecraft:custom_model_data",
                    "index", place, "entries", entries, "fallback", Map.of("type", "minecraft:empty")));
        }

        for (var source : sources) {
            var key = FoliaItemModelUtils.menuNumber(source);
            String root = "assets/" + key.namespace() + "/";
            String layer = source.namespace() + ":item/" + source.value();
            output.put(root + "models/item/" + key.value() + ".json", model(layer,
                    List.of(face(2, 4.5, 8, 12, 12, List.of(0, 0, 16, 16), false))));
            var parts = new ArrayList<Map<String, Object>>(4);
            parts.add(Map.of("type", "minecraft:model", "model", key.namespace() + ":item/" + key.value()));
            parts.addAll(positions);
            output.put(root + "items/" + key.value() + ".json",
                    Map.of("model", Map.of("type", "minecraft:composite", "models", parts)));
        }
    }

    /** 所有图层只在物品栏正面绘制，避免世界光照改变文字颜色。 */
    private static Map<String, Object> model(String sprite, List<Map<String, Object>> elements) {
        return Map.of("gui_light", "front", "textures", Map.of("layer0", sprite, "particle", "#layer0"),
                "elements", elements);
    }

    /** 只有背后的阴影面使用黑色着色，前面的白字保留原版纹理。 */
    private static Map<String, Object> face(double x, double y, double z, double width, double height,
                                            List<? extends Number> uv, boolean shadow) {
        var surface = shadow ? Map.of("texture", "#layer0", "uv", uv, "tintindex", 0)
                : Map.of("texture", "#layer0", "uv", uv);
        return Map.of("from", List.of(x, y, z), "to", List.of(x + width, y + height, z + 0.01),
                "shade", false, "faces", Map.of("south", surface));
    }
}
