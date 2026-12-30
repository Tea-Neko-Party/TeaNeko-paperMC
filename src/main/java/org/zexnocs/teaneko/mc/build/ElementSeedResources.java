package org.zexnocs.teaneko.mc.build;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.feature.breeding.ElementSeedAppearance;
import org.zexnocs.teaneko.mc.feature.breeding.ElementSeedAppearance.Kind;
import org.zexnocs.teaneko.mc.feature.breeding.ElementSeedAppearance.Part;
import org.zexnocs.teaneko.view.ViewCatalog.Role;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 按噬元种原画的遮挡顺序分配可见像素。固定枝叶、冠芯和两侧分别烘焙，交叉面的正反两侧均正读原画。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
final class ElementSeedResources {
    private final Path root;
    private final JsonNode anchors;
    private final JsonNode layout;
    private final Map<String, Map<Integer, Integer>> colors = new HashMap<>();
    private final Map<String, int[]> originals = new HashMap<>();
    private final Map<IntBuffer, String> textures = new HashMap<>();

    /** 七档色板只映射有索引的风色，茎线、透明区和原有同名冠饰均保持原色。 */
    private ElementSeedResources(Path root) throws IOException {
        this.root = root;
        var json = new JsonMapper();
        var growth = json.readTree(Files.readString(root.resolve("growth/anchors.json")));
        anchors = growth.required("sizes").required("16");
        layout = json.readTree(Files.readString(root.resolve("growth/tiers/anchors.json"))).required("sizes").required("16");
        var palette = json.readTree(Files.readString(root.resolve("ratios/palette.json")));
        var source = palette.required(growth.required("maskSource").asString());
        for (String name : List.of("wind", "water", "fire", "earth", "order", "change", "dim", "soft")) {
            var target = (name.equals("dim") || name.equals("soft") ? growth : palette).required(name);
            var shades = new HashMap<Integer, Integer>();
            for (int i = 0; i < 7; i++) {
                int from = Integer.decode(source.required(i).asString());
                int to = Integer.decode(target.required(i).asString());
                shades.put(0xff000000 | from, 0xff000000 | to);
            }
            colors.put(name, shades);
        }
    }

    /**
     * @param root 原画目录，仅按定位表及部件声明读取 16 档
     * @param documents 同批生成的物品入口和模型
     * @param files 同批生成的二进制文件
     * @throws IOException 原件读取或分片编码失败
     * @throws IllegalArgumentException 贴图、部件或资源路径有冲突
     */
    static void generate(Path root, Map<String, Object> documents, Map<String, byte[]> files) throws IOException {
        var art = new ElementSeedResources(root);
        var groups = ElementSeedAppearance.parts().stream().collect(Collectors.groupingBy(
                part -> List.of(part.stage(), part.tier()), LinkedHashMap::new, Collectors.toList()));
        for (var parts : groups.values()) {
            art.generateStage(parts, documents, files);
        }
    }

    /** 先取同类侧件的覆盖并集，再把未被当次图案遮住的暗须、托枝等底色交给对应部件。 */
    private void generateStage(List<Part> parts, Map<String, Object> documents, Map<String, byte[]> files)
            throws IOException {
        var first = parts.getFirst();
        int stage = first.stage();
        int tier = first.tier();
        var flower = base(stage, tier);
        var canvas = backdrop(tier, flower);
        int x = layout.required("main").required(0).asInt();
        int y = layout.required("main").required(1).asInt();
        int[] behind = canvas.getRGB(x, y, 16, 16, null, 0, 16);
        var dynamic = new boolean[256];
        var owners = new EnumMap<Kind, Role[]>(Kind.class);
        var layers = new LinkedHashMap<Part, int[]>();
        for (var part : parts) {
            int[] pixels = foreground(part, flower);
            if (layers.putIfAbsent(part, pixels) != null) {
                throw new IllegalArgumentException("噬元种部件重复：" + part.key());
            }
            var sides = owners.computeIfAbsent(part.kind(), ignored -> new Role[256]);
            for (int i = 0; i < pixels.length; i++) {
                if (pixels[i] == 0) {
                    continue;
                }
                dynamic[i] = true;
                canvas.setRGB(x + i % 16, y + i / 16, 0);
                if (part.role() != Role.DECORATION) {
                    if (sides[i] != null && sides[i] != part.role()) {
                        throw new IllegalArgumentException("噬元种左右件重叠：" + part.key() + "，像素 " + i);
                    }
                    sides[i] = part.role();
                }
            }
        }

        for (var part : parts) {
            Kind sideKind = switch (part.kind()) {
                case SPLIT -> Kind.HALF;
                case BALANCED -> stage == 6 ? Kind.SOFT : Kind.MASK;
                default -> part.kind();
            };
            var sides = owners.get(sideKind);
            var pixels = layers.get(part);
            for (int i = 0; i < pixels.length; i++) {
                Role owner = sides == null || sides[i] == null ? Role.DECORATION : sides[i];
                if (!dynamic[i] || part.role() != owner) {
                    pixels[i] = 0;
                } else if (pixels[i] == 0) {
                    pixels[i] = behind[i];
                }
            }
            writeModel(part, canvas, x, y, pixels, documents, files);
        }
    }

