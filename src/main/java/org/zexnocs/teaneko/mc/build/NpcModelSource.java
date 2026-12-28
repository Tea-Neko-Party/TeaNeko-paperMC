package org.zexnocs.teaneko.mc.build;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * 联合读取一个逐面 UV 的 Blockbench 工程及其三份导出件。工程提供骨架层次、立方体和线性关键帧，
 * 导出件在同一坐标系下逐项核对，防止混用标识相同但比例或动作不同的美术稿。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
final class NpcModelSource {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private static final String PNG = "data:image/png;base64,";
    final String id;
    final byte[] atlas;
    final List<Bone> bones = new ArrayList<>();
    final Map<String, Clip> clips = new HashMap<>();
    private final Map<String, JsonNode> groups;
    private final Map<String, JsonNode> elements;
    private final Map<String, JsonNode> geometry;
    private final Map<String, String> boneNames = new HashMap<>();
    private final int resolution;

    /**
     * @param project 显式登记的 .bbmodel；图集、几何和动作必须由同一工程导出到相邻同名文件
     * @throws IOException 源文件不可读
     * @throws IllegalArgumentException 输入缺失、无法表示或导出结果与工程不一致
     */
    NpcModelSource(Path project) throws IOException {
        var name = project.getFileName().toString();
        require(name.endsWith(".bbmodel") && name.length() > ".bbmodel".length(), "工程名必须以 .bbmodel 结尾");
        String prefix = name.substring(0, name.length() - ".bbmodel".length());
        var bb = read(project);
        var geo = read(project.resolveSibling(prefix + ".geo.json")).path("minecraft:geometry");
        var animations = read(project.resolveSibling(prefix + ".animation.json")).path("animations");
        id = bb.path("model_identifier").asString("");
        require(id.matches("[a-z0-9_][a-z0-9_.-]*") && "bedrock".equals(bb.at("/meta/model_format").asString("")),
                "模型标识或工程格式无效");
        var description = geo.path(0).path("description");
        require(geo.isArray() && geo.size() == 1 && ("geometry." + id).equals(description.path("identifier").asString("")),
                "几何文件必须只包含当前模型");
        resolution = bb.at("/resolution/width").asInt(0);
        require(resolution > 0 && bb.at("/resolution/height").asInt(0) == resolution
                        && description.path("texture_width").asInt(0) == resolution
                        && description.path("texture_height").asInt(0) == resolution,
                "工程和几何文件必须声明相同的正方形图集");
        var texture = project.resolveSibling(prefix + ".png");
        atlas = Files.readAllBytes(texture);
        var embedded = bb.at("/textures/0/source").asString("");
        require(bb.path("textures").size() == 1 && embedded.startsWith(PNG)
                        && Arrays.equals(atlas, Base64.getDecoder().decode(embedded.substring(PNG.length()))),
                "工程内嵌图集与 " + texture.getFileName() + " 不一致");
        var image = ImageIO.read(new ByteArrayInputStream(atlas));
        require(image != null && image.getWidth() == resolution && image.getHeight() == resolution
                        && atlas[0] == (byte) 0x89 && atlas[1] == 'P' && atlas[2] == 'N' && atlas[3] == 'G',
                "图集不是匹配尺寸的 PNG");

        groups = index(bb.path("groups"), "uuid");
        elements = index(bb.path("elements"), "uuid");
        geometry = index(geo.path(0).path("bones"), "name");
        var outliner = bb.path("outliner");
        require(outliner.isArray() && outliner.size() == 1, "应有唯一脚底根骨骼");
        readBone(outliner.get(0), -1);
        require(elements.isEmpty() && groups.isEmpty() && geometry.isEmpty(), "骨架含孤立骨骼或立方体");

        var actions = index(bb.path("animations"), "name");
        require(animations.isObject() && actions.size() == animations.size(), "工程与动画导出件的动作集合不同");
        String namespace = "animation." + id + ".";
        for (var entry : actions.entrySet()) {
            String key = entry.getKey();
            require(key.startsWith(namespace) && key.length() > namespace.length(), "动作名称无效：" + key);
            clips.put(key.substring(namespace.length()), readClip(key, entry.getValue(), animations.path(key)));
        }
    }

