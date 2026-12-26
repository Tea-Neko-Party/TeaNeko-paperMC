package org.zexnocs.teaneko.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.system.MemoryUtil;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;

/**
 * 渲染线程持有的常驻顶点缓冲。索引、材质和图集借用原版资源，只有顶点缓冲归本对象释放。
 * 每帧更新相机相对变换，不再为静止部件重建物品或重新上传顶点。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.4.0
 * @version MC-1.8.0
 */
final class GpuMesh implements AutoCloseable {
    /**
     * 一种材质的一次绘制。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.6.0
     */
    private record Surface(WorldMaterial material, MeshPass.Vertices vertices, int indices,
                           List<MeshTile.Span> moving, long end) {
        /** 跳过空区间，绘制相邻静态部件时复用同一份材质和变换。 */
        void draw(PreparedRenderType prepared, MeshPass pass, int first, int count) {
            if (count > 0) {
                pass.draw(prepared, vertices, first, count);
            }
        }
    }

    private final List<Surface> surfaces = new ArrayList<>();
    final AABB bounds;
    final Vec3 center;
    final List<MeshTile.Part> parts;
    final long bytes;
    final int indices;
    final boolean blended;

    /** 先完成本次全部上传，再替换旧网格。中途失败释放本次已经创建的缓冲。 */
    GpuMesh(MeshLibrary library, MeshTile.Geometry geometry) {
        bounds = geometry.bounds();
        center = bounds.getCenter();
        parts = geometry.parts();
        long total = 0;
        int longest = 0;
        try {
            for (var surface : geometry.surfaces()) {
                var material = library.material(surface.material());
                var upload = MemoryUtil.memAlloc(surface.data().length);
                try {
                    upload.put(surface.data()).flip();
                    var vertices = new MeshPass.Vertices(upload);
                    long end = surface.moving().stream().mapToLong(span -> span.motion().end()).max().orElse(0L);
                    surfaces.add(new Surface(material, vertices, surface.indices(),
                            surface.moving(), end));
                    total += vertices.handle().size();
                    longest = Math.max(longest, surface.indices());
                } finally {
                    MemoryUtil.memFree(upload);
                }
            }
        } catch (RuntimeException | Error failure) {
            try {
                close();
            } catch (RuntimeException | Error cleanup) {
                if (cleanup != failure) {
                    failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
        bytes = total;
        indices = longest;
        blended = surfaces.stream().anyMatch(surface -> surface.material().type.hasBlending());
    }

    /** 共享本帧已确保容量的索引表，使用原版材质的光照、雾和深度测试。 */
    int draw(MeshPass pass, boolean transparent, long now, float amplitude) {
        int drawn = 0;
        for (var surface : surfaces) {
            if (surface.material().type.hasBlending() != transparent) {
                continue;
            }
            var still = surface.material().prepare();
            int first = 0;
            if (amplitude > 0 && now < surface.end()) {
                var transforms = RenderSystem.getModelViewStack();
                for (var span : surface.moving()) {
                    var motion = span.motion();
                    float angle = motion.angle(now) * amplitude;
                    if (angle == 0) {
                        continue;
                    }
                    surface.draw(still, pass, first, span.first() - first);
                    transforms.pushMatrix();
                    try {
                        motion.rotate(transforms, span.x(), span.z(), angle);
                        surface.draw(surface.material().prepare(), pass, span.first(), span.count());
                    } finally {
                        transforms.popMatrix();
                    }
                    first = span.first() + span.count();
                }
            }
            surface.draw(still, pass, first, surface.indices() - first);
            drawn += surface.indices() / 6;
        }
        return drawn;
    }

    /** 仅释放本次上传拥有的缓冲，原版索引和材质由游戏管理。 */
    @Override
    public void close() {
        releaseAll(surfaces, surface -> surface.vertices().handle().close());
    }

    /**
     * 单个缓冲或整个网格关闭失败时仍处理其余资源。清空所有权集合后传播首个异常，后续异常附在其上。
     *
     * @param owned 本轮独占、释放后清空的集合
     * @param release 在渲染线程释放一个资源
     */
    static <T> void releaseAll(Collection<T> owned, Consumer<T> release) {
        Throwable first = null;
        for (var item : owned) {
            try {
                release.accept(item);
            } catch (RuntimeException | Error failure) {
                if (first == null) {
                    first = failure;
                } else if (failure != first) {
                    first.addSuppressed(failure);
                }
            }
        }
        owned.clear();
        if (first instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (first instanceof Error error) {
            throw error;
        }
    }
}
