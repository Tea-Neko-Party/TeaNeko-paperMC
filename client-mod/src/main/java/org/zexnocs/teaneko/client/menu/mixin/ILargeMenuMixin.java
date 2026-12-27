package org.zexnocs.teaneko.client.menu.mixin;

import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.zexnocs.teaneko.client.menu.LargeMenuClient;

/**
 * 在原版设置好玩家容器、首次显示界面之前选用同一容器的增强视图。未注入时服务器保留原版分页。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@Mixin(targets = "net.minecraft.client.gui.screens.MenuScreens$ScreenConstructor", remap = false)
interface ILargeMenuMixin {
    @ModifyArg(method = "fromPacket", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/Gui;setScreen(Lnet/minecraft/client/gui/screens/Screen;)V"),
            index = 0, require = 0, allow = 1)
    private Screen teaneko$largeMenu(Screen original) {
        return LargeMenuClient.view(original);
    }
}
