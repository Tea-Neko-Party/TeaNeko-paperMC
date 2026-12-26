package org.zexnocs.teaneko.client.menu.mixin;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.teaneko.client.menu.MenuSlotHighlights;

/**
 * 限定原版容器的选择框。保留悬停目标供说明、拖拽、按键和点击使用。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = AbstractContainerScreen.class, remap = false)
abstract class ContainerHighlightMixin extends Screen {
    @Shadow
    protected @Nullable Slot hoveredSlot;

    protected ContainerHighlightMixin(Component title) {
        super(title);
    }

    /** 原版在绘制物品前后分别提取背景和前框，两个阶段都须保留静态图标本身。 */
    @Inject(method = {"extractSlotHighlightBack", "extractSlotHighlightFront"},
            at = @At("HEAD"), cancellable = true, require = 2, allow = 2)
    private void teaneko$hideHighlight(CallbackInfo callback) {
        if (MenuSlotHighlights.hidden(title, hoveredSlot)) {
            callback.cancel();
        }
    }
}
