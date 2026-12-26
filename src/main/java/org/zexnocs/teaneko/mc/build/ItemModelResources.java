package org.zexnocs.teaneko.mc.build;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.FoliaMenuIcons;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModels;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import javax.imageio.ImageIO;
import javax.imageio.stream.FileImageInputStream;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 将静态物品贴图与可选的手持变换或立体几何按同名路径配对。构建时校验模型，统一生成物品入口。
 * 只在构建期读取 PNG，不依赖运行中的服务器或 Spring 容器。
 *
 * @param textures 已校验的物品贴图路径
 * @param geometry 与贴图一一对应的独立模型
 * @param templates 阶段及静态外观可共享的几何模板
 * @param icons 可由多个主图和变体共用的图标模板
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
record ItemModelResources(Map<NamespacedKey, Path> textures, Map<NamespacedKey, Path> geometry,
                          Map<NamespacedKey, Path> templates, Map<NamespacedKey, ItemIconTemplate> icons) {
    private static final Pattern TEXTURE = Pattern.compile("([^/]+)/textures/item/(.+)\\.png");
    private static final Pattern ICON = Pattern.compile("([^/]+)/textures/templates/(.+)\\.(png|json)");
    private static final Pattern GEOMETRY = Pattern.compile("([^/]+)/models/(item|templates)/(.+)\\.json");
    private static final Set<String> FACES = Set.of("north", "south", "east", "west", "up", "down");
    private static final Set<String> HANDS = Set.of("firstperson_righthand", "firstperson_lefthand",
            "thirdperson_righthand", "thirdperson_lefthand");

    /**
     * 对实际文件名做区分大小写的检查，使不同构建系统生成相同的客户端路径。
     *
     * @param json 构建器使用的模板解析器
     * @param assets 资源包的 assets 目录，尚无贴图时可以不存在
     * @param skins 与物品共用这次遍历的独立菜单背景
     * @return 已完成路径配对的资源清单
     * @throws IOException 贴图不可读或解码失败
     * @throws IllegalArgumentException 路径不符合资源约定
     */
    static ItemModelResources read(JsonMapper json, Path assets, MenuSkinResources skins) throws IOException {
        if (Files.notExists(assets)) {
            return new ItemModelResources(Map.of(), Map.of(), Map.of(), Map.of());
        }
        var models = new LinkedHashMap<NamespacedKey, Path>();
        var backgrounds = new LinkedHashMap<NamespacedKey, BufferedImage>();
        var areas = new LinkedHashMap<NamespacedKey, Path>();
        var shapes = new LinkedHashMap<NamespacedKey, Path>();
        var templates = new LinkedHashMap<NamespacedKey, Path>();
        try (var files = Files.walk(assets)) {
            for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                String name = assets.relativize(file).toString().replace(File.separatorChar, '/');
                if (skins.collect(assets, name, file)) {
                    continue;
                }
                var shape = GEOMETRY.matcher(name);
                if (shape.matches()) {
                    var sources = shape.group(2).equals("item") ? shapes : templates;
                    sources.put(FoliaItemModelUtils.parse(shape.group(1) + ":" + shape.group(3), name), file);
                    continue;
                }
                var icon = ICON.matcher(name);
                if (icon.matches()) {
                    var key = FoliaItemModelUtils.parse(icon.group(1) + ":" + icon.group(2), name);
                    if (icon.group(3).equals("png")) {
                        backgrounds.put(key, readTexture(file));
                    } else {
                        areas.put(key, file);
                    }
                    continue;
                }
                var match = TEXTURE.matcher(name);
                if (!match.matches()) {
                    throw new IllegalArgumentException("资源应为物品贴图、模型或模板文件：" + file);
                }
                var key = FoliaItemModelUtils.parse(match.group(1) + ":" + match.group(2), name);
                readTexture(file);
                models.put(key, file);
            }
        }
        for (var entry : shapes.entrySet()) {
            if (!models.containsKey(entry.getKey())) {
                throw new IllegalArgumentException("立体模型缺少同名的 16×16 贴图：" + entry.getValue());
            }
        }
        var icons = new LinkedHashMap<NamespacedKey, ItemIconTemplate>();
        for (var entry : areas.entrySet()) {
            var background = backgrounds.remove(entry.getKey());
            if (background == null) {
                throw new IllegalArgumentException("图标模板缺少同名的 16×16 底图：" + entry.getValue());
            }
            icons.put(entry.getKey(), ItemIconTemplate.read(json, entry.getValue(), background));
        }
        if (!backgrounds.isEmpty()) {
            throw new IllegalArgumentException("图标底图缺少同名的印刷区域 JSON：" + backgrounds.keySet());
        }
        return new ItemModelResources(Map.copyOf(models), Map.copyOf(shapes), Map.copyOf(templates), Map.copyOf(icons));
    }

    /** 模型原图和图标模板使用相同的校验规则，返回用于套印的原始像素。 */
    private static BufferedImage readTexture(Path file) throws IOException {
        // 指定 PNG 解码器，防止其他格式仅修改扩展名后进入资源包。
        var reader = ImageIO.getImageReadersByFormatName("png").next();
        try (var input = new FileImageInputStream(file.toFile())) {
            reader.setInput(input, true, true);
            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            if (width != 16 || height != 16) {
                throw new IllegalArgumentException("物品贴图必须为 16×16，实际为 "
                        + width + "×" + height + "：" + file);
            }
            return reader.read(0);
        } catch (IOException exception) {
            throw new IOException("无法解码物品 PNG 贴图：" + file, exception);
        } finally {
            reader.dispose();
        }
    }

    /**
     * @param classes 生产源集中的候选类型，包含模块内定义的嵌套类型
     * @param stages 各生产目录共同登记的阶段模型与模板来源
     * @param prints 需要在原图路径输出合成图标的模型与底图
     * @param grids 同步生成组合物品入口与服务端短码表
     * @param menuIcons 复用已有贴图的菜单平面模型
     * @throws IllegalArgumentException 模型声明无效、缺少贴图或模板、几何来源冲突
     */
    void validateBindings(Iterable<Class<?>> classes, Map<NamespacedKey, Path> stages,
                          Map<NamespacedKey, ItemIconTemplate> prints, GridModelResources grids,
                          MenuIconResources menuIcons) {
        for (var type : classes) {
            var item = type.getDeclaredAnnotation(FoliaItemModel.class);
            var single = type.getDeclaredAnnotation(FoliaViewModel.class);
            var group = type.getDeclaredAnnotation(FoliaViewModels.class);
            var category = type.getDeclaredAnnotation(FoliaItemCategory.class);
            if (category != null) {
                checkTexture(type, FoliaItemModelUtils.categoryModel(type, category));
            }
            var menu = type.getDeclaredAnnotation(FoliaMenuIcons.class);
            if (item == null && single == null && group == null && menu == null) {
                continue;
            }
            var bases = new LinkedHashSet<NamespacedKey>();
            if (item != null) {
                bases.add(FoliaItemModelUtils.itemModel(type, item));
                for (String variant : item.variants()) {
                    if (!bases.add(FoliaItemModelUtils.parse(variant, type.getName()))) {
                        throw new IllegalArgumentException(type.getName() + " 的物品模型变体重复：" + variant);
                    }
                }
                bases.forEach(base -> checkTexture(type, base));
                if (!item.iconTemplate().isEmpty()) {
                    var name = FoliaItemModelUtils.parse(item.iconTemplate(), type.getName());
                    var template = icons.get(name);
                    if (template == null) {
                        throw new IllegalArgumentException(type.getName() + " 缺少图标模板：" + name);
                    }
                    for (var base : bases) {
                        var previous = prints.putIfAbsent(base, template);
                        if (geometry.containsKey(base) || previous != null && previous != template) {
                            throw new IllegalArgumentException("图标存在多个模板或使用了立体几何：" + base);
                        }
                    }
                }
                if (item.stages() > 0) {
                    bindStages(type, item, bases, stages);
                }
            }
            var views = new ArrayList<FoliaViewModel>();
            if (single != null) {
                views.add(single);
            }
            if (group != null) {
                Collections.addAll(views, group.value());
            }
            int count = item == null ? 0 : item.stages();
            menuIcons.bind(type, menu, bases, count, views, textures.keySet());
            for (var view : views) {
                grids.bind(type, view, bases, count, textures.keySet());
                if (!view.template().isEmpty()) {
                    if (view.value().isEmpty()) {
                        throw new IllegalArgumentException(type.getName() + " 的阶段几何须通过物品模型声明。");
                    }
                    var key = FoliaItemModelUtils.parse(view.value(), type.getName());
                    bindTemplate(type, view.template(), key, stages);
                }
            }
        }
    }

    /** 每个生长阶段都需要独立贴图。 */
    private void bindStages(Class<?> type, FoliaItemModel item, Set<NamespacedKey> bases,
                            Map<NamespacedKey, Path> stages) {
        for (var base : bases) {
            for (int index = 0; index < item.stages(); index++) {
                var key = FoliaItemModelUtils.stage(base, index);
                checkTexture(type, key);
                bindTemplate(type, item.stageTemplate(), key, stages);
            }
        }
    }

    /** 阶段和静态部件共用纹理替换流程，同一模型不得绑定两套几何。 */
    private void bindTemplate(Class<?> type, String template, NamespacedKey key, Map<NamespacedKey, Path> stages) {
        var name = FoliaItemModelUtils.parse(template, type.getName());
        var source = templates.get(name);
        if (source == null) {
            throw new IllegalArgumentException(type.getName() + " 缺少模型模板：" + name);
        }
        var previous = stages.putIfAbsent(key, source);
        if (geometry.containsKey(key) || previous != null && !previous.equals(source)) {
            throw new IllegalArgumentException("模型存在多个几何来源：" + key);
        }
    }

    /** 普通物品和分类图标必须引用同一份已验证的 PNG 清单。 */
    private void checkTexture(Class<?> type, @Nullable NamespacedKey model) {
        if (model != null && !textures.containsKey(model)) {
            throw new IllegalArgumentException(type.getName() + " 声明的物品模型 " + model
                    + " 缺少贴图：assets/" + model.namespace() + "/textures/item/" + model.value() + ".png");
        }
    }

    /**
     * @param json 与输出共用的模型解析器
     * @param documents 以资源包内相对路径为键的待写入文档
     * @param stages 经声明校验的阶段模型与模板来源
     * @throws IOException 无法读取立体模型
     * @throws IllegalArgumentException 模型的贴图引用、坐标或面无效
     */
    void addModels(JsonMapper json, Map<String, Object> documents, Map<NamespacedKey, Path> stages) throws IOException {
        Map<Path, JsonNode> loaded = new LinkedHashMap<>();
        for (var key : textures.keySet()) {
            String root = "assets/" + key.namespace() + "/";
            String model = key.namespace() + ":item/" + key.value();
            documents.put(root + "items/" + key.value() + ".json",
                    Map.of("model", Map.of("type", "minecraft:model", "model", model)));
            String target = root + "models/item/" + key.value() + ".json";
            var template = stages.get(key);
            if (template != null) {
                var prototype = loaded.get(template);
                if (prototype == null) {
                    prototype = readGeometry(json, template, null);
                    loaded.put(template, prototype);
                }
                var copy = prototype.deepCopy();
                ((ObjectNode) copy.get("textures")).put("layer0", model);
                documents.put(target, copy);
            } else {
                var source = geometry.get(key);
                documents.put(target, source == null
                        ? Map.of("parent", "minecraft:item/generated", "textures", Map.of("layer0", model))
                        : readGeometry(json, source, model));
            }
        }
    }

    /** 仅对声明过图标模板的物品进行套印。其他贴图逐字节保留，模板本身不进入资源包。 */
    void addTextures(Map<String, byte[]> files, Map<NamespacedKey, ItemIconTemplate> prints,
                     Map<NamespacedKey, Path> stages) throws IOException {
        for (var entry : textures.entrySet()) {
            var key = entry.getKey();
            var template = prints.get(key);
            if (template != null && stages.containsKey(key)) {
                throw new IllegalArgumentException("阶段模型不能同时使用图标模板：" + key);
            }
            var source = entry.getValue();
            String target = "assets/" + key.namespace() + "/textures/item/" + key.value() + ".png";
            files.put(target, template == null ? Files.readAllBytes(source) : template.print(readTexture(source)));
        }
    }

    /** 仅声明手持变换时保留原版自动挤出的图标。独立几何和阶段模板仍须逐面校验。 */
    private JsonNode readGeometry(JsonMapper json, Path source, @Nullable String texture) throws IOException {
        JsonNode model;
        try {
            model = json.readTree(Files.readString(source));
        } catch (JacksonException failure) {
            throw new IllegalArgumentException("立体模型 JSON 无法解析：" + source, failure);
        }
        if (texture != null && model instanceof ObjectNode flat && flat.size() == 1 && flat.has("display")) {
            validateHandDisplay(flat.path("display"), source);
            flat.put("parent", "minecraft:item/generated");
            flat.putObject("textures").put("layer0", texture);
            return flat;
        }
        var elements = model.path("elements");
        if (!elements.isArray() || elements.isEmpty()) {
            throw new IllegalArgumentException("立体模型必须包含非空元素列表：" + source);
        }
        if (texture == null) {
            if (!model.path("textures").isObject() || model.path("textures").has("layer0")) {
                throw new IllegalArgumentException("阶段模板必须提供 textures 并留空 layer0 绑定：" + source);
            }
        } else if (!texture.equals(model.at("/textures/layer0").asString(""))) {
            throw new IllegalArgumentException("立体模型须有元素且 layer0 必须引用 " + texture + "：" + source);
        }
        var layers = new LinkedHashSet<String>();
        layers.add("#layer0");
        for (var alias : model.path("textures").properties()) {
            if (alias.getKey().equals("layer0") || alias.getKey().equals("particle")) {
                continue;
            }
            var path = alias.getValue().asString("");
            var reference = FoliaItemModelUtils.parse(path, source.toString());
            if (!reference.value().startsWith("item/") || !textures.containsKey(
                    new NamespacedKey(reference.namespace(), reference.value().substring("item/".length())))) {
                throw new IllegalArgumentException("立体模型引用了不存在的物品纹理：" + path + "，来源：" + source);
            }
            layers.add("#" + alias.getKey());
        }
        for (int index = 0; index < elements.size(); index++) {
            var element = elements.get(index);
            var faces = element.path("faces");
            String part = source + " 的第 " + (index + 1) + " 个元素";
            var from = element.path("from");
            var to = element.path("to");
            if (!vector(from, 3, -16, 32) || !vector(to, 3, -16, 32) || !faces.isObject() || faces.isEmpty()) {
                throw new IllegalArgumentException(part + " 的起止坐标或面无效。");
            }
            for (int axis = 0; axis < 3; axis++) {
                if (from.get(axis).asDouble() > to.get(axis).asDouble()) {
                    throw new IllegalArgumentException(part + " 的起点超过终点。");
                }
            }
            for (var face : faces.properties()) {
                var value = face.getValue();
                if (!FACES.contains(face.getKey()) || !layers.contains(value.path("texture").asString(""))
                        || !vector(value.path("uv"), 4, 0, 16)) {
                    throw new IllegalArgumentException(part + " 的面、纹理或 UV 无效：" + face.getKey());
                }
            }
        }
        return model;
    }

    /** 只允许手持视角。原版位移以像素为单位，除以 16 后限制在 ±5，缩放限制在 ±4。 */
    private static void validateHandDisplay(JsonNode display, Path source) {
        if (!display.isObject() || display.isEmpty()) {
            throw new IllegalArgumentException("物品手持变换不能为空：" + source);
        }
        for (var hand : display.properties()) {
            var pose = hand.getValue();
            if (!HANDS.contains(hand.getKey()) || !pose.isObject() || pose.isEmpty()) {
                throw new IllegalArgumentException("物品手持视角无效：" + hand.getKey() + "，来源：" + source);
            }
            for (var field : pose.properties()) {
                boolean valid = switch (field.getKey()) {
                    case "rotation" -> vector(field.getValue(), 3, -Float.MAX_VALUE, Float.MAX_VALUE);
                    case "translation" -> vector(field.getValue(), 3, -80, 80);
                    case "scale" -> vector(field.getValue(), 3, -4, 4);
                    default -> false;
                };
                if (!valid) {
                    throw new IllegalArgumentException("物品手持变换无效：" + hand.getKey() + "." + field.getKey()
                            + "，来源：" + source);
                }
            }
        }
    }

    /** 模型坐标可在方块外延伸，纹理坐标使用图集内的像素边界。 */
    private static boolean vector(JsonNode values, int size, double min, double max) {
        if (!values.isArray() || values.size() != size) {
            return false;
        }
        for (var value : values) {
            if (!value.isNumber() || value.asDouble() < min || value.asDouble() > max) {
                return false;
            }
        }
        return true;
    }
}
