package org.zexnocs.folia.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.placement.FoliaNativeRemoval;
import org.zexnocs.folia.storage.FoliaContainerGuard;

/**
 * 防止原生区块入口绕过 Level，移除或覆盖正在交付的方块实体。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
@Mixin(value = LevelChunk.class, remap = false)
abstract class FoliaContainerChunkMixin {
    /** 直接写区块也不能回填待取证原格，拒绝时返回原生失败值。 */
    @Inject(method = "setBlockState", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$state(BlockPos pos, BlockState state, int flags, CallbackInfoReturnable<BlockState> callback) {
        var chunk = (LevelChunk) (Object) this;
        if (FoliaNativeRemoval.blocksChange(chunk.getLevel(), pos, chunk, state)
                || FoliaContainerGuard.held(chunk.getLevel(), pos)) {
            callback.setReturnValue(null);
        }
    }

    /** 保护期内不允许独立移除方块实体。 */
    @Inject(method = "removeBlockEntity", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$remove(BlockPos pos, CallbackInfo callback) {
        if (FoliaContainerGuard.held(((LevelChunk) (Object) this).getLevel(), pos)) {
            callback.cancel();
        }
    }

    /** 即使材质相同也不能替换为另一实例。 */
    @Inject(method = "setBlockEntity", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$swap(BlockEntity entity, CallbackInfo callback) {
        if (FoliaContainerGuard.held(((LevelChunk) (Object) this).getLevel(), entity.getBlockPos())) {
            callback.cancel();
        }
    }
}
