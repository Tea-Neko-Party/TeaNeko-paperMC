package org.zexnocs.teaneko.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.joml.Matrix4f;
import org.zexnocs.teaneko.client.api.IViewModelSource;
import org.zexnocs.teaneko.view.ViewCatalog;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * 沿用原版物品模型加载器和已拼接的贴图。读取完成后只保留顶点，不持有物品或客户端世界。
 * 展示使用 NONE 上下文，与服务端的单格物品展示保持同一局部坐标系。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.4.0
 * @version MC-1.6.0
 */
public final class ItemModelSource implements IViewModelSource {
    @Override
    public String capability() {
        return ViewCatalog.ITEM;
    }

    /** 物品展示在应用模型变换之前绕 Y 轴转半圈。 */
    @Override
    public void emit(Minecraft client, ViewCatalog.Model model, PoseStack pose,
                     BiConsumer<PoseStack.Pose, BakedQuad> output) {
        var asset = client.getModelManager().getItemModel(Identifier.parse(model.asset()));
        pose.mulPose(new Matrix4f().rotationY((float) Math.PI));
        var state = new Capture();
        asset.update(state, new ItemStack(Items.PAPER), client.getItemModelResolver(), ItemDisplayContext.NONE,
                client.level, null, 0);
        if (state.layers.isEmpty()) {
            throw new IllegalArgumentException("物品未提供可缓存的静态几何：" + model.asset());
        }
        for (var layer : state.layers) {
            if (layer.geometry.isEmpty() || !layer.tintLayers().isEmpty()) {
                throw new IllegalArgumentException("动态模型或染色需要使用原版展示：" + model.asset());
            }
            pose.pushPose();
            try {
                layer.transform.apply(false, pose.last());
                pose.mulPose(layer.local);
                for (var quad : layer.geometry) {
                    output.accept(pose.last(), quad);
                }
            } finally {
                pose.popPose();
            }
        }
    }

    /**
     * 两个版本写入四边形的时机不同。模型完成更新后再逐层读取，保留原版图层顺序。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.6.0
     */
    private static final class Capture extends ItemStackRenderState {
        private final List<QuadLayer> layers = new ArrayList<>();

        @Override
        public LayerRenderState newLayer() {
            var layer = new QuadLayer(this);
            layers.add(layer);
            return layer;
        }
    }
}
