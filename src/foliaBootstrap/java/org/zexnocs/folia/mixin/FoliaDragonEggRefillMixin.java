package org.zexnocs.folia.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DragonEggBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;
import org.zexnocs.folia.placement.FoliaNativeRemoval;

/**
 * 龙蛋转移时保护待取证的原格，避免目标写入被拒后仍移除源蛋。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.12.0
 * @version MC-1.12.0
 */
@Mixin(value = DragonEggBlock.class, remap = false)
abstract class FoliaDragonEggRefillMixin {
    /** #31 在偏移 213 以事件最终落点覆盖随机候选，编码传送特效前才能核对真正的写入格。 */
    @Inject(method = "teleport", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/BlockUtil;packDifferenceInPosition("
                    + "Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;III)I"),
            locals = LocalCapture.CAPTURE_FAILHARD, cancellable = true, require = 1, allow = 1)
    private void teaneko$eggDestination(BlockState state, Level level, BlockPos source, CallbackInfo callback,
                                        WorldBorder border, RandomSource random, int attempt, BlockPos target) {
        if (FoliaNativeRemoval.protectedAt(level, target, null)) {
            callback.cancel();
        }
    }
}
