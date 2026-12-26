package org.zexnocs.teaneko.client;

import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.component.DataComponentInitializers;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.Identifier;

/**
 * 26.3 的原版物品材质样本，混合材质按透明度拆分提交。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.1
 */
final class ItemMaterialSample {
    static final int SOLID_GROUPS = 2;

    private ItemMaterialSample() {
    }

    /** 按 26.3 原版注册表绑定物品默认组件，无需客户端世界或连接。 */
    static void bindItems() {
        BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(VanillaRegistries.createWorldLookup())
                .forEach(DataComponentInitializers.PendingComponents::apply);
    }

    /** 提交树只需材质类型，不初始化纹理图集。 */
    static BakedQuad.MaterialInfo material(boolean transparent) {
        var texture = Identifier.parse("teaneko:sample");
        var type = transparent ? RenderTypes.itemTranslucent(texture) : RenderTypes.itemCutout(texture);
        var layer = transparent ? ChunkSectionLayer.TRANSLUCENT : ChunkSectionLayer.CUTOUT;
        return new BakedQuad.MaterialInfo(null, layer, type, null, null, -1, null, 0);
    }
}
