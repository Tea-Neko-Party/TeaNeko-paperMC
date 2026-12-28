package org.zexnocs.teaneko.mc.build;

import org.joml.Matrix3d;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 将同一骨架的时序姿势烘焙成 Java 物品。每个姿势只切换物品键，图集始终共用，
 * 原版和两版 Render 通过同一份资源清单核对全部产物。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
final class NpcModelResources {
    // Java 元素限制在 [-16, 32]。以 (8, 8, 8) 对齐 NONE 的脚底，额外缩放只交给展示端一次。
    private static final double BAKED = 0.72;
    private static final double SCALE = 0.92 / BAKED;
    private static final String ROOT = "assets/teaneko/";
    private final NpcModelSource source;
    private final Map<String, Object> documents;
    private final String path;
    private double radius;
    private double height;

    private NpcModelResources(NpcModelSource source, Map<String, Object> documents) {
        this.source = source;
        this.documents = documents;
        this.path = "npc/" + source.id;
    }

    /**
     * 在资源索引和文件写入前生成整批模型。禁止用后登记的角色或普通物品覆盖已有键。
     *
     * @param projects 由构建显式传入的美术工程
     * @param documents 包内全部 JSON 文档
     * @param files 已生成的二进制资源
     * @throws IOException 源件无法读取
     * @throws IllegalArgumentException 角色重复、源件不匹配或姿势无法用 Java 模型表示
     */
    static void generate(List<Path> projects, Map<String, Object> documents, Map<String, byte[]> files) throws IOException {
        if (projects.isEmpty()) {
            return;
        }
        var models = new TreeMap<String, Object>();
        for (var project : projects) {
            try {
                var source = new NpcModelSource(project);
                String key = "teaneko:" + source.id;
                var resource = new NpcModelResources(source, documents);
                String texture = ROOT + "textures/item/" + resource.path + ".png";
                if (models.containsKey(key) || files.putIfAbsent(texture, source.atlas) != null) {
                    throw new IllegalArgumentException("角色标识或图集与已有资源冲突：" + key);
                }
                models.put(key, resource.catalog());
            } catch (IllegalArgumentException error) {
                throw new IllegalArgumentException("NPC 资源转换失败：" + project + "，" + error.getMessage(), error);
            } catch (IOException error) {
                throw new IOException("无法读取 NPC 工程及其配套源件：" + project + "，" + error.getMessage(), error);
            }
        }
        var catalog = Map.of("format", 1, "models", models);
        if (documents.putIfAbsent(ROOT + "npc/catalog.json", catalog) != null) {
            throw new IllegalArgumentException("NPC 姿势目录与已有资源冲突。");
        }
    }

    /** 从动作实际时长采样，不输出和下一轮重合的结束帧。裁剪取全部姿势旋转后的直径与高度，向外取整。 */
    private Map<String, Object> catalog() {
        String still = pose("still", null, 0);
        var clips = new TreeMap<String, Object>();
        for (String name : List.of("idle", "greet", "walk")) {
            var clip = source.clips.get(name);
            boolean loop = !name.equals("greet");
            if (clip == null || clip.loop() != loop) {
                throw new IllegalArgumentException("缺少必要动作或循环方式错误：" + name);
            }
            int interval = name.equals("idle") ? 250 : 100;
            var frames = new ArrayList<Map<String, Object>>();
            for (long time = 0; time < clip.durationMs(); time += interval) {
                String model = pose(name + "/" + frames.size(), clip, (int) time);
                frames.add(Map.of("atMs", time, "itemModel", model));
            }
            clips.put(name, Map.of("durationMs", clip.durationMs(), "loop", clip.loop(), "frames", frames));
        }
        if (!(radius > 0 && height > 0)) {
            throw new IllegalArgumentException("模型脚底上方缺少可见几何。");
        }
        var bounds = Map.of("width", Math.ceil(2 * radius * 10) / 10, "height", Math.ceil(height * 10) / 10);
        return Map.of("still", still, "scale", SCALE, "bounds", bounds, "clips", clips);
    }

