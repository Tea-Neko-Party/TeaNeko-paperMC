package org.zexnocs.folia.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.DropperBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.folia.storage.FoliaContainerGuard;

/**
 * 投掷器不能把暂时被占用的目标当作空气向外喷射。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = DropperBlock.class, remap = false)
abstract class FoliaDropperMixin {
    /** 在选槽与分割堆之前拒绝整次尝试。 */
    @Inject(method = "dispenseFrom", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$dispense(ServerLevel level, BlockState state, BlockPos pos, CallbackInfo callback) {
        if (FoliaContainerGuard.held(level, pos.relative(state.getValue(DispenserBlock.FACING)))) {
            callback.cancel();
        }
    }
}
