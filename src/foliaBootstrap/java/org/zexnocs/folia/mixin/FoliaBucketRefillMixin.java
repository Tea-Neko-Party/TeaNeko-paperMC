package org.zexnocs.folia.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.placement.FoliaNativeRemoval;

/**
 * 阻止桶在待取证原格倾倒。蒸发、放鱼和换空桶等行为不能只靠底层写块失败来阻断。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.12.0
 * @version MC-1.12.0
 */
@Mixin(value = BucketItem.class, remap = false)
abstract class FoliaBucketRefillMixin {
    /** 以递归定位后的实际倒桶格为准，走原版取消路径同步玩家背包。 */
    @Redirect(method = "emptyContents(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/level/Level;"
            + "Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/BlockHitResult;Lnet/minecraft/core/Direction;"
            + "Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/InteractionHand;)Z",
            at = @At(value = "INVOKE", target = "Lorg/bukkit/event/player/PlayerBucketEmptyEvent;isCancelled()Z"),
            require = 1, allow = 1)
    private boolean teaneko$empty(PlayerBucketEmptyEvent event, LivingEntity actor, Level level, BlockPos pos,
                                  BlockHitResult hit, Direction face, BlockPos clicked, ItemStack held,
                                  InteractionHand hand) {
        return event.isCancelled() || FoliaNativeRemoval.protectedAt(level, pos, null);
    }

    /** 发射器走无玩家事件的四参数入口。 */
    @Inject(method = "emptyContents(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/level/Level;"
            + "Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/BlockHitResult;)Z",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$dispense(LivingEntity actor, Level level, BlockPos pos, BlockHitResult hit,
                                   CallbackInfoReturnable<Boolean> callback) {
        if (FoliaNativeRemoval.protectedAt(level, pos, null)) {
            callback.setReturnValue(false);
        }
    }
}
