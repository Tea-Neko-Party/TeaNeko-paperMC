package org.zexnocs.teaneko.client.outline.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;
import org.zexnocs.teaneko.client.TeaNekoRenderClient;

/**
 * 26.3 在主手用物结果写入后读取实际返回值。本版在命中前还保留挥手动画局部变量。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.1
 * @version MC-1.8.1
 */
@Mixin(Minecraft.class)
abstract class AgricultureUseMixin {
    /** 主手请求已发送，只有纠正田块的 PASS 不能再次沿旧视线使用空气或副手。 */
    @Inject(method = "startUseItem()V", cancellable = true, locals = LocalCapture.CAPTURE_FAILSOFT,
            at = @At(value = "INVOKE_ASSIGN", target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;"
                    + "useItemOn(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/InteractionHand;"
                    + "Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"))
    private void teaneko$afterFieldUse(CallbackInfo callback, InteractionHand[] hands, int length, int index,
                                       InteractionHand hand, ItemStack held, SwingAnimation animation,
                                       BlockHitResult hit, int previousCount, InteractionResult result) {
        var outline = TeaNekoRenderClient.outline();
        if (outline != null && outline.stopUseFallback(hand, hit, result)) {
            callback.cancel();
        }
    }
}
