package org.zexnocs.teaneko.client;

import com.mojang.blaze3d.IndexType;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelTerrainRenderContext;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;

import java.nio.ByteBuffer;
import java.util.function.Consumer;

/**
 * 26.2 的原版材质自行开启绘制通道。本帧借用已扩容的四边形索引。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.6.0
 */
record MeshPass(GpuBuffer indices, IndexType indexType) {
    static final PrimitiveTopology QUADS = PrimitiveTopology.QUADS;

    /**
     * 网格拥有的顶点缓冲，上传完成后不再持有临时内存。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.6.0
     */
    record Vertices(GpuBuffer handle) {
        Vertices(ByteBuffer data) {
            this(RenderSystem.getDevice().createBuffer(() -> "TeaNeko 世界外观", GpuBuffer.USAGE_VERTEX, data));
        }
    }

    static void register(Consumer<LevelTerrainRenderContext> listener) {
        LevelRenderEvents.END_MAIN.register(listener::accept);
    }

    /** 共享索引在提交前一次扩容，保证同帧内的引用有效。 */
    static void render(LevelTerrainRenderContext context, int maxIndices, Consumer<MeshPass> draw) {
        var index = RenderSystem.getSequentialBuffer(QUADS);
        var buffer = index.getBuffer(maxIndices);
        draw.accept(new MeshPass(buffer, index.type()));
    }

    void draw(PreparedRenderType material, Vertices vertices, int first, int count) {
        material.drawFromBuffer(vertices.handle(), indices, indexType, 0, first, count);
    }
}
