package org.zexnocs.teaneko.mc.build;

import org.bukkit.Material;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridModel;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridSize;
import org.zexnocs.teaneko.view.ViewCatalog;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.DoubleNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 从同一份校验结果编译原版选择器、服务端映射和客户端外观目录。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.3.2
 * @version MC-1.14.0
 */
final class GridModelResources {
    private final Map<String, Binding> bases = new TreeMap<>();
    private final Map<String, Binding> details = new TreeMap<>();
    private final Map<String, ViewCatalog.Model> decorations = new TreeMap<>();
    private final Map<String, Binding> derivatives = new TreeMap<>();

    /**
     * 展开阶段时保留原形态键，不从文件名反推阶段。数字结尾的静态模型仍是合法外观。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.6.0
     */
    private record Binding(Class<?> source, FoliaViewModel view, String form, int stage) {
    }

    /** 复用物品的阶段总数和贴图清单，防止展示形态与背包图标的变体声明分离。 */
    void bind(Class<?> type, FoliaViewModel view, Set<NamespacedKey> models, int stages,
              Set<NamespacedKey> textures) {
        if (!Float.isFinite(view.lift()) || view.carrier() == Material.AIR) {
            throw new IllegalArgumentException(type.getName() + " 的展示高度或载体无效。");
        }
        var rotations = List.of(view.rotations());
        if (rotations.isEmpty() || new HashSet<>(rotations).size() != rotations.size()) {
            throw new IllegalArgumentException(type.getName() + " 的展示朝向为空或重复。");
        }
        if (!view.stageSource().isEmpty() || !view.stageTarget().isEmpty() || view.stageScale() != 1) {
            if (!view.detail() || !view.value().isEmpty() || !view.template().isEmpty()
                    || !view.connected().isEmpty() || !Double.isFinite(view.stageScale()) || view.stageScale() <= 0) {
                throw new IllegalArgumentException(type.getName() + " 的阶段派生只能使用独立上层及有效的正数缩放。");
            }
            var source = FoliaItemModelUtils.parse(view.stageSource(), type.getName());
            var target = FoliaItemModelUtils.parse(view.stageTarget(), type.getName());
            if (source.equals(target) || derivatives.putIfAbsent(target.asString(),
                    new Binding(type, view, source.asString(), -1)) != null) {
                throw new IllegalArgumentException("阶段派生目标重复或与来源相同：" + target);
            }
            return;
        }
        if (!view.connected().isEmpty()) {
            if (view.value().isEmpty() || view.detail()) {
                throw new IllegalArgumentException(type.getName() + " 只能为静态基础层声明连片模型。");
            }
            var connected = FoliaItemModelUtils.parse(view.connected(), type.getName());
            if (!textures.contains(connected)) {
                throw new IllegalArgumentException(type.getName() + " 缺少连片模型贴图：" + connected);
            }
        }
        if (!view.value().isEmpty()) {
            var key = FoliaItemModelUtils.parse(view.value(), type.getName());
            if (!textures.contains(key)) {
                throw new IllegalArgumentException(type.getName() + " 缺少世界展示贴图：" + key);
            }
            var layer = view.detail() ? details : bases;
            var other = layer.putIfAbsent(key.toString(), new Binding(type, view, key.toString(), -1));
            if (other != null) {
                throw new IllegalArgumentException("静态展示模型重复：" + key + "，"
                        + other.source().getName() + " 与 " + type.getName());
            }
            return;
        }
        if (stages == 0) {
            throw new IllegalArgumentException(type.getName() + " 未指定独立模型且缺少 @FoliaItemModel 的阶段声明。");
        }
        for (var model : models) {
            for (int stage = 0; stage < stages; stage++) {
                var key = FoliaItemModelUtils.stage(model, stage);
                var other = details.putIfAbsent(key.toString(), new Binding(type, view, model.toString(), stage));
                if (other != null) {
                    throw new IllegalArgumentException("上层展示模型重复：" + key + "，"
                            + other.source().getName() + " 与 " + type.getName());
                }
            }
        }
    }

    /** 生成的装饰是静态物品，三种位置分别参与选择，不进入普通植株的阶段派生。 */
    void decoration(NamespacedKey key, ViewCatalog.Role role, float lift) {
        String name = key.asString();
        var id = new ViewCatalog.Key(name, -1, true, 0, 0);
        var model = new ViewCatalog.Model(id, name, lift, ViewCatalog.ITEM, role);
        if (role == ViewCatalog.Role.NORMAL || decorations.putIfAbsent(name, model) != null) {
            throw new IllegalArgumentException("装饰部件重复或位置无效：" + name);
        }
    }

