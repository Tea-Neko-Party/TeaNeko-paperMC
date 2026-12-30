package org.zexnocs.folia.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.MossyCarpetBlock;
import net.minecraft.world.level.block.PitcherCropBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;
import org.zexnocs.folia.placement.FoliaBlockPlacement;
import org.zexnocs.folia.placement.FoliaNativeRemoval;
import org.zexnocs.folia.placement.FoliaPlacementSequence;

/**
 * 在原生放置前保护待清标的实际占格，记录需要回正的客户端预测。
 * 辨认粉雪桶的内层放置上下文，并在桥接放置失败时截断后续变换方块或进食分支。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.9.0
 * @version MC-1.12.0
 */
@Mixin(value = BlockItem.class, remap = false)
abstract class FoliaBlockItemMixin {
    /** 贴墙物品有独立的可放判定。在 #31 确定真实落点和状态后、首个占格写入前统一拒绝。 */
    @Inject(method = "place", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/BlockItem;placeBlock(Lnet/minecraft/world/item/context/BlockPlaceContext;"
                    + "Lnet/minecraft/world/level/block/state/BlockState;)Z"),
            locals = LocalCapture.CAPTURE_FAILHARD, cancellable = true, require = 1, allow = 1)
    private void teaneko$footprint(BlockPlaceContext original, CallbackInfoReturnable<InteractionResult> callback,
                                   BlockPlaceContext context, BlockState state) {
        var level = context.getLevel();
        var pos = context.getClickedPos();
        BlockPos extra = null;
        var block = state.getBlock();
        if (block instanceof DoorBlock || block instanceof MossyCarpetBlock
                || block instanceof DoublePlantBlock && !(block instanceof PitcherCropBlock)) {
            extra = pos.above();
        } else if (block instanceof AbstractBedBlock) {
            // 原生先应用物品方块状态，随后 setPlacedBy 才根据最终朝向写床头。
            var properties = context.getItemInHand().getOrDefault(DataComponents.BLOCK_STATE,
                    BlockItemStateProperties.EMPTY);
            extra = pos.relative(properties.apply(state).getValue(AbstractBedBlock.FACING));
        }
        if (FoliaNativeRemoval.protectedAt(level, pos, null)
                || extra != null && FoliaNativeRemoval.protectedAt(level, extra, null)) {
            FoliaPlacementSequence.refusedRefill(original, pos, extra);
            callback.setReturnValue(InteractionResult.FAIL);
        }
    }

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
