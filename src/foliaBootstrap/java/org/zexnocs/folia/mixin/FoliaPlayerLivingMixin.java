package org.zexnocs.folia.mixin;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;

/**
 * 在使用物品、装备交换和死亡计时之前检查玩家保护，其他生物照常执行。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = LivingEntity.class, remap = false)
abstract class FoliaPlayerLivingMixin {
    /** 发射器在选中实体后才扣物，须先把受保护的玩家排除在候选名单之外。 */
    @Inject(method = "canEquipWithDispenser", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$dispenser(CallbackInfoReturnable<Boolean> callback) {
        if ((Object) this instanceof Player player && FoliaPlayerStorage.held(player)) {
            callback.setReturnValue(false);
        }
    }

    /** 进入时已确认没有正在使用的物品，持票期间不可开启新的消耗或提前退休。 */
    @Inject(method = {"startUsingItem(Lnet/minecraft/world/InteractionHand;Z)V", "releaseUsingItem()V",
            "setItemSlot(Lnet/minecraft/world/entity/EquipmentSlot;Lnet/minecraft/world/item/ItemStack;Z)V",
            "tickDeath()V"}, at = @At("HEAD"), cancellable = true, require = 4, allow = 4)
    private void teaneko$protect(CallbackInfo callback) {
        if ((Object) this instanceof Player player && FoliaPlayerStorage.held(player)) {
            callback.cancel();
        }
    }
}
