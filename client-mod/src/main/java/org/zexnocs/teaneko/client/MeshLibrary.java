package org.zexnocs.teaneko.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.math.Axis;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.phys.AABB;
import org.zexnocs.teaneko.client.api.IViewModelSource;
import org.zexnocs.teaneko.view.ViewCatalog;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一次资源加载只解析一次模型。材质留在客户端线程，后台线程只读顶点模板和整数索引。
 * 顶点格式、纹理坐标和法线均由原版烘焙，按语义读取位置和光照偏移。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.4.0
 * @version MC-1.5.0
 */
final class MeshLibrary {
    private final List<WorldMaterial> materials = new ArrayList<>();
    private final Map<RenderType, Integer> materialIds = new HashMap<>();
    private final List<List<Template>> models = new ArrayList<>();

    /**
     * 不依赖游戏世界的单个材质片段。顶点数据在烘焙完成时冻结，局部坐标相对单格原点。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.5.0
     */
    record Template(int material, ByteBuffer vertices, int stride, int position, int light, AABB bounds) {
        /** 同一模型的顶点不随亮度或摆动重建。资源加载时只扫描一次顶点，保留伸出格外的部分。 */
        static Template of(int material, ByteBuffer vertices, int stride, int position, int light) {
            float minX = Float.POSITIVE_INFINITY;
            float minY = Float.POSITIVE_INFINITY;
            float minZ = Float.POSITIVE_INFINITY;
            float maxX = Float.NEGATIVE_INFINITY;
            float maxY = Float.NEGATIVE_INFINITY;
            float maxZ = Float.NEGATIVE_INFINITY;
            for (int i = position; i < vertices.limit(); i += stride) {
                float x = vertices.getFloat(i);
                float y = vertices.getFloat(i + 4);
                float z = vertices.getFloat(i + 8);
                minX = Math.min(minX, x);
                minY = Math.min(minY, y);
                minZ = Math.min(minZ, z);
                maxX = Math.max(maxX, x);
                maxY = Math.max(maxY, y);
                maxZ = Math.max(maxZ, z);
            }
            return new Template(material, vertices, stride, position, light,
                    new AABB(minX, minY, minZ, maxX, maxY, maxZ));
        }

        /** 复制到整批共享的输出，保留贴图、法线、覆盖图和材质自发光。 */
        void append(ByteBuffer buffer, int x, int z, int brightness) {
            int start = buffer.position();
            buffer.put(start, vertices, 0, vertices.limit());
            int end = start + vertices.limit();
            for (int offset = start; offset < end; offset += stride) {
                int p = offset + position;
                buffer.putFloat(p, buffer.getFloat(p) + x);
                buffer.putFloat(p + 8, buffer.getFloat(p + 8) + z);
                int l = offset + light;
                int minimum = buffer.getInt(l);
                int value = minimum == 0 ? brightness : Math.max(brightness & 65535, minimum & 65535)
                        | Math.max(brightness & 0xffff0000, minimum & 0xffff0000);
                buffer.putInt(l, value);
            }
            buffer.position(end);
        }
    }

    /**
     * 在客户端线程内按实际材质收集四边形，构建后立即释放临时原生内存。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.5.0
     */
    private static final class Batch implements AutoCloseable {
        private final ByteBufferBuilder scratch = new ByteBufferBuilder(4096);
        private final BufferBuilder builder;

        private Batch(RenderType type) {
            builder = new BufferBuilder(scratch, type.primitiveTopology(), type.format());
        }

        @Override
        public void close() {
            scratch.close();
        }
    }

    /** 未识别的能力、缺失资源和不支持的材质均使本轮回退原版，不发布半份目录。 */
    MeshLibrary(Minecraft client, ViewCatalog catalog) {
        var sources = new HashMap<String, IViewModelSource>();
        for (var source : FabricLoader.getInstance().getEntrypoints("teaneko:geometry", IViewModelSource.class)) {
            var previous = sources.putIfAbsent(source.capability(), source);
            if (previous != null) {
                throw new IllegalArgumentException("世界几何能力重复：" + source.capability() + "，"
                        + previous.getClass().getName() + " 与 " + source.getClass().getName());
            }
        }
        for (var model : catalog.models()) {
            var source = sources.get(model.capability());
            if (source == null) {
                throw new IllegalArgumentException("缺少世界几何能力：" + model.capability());
            }
            models.add(bake(client, model, source));
        }
    }

    private List<Template> bake(Minecraft client, ViewCatalog.Model model, IViewModelSource source) {
        var pose = new PoseStack();
        pose.translate(0.5f, model.lift() + 0.5f, 0.5f);
        pose.rotate(Axis.YP, model.key().rotation() * (float) (Math.PI / 2));
        var instance = new QuadInstance();
        instance.setColor(-1);
        instance.setLightCoords(0);
        instance.setOverlayCoords(OverlayTexture.NO_OVERLAY);
        var batches = new LinkedHashMap<RenderType, Batch>();
        try {
            source.emit(client, model, pose, (transform, quad) -> {
                var material = quad.materialInfo();
                var type = material.itemRenderType();
                if (material.sprite().contents().name().equals(MissingTextureAtlasSprite.getLocation())
                        || type.primitiveTopology() != PrimitiveTopology.QUADS) {
                    throw new IllegalArgumentException("模型贴图缺失或材质不支持静态批处理：" + model.asset());
                }
                var batch = batches.computeIfAbsent(type, Batch::new);
                batch.builder.putBakedQuad(transform, quad, instance);
            });
            if (batches.isEmpty()) {
                throw new IllegalArgumentException("模型没有可绘制的四边形：" + model.asset());
            }
            var parts = new ArrayList<Template>();
            batches.forEach((type, batch) -> {
                int id = materialIds.computeIfAbsent(type, current -> {
                    materials.add(new WorldMaterial(current));
                    return materials.size() - 1;
                });
                var format = type.format();
                try (var mesh = batch.builder.buildOrThrow()) {
                    var data = mesh.vertexBuffer();
                    byte[] copy = new byte[data.remaining()];
                    data.get(copy);
                    var vertices = ByteBuffer.wrap(copy).asReadOnlyBuffer().order(ByteOrder.nativeOrder());
                    parts.add(Template.of(id, vertices, format.getVertexSize(),
                            format.getElement("Position").offset(), format.getElement("UV2").offset()));
                }
            });
            return List.copyOf(parts);
        } finally {
            batches.values().forEach(Batch::close);
        }
    }

    List<Template> model(int index) {
        return models.get(index);
    }

    WorldMaterial material(int index) {
        return materials.get(index);
    }
}
