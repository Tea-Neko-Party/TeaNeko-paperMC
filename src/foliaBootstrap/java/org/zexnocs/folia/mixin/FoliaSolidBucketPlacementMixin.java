package org.zexnocs.folia.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SolidBucketItem;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.placement.FoliaBlockPlacement;
import org.zexnocs.folia.placement.FoliaNativeRemoval;

/**
 * 仅在桥接粉雪放置时延后原生换桶，避免外层多格事件回滚时先丢失副手材料。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.9.0
 * @version MC-1.12.0
 */
@Mixin(value = SolidBucketItem.class, remap = false)
abstract class FoliaSolidBucketPlacementMixin {
    /** 发射器直接调用此入口，原生会忽略写块失败并交还空桶。 */
    @Inject(method = "emptyContents", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$powder(LivingEntity actor, Level level, BlockPos pos, BlockHitResult hit,
                                CallbackInfoReturnable<Boolean> callback) {
        if (FoliaNativeRemoval.protectedAt(level, pos, null)) {
            callback.setReturnValue(false);
        }
    }

    /** 原生已经决定余物及创造模式行为，保持返回的同一物品。 */
    @Redirect(method = "useOn", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Player;setItemInHand("
                    + "Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/item/ItemStack;)V"),
            require = 1, allow = 1)
    private void teaneko$bucket(Player player, InteractionHand hand, ItemStack item, UseOnContext context) {
        if (!FoliaBlockPlacement.deferBucket(context, item)) {
            player.setItemInHand(hand, item);
        }
    }
}
