package org.zexnocs.folia.mixin;

import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.core.dispenser.OptionalDispenseItemBehavior;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.DispenserBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.placement.FoliaNativeRemoval;

/**
 * 发射器投放凋灵骷髅头颅和雕刻南瓜时，保护待取证原格并保留发射物。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.12.0
 * @version MC-1.12.0
 */
@Mixin(targets = {"net.minecraft.core.dispenser.DispenseItemBehavior$7",
        "net.minecraft.core.dispenser.DispenseItemBehavior$8"}, remap = false)
abstract class FoliaGolemRefillMixin extends OptionalDispenseItemBehavior {
    /** 两条分支都忽略写块结果。沿用发射时的朝向，在事件放行后直接返回，不能回落到装备分支。 */
    @Inject(method = "execute", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;setBlockAndUpdate("
                    + "Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z"),
            cancellable = true, require = 1, allow = 1)
    private void teaneko$golemDestination(BlockSource source, ItemStack stack,
                                          CallbackInfoReturnable<ItemStack> callback) {
        var target = source.pos().relative(source.state().getValue(DispenserBlock.FACING));
        if (FoliaNativeRemoval.protectedAt(source.level(), target, null)) {
            setSuccess(false);
            callback.setReturnValue(stack);
        }
    }
}
