package org.zexnocs.teaneko.client.outline.mixin;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.teaneko.client.TeaNekoRenderClient;

/**
 * 在原版选框提取结束后替换视觉形状。沿用原版线条提交、深度测试和光影模组的绘制通道。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.1
 */
@Mixin(LevelExtractor.class)
abstract class OutlineMixin {
    /** 空气、未命中、世界边界及未获订阅的连接继续沿用原版结果。 */
    @Inject(method = "extractBlockOutline", at = @At("TAIL"))
    private void teaneko$extractOutline(Camera camera, LevelRenderState frame, CallbackInfo callback) {
        var outline = TeaNekoRenderClient.outline();
        var original = frame.blockOutlineRenderState;
        if (outline == null || original == null) {
            return;
        }
        var client = Minecraft.getInstance();
        var level = client.level;
        if (level != null && client.hitResult instanceof BlockHitResult hit
                && hit.getType() == HitResult.Type.BLOCK && !hit.isWorldBorderHit()
                && original.pos().equals(hit.getBlockPos())) {
            var eye = camera.isDetached() ? camera.entity().getEyePosition() : camera.position();
            frame.blockOutlineRenderState = outline.select(original, eye, hit.getLocation(),
                    pos -> level.getBlockState(pos).getShape(level, pos, CollisionContext.of(camera.entity())).isEmpty());
        }
    }
}