    /** 同一次遍历展开两端的合法组合。原版分配短码，客户端只识别本次目录中的外观键。 */
    void addModels(Map<String, Object> documents) {
        deriveStages(documents);
        var table = new ArrayList<FoliaGridModel>();
        var catalog = new ArrayList<ViewCatalog.Model>();
        var connections = new TreeMap<String, List<String>>();
        for (boolean detail : List.of(false, true)) {
            var source = detail ? details : bases;
            source.forEach((key, binding) -> {
                var view = binding.view();
                List<String> joined = view.connected().isEmpty() ? List.of()
                        : connections.computeIfAbsent(view.connected(), name -> connectedModels(name, documents));
                boolean frame = joined.size() == FoliaGridModel.EIGHT_WAY_VARIANTS - 1;
                var masks = new LinkedHashMap<String, List<Integer>>();
                for (int mask = 0; mask <= joined.size(); mask++) {
                    String model = mask == 0 ? key : joined.get(mask - 1);
                    masks.computeIfAbsent(model, ignored -> new ArrayList<>()).add(mask);
                }
                for (var rotation : view.rotations()) {
                    masks.forEach((model, names) -> {
                        int mask = names.getFirst();
                        var aliases = names.subList(1, names.size());
                        table.add(new FoliaGridModel(Integer.toString(table.size(), 36), model, detail, rotation,
                                view.lift(), view.carrier(), key, mask, aliases, ViewCatalog.Role.NORMAL));
                        // 已发布的客户端只认识四边编号。八邻框架的不同几何各自作为静态物品登记。
                        var id = new ViewCatalog.Key(frame ? model : binding.form(), binding.stage(), detail,
                                rotation.ordinal(), frame ? 0 : mask);
                        catalog.add(new ViewCatalog.Model(id, model, view.lift(), view.capability()));
                    });
                }
            });
        }
        for (var entry : decorations.values()) {
            String name = entry.asset();
            var key = FoliaItemModelUtils.parse(name, "装饰部件");
            String path = "assets/" + key.namespace() + "/";
            if (details.containsKey(name) || bases.containsKey(name)
                    || !documents.containsKey(path + "items/" + key.value() + ".json")
                    || !documents.containsKey(path + "models/item/" + key.value() + ".json")) {
                throw new IllegalArgumentException("装饰部件缺少原版入口、静态几何或与已有模型冲突：" + name);
            }
            table.add(new FoliaGridModel(Integer.toString(table.size(), 36), name, true, FoliaViewRotation.NONE,
                    entry.lift(), Material.PAPER, name, 0, List.of(), entry.role()));
            catalog.add(entry);
        }
        documents.put(FoliaGridModel.FILE, table);
        documents.put(ViewCatalog.FILE, new ViewCatalog(ViewCatalog.FORMAT, catalog));
        if (table.isEmpty()) {
            return;
        }
        // 常用高度平移只写在选择器上一次。避免大网格为每个候选模型重复写入相同矩阵。
        float lift = decorations.isEmpty() ? 0 : decorations.values().iterator().next().lift();
        int layers = decorations.isEmpty() ? 2 : FoliaGridSize.LAYERS;
        var rows = new ArrayList<List<Map<String, Object>>>();
        for (int layer = 0; layer < layers; layer++) {
            rows.add(choices(table, layer, layer == 0 ? 0 : lift));
        }
        for (var size : FoliaGridSize.values()) {
            var parts = new ArrayList<Map<String, Object>>();
            for (int layer = 0; layer < layers; layer++) {
                for (int z = 0; z < size.depth(); z++) {
                    for (int x = 0; x < size.width(); x++) {
                        int index = size.slot(x, z, layer);
                        if (index != parts.size()) {
                            throw new IllegalStateException("展示槽位顺序不连续：" + index);
                        }
                        // ItemDisplay 在绘制前绕 Y 旋转半圈，水平偏移取反。
                        float dx = (size.width() - 1) * 0.5f - x;
                        float dz = (size.depth() - 1) * 0.5f - z;
                        parts.add(selector(index, layer, rows.get(layer), dx, layer == 0 ? 0 : lift, dz));
                    }
                }
            }
            composite(documents, size.item(), parts);
        }
        if (!decorations.isEmpty()) {
            var parts = new ArrayList<Map<String, Object>>();
            for (int layer = 1; layer < layers; layer++) {
                parts.add(selector(layer - 1, layer, rows.get(layer), 0, lift, 0));
            }
            composite(documents, FoliaGridSize.DETAIL_ITEM, parts);
        }
    }

