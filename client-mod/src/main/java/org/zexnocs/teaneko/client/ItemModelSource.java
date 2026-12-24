package org.zexnocs.teaneko.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.resources.model.cuboid.ItemTransform;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.geometry.ItemQuads;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.zexnocs.teaneko.client.api.IViewModelSource;
import org.zexnocs.teaneko.view.ViewCatalog;

import java.util.function.BiConsumer;

/**
 * 沿用原版物品模型加载器和已拼接的贴图。读取完成后只保留顶点，不持有物品或客户端世界。
 * 展示使用 NONE 上下文，与服务端的单格物品展示保持同一局部坐标系。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.4.0
 * @version MC-1.5.0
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
        pose.rotate(Axis.YP, (float) Math.PI);
        var state = new Capture(pose, output);
        asset.update(state, new ItemStack(Items.PAPER), client.getItemModelResolver(), ItemDisplayContext.NONE,
                client.level, null, 0);
        if (state.emitted != state.layers || state.layers == 0) {
            throw new IllegalArgumentException("物品未提供可缓存的静态几何：" + model.asset());
        }
    }

    /**
     * 按原版顺序叠加展示与部件局部变换。通过公开的图层写入接口接收烘焙结果。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.5.0
     */
    private static final class Capture extends ItemStackRenderState {
        private final PoseStack pose;
        private final BiConsumer<PoseStack.Pose, BakedQuad> output;
        private int layers;
        private int emitted;

        private Capture(PoseStack pose, BiConsumer<PoseStack.Pose, BakedQuad> output) {
            this.pose = pose;
            this.output = output;
        }

        @Override
        public LayerRenderState newLayer() {
            layers++;
            return new LayerRenderState() {
                private final Matrix4f local = new Matrix4f();
                private ItemTransform transform = ItemTransform.NO_TRANSFORM;

                @Override
                public void setLocalTransform(Matrix4fc matrix) {
                    local.set(matrix);
                }

                @Override
                public void setItemTransform(ItemTransform item) {
                    transform = item;
                }

                @Override
                public void setQuads(ItemQuads quads) {
                    if (!tintLayers().isEmpty()) {
                        throw new IllegalArgumentException("动态染色需要使用原版展示。");
                    }
                    pose.pushPose();
                    try {
                        transform.apply(false, pose.last());
                        pose.mulPose(local);
                        for (var quad : quads.all()) {
                            output.accept(pose.last(), quad);
                        }
                        emitted++;
                    } finally {
                        pose.popPose();
                    }
                }
            };
        }
    }
}
