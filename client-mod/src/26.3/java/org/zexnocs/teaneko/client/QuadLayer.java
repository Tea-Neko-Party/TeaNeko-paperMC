package org.zexnocs.teaneko.client;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.geometry.ItemQuads;
import net.minecraft.world.item.ItemDisplayContext;

import java.util.List;
import java.util.function.ObjIntConsumer;

/**
 * 26.3 的模型一次交付已烘焙的整层四边形。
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
    public void setQuads(ItemQuads quads) {
        geometry = quads.all();
    }

    /** 只在资源烘焙时划分原版物品图层，同一外观的所有实例复用分层结果。 */
    static ObjIntConsumer<LevelRenderContext> submission(List<BakedQuad> source) {
        var quads = ItemQuads.split(List.copyOf(source));
        return (context, light) -> context.submitNodeCollector().submitItem(context.poseStack(),
                ItemDisplayContext.NONE, light, OverlayTexture.NO_OVERLAY, 0, NO_TINT, quads,
                ItemStackRenderState.FoilType.NONE);
    }
}
