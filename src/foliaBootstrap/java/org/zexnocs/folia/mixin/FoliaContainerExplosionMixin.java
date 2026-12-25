package org.zexnocs.folia.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.folia.storage.FoliaContainerGuard;

import java.util.function.BiConsumer;

/**
 * 爆炸事件选中方块之后、获取战利品和移除方块之前截获受保护容器。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = BlockBehaviour.class, remap = false)
abstract class FoliaContainerExplosionMixin {
    /** 保留本次销毁的参数，不保存整场爆炸引用和临时掉落收集器。 */
    @Inject(method = "onExplosionHit", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$explosion(BlockState state, ServerLevel level, BlockPos pos, Explosion explosion,
                                   BiConsumer<ItemStack, BlockPos> collector, CallbackInfo callback) {
        if (FoliaContainerGuard.deferExplosion(level, pos, explosion)) {
            callback.cancel();
        }
    }
}
