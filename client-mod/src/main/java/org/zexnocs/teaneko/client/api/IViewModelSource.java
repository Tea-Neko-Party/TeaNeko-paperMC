package org.zexnocs.teaneko.client.api;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.zexnocs.teaneko.view.ViewCatalog;

import java.util.function.BiConsumer;

/**
 * 客户端几何能力扩展。通过 Fabric 的 teaneko:geometry 入口发现，每种能力只需一个实现。
 * 普通静态外观和阶段外观直接使用内置的物品能力，不需要客户端扩展。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.4.0
 * @version MC-1.5.0
 */
public interface IViewModelSource {
    /** @return 与服务端模型声明的 capability 对应的命名空间键 */
    String capability();

    /**
     * 在客户端线程同步取出本轮资源的几何。坐标以单格西北下角为原点，偏移和方向已由基础变换给出。
     *
     * @param client 客户端，仅供此次借用
     * @param model 已校验的目录条目
     * @param pose 位于物品中心的变换
     * @param output 按原版材质输出四边形，调用后可以复用变换
     */
    void emit(Minecraft client, ViewCatalog.Model model, PoseStack pose, BiConsumer<PoseStack.Pose, BakedQuad> output);
}
