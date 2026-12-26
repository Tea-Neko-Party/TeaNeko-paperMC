package org.zexnocs.teaneko.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 从变换后的四边形提取模型局部选框。只在烘焙时借用图集，首次瞄准后只保留合并形状。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class OutlineGeometry {
    private List<AABB> faces;
    private @Nullable VoxelShape cached;

    /** 接收烘焙器交出的单模型局部面界，首次合并后释放。 */
    OutlineGeometry(List<AABB> faces) {
        this.faces = faces;
    }

    /** 整张贴图铺满的双面植株会保留透明留白，将可见像素范围映射到变换后的四角。 */
    static AABB face(PoseStack.Pose transform, BakedQuad quad) {
        var sprite = quad.materialInfo().sprite();
        var image = sprite.contents();
        var corners = new Vector3f[4];
        var texture = new Vector3f[4];
        boolean whole = !image.isAnimated();
        for (int i = 0; i < 4; i++) {
            corners[i] = transform.pose().transformPosition(quad.position(i), new Vector3f());
            if (!whole) {
                continue;
            }
            float u = (UVPair.unpackU(quad.packedUV(i)) - sprite.getU0()) / (sprite.getU1() - sprite.getU0());
            float v = (UVPair.unpackV(quad.packedUV(i)) - sprite.getV0()) / (sprite.getV1() - sprite.getV0());
            int index = (u > 0.5f ? 1 : 0) + (v > 0.5f ? 2 : 0);
            whole = Math.abs(u - (index & 1)) < 0.01 && Math.abs(v - (index >> 1)) < 0.01 && texture[index] == null;
            texture[index] = corners[i];
        }
        if (whole) {
            int left = image.width();
            int right = 0;
            int top = image.height();
            int bottom = 0;
            for (int y = 0; y < image.height(); y++) {
                for (int x = 0; x < image.width(); x++) {
                    if (!image.isTransparent(0, x, y)) {
                        left = Math.min(left, x);
                        right = Math.max(right, x + 1);
                        top = Math.min(top, y);
                        bottom = Math.max(bottom, y + 1);
                    }
                }
            }
            if (right > left) {
                var origin = texture[0];
                var width = new Vector3f(texture[1]).sub(origin).div(image.width());
                var height = new Vector3f(texture[2]).sub(origin).div(image.height());
                for (int i = 0; i < 4; i++) {
                    corners[i] = new Vector3f(origin).fma((i & 1) == 0 ? left : right, width)
                            .fma(i < 2 ? top : bottom, height);
                }
            }
        }
        var min = new Vector3f(corners[0]);
        var max = new Vector3f(corners[0]);
        for (int i = 1; i < 4; i++) {
            min.min(corners[i]);
            max.max(corners[i]);
        }
        // 消除九十度旋转产生的尾差，避免平行面无法配对。
        min.mul(4096).round().div(4096);
        max.mul(4096).round().div(4096);
        return new AABB(min.x, min.y, min.z, max.x, max.y, max.z);
    }

    /**
     * 同投影的成对轴向面围成一个部件，重合的正反面没有厚度。交叉片和成排叶片用可见总边界。
     * 实体部件按半个材质像素向外取整再并集，保留细面板，避免内缩的线条被模型深度遮住。
     *
     * @return 保留格外延伸的局部选框
     */
    VoxelShape shape() {
        if (cached != null) {
            return cached;
        }
        var bounds = faces.getFirst();
        var pairs = new HashMap<AABB, AABB>();
        var boxes = new LinkedHashSet<AABB>();
        for (var face : faces) {
            bounds = bounds.minmax(face);
            AABB key;
            if (face.minX == face.maxX) {
                key = face.move(-face.minX, 0, 0);
            } else if (face.minY == face.maxY) {
                key = face.move(0, -face.minY, 0);
            } else if (face.minZ == face.maxZ) {
                key = face.move(0, 0, -face.minZ);
            } else {
                continue;
            }
            var other = pairs.remove(key);
            if (other == null) {
                pairs.put(key, face);
            } else if (!other.equals(face)) {
                boxes.add(other.minmax(face));
            }
        }
        var shape = Shapes.empty();
        for (var box : boxes) {
            var part = Shapes.box(Math.floor(box.minX * 32) / 32, Math.floor(box.minY * 32) / 32,
                    Math.floor(box.minZ * 32) / 32, Math.ceil(box.maxX * 32) / 32,
                    Math.ceil(box.maxY * 32) / 32, Math.ceil(box.maxZ * 32) / 32);
            shape = Shapes.joinUnoptimized(shape, part, BooleanOp.OR);
        }
        if (shape.isEmpty()) {
            shape = Shapes.create(bounds.inflate(bounds.getXsize() == 0 ? 1d / 32 : 0,
                    bounds.getYsize() == 0 ? 1d / 32 : 0, bounds.getZsize() == 0 ? 1d / 32 : 0));
        }
        cached = shape.optimize();
        faces = List.of();
        return cached;
    }
}
