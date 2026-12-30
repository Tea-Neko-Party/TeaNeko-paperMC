package org.zexnocs.folia.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.FireChargeItem;
import net.minecraft.world.item.FlintAndSteelItem;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseFireBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.zexnocs.folia.placement.FoliaNativeRemoval;
import org.zexnocs.folia.placement.FoliaPlacementSequence;

/**
 * 火焰弹与打火石在点火事件被取消后仍会消耗。仅在尝试新建明火时按真实落点判定能否点火，
 * 点燃营火、蜡烛和插烛蛋糕仍走各自的原版分支。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.12.0
 * @version MC-1.12.0
 */
@Mixin(value = {FireChargeItem.class, FlintAndSteelItem.class}, remap = false)
abstract class FoliaFireRefillMixin {
    /** #31 两种物品都会在此处失败时直接返回，尚未触发点火事件或扣除物品。 */
    @Redirect(method = "useOn", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/BaseFireBlock;canBePlacedAt("
                    + "Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;)Z"),
            require = 1, allow = 1)
    private boolean teaneko$fireDestination(Level level, BlockPos pos, Direction direction, UseOnContext context) {
        if (FoliaNativeRemoval.protectedAt(level, pos, null)) {
            FoliaPlacementSequence.refusedRefill(context, pos, null);
            return false;
        }
        return BaseFireBlock.canBePlacedAt(level, pos, direction);
    }
}