    /** 清除盖章前已有的光点，避免空储仍显示旧元素。幼芯三项以上并首时沿用原图青芯。 */
    private int[] base(int stage, int tier) throws IOException {
        if (stage == 7) {
            if (tier == 0) {
                return read("ratios/16/base");
            }
            int[] base = read("16/evolved");
            overlay(base, read("growth/16/evolved_dim"), false);
            return base;
        }
        int[] base = read("16/stages/" + stage);
        if (stage == 6) {
            var erase = anchors.required("stage6EraseLeft");
            for (int i = 0; i < 256; i++) {
                if (inside(erase, i)) {
                    base[i] = 0;
                    base[i ^ 15] = 0;
                }
            }
        }
        if (tier > 0) {
            var calyx = read("growth/16/calyx_" + stage);
            overlay(base, calyx, false);
            overlay(base, calyx, true);
        }
        return base;
    }

    /** 副花在整个画布上镜像，主花与两侧附属件始终按局部 16×16 定位。 */
    private BufferedImage backdrop(int tier, int[] flower) throws IOException {
        var size = layout.required("canvas");
        var canvas = new BufferedImage(size.required(0).asInt(), size.required(1).asInt(), BufferedImage.TYPE_INT_ARGB);
        for (var name : List.of("fan", "high", "low", "main")) {
            if (!name.equals("main") && tier < (name.equals("low") ? 2 : 3)) {
                continue;
            }
            var layer = name.equals("main") ? flower : read("growth/tiers/16/" + name);
            int x = layout.required(name).required(0).asInt();
            int y = layout.required(name).required(1).asInt();
            for (int i = 0; i < layer.length; i++) {
                if (layer[i] != 0) {
                    canvas.setRGB(x + i % 16, y + i / 16, layer[i]);
                    if (name.equals("high") || name.equals("low")) {
                        canvas.setRGB(canvas.getWidth() - 1 - x - i % 16, y + i / 16, layer[i]);
                    }
                }
            }
        }
        return canvas;
    }

    /** 每个前景只含自身覆盖的颜色，露底和跨件遮挡统一在分配可见像素时处理。 */
    private int[] foreground(Part part, int[] flower) throws IOException {
        int[] pixels = new int[256];
        int stage = part.stage();
        boolean right = part.role() == Role.EXTRA_B;
        boolean evolved = part.tier() > 0;
        String tone = part.tone();
        Kind kind = part.kind();
        if (kind == Kind.MASK || kind == Kind.BALANCED) {
            if (stage == 7) {
                var lit = read(evolved ? "16/evolved" : "ratios/16/balanced");
                if (kind == Kind.BALANCED) {
                    for (int i = 0; i < 256; i++) {
                        if (lit[i] != flower[i]) {
                            pixels[i] = lit[i];
                        }
                    }
                } else {
                    var slots = anchors.required(evolved ? "evolvedSlots" : "earlySlots");
                    var keys = right ? List.of("fire", "earth", "change") : List.of("water", "wind", "order");
                    int mask = Integer.parseInt(tone);
                    for (int bit = 0; bit < keys.size(); bit++) {
                        if ((mask & (1 << bit)) != 0) {
                            var slot = slots.required(keys.get(bit));
                            for (int i = 0; i < 256; i++) {
                                if (inside(slot, i)) {
                                    pixels[i] = lit[i];
                                }
                            }
                        }
                    }
                }
            }
            return pixels;
        }
        if (part.role() == Role.DECORATION) {
            if (kind == Kind.DIM && stage < 7) {
                pixels = heart(part, "dim");
            } else if (kind == Kind.COLOR) {
                if (stage == 7) {
                    pixels = read("ratios/16/crown/" + tone);
                    for (int i = 0; i < 256; i++) {
                        if (evolved ? !inside(anchors.required("evolvedCrown"), i) : flower[i] != 0) {
                            pixels[i] = 0;
                        }
                    }
                }
                overlay(pixels, heart(part, tone), false);
            }
            return pixels;
        }
        if (stage == 6) {
            overlay(pixels, tint("growth/16/point", kind == Kind.SOFT ? "soft" : tone), right);
        } else if (stage == 7) {
            var ornament = read("ratios/16/side/" + tone);
            if (evolved) {
                overlay(pixels, tint("growth/16/evolved_tips", tone), right);
            }
            for (int i = 0; i < 256; i++) {
                if (evolved ? !inside(anchors.required("evolvedSideLeft"), i) : flower[right ? i ^ 15 : i] != 0) {
                    ornament[i] = 0;
                }
            }
            overlay(pixels, ornament, right);
            overlay(pixels, tint(evolved ? "growth/16/evolved_vein" : "ratios/16/vein", tone), right);
        }
        if (kind == Kind.HALF) {
            overlay(pixels, heart(part, tone), false);
        }
        return pixels;
    }

