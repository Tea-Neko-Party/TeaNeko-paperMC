package org.zexnocs.teaneko.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.client.OutlineShape.Edge;
import org.zexnocs.teaneko.client.OutlineShape.Face;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 用网格提交前的同一批顶点和图集像素烘焙局部选框。只在首次瞄准时展开透明轮廓，不持有图集。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
final class OutlineGeometry {
    private final boolean selectable;
    private final List<Face> solid = new ArrayList<>();
    private final List<OutlineCutout> cutouts = new ArrayList<>();
    private boolean hasQuads;
    private @Nullable VoxelShape cached;

    OutlineGeometry(boolean selectable) {
        this.selectable = selectable;
    }

    /** 与全透明四边形区分，缺失几何的模型不能接管绘制。 */
    boolean hasQuads() {
        return hasQuads;
    }

    /**
     * 保留原变换后的四角。按局部 UV 矩形重排透明面的顶点，支持翻转、转向和只使用部分贴图的面。
     * 动画贴图的不同帧轮廓可能不同，因此沿用真实面边界。
     */
    void add(PoseStack.Pose transform, BakedQuad quad) {
        hasQuads = true;
        // 装饰件仍需验证静态几何存在，无需读取透明像素或保存选框曲面。
        if (!selectable) {
            return;
        }
        var sprite = quad.materialInfo().sprite();
        var image = sprite.contents();
        var corners = new Vec3[4];
        var u = new double[4];
        var v = new double[4];
        for (int i = 0; i < 4; i++) {
            var point = transform.pose().transformPosition(quad.position(i), new Vector3f());
            corners[i] = new Vec3(point.x, point.y, point.z);
            u[i] = (UVPair.unpackU(quad.packedUV(i)) - sprite.getU0()) / (sprite.getU1() - sprite.getU0());
            v[i] = (UVPair.unpackV(quad.packedUV(i)) - sprite.getV0()) / (sprite.getV1() - sprite.getV0());
        }
        var face = new Face(corners[0], corners[1], corners[2], corners[3]);
        if (image.isAnimated()) {
            solid.add(face);
            return;
        }
        double left = Math.clamp(Math.min(u[0], u[2]), 0, 1) * image.width();
        double right = Math.clamp(Math.max(u[0], u[2]), 0, 1) * image.width();
        double top = Math.clamp(Math.min(v[0], v[2]), 0, 1) * image.height();
        double bottom = Math.clamp(Math.max(v[0], v[2]), 0, 1) * image.height();
        if (!(right > left && bottom > top)) {
            solid.add(face);
            return;
        }

        int width = (int) Math.ceil(right) - (int) left;
        int height = (int) Math.ceil(bottom) - (int) top;
        var pixels = new BitSet(width * height);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (!image.isTransparent(0, (int) left + x, (int) top + y)) {
                    pixels.set(y * width + x);
                }
            }
        }
        if (pixels.isEmpty()) {
            return;
        }
        if (pixels.cardinality() == width * height) {
            solid.add(face);
            return;
        }
        var texture = new Vec3[4];
        for (int i = 0; i < 4; i++) {
            int index = (u[i] > (u[0] + u[2]) / 2 ? 1 : 0) + (v[i] > (v[0] + v[2]) / 2 ? 2 : 0);
            if (texture[index] != null) {
                // 不规则 UV 映射没有唯一的横纵像素轴。
                solid.add(face);
                return;
            }
            texture[index] = corners[i];
        }
        var oriented = new Face(texture[0], texture[1], texture[3], texture[2]);
        cutouts.add(new OutlineCutout(oriented, left, top, right, bottom, pixels));
    }

    /** @return 与渲染共享局部坐标的只读形状，整面透明时交由原版决定选框 */
    VoxelShape shape() {
        if (cached != null) {
            return cached;
        }
        var edges = new LinkedHashSet<Edge>();
        for (var face : solid) {
            edges.add(new Edge(face.a(), face.b()));
            edges.add(new Edge(face.b(), face.c()));
            edges.add(new Edge(face.c(), face.d()));
            edges.add(new Edge(face.d(), face.a()));
        }
        for (var cutout : cutouts) {
            cutout.project(solid, edges);
        }
        edges.removeIf(edge -> edge.from().equals(edge.to()));
        cached = edges.isEmpty() ? Shapes.empty() : new OutlineShape(List.copyOf(solid), edges);
        solid.clear();
        cutouts.clear();
        return cached;
    }
}
