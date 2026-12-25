package org.zexnocs.folia.mixin;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;

/**
 * 在箭矢回收和背包写入之前保留原物，不消费来源。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = AbstractArrow.class, remap = false)
abstract class FoliaPlayerArrowMixin {
    /** 原物保持在世界中，下一次正常触碰时再尝试拾取。 */
    @Inject(method = "playerTouch(Lnet/minecraft/world/entity/player/Player;)V",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$pickup(Player player, CallbackInfo callback) {
        if (FoliaPlayerStorage.held(player)) {
            callback.cancel();
        }
    }
}
