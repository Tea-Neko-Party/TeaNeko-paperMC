package org.zexnocs.folia.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.core.dispenser.FlintAndSteelDispenseItemBehavior;
import net.minecraft.core.dispenser.OptionalDispenseItemBehavior;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;
import org.zexnocs.folia.placement.FoliaNativeRemoval;

/**
 * 发射器在待取证原格点明火时保留打火石耐久，不干预引燃实体、炸药或营火的分支。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.12.0
 * @version MC-1.12.0
 */
@Mixin(value = FlintAndSteelDispenseItemBehavior.class, remap = false)
abstract class FoliaFlintDispenserRefillMixin extends OptionalDispenseItemBehavior {
    /** #31 预设发射成功，即使点火事件取消也会进入扣耐久路径，保护格须显式失败并返回原栈。 */
    @Inject(method = "execute", at = @At(value = "INVOKE",
            target = "Lorg/bukkit/event/block/BlockIgniteEvent;isCancelled()Z"),
            locals = LocalCapture.CAPTURE_FAILHARD, cancellable = true, require = 1, allow = 1)
    private void teaneko$igniteDestination(BlockSource source, ItemStack stack, CallbackInfoReturnable<ItemStack> callback,
                                           ServerLevel level, Direction direction, BlockPos target) {
        if (FoliaNativeRemoval.protectedAt(level, target, null)) {
            setSuccess(false);
            callback.setReturnValue(stack);
        }
    }
}
