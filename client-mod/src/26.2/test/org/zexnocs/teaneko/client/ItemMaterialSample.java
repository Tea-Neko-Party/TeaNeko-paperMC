package org.zexnocs.teaneko.client;

import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.resources.Identifier;

/**
 * 26.2 的原版物品材质样本，混合材质同层提交到半透明阶段。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class ItemMaterialSample {
    static final int SOLID_GROUPS = 1;

    private ItemMaterialSample() {
    }

    /** 提交树只需材质类型，不初始化纹理图集。 */
    static BakedQuad.MaterialInfo material(boolean transparent) {
        var texture = Identifier.parse("teaneko:sample");
        var type = transparent ? RenderTypes.itemTranslucent(texture) : RenderTypes.itemCutout(texture);
        var layer = transparent ? ChunkSectionLayer.TRANSLUCENT : ChunkSectionLayer.CUTOUT;
        return new BakedQuad.MaterialInfo(null, layer, type, -1, true, 0);
    }
}