    /** 先拒绝重复字段，避免同一个键在两份源件中取到不同值。 */
    private static JsonNode read(Path file) throws IOException {
        try {
            return JSON.readTree(Files.readAllBytes(file));
        } catch (JacksonException error) {
            throw new IllegalArgumentException("无法解析 NPC 源文件：" + file, error);
        }
    }

    /** 同一骨骼、立方体或动作只能声明一次，引用以稳定键解析，不依赖编辑器面板顺序。 */
    private static Map<String, JsonNode> index(JsonNode array, String field) {
        require(array.isArray() && !array.isEmpty(), "缺少声明数组：" + field);
        var entries = new HashMap<String, JsonNode>();
        for (var node : array) {
            var key = node.path(field).asString("");
            require(!key.isBlank() && entries.putIfAbsent(key, node) == null, "标识空缺或重复：" + field + " " + key);
        }
        return entries;
    }

    /** 按大纲先父后子展开骨架。每个引用只消费一次，重复引用、缺少父级和孤立元素都会阻止生成。 */
    private void readBone(JsonNode branch, int parent) {
        String uuid = branch.path("uuid").asString("");
        var group = groups.remove(uuid);
        require(group != null && branch.path("children").isArray(), "骨骼引用无效或重复：" + uuid);
        String name = group.path("name").asString("");
        var bone = geometry.remove(name);
        require(bone != null && group.path("export").asBoolean(true), "几何文件缺少骨骼或骨骼未导出：" + name);
        String expectedParent = parent < 0 ? "" : bones.get(parent).name;
        require(expectedParent.equals(bone.path("parent").asString("")), "骨骼父级不一致：" + name);
        var origin = vector(group.path("origin"));
        var rotation = vector(group.path("rotation"));
        require(parent >= 0 || origin.lengthSquared() == 0, "根骨骼须位于脚底原点：" + name);
        require(mirrored(origin, false).equals(vector(bone.path("pivot")), 1e-8)
                        && mirrored(rotation, true).equals(rotation(bone), 1e-8),
                "骨骼枢轴或旋转不一致：" + name);
        boneNames.put(uuid, name);
        int index = bones.size();
        var cubes = new ArrayList<Cube>();
        bones.add(new Bone(name, parent, origin, rotation, cubes));
        for (var child : branch.path("children")) {
            if (child.isObject()) {
                readBone(child, index);
            } else {
                var element = elements.remove(child.asString(""));
                require(element != null, "立方体引用无效或重复：" + name);
                cubes.add(readCube(element, bone.path("cubes").path(cubes.size())));
            }
        }
        require(cubes.size() == bone.path("cubes").size(), "立方体数量不一致：" + name);
    }

    /** 基岩版按 X 轴镜像坐标。面名不互换，顶底面的两个 UV 端点在导出时反向。 */
    private Cube readCube(JsonNode element, JsonNode exported) {
        String name = element.path("name").asString("");
        require("cube".equals(element.path("type").asString("")) && element.path("export").asBoolean(true)
                        && !element.path("box_uv").asBoolean(true) && exported.isObject()
                        && (!element.has("inflate") || number(element.get("inflate")) == 0)
                        && (!exported.has("inflate") || number(exported.get("inflate")) == 0)
                        && !exported.path("mirror").asBoolean(false),
                "需要逐面 UV 的未膨胀立方体：" + name);
        var from = vector(element.path("from"));
        var to = vector(element.path("to"));
        var pivot = vector(element.path("origin"));
        var rotation = rotation(element);
        var size = new Vector3d(to).sub(from);
        require(size.x > 0 && size.y > 0 && size.z > 0 && size.equals(vector(exported.path("size")), 1e-8)
                        && new Vector3d(-to.x, from.y, from.z).equals(vector(exported.path("origin")), 1e-8)
                        && mirrored(rotation, true).equals(rotation(exported), 1e-8)
                        && (rotation.lengthSquared() == 0
                            || mirrored(pivot, false).equals(vector(exported.path("pivot")), 1e-8)),
                "立方体尺寸、位置或旋转与几何导出不一致：" + name);
        var faces = new TreeMap<String, Object>();
        var uv = exported.path("uv");
        for (var entry : element.path("faces").properties()) {
            var face = entry.getValue();
            if (face.path("texture").isNull()) {
                continue;
            }
            var side = entry.getKey();
            var target = uv.path(side);
            var coords = face.path("uv");
            require(List.of("north", "south", "east", "west", "up", "down").contains(side)
                            && face.path("texture").asInt(-1) == 0 && face.path("rotation").asInt(0) == 0
                            && coords.isArray() && coords.size() == 4 && target.path("uv").size() == 2
                            && target.path("uv_size").size() == 2 && target.path("uv_rotation").asInt(0) == 0,
                    "面贴图或 UV 形式不支持：" + name + "/" + side);
            boolean reversed = side.equals("up") || side.equals("down");
            double[] mapped = new double[4];
            for (int i = 0; i < 4; i++) {
                double source = number(coords.path(i));
                double start = number(target.path("uv").path(i % 2));
                double span = number(target.path("uv_size").path(i % 2));
                double value = (i < 2) == reversed ? start + span : start;
                require(source >= 0 && source <= resolution && Math.abs(source - value) < 1e-8,
                        "面 UV 越界或与导出不一致：" + name + "/" + side);
                mapped[i] = source * 16 / resolution;
            }
            faces.put(side, Map.of("texture", "#atlas", "uv", mapped));
        }
        require(!faces.isEmpty() && faces.size() == uv.size(), "立方体可见面不一致：" + name);
        return new Cube(from, to, pivot, rotation, faces);
    }

