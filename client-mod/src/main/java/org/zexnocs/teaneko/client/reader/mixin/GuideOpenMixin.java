package org.zexnocs.teaneko.client.reader.mixin;

import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundOpenBookPacket;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;
import org.zexnocs.teaneko.client.reader.GuideScreen;

/**
 * 在客户端线程读取原版已经按玩家偏好过滤的书页。仅拦截这次服务端开书，局部变量不匹配时保留原版。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(ClientPacketListener.class)
abstract class GuideOpenMixin {
    /** 原版随后会恢复手中物品，不能推迟到下一帧再从手中取书。 */
    @Inject(method = "handleOpenBook", cancellable = true, locals = LocalCapture.CAPTURE_FAILSOFT,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Gui;setScreen(Lnet/minecraft/client/gui/screens/Screen;)V"))
    private void teaneko$openGuide(ClientboundOpenBookPacket packet, CallbackInfo callback,
                                   ItemStack stack, BookViewScreen.BookAccess book) {
        if (GuideScreen.open(book.pages())) {
            callback.cancel();
        }
    }
}
