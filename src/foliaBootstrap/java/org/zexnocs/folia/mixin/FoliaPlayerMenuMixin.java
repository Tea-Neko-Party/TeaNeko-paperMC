package org.zexnocs.folia.mixin;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;

/**
 * 拦住原生容器点击，避免快捷移动、拖动和数字键操作先从另一端扣物。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = AbstractContainerMenu.class, remap = false)
abstract class FoliaPlayerMenuMixin {
    /** 在菜单实际操作前复核，覆盖绕过网络入口的同步调用。 */
    @Inject(method = "clicked", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$click(int slot, int button, ContainerInput input, Player player, CallbackInfo callback) {
        if (FoliaPlayerStorage.held(player)) {
            callback.cancel();
        }
    }
}