    /** 核对同一骨骼的时间、通道和值。只接受可确定采样的单值线性帧，不能静默丢掉曲线或脚本。 */
    private Clip readClip(String name, JsonNode action, JsonNode exported) {
        for (var field : List.of("anim_time_update", "blend_weight", "start_delay", "loop_delay")) {
            require((!action.has(field) || action.path(field).asString("无效").isBlank()) && !exported.has(field),
                    "线性采样不支持动画时间或混合表达式：" + name + "/" + field);
        }
        int duration = milliseconds(number(action.path("length")));
        String mode = action.path("loop").asString("");
        boolean loop = mode.equals("loop");
        var tracks = new HashMap<Channel, NavigableMap<Integer, Vector3d>>();
        var animators = action.path("animators");
        var exportedBones = exported.path("bones");
        require(duration > 0 && duration == milliseconds(number(exported.path("animation_length")))
                        && (loop || mode.equals("once")) && (!exported.has("loop") || exported.get("loop").isBoolean())
                        && loop == exported.path("loop").asBoolean(false)
                        && animators.isObject() && !animators.isEmpty() && exportedBones.isObject()
                        && animators.size() == exportedBones.size(), "动画时长、循环或骨骼集合不一致：" + name);
        for (var entry : animators.properties()) {
            var animator = entry.getValue();
            String bone = boneNames.get(entry.getKey());
            require(bone != null && bone.equals(animator.path("name").asString(""))
                            && "bone".equals(animator.path("type").asString("")),
                    "动画引用未知骨骼：" + name + "/" + entry.getKey());
            String label = name + "/" + bone;
            var channels = exportedBones.path(bone);
            int count = 0;
            for (var key : animator.path("keyframes")) {
                String type = key.path("channel").asString("");
                int time = milliseconds(number(key.path("time")));
                var points = key.path("data_points");
                require(List.of("position", "rotation", "scale").contains(type)
                                && "linear".equals(key.path("interpolation").asString(""))
                                && points.isArray() && points.size() == 1 && time <= duration,
                        "仅支持时长内的线性骨骼关键帧：" + label);
                var point = points.get(0);
                var value = new Vector3d(point.path("x").asDouble(Double.NaN), point.path("y").asDouble(Double.NaN),
                        point.path("z").asDouble(Double.NaN));
                require(value.isFinite() && (!type.equals("scale") || (value.x > 0 && value.y > 0 && value.z > 0)),
                        "关键帧必须为有限数值，缩放须为正：" + label);
                var curve = tracks.computeIfAbsent(new Channel(bone, type), ignored -> new TreeMap<>());
                require(curve.putIfAbsent(time, value) == null, "关键帧重复：" + label + "/" + type + "/" + time);
                count++;
            }
            require(count > 0 && channels.isObject(), "缺少动画通道：" + label);
            for (var channel : channels.properties()) {
                String type = channel.getKey();
                var curve = tracks.get(new Channel(bone, type));
                var frames = channel.getValue();
                require(curve != null && frames.isObject() && frames.size() == curve.size(),
                        "导出通道或关键帧数量不一致：" + label + "/" + type);
                var times = new HashSet<Integer>();
                for (var frame : frames.properties()) {
                    int time;
                    try {
                        time = milliseconds(Double.parseDouble(frame.getKey()));
                    } catch (NumberFormatException error) {
                        throw new IllegalArgumentException("导出关键帧时间无效：" + label + "/" + frame.getKey(), error);
                    }
                    var expected = curve.get(time);
                    var value = vector(frame.getValue());
                    if (!type.equals("scale")) {
                        value = mirrored(value, type.equals("rotation"));
                    }
                    require(times.add(time) && expected != null && expected.equals(value, 1e-8),
                            "动画导出值不一致：" + label + "/" + type + "/" + time);
                    count--;
                }
            }
            require(count == 0, "动画导出缺少关键帧：" + label);
        }
        return new Clip(duration, loop, tracks);
    }