    /**
     * 将父骨骼、当前骨骼和立方体自身的枢轴变换依次相乘。动作不移动显示实体，位移由真身决定。
     *
     * @param clip 空值对应未播放动作时的原始姿势
     * @return 可写入物品组件的 Java items 标识
     */
    private String pose(String frame, NpcModelSource.@Nullable Clip clip, int time) {
        var transforms = new ArrayList<Matrix4d>(source.bones.size());
        var elements = new ArrayList<Map<String, Object>>();
        for (var bone : source.bones) {
            var matrix = bone.parent() < 0 ? new Matrix4d() : new Matrix4d(transforms.get(bone.parent()));
            var angles = new Vector3d(bone.rotation());
            if (clip != null) {
                matrix.translate(clip.sample(bone.name(), "position", time));
                angles.add(clip.sample(bone.name(), "rotation", time));
            }
            matrix.translate(bone.pivot()).rotateZYX(Math.toRadians(angles.z), Math.toRadians(angles.y),
                    Math.toRadians(angles.x));
            if (clip != null) {
                matrix.scale(clip.sample(bone.name(), "scale", time));
            }
            matrix.translate(-bone.pivot().x(), -bone.pivot().y(), -bone.pivot().z());
            transforms.add(matrix);
            for (var cube : bone.cubes()) {
                elements.add(element(cube, matrix, frame + "/" + bone.name()));
            }
        }
        String model = path + "/" + frame;
        String atlas = "teaneko:item/" + path;
        var definition = Map.of("ambientocclusion", false, "gui_light", "side",
                "textures", Map.of("particle", atlas, "atlas", atlas), "elements", elements);
        var item = Map.of("model", Map.of("type", "minecraft:model", "model", "teaneko:item/" + model));
        if (documents.putIfAbsent(ROOT + "models/item/" + model + ".json", definition) != null
                || documents.putIfAbsent(ROOT + "items/" + model + ".json", item) != null) {
            throw new IllegalArgumentException("NPC 姿势与已有物品模型冲突：" + model);
        }
        return "teaneko:" + model;
    }

    /**
     * 按 Java 的 ZYX 欧拉顺序分离刚性旋转与正缩放。非均匀缩放叠加转动可能产生剪切，
     * 必须回放矩阵核对，不能将倾斜的平行六面体强制转成普通立方体。
     */
    private Map<String, Object> element(NpcModelSource.Cube cube, Matrix4d parent, String label) {
        var pivot = cube.pivot();
        var angles = cube.rotation();
        var matrix = new Matrix4d(parent).translate(pivot)
                .rotateZYX(Math.toRadians(angles.z()), Math.toRadians(angles.y()), Math.toRadians(angles.x()))
                .translate(-pivot.x(), -pivot.y(), -pivot.z());
        var size = matrix.getScale(new Vector3d());
        var axes = new Matrix3d(matrix).scale(1 / size.x, 1 / size.y, 1 / size.z);
        double horizontal = Math.hypot(axes.m00, axes.m01);
        double y = Math.atan2(-axes.m02, horizontal);
        double x = horizontal > 1e-10 ? Math.atan2(axes.m12, axes.m22) : Math.atan2(-axes.m21, axes.m11);
        double z = horizontal > 1e-10 ? Math.atan2(axes.m01, axes.m00) : 0;
        if (!axes.isFinite() || !axes.equals(new Matrix3d().rotationZYX(z, y, x), 1e-8)) {
            throw new IllegalArgumentException("骨骼变换包含不可表示的缩放或剪切：" + label);
        }
        var center = new Vector3d(cube.from()).add(cube.to()).mul(0.5);
        matrix.transformPosition(center).mul(BAKED).add(8, 8, 8);
        var extent = new Vector3d(cube.to()).sub(cube.from()).mul(size).mul(BAKED * 0.5);
        var from = coordinates(new Vector3d(center).sub(extent));
        var to = coordinates(new Vector3d(center).add(extent));
        for (int axis = 0; axis < 3; axis++) {
            if (from[axis] < -16 || to[axis] > 32 || from[axis] >= to[axis]) {
                throw new IllegalArgumentException("立方体退化或超出 Java 模型范围：" + label);
            }
        }
        // 用旋转后的八个角计算世界尺度的外接圆，而非静止时某个方向的包围盒。
        var corner = new Vector3d();
        for (int mask = 0; mask < 8; mask++) {
            corner.set((mask & 1) == 0 ? cube.from().x() : cube.to().x(),
                    (mask & 2) == 0 ? cube.from().y() : cube.to().y(),
                    (mask & 4) == 0 ? cube.from().z() : cube.to().z());
            matrix.transformPosition(corner).mul(BAKED * SCALE / 16);
            radius = Math.max(radius, Math.hypot(corner.x, corner.z));
            height = Math.max(height, corner.y);
        }
        var element = new TreeMap<String, Object>();
        element.put("from", from);
        element.put("to", to);
        element.put("faces", cube.faces());
        var degrees = coordinates(new Vector3d(x, y, z).mul(180 / Math.PI));
        if (degrees[0] != 0 || degrees[1] != 0 || degrees[2] != 0) {
            element.put("rotation", Map.of("origin", coordinates(center),
                    "x", degrees[0], "y", degrees[1], "z", degrees[2]));
        }
        return element;
    }

    /** 在输出边界统一保留五位小数，避免中间姿势计算逐级积累舍入误差。 */
    private static double[] coordinates(Vector3dc value) {
        return new double[]{Math.round(value.x() * 100000) / 100000.0,
                Math.round(value.y() * 100000) / 100000.0, Math.round(value.z() * 100000) / 100000.0};
    }
}
