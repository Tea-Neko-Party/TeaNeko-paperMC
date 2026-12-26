package org.zexnocs.teaneko.client;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.world.item.ItemDisplayContext;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ObjIntConsumer;

/**
 * 26.2 的模型向可写列表追加本层四边形。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.6.0
 * @version MC-1.8.0
 */
final class QuadLayer extends ItemLayer {
    QuadLayer(ItemStackRenderState owner) {
        super(owner);
    }

    @Override
    public List<BakedQuad> prepareQuadList() {
        geometry = new ArrayList<>();
        return geometry;
    }

    /** 冻结资源代次内的四边形，按本帧物品管线编码，避免混用光影扩展后的顶点格式。 */
    static ObjIntConsumer<LevelRenderContext> submission(List<BakedQuad> source) {
        var quads = List.copyOf(source);
        return (context, light) -> context.submitNodeCollector().submitItem(context.poseStack(),
                ItemDisplayContext.NONE, light, OverlayTexture.NO_OVERLAY, 0, NO_TINT, quads,
                ItemStackRenderState.FoilType.NONE);
    }
}