    /** 普通网格只发前两层字符串，未携带的附属层应为空，避免切回普通作物后显示缺失模型。 */
    private static Map<String, Object> selector(int index, int layer, List<Map<String, Object>> cases,
                                                float x, float y, float z) {
        var part = new LinkedHashMap<String, Object>();
        part.put("type", "minecraft:select");
        part.put("property", "minecraft:custom_model_data");
        part.put("index", index);
        part.put("cases", cases);
        if (layer >= 2) {
            part.put("fallback", Map.of("type", "minecraft:empty"));
        }
        part.put("transformation", List.of(1, 0, 0, x, 0, 1, 0, y, 0, 0, 1, z, 0, 0, 0, 1));
        return part;
    }

    /** 单格上层与连片网格共用短码和原版组合语义。 */
    private static void composite(Map<String, Object> documents, NamespacedKey item, List<Map<String, Object>> parts) {
        String path = "assets/" + item.namespace() + "/items/" + item.value() + ".json";
        var body = Map.of("model", Map.of("type", "minecraft:composite", "models", parts));
        if (documents.putIfAbsent(path, body) != null) {
            throw new IllegalArgumentException("组合入口与已有模型冲突：" + item);
        }
    }

    /**
     * 按单格邻接关系展开变体。普通边框按四边裁去共边，框架还根据四个对角调整柱、绳位置。
     * 编译时移除边缘标注，客户端只读取原版几何和物品入口。
     */
    private static List<String> connectedModels(String name, Map<String, Object> documents) {
        var key = FoliaItemModelUtils.parse(name, "连片模型");
        String root = "assets/" + key.namespace() + "/";
        String source = root + "models/item/" + key.value() + ".json";
        if (!(documents.get(source) instanceof ObjectNode model)) {
            throw new IllegalArgumentException("连片模型缺少同名的立体几何：" + source);
        }
        if (model.has("teaneko:frame")) {
            return new FrameModelResources(key, model).generate(documents);
        }
        var elements = model.path("elements");
        var edges = new int[elements.size()];
        for (int i = 0; i < elements.size(); i++) {
            var part = (ObjectNode) elements.get(i);
            var edge = part.get("teaneko:edge");
            if (edge != null) {
                edges[i] = switch (edge.asString("")) {
                    case "north" -> FoliaGridModel.NORTH;
                    case "east" -> FoliaGridModel.EAST;
                    case "south" -> FoliaGridModel.SOUTH;
                    case "west" -> FoliaGridModel.WEST;
                    default -> throw new IllegalArgumentException("连片模型的边缘方向无效：" + name + "，元素 " + i);
                };
                part.remove("teaneko:edge");
            }
        }
        var models = new ArrayList<String>();
        for (int mask = 1; mask < FoliaGridModel.DIAGONAL; mask++) {
            var variant = model.deepCopy();
            var visible = variant.putArray("elements");
            for (int i = 0; i < edges.length; i++) {
                if ((edges[i] & mask) == 0) {
                    visible.add(elements.get(i));
                }
            }
            if (visible.isEmpty()) {
                throw new IllegalArgumentException("连片模型必须保留不依赖边框的主体：" + name);
            }
            String path = key.value() + "/joined_" + mask;
            var item = Map.of("model", Map.of("type", "minecraft:model",
                    "model", key.namespace() + ":item/" + path));
            if (documents.putIfAbsent(root + "models/item/" + path + ".json", variant) != null
                    || documents.putIfAbsent(root + "items/" + path + ".json", item) != null) {
                throw new IllegalArgumentException("连片模型与已有资源冲突：" + path);
            }
            models.add(key.namespace() + ":" + path);
        }
        models.add(key.toString());
        return List.copyOf(models);
    }

