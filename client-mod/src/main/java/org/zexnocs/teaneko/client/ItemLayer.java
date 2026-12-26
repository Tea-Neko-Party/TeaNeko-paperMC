package org.zexnocs.teaneko.client;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.resources.model.cuboid.ItemTransform;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.List;

/**
 * 记录单层的局部变换和静态几何，实际四边形的写入入口由各版本提供。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.6.0
 * @version MC-1.8.0
 */
abstract class ItemLayer extends ItemStackRenderState.LayerRenderState {
    // 模型来源在烘焙时已排除动态染色层，物品绘制时复用空的染色表。
    static final int[] NO_TINT = new int[0];

    final Matrix4f local = new Matrix4f();
    ItemTransform transform = ItemTransform.NO_TRANSFORM;
    List<BakedQuad> geometry = List.of();

    ItemLayer(ItemStackRenderState owner) {
        owner.super();
    }

    @Override
    public void setLocalTransform(Matrix4fc matrix) {
        local.set(matrix);
    }

    @Override
    public void setItemTransform(ItemTransform item) {
        transform = item;
    }
}
