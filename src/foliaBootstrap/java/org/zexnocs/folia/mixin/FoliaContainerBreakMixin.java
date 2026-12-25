package org.zexnocs.folia.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.storage.FoliaContainerGuard;

/**
 * 玩家破坏在扣耐久、生成掉落或触发拆除之前拒绝，并校正本次客户端的方块预测。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = ServerPlayerGameMode.class, remap = false)
abstract class FoliaContainerBreakMixin {
    @Shadow
    protected ServerLevel level;
    @Shadow
    @Final
    protected ServerPlayer player;

    /** 持有期间拒绝本次点击，不累计一个会在玩家离开后执行的破坏动作。 */
    @Inject(method = "destroyBlock", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$break(BlockPos pos, CallbackInfoReturnable<Boolean> callback) {
        if (FoliaContainerGuard.held(level, pos)) {
            player.connection.send(new ClientboundBlockUpdatePacket(level, pos));
            callback.setReturnValue(false);
        }
    }
}
