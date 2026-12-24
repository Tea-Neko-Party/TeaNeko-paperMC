package org.zexnocs.teaneko.mc.build;

import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.render.api.FoliaPrivateLabel;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 菜单图标与世界标牌共用原版数字图集。各入口有独立的位置数、底图和着色。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.6.0
 * @version MC-1.8.0
 */
final class MenuNumberResources {
    private static final String SPRITE = "teaneko:menu/digits";

    private MenuNumberResources() {
    }

    /**
     * 将原版字形加入物品图集。按从低到高的次序读取模型数据，负值落入空模型以隐藏前导零。
     *
     * @param sources 已核对存在且去重的原始贴图
     * @param labels 是否为方块创建独立的四位标牌入口
     * @param output 本轮菜单生成的文档，由菜单生成器统一校验与物品模型的冲突
     */
    static void generate(Set<NamespacedKey> sources, boolean labels, Map<String, Object> output) {
        output.put("assets/minecraft/atlases/items.json", Map.of("sources", List.of(Map.of(
                "type", "minecraft:single", "resource", "minecraft:font/ascii", "sprite", SPRITE))));
        if (labels) {
            var key = FoliaPrivateLabel.NUMBER_MODEL;
            output.put("assets/" + key.namespace() + "/items/" + key.value() + ".json",
                    Map.of("model", Map.of("type", "minecraft:composite", "models", positions(output, true))));
        }
        if (sources.isEmpty()) {
            return;
        }
        var positions = positions(output, false);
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

    /** 世界标牌只画深色数字，四位平分模型宽度。菜单沿用三位白字与阴影。 */
    private static List<Map<String, Object>> positions(Map<String, Object> output, boolean label) {
        var positions = new ArrayList<Map<String, Object>>();
        for (int place = 0; place < (label ? 4 : 3); place++) {
            int x = 11 - 5 * place;
            var entries = new ArrayList<Map<String, Object>>(10);
            for (int digit = 0; digit < 10; digit++) {
                String path = (label ? "item/render/digits/" : "item/menu/digits/") + place + "/" + digit;
                // ASCII 图集每格 8×8，数字所在行的纵坐标从 3 开始。每个字形取左上角 5×7。
                var uv = List.of(digit, 3, digit + 0.625, 3.875);
                var faces = label
                        ? List.of(face(12.25 - 4 * place, 16.0 / 3, 8, 3.5, 16.0 / 3, uv, true))
                        : List.of(face(x + 0.65, 0, 9.5, 4, 5.6, uv, true),
                                face(x, 0.65, 10, 4, 5.6, uv, false));
                output.put("assets/teaneko/models/" + path + ".json", model(SPRITE, faces));
                // 深色仓牌直接显示浅色数字。菜单只有阴影层使用染色，继续保留黑色投影。
                int color = label ? 0xFFFFF2C4 : 0xFF000000;
                var glyph = Map.of("type", "minecraft:model", "model", "teaneko:" + path,
                        "tints", List.of(Map.of("type", "minecraft:constant", "value", color)));
                entries.add(Map.of("threshold", digit, "model", glyph));
            }
            positions.add(Map.of("type", "minecraft:range_dispatch", "property", "minecraft:custom_model_data",
                    "index", place, "entries", entries, "fallback", Map.of("type", "minecraft:empty")));
        }

        return positions;
    }

    /** 仅绘制正面字形，菜单预览使用正面光照。 */
    private static Map<String, Object> model(String sprite, List<Map<String, Object>> elements) {
        return Map.of("gui_light", "front", "textures", Map.of("layer0", sprite, "particle", "#layer0"),
                "elements", elements);
    }

    /** 标牌字形与菜单阴影使用固定深色，菜单前景字保留原版纹理。 */
    private static Map<String, Object> face(double x, double y, double z, double width, double height,
                                            List<? extends Number> uv, boolean tinted) {
        var surface = tinted ? Map.of("texture", "#layer0", "uv", uv, "tintindex", 0)
                : Map.of("texture", "#layer0", "uv", uv);
        return Map.of("from", List.of(x, y, z), "to", List.of(x + width, y + height, z + 0.01),
                "shade", false, "faces", Map.of("south", surface));
    }
}
