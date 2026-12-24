package org.zexnocs.teaneko.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;

import java.util.Map;
import java.util.Optional;

/**
 * 本地物品网格沿用原版材质、片元着色和深度状态，仅修正相机到顶点的距离。
 * 管线描述按类型复用，编译与释放归游戏当前的资源缓存，不能跨重载保留编译结果。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.4.0
 * @version MC-1.5.0
 */
final class WorldMaterial {
    private static final Map<RenderPipeline, RenderPipeline> PIPELINES = Map.of(
            RenderPipelines.ITEM_CUTOUT, worldPipeline(RenderPipelines.ITEM_CUTOUT),
            RenderPipelines.ITEM_TRANSLUCENT, worldPipeline(RenderPipelines.ITEM_TRANSLUCENT));

    final RenderType type;
    private final RenderPipeline pipeline;

    /** 在向服务端声明就绪前验证支持范围和着色器。失败时整个连接继续走原版展示。 */
    WorldMaterial(RenderType type) {
        this.type = type;
        this.pipeline = PIPELINES.get(type.pipeline());
        if (pipeline == null) {
            throw new IllegalArgumentException("世界网格不支持此物品材质：" + type.pipeline().getLocation());
        }
        RenderSystem.getCompiledPipeline(pipeline);
    }

    /** 使用独立的着色器标识，不替换客户端用于背包、手持物品或其他实体的管线。 */
    private static RenderPipeline worldPipeline(RenderPipeline source) {
        var targets = source.getColorTargetStates().toArray(ColorTargetState[]::new);
        var settings = new RenderPipeline.Snippet(source.getShaders(), Optional.of(source.getShaderDefines()),
                Optional.of(source.getBindGroupLayouts()), targets, targets.length,
                Optional.ofNullable(source.getDepthStencilState()), Optional.of(source.getPolygonMode()),
                Optional.of(source.isCull()), source.getVertexFormatBindings().toArray(VertexFormat[]::new),
                Optional.of(source.getPrimitiveTopology()), source.pushConstantSize());
        return RenderPipeline.builder(settings)
                .withLocation(Identifier.fromNamespaceAndPath("teaneko", source.getLocation().getPath()))
                .withVertexShader(Identifier.parse("teaneko:core/world_mesh"))
                .build();
    }

    /** @return 当前帧的原版图集、光照、变换和裁剪，使用本地网格管线绘制 */
    PreparedRenderType prepare() {
        var item = type.prepare();
        return new PreparedRenderType(item.name(), pipeline, item.oitPipelineSet(), item.dynamicTransforms(),
                item.scissorState(), item.textures());
    }
}