    /** 幼芯先裁再移。双强只取本侧的原位像素，进化旋芯按指定点分组，未选的第五点露暗底。 */
    private int[] heart(Part part, String tone) throws IOException {
        boolean spiral = part.stage() == 7 && part.tier() > 0;
        var source = part.stage() < 7 ? "growth/16/bud_heart" : spiral ? "growth/16/evolved_heart" : "ratios/16/heart";
        int[] heart = tint(source, tone);
        if (part.stage() == 5) {
            var bud = anchors.required("stage5Heart");
            var offset = bud.required("offset");
            int delta = offset.required(0).asInt() + offset.required(1).asInt() * 16;
            int[] moved = new int[256];
            for (int i = 0; i < 256; i++) {
                if (inside(bud.required("clip"), i)) {
                    moved[i + delta] = heart[i];
                }
            }
            heart = moved;
        }
        if (part.kind() != Kind.HALF) {
            return heart;
        }
        boolean right = part.role() == Role.EXTRA_B;
        if (spiral) {
            int[] half = new int[256];
            for (var point : anchors.required("evolvedSplitHeart").required(right ? "right" : "left")) {
                int i = point.required(0).asInt() + point.required(1).asInt() * 16;
                half[i] = heart[i];
            }
            return half;
        }
        for (int i = 0; i < 256; i++) {
            if ((i % 16 >= 8) != right) {
                heart[i] = 0;
            }
        }
        return heart;
    }

    private static boolean inside(JsonNode box, int i) {
        return i % 16 >= box.required(0).asInt() && i % 16 < box.required(2).asInt()
                && i / 16 >= box.required(1).asInt() && i / 16 < box.required(3).asInt();
    }

    /** 16 像素行的低四位为横坐标，异或 15 即在原行镜像。 */
    private static void overlay(int[] target, int[] source, boolean mirror) {
        for (int i = 0; i < source.length; i++) {
            if (source[i] != 0) {
                target[mirror ? i ^ 15 : i] = source[i];
            }
        }
    }

    private int[] tint(String name, String tone) throws IOException {
        var shades = colors.get(tone);
        int[] layer = read(name);
        for (int i = 0; i < layer.length; i++) {
            layer[i] = shades.getOrDefault(layer[i], layer[i]);
        }
        return layer;
    }

    /** 原件只解码一次。覆盖运算要求像素全透明或全实色，透明像素归零以免残留颜色参与覆盖。 */
    private int[] read(String name) throws IOException {
        var pixels = originals.get(name);
        if (pixels == null) {
            var file = root.resolve(name + ".png");
            var image = ImageIO.read(file.toFile());
            if (image == null || image.getWidth() != 16 || image.getHeight() != 16) {
                throw new IllegalArgumentException("噬元种原件须为 16×16 图片：" + file);
            }
            pixels = image.getRGB(0, 0, 16, 16, null, 0, 16);
            for (int i = 0; i < pixels.length; i++) {
                int alpha = pixels[i] >>> 24;
                if (alpha == 0) {
                    pixels[i] = 0;
                } else if (alpha != 255) {
                    throw new IllegalArgumentException("噬元种原件含半透明像素：" + file);
                }
            }
            originals.put(name, pixels);
        }
        return pixels.clone();
    }

