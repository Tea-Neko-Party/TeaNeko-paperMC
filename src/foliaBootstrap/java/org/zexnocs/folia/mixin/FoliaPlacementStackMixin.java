package org.zexnocs.folia.mixin;

import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.placement.FoliaBlockPlacement;

/**
 * 在 #31 原栈即将调用真实事件工厂时辨认这一次使用，避免按玩家和位置误认同步嵌套的放置。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@Mixin(value = ItemStack.class, remap = false)
abstract class FoliaPlacementStackMixin {
    @Inject(method = "useOn", at = @At(value = "INVOKE",
            target = "Lorg/bukkit/craftbukkit/event/CraftEventFactory;callBlockPlaceEvent("
                    + "Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/player/Player;"
                    + "Lnet/minecraft/world/InteractionHand;Lorg/bukkit/block/BlockState;"
                    + "Lnet/minecraft/core/BlockPos;)Lorg/bukkit/event/block/BlockPlaceEvent;"),
            require = 1, allow = 1)
    private void teaneko$single(UseOnContext context, CallbackInfoReturnable<InteractionResult> callback) {
        FoliaBlockPlacement.expectEvent(context);
    }

    @Inject(method = "useOn", at = @At(value = "INVOKE",
            target = "Lorg/bukkit/craftbukkit/event/CraftEventFactory;callBlockMultiPlaceEvent("
                    + "Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/player/Player;"
                    + "Lnet/minecraft/world/InteractionHand;Ljava/util/List;"
                    + "Lnet/minecraft/core/BlockPos;)Lorg/bukkit/event/block/BlockMultiPlaceEvent;"),
            require = 1, allow = 1)
    private void teaneko$multiple(UseOnContext context, CallbackInfoReturnable<InteractionResult> callback) {
        FoliaBlockPlacement.expectEvent(context);
    }
}
