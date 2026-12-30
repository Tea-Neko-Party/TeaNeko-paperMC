package org.zexnocs.folia.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.placement.FoliaNativeRemoval;
import org.zexnocs.folia.storage.FoliaContainerGuard;

/**
 * 在生成掉落前延期原版销毁，常规替换则由原版按失败处理。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
@Mixin(value = Level.class, remap = false)
abstract class FoliaContainerLevelMixin {
    /** 先于破坏事件、掉落和状态替换，避免后续回调再掉一次。 */
    @Inject(method = "destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$destroy(BlockPos pos, boolean drops, Entity entity, int depth,
                                 CallbackInfoReturnable<Boolean> callback) {
        var level = (Level) (Object) this;
        if (FoliaNativeRemoval.protectedAir(level, pos)
                || FoliaContainerGuard.deferDestroy(level, pos, drops, entity, depth)) {
            callback.setReturnValue(false);
        }
    }

    /** 在原版捕获放置、生成树木和流体换块之前判断，单格移除仍可写入普通空气。 */
    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$replace(BlockPos pos, BlockState state, int flags, int depth,
                                 CallbackInfoReturnable<Boolean> callback) {
        var level = (Level) (Object) this;
        if (FoliaNativeRemoval.blocksChange(level, pos, null, state)
                || FoliaContainerGuard.blockChange(level, pos, state, flags, depth)) {
            callback.setReturnValue(false);
        }
    }
}