    /** 固定轮廓只随中件输出。宽幅部分分片，局部件始终保留原位透明边。 */
    private void writeModel(Part part, BufferedImage canvas, int x, int y, int[] pixels,
                            Map<String, Object> documents, Map<String, byte[]> files) throws IOException {
        var key = part.key();
        String root = "assets/" + key.namespace() + "/";
        String model = key.namespace() + ":item/" + key.value();
        var aliases = new LinkedHashMap<String, String>();
        var elements = new ArrayList<Object>();
        if (part.role() == Role.DECORATION) {
            int start = part.tier() < 2 ? x : 0;
            for (int top = y; top > -16; top -= 16) {
                int row = Math.max(top, 0);
                int height = Math.min(16, 16 + top);
                var tiles = new LinkedHashMap<Integer, @Nullable String>();
                for (int left = start; left < canvas.getWidth() - start; left += 16) {
                    int[] tile = new int[256];
                    canvas.getRGB(left, row, 16, height, tile, 0, 16);
                    tiles.put(left, texture(files, aliases, tile, model + "/base_" + left + "_" + row));
                }
                for (var tile : tiles.entrySet()) {
                    int left = tile.getKey();
                    addTile(elements, left, row, height, tile.getValue(), tiles.get(canvas.getWidth() - 16 - left));
                }
            }
        }
        var center = texture(files, aliases, pixels, model);
        addTile(elements, x, y, 16, center, center);
        if (elements.isEmpty()) {
            throw new IllegalArgumentException("噬元种部件缺少可见像素：" + key);
        }
        aliases.put("particle", "#layer0");
        var geometry = Map.of("ambientocclusion", false, "textures", aliases, "elements", elements);
        var item = Map.of("model", Map.of("type", "minecraft:model", "model", model));
        if (documents.putIfAbsent(root + "items/" + key.value() + ".json", item) != null
                || documents.putIfAbsent(root + "models/item/" + key.value() + ".json", geometry) != null) {
            throw new IllegalArgumentException("噬元种部件与已有模型冲突：" + key);
        }
    }

    /** 相同实色及透明区复用一个 PNG。全透明片没有纹理，镜位仍可单独出面。 */
    private @Nullable String texture(Map<String, byte[]> files, Map<String, String> aliases, int[] pixels, String path)
            throws IOException {
        if (Arrays.stream(pixels).allMatch(pixel -> pixel == 0)) {
            return null;
        }
        var previous = textures.putIfAbsent(IntBuffer.wrap(pixels), path);
        if (previous == null) {
            var image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
            image.setRGB(0, 0, 16, 16, pixels, 0, 16);
            var output = new ByteArrayOutputStream();
            if (!ImageIO.write(image, "png", output)) {
                throw new IOException("无法编码噬元种贴图：" + path);
            }
            String file = "assets/" + path.replace(":", "/textures/") + ".png";
            if (files.putIfAbsent(file, output.toByteArray()) != null) {
                throw new IllegalArgumentException("噬元种贴图路径冲突：" + file);
            }
        }
        String alias = "layer" + aliases.size();
        aliases.put(alias, previous == null ? path : previous);
        return "#" + alias;
    }

    /** 南北面的顶点顺序相反。背面只交换同一行的分片，保持正向 UV，避免两张交叉面的近侧遮住同一半花芯。 */
    private void addTile(List<Object> elements, int x, int y, int height, @Nullable String south, @Nullable String north) {
        var faces = new LinkedHashMap<String, Object>();
        var uv = List.of(0, 0, 16, height);
        if (south != null) {
            faces.put("south", Map.of("uv", uv, "texture", south));
        }
        if (north != null) {
            faces.put("north", Map.of("uv", uv, "texture", north));
        }
        if (faces.isEmpty()) {
            return;
        }
        double unit = 16.0 / layout.required("reviewPixelsPerBlock").asInt();
        int left = x - layout.required("root").required(0).asInt();
        int top = layout.required("root").required(1).asInt() - y;
        for (int angle : List.of(45, -45)) {
            elements.add(Map.of(
                    "from", List.of(8 + left * unit, (top - height) * unit, 8),
                    "to", List.of(8 + (left + 16) * unit, top * unit, 8),
                    "shade", false,
                    "rotation", Map.of("origin", List.of(8, 0, 8), "axis", "y", "angle", angle),
                    "faces", faces));
        }
    }
}
