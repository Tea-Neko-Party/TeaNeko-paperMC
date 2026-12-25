package org.zexnocs.folia.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChestBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.storage.FoliaContainerGuard;

/**
 * 普通和潜行放置都在选择连接对象时排除正在交付的单箱。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = ChestBlock.class, remap = false)
abstract class FoliaChestMixin {
    /** 允许邻位放成独立单箱，原箱身份保持不变。 */
    @Inject(method = "candidatePartnerFacing", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$partner(Level level, BlockPos pos, Direction side, CallbackInfoReturnable<Direction> callback) {
        if (FoliaContainerGuard.held(level, pos.relative(side))) {
            callback.setReturnValue(null);
        }
    }
}