    /** 只容忍导出秒数在浮点表示上的误差，拒绝负时间、亚毫秒或过长的片段。 */
    private static int milliseconds(double seconds) {
        double value = seconds * 1000;
        require(value >= 0 && value <= Integer.MAX_VALUE && Math.abs(value - Math.rint(value)) < 1e-6,
                "动画时间不能精确表示为非负毫秒：" + seconds);
        return (int) Math.rint(value);
    }

    /** 基岩版位置翻转 X，旋转翻转 X、Y，缩放保持不变。 */
    private static Vector3d mirrored(Vector3dc value, boolean rotation) {
        return new Vector3d(-value.x(), rotation ? -value.y() : value.y(), value.z());
    }

    /** 基岩版省略零旋转，不省略非零旋转的枢轴。 */
    private static Vector3d rotation(JsonNode node) {
        return node.has("rotation") ? vector(node.get("rotation")) : new Vector3d();
    }

    /** 向量长度必须精确，不能将缺值当成零。 */
    private static Vector3d vector(JsonNode node) {
        require(node.isArray() && node.size() == 3, "需要三分量向量");
        return new Vector3d(number(node.get(0)), number(node.get(1)), number(node.get(2)));
    }

    /** 严格读取工程和导出件中的数值，不接受空值、布尔值或无穷大。 */
    private static double number(JsonNode node) {
        require(node.isNumber() && Double.isFinite(node.asDouble()), "需要有限数值");
        return node.asDouble();
    }

    private static void require(boolean condition, String reason) {
        if (!condition) {
            throw new IllegalArgumentException(reason);
        }
    }

    /**
     * 父骨骼始终位于子骨骼之前，枢轴采用模型绝对坐标。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    record Bone(String name, int parent, Vector3dc pivot, Vector3dc rotation, List<Cube> cubes) {
    }

    /**
     * 保留自身枢轴的单个刚性元素，面 UV 已换算到 Java 物品的 16 单位空间。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    record Cube(Vector3dc from, Vector3dc to, Vector3dc pivot, Vector3dc rotation, Map<String, Object> faces) {
    }

    /**
     * 同一骨骼的位置、旋转和缩放各自独立插值。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private record Channel(String bone, String type) {
    }

    /**
     * 只读动作曲线。按相邻两键线性插值，区间外沿用最近值。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    record Clip(int durationMs, boolean loop, Map<Channel, NavigableMap<Integer, Vector3d>> tracks) {
        /**
         * @param time 相对片段起点的毫秒数
         * @return 指定骨骼在该时刻的局部偏移、附加角度或缩放
         */
        Vector3dc sample(String bone, String type, int time) {
            var curve = tracks.get(new Channel(bone, type));
            if (curve == null) {
                return type.equals("scale") ? new Vector3d(1) : new Vector3d();
            }
            var left = curve.floorEntry(time);
            var right = curve.ceilingEntry(time);
            if (left == null) {
                return right.getValue();
            }
            if (right == null || left.getKey().equals(right.getKey())) {
                return left.getValue();
            }
            double fraction = (double) (time - left.getKey()) / (right.getKey() - left.getKey());
            return left.getValue().lerp(right.getValue(), fraction, new Vector3d());
        }
    }
}
