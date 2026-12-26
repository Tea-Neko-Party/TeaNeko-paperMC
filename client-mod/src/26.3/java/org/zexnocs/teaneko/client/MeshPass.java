package org.zexnocs.teaneko.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelTerrainRenderContext;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;

import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Consumer;

/**
 * 26.3 在主通道结束后使用独立的绘制通道，同一帧的所有网格共用它。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.6.0
 */
record MeshPass(RenderPass pass, RenderSystem.AutoStorageIndexBuffer index) {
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
        LevelRenderEvents.AFTER_RENDER_PASS.register(listener::accept);
    }

    /** 共享索引在提交前一次扩容，保证同帧内的引用有效。 */
    static void render(LevelTerrainRenderContext context, int maxIndices, Consumer<MeshPass> draw) {
        var index = RenderSystem.getSequentialBuffer(QUADS);
        index.getBuffer(maxIndices);
        var target = context.gameRenderer().mainRenderTarget();
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        try (var channel = encoder.createRenderPass(() -> "TeaNeko 世界外观", target.getColorTextureView(),
                Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
            draw.accept(new MeshPass(channel, index));
        } finally {
            encoder.submit();
        }
    }

    void draw(PreparedRenderType material, Vertices vertices, int first, int count) {
        var range = new StagedVertexBuffer.ExecuteInfo(vertices.handle(), index.getBuffer(), index.type(),
                0, first, count, QUADS);
        material.drawFromBuffer(range, pass);
    }
}
