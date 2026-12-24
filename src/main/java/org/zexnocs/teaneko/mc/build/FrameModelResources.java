package org.zexnocs.teaneko.mc.build;

import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridModel;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 将单个方框模板编译成八邻变体。角柱和对角收头以格心为原点，横档原型沿模型 Z 轴布置。
 * 只在构建期展开静态几何，客户端和服务端无需逐格拼零件或创建额外实体。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.6.0
 */
final class FrameModelResources {
    private final NamespacedKey id;
    private final ObjectNode body;
    private final double inset;
    private final List<ObjectNode> posts = new ArrayList<>();
    private final List<ObjectNode> tips = new ArrayList<>();
    private final List<ObjectNode> rails = new ArrayList<>();

    /** 收集共用原型，未标注的元素组成每格独立保留的主体。 */
    FrameModelResources(NamespacedKey id, ObjectNode source) {
        this.id = id;
        inset = source.path("teaneko:frame").path("inset").asDouble(-1);
        if (!(inset > 0 && inset < 8)) {
            throw new IllegalArgumentException("框架内缩距离必须在 0 到 8 之间：" + id);
        }
        body = source.deepCopy();
        body.remove("teaneko:frame");
        var fixed = body.putArray("elements");
        for (var element : source.path("elements")) {
            var piece = (ObjectNode) element.deepCopy();
            var part = piece.remove("teaneko:part");
            if (part == null) {
                fixed.add(piece);
                continue;
            }
            var kind = part.asString("");
            if (piece.has("rotation") && (!kind.equals("rail")
                    || !"x".equals(piece.at("/rotation/axis").asString(""))
                    || piece.at("/rotation/origin").size() != 3 || !piece.at("/rotation/angle").isNumber())) {
                throw new IllegalArgumentException("框架只支持横档沿 X 轴倾斜：" + id);
            }
            switch (kind) {
                case "post" -> posts.add(piece);
                case "tip" -> tips.add(piece);
                case "rail" -> rails.add(piece);
                default -> throw new IllegalArgumentException("未知框架部件：" + id + "，" + kind);
            }
        }
        if (posts.isEmpty() || tips.isEmpty() || rails.isEmpty()) {
            throw new IllegalArgumentException("框架缺少角柱、对角收头或横档：" + id);
        }
    }

    /** 遍历邻接位，相同几何只生成一份。孤立模型沿用原物品入口。 */
    List<String> generate(Map<String, Object> documents) {
        String root = "assets/" + id.namespace() + "/";
        var paths = new HashMap<ObjectNode, String>();
        var variants = new ArrayList<String>(FoliaGridModel.EIGHT_WAY_VARIANTS - 1);
        for (int mask = 0; mask < FoliaGridModel.EIGHT_WAY_VARIANTS; mask++) {
            var shape = shape(mask);
            String name = paths.get(shape);
            if (name == null) {
                String path = mask == 0 ? id.value() : id.value() + "/joined_" + mask;
                name = id.namespace() + ":" + path;
                String target = root + "models/item/" + path + ".json";
                if (mask == 0) {
                    documents.put(target, shape);
                } else {
                    var entry = Map.of("model", Map.of("type", "minecraft:model", "model", id.namespace() + ":item/" + path));
                    if (documents.putIfAbsent(target, shape) != null
                            || documents.putIfAbsent(root + "items/" + path + ".json", entry) != null) {
                        throw new IllegalArgumentException("框架变体与已有资源冲突：" + path);
                    }
                }
                paths.put(shape, name);
            }
            if (mask != 0) {
                variants.add(name);
            }
        }
        return List.copyOf(variants);
    }

