package org.zexnocs.folia.mixin;

import net.minecraft.world.Container;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.behavior.TransportItemsBetweenContainers;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.storage.FoliaContainerGuard;

/**
 * 铜傀儡不计入容器浏览者，在迭代首槽及扣手持前返回原余量，让原版按仍有货物的分支另选目标。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = TransportItemsBetweenContainers.class, remap = false)
abstract class FoliaCopperGolemMixin {
    /** 同时避开空槽直接清手和合并已有物品时的原地扣减。 */
    @Inject(method = "addItemsToContainer", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private static void teaneko$deposit(PathfinderMob carrier, Container destination,
                                         CallbackInfoReturnable<ItemStack> callback) {
        if (FoliaContainerGuard.held(destination)) {
            callback.setReturnValue(carrier.getMainHandItem());
        }
    }
}
