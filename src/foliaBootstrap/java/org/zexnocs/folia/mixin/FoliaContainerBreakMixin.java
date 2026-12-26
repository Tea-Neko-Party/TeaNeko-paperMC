package org.zexnocs.folia.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.bukkit.event.player.PlayerInteractEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;
import org.zexnocs.folia.placement.FoliaPlacementSequence;
import org.zexnocs.folia.storage.FoliaContainerGuard;

/**
 * 玩家破坏在扣耐久、生成掉落或触发拆除之前拒绝，并校正本次客户端的方块预测。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.9.0
 */
@Mixin(value = ServerPlayerGameMode.class, remap = false)
abstract class FoliaContainerBreakMixin {
    @Shadow
    protected ServerLevel level;
    @Shadow
    @Final
    protected ServerPlayer player;

    /** 在 #31 的真实交互事件返回后、保存默认行为裁定前读取原事件，保留所有监听器的最终否决。 */
    @Inject(method = "useItemOn", at = @At(value = "FIELD",
            target = "Lnet/minecraft/server/level/ServerPlayerGameMode;firedInteract:Z"),
            locals = LocalCapture.CAPTURE_FAILHARD, require = 1, allow = 1)
    private void teaneko$interaction(ServerPlayer actor, Level world, ItemStack stack, InteractionHand hand,
                                     BlockHitResult hit, CallbackInfoReturnable<InteractionResult> callback,
                                     BlockPos position, BlockState state, boolean denyBlock, boolean denyItem,
                                     PlayerInteractEvent event) {
        FoliaPlacementSequence.afterInteraction(actor, hit, event);
    }

    /** 持有期间拒绝本次点击，不累计一个会在玩家离开后执行的破坏动作。 */
    @Inject(method = "destroyBlock", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$break(BlockPos pos, CallbackInfoReturnable<Boolean> callback) {
        if (FoliaContainerGuard.held(level, pos)) {
            player.connection.send(new ClientboundBlockUpdatePacket(level, pos));
            callback.setReturnValue(false);
        }
    }
}