    /** 东西相邻由西格绘制共边，南北相邻由北格绘制。仅对角相接的两格不共用角柱。 */
    private ObjectNode shape(int mask) {
        var model = body.deepCopy();
        var parts = (ArrayNode) model.get("elements");
        boolean north = (mask & FoliaGridModel.NORTH) != 0;
        boolean east = (mask & FoliaGridModel.EAST) != 0;
        boolean south = (mask & FoliaGridModel.SOUTH) != 0;
        boolean west = (mask & FoliaGridModel.WEST) != 0;
        var nw = corner(parts, -1, -1, west, north, (mask & FoliaGridModel.NORTH_WEST) != 0);
        var ne = corner(parts, 1, -1, east, north, (mask & FoliaGridModel.NORTH_EAST) != 0);
        var se = corner(parts, 1, 1, east, south, (mask & FoliaGridModel.SOUTH_EAST) != 0);
        var sw = corner(parts, -1, 1, west, south, (mask & FoliaGridModel.SOUTH_WEST) != 0);
        if (!north) {
            rail(parts, ne, nw);
        }
        rail(parts, se, ne);
        rail(parts, se, sw);
        if (!west) {
            rail(parts, sw, nw);
        }
        return model;
    }

    /**
     * 同一交点以最北行的最西格为归属。交点跨过哪条格线，就只在对应的轴上取消内缩。
     * 原版物品绘制前绕 Y 轴旋转半圈，世界东、南分别指向模型 X、Z 的负向。
     */
    private Point corner(ArrayNode parts, int dx, int dz, boolean alongX, boolean alongZ, boolean diagonal) {
        boolean tip = diagonal && !alongX && !alongZ;
        double x = 8 - dx * (alongX || alongZ && diagonal ? 8 : 8 - inset);
        double z = 8 - dz * (alongZ || alongX && diagonal ? 8 : 8 - inset);
        if (tip || (dx > 0 || !alongX) && (dz > 0 || !alongZ && !diagonal)) {
            for (var source : tip ? tips : posts) {
                var piece = source.deepCopy();
                for (var end : List.of("from", "to")) {
                    var point = source.get(end);
                    piece.putArray(end).add(x + point.get(0).asDouble() - 8).add(point.get(1))
                            .add(z + point.get(2).asDouble() - 8);
                }
                parts.add(piece);
            }
        }
        return new Point(x, z);
    }

    /**
     * 横档只在中段伸长。两端沿原型平移，保留下垂角度和扎头宽度。
     * 缺角位置两端的内缩可能不同，按真实柱距计算水平转角，再将各段的转轴移到对应位置。
     */
    private void rail(ArrayNode parts, Point a, Point b) {
        double dx = b.x - a.x;
        double dz = b.z - a.z;
        double length = Math.hypot(dx, dz);
        double extra = length / 2 - (8 - inset);
        double yaw = Math.toDegrees(Math.atan2(dx, dz));
        for (var source : rails) {
            var piece = source.deepCopy();
            var pivot = source.at("/rotation/origin");
            double center = pivot.isMissingNode() ? 8 : pivot.get(2).asDouble();
            double offset = center - 8 + Math.signum(center - 8) * extra;
            double x = (a.x + b.x) / 2 + offset * dx / length;
            double z = (a.z + b.z) / 2 + offset * dz / length;
            for (var end : List.of("from", "to")) {
                var point = source.get(end);
                double shift = point.get(2).asDouble() - 8;
                piece.putArray(end).add(x + point.get(0).asDouble() - 8).add(point.get(1))
                        .add(z + shift + Math.signum(shift) * extra - offset);
            }
            if (yaw != 0 || !pivot.isMissingNode()) {
                var turn = piece.putObject("rotation");
                turn.put("x", source.at("/rotation/angle").asDouble(0)).put("y", yaw).put("z", 0);
                JsonNode level = pivot.isMissingNode() ? source.at("/from/1") : pivot.get(1);
                turn.putArray("origin").add(x).add(level).add(z);
            }
            parts.add(piece);
        }
    }

    /**
     * 模型坐标中的角柱中心，单位为十六分之一格。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.6.0
     */
    private record Point(double x, double z) {
    }
}