    /** 每格每层只包含可出现的模型，空码固定为空模型。 */
    private static List<Map<String, Object>> choices(List<FoliaGridModel> table, int layer, float lift) {
        var cases = new ArrayList<Map<String, Object>>();
        cases.add(Map.of("when", FoliaGridModel.EMPTY, "model", Map.of("type", "minecraft:empty")));
        for (var model : table) {
            int slot = switch (model.role()) {
                case NORMAL -> model.detail() ? 1 : 0;
                case DECORATION -> 1;
                case EXTRA_A -> 2;
                case EXTRA_B -> 3;
            };
            if (slot != layer) {
                continue;
            }
            String path = model.model().replace(":", ":item/");
            if (lift != 0 && lift == model.lift() && model.rotation() == FoliaViewRotation.NONE) {
                cases.add(Map.of("when", model.code(), "model", Map.of("type", "minecraft:model", "model", path)));
                continue;
            }
            int cos = model.rotation().cos();
            int sin = model.rotation().sin();
            // 物品子模型在 0～1 空间内变换。平移中心减去旋转后的中心，避免旋转后偏到邻格。
            double pivotX = (1 - cos - sin) * 0.5;
            double pivotZ = (1 - cos + sin) * 0.5;
            cases.add(Map.of("when", model.code(), "model", Map.of("type", "minecraft:model", "model", path,
                    "transformation", List.of(cos, 0, sin, pivotX, 0, 1, 0, model.lift() - lift,
                            -sin, 0, cos, pivotZ, 0, 0, 0, 1))));
        }
        return cases;
    }

    /** 从原始阶段快照派生，不依赖扫描顺序，也不递归派生或复制任何 PNG。 */
    private void deriveStages(Map<String, Object> documents) {
        var original = List.copyOf(details.values());
        derivatives.forEach((name, request) -> {
            var source = FoliaItemModelUtils.parse(request.form(), request.source().getName());
            var target = FoliaItemModelUtils.parse(name, request.source().getName());
            int count = 0;
            for (var declaration : original) {
                if (declaration.stage() < 0 || !declaration.form().startsWith(source.asString() + "/")) {
                    continue;
                }
                var form = FoliaItemModelUtils.parse(declaration.form(), declaration.source().getName());
                var derived = FoliaItemModelUtils.derived(form, source, target);
                var base = FoliaItemModelUtils.stage(form, declaration.stage());
                var key = FoliaItemModelUtils.stage(derived, declaration.stage());
                var binding = new Binding(request.source(), request.view(), derived.asString(), declaration.stage());
                if (details.putIfAbsent(key.asString(), binding) != null) {
                    throw new IllegalArgumentException("派生阶段与已有外观重复：" + key);
                }
                String path = "assets/" + base.namespace() + "/models/item/" + base.value() + ".json";
                if (!(documents.get(path) instanceof ObjectNode model) || !model.path("elements").isArray()) {
                    throw new IllegalArgumentException("阶段派生缺少可缩放的来源几何：" + path);
                }
                var copy = model.deepCopy();
                for (var element : copy.get("elements")) {
                    scale(element.path("from"), request.view().stageScale(), path);
                    scale(element.path("to"), request.view().stageScale(), path);
                    if (element.has("rotation")) {
                        scale(element.path("rotation").path("origin"), request.view().stageScale(), path);
                    }
                }
                String root = "assets/" + key.namespace() + "/";
                String modelId = key.namespace() + ":item/" + key.value();
                var item = Map.of("model", Map.of("type", "minecraft:model", "model", modelId));
                if (documents.putIfAbsent(root + "items/" + key.value() + ".json", item) != null
                        || documents.putIfAbsent(root + "models/item/" + key.value() + ".json", copy) != null) {
                    throw new IllegalArgumentException("派生阶段与已有模型入口冲突：" + key);
                }
                count++;
            }
            if (count == 0) {
                throw new IllegalArgumentException("阶段派生目录下没有已声明的阶段外观：" + source);
            }
        });
    }

    /** 以底面中心为锚点，平移高度只在目录里设置一次。 */
    private static void scale(JsonNode vector, double scale, String path) {
        if (!(vector instanceof ArrayNode point) || point.size() != 3) {
            throw new IllegalArgumentException("派生模型的端点或旋转中心缺少三维坐标：" + path);
        }
        for (int i = 0; i < 3; i++) {
            if (!point.get(i).isNumber()) {
                throw new IllegalArgumentException("派生模型的坐标必须为数字：" + path);
            }
            double pivot = i == 1 ? 0 : 8;
            double value = pivot + (point.get(i).doubleValue() - pivot) * scale;
            if (!Double.isFinite(value) || value < -16 || value > 32) {
                throw new IllegalArgumentException("派生模型的缩放坐标超出范围：" + path);
            }
            point.set(i, DoubleNode.valueOf(value));
        }
    }

}
