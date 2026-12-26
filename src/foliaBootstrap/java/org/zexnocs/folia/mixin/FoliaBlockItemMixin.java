package org.zexnocs.folia.mixin;

import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.placement.FoliaBlockPlacement;

/**
 * 辨认粉雪桶的内层原生放置上下文，并在桥接放置失败时截断后续变换方块或进食分支。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@Mixin(value = BlockItem.class, remap = false)
abstract class FoliaBlockItemMixin {
    /** 粉雪桶在 place 中发出首个事件，需要保留由本次原始命中派生的上下文身份。 */
    @Redirect(method = "useOn", at = @At(value = "NEW", target = "net/minecraft/world/item/context/BlockPlaceContext"),
            require = 1, allow = 1)
    private BlockPlaceContext teaneko$context(UseOnContext context) {
        var placement = new BlockPlaceContext(context);
        FoliaBlockPlacement.bindPlacement(context, placement);
        return placement;
    }

    @Inject(method = "place", at = @At(value = "INVOKE",
            target = "Lorg/bukkit/craftbukkit/event/CraftEventFactory;callBlockPlaceEvent("
                    + "Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/player/Player;"
                    + "Lnet/minecraft/world/InteractionHand;Lorg/bukkit/block/BlockState;"
                    + "Lnet/minecraft/core/BlockPos;)Lorg/bukkit/event/block/BlockPlaceEvent;"),
            require = 1, allow = 1)
    private void teaneko$bucket(BlockPlaceContext context, CallbackInfoReturnable<InteractionResult> callback) {
        FoliaBlockPlacement.expectEvent(context);
    }

    /** #31 的放置结果未消耗动作才会执行 Item.useOn。 */
    @Inject(method = "useOn", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/Item;useOn(Lnet/minecraft/world/item/context/UseOnContext;)"
                    + "Lnet/minecraft/world/InteractionResult;"), cancellable = true, require = 1, allow = 1)
    private void teaneko$placementOnly(UseOnContext context, CallbackInfoReturnable<InteractionResult> callback) {
        if (FoliaBlockPlacement.owns(context)) {
            callback.setReturnValue(InteractionResult.FAIL);
        }
    }
}
