package org.zexnocs.teaneko.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ObjIntConsumer;

/**
 * 供光影使用的原版物品提交数据。复用网格来源已算好的变换，保留相邻层次的顺序，
 * 不创建展示实体、物品栈或按帧重烘焙。仅在资源所属的客户端线程使用。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class WorldItemModel {
    /**
     * 相同局部姿态的一段连续几何。提交时使用本次可见网格自己的光照。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Layer(Matrix4fc transform, ObjIntConsumer<LevelRenderContext> submit) {
    }

    private final List<Layer> layers = new ArrayList<>();
    private final List<BakedQuad> pending = new ArrayList<>();
    private Matrix4fc transform;
    private int quads;

    /** 扩展可以在每次输出后复用姿态，必须在回调返回前冻结矩阵。 */
    void add(PoseStack.Pose pose, BakedQuad quad) {
        if (!pose.pose().equals(transform)) {
            flush();
            transform = new Matrix4f(pose.pose());
        }
        pending.add(quad);
        quads++;
    }

    /** 完成当前姿态的原版分层。目录构建完成后不再修改。 */
    void flush() {
        if (!pending.isEmpty()) {
            layers.add(new Layer(transform, QuadLayer.submission(pending)));
            pending.clear();
        }
    }

    /** @return 已按原版材质提交的四边形数 */
    int submit(LevelRenderContext context, int light) {
        var stack = context.poseStack();
        for (var layer : layers) {
            stack.pushPose();
            try {
                stack.mulPose(layer.transform());
                layer.submit().accept(context, light);
            } finally {
                stack.popPose();
            }
        }
        return quads;
    }
}
