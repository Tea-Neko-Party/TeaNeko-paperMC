package org.zexnocs.folia.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.bukkit.craftbukkit.event.CraftEventFactory;
import org.bukkit.event.Event;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;
import org.zexnocs.folia.placement.FoliaNativeRemoval;
import org.zexnocs.folia.placement.FoliaPlacementSequence;
import org.zexnocs.folia.storage.FoliaContainerGuard;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse;

import java.util.List;

/**
 * 在 #31 的真实交互、挖掘和移块路径约束一次右键拆除。保留普通破坏的容器占用检查。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
@Mixin(value = ServerPlayerGameMode.class, remap = false)
abstract class FoliaContainerBreakMixin {
    @Shadow
    protected ServerLevel level;
    @Shadow
    @Final
    protected ServerPlayer player;
    @Shadow
    private boolean isDestroyingBlock;

    /** 在 #31 的真实交互事件返回后、保存默认行为裁定前读取原事件，保留所有监听器的最终否决。 */
    @Inject(method = "useItemOn", at = @At(value = "FIELD",
            target = "Lnet/minecraft/server/level/ServerPlayerGameMode;firedInteract:Z"),
            locals = LocalCapture.CAPTURE_FAILHARD, require = 1, allow = 1)
    private void teaneko$interaction(ServerPlayer actor, Level world, ItemStack stack, InteractionHand hand,
                                     BlockHitResult hit, CallbackInfoReturnable<InteractionResult> callback,
                                     BlockPos position, BlockState state, boolean denyBlock, boolean denyItem,
                                     PlayerInteractEvent event) {
        FoliaPlacementSequence.afterInteraction(actor, hit, event, state, isDestroyingBlock);
    }

    /** #31 第一次调用是无限材料分支，只有第二次调用允许申请原生扣料移交。 */
    @Redirect(method = "useItemOn", at = @At(value = "INVOKE", ordinal = 1,
            target = "Lnet/minecraft/world/item/ItemStack;useOn(Lnet/minecraft/world/item/context/UseOnContext;)"
                    + "Lnet/minecraft/world/InteractionResult;"), require = 1, allow = 1)
    private InteractionResult teaneko$useStack(ItemStack stack, UseOnContext context, ServerPlayer actor,
                                              Level world, ItemStack original, InteractionHand hand, BlockHitResult hit) {
        return FoliaPlacementSequence.useStack(stack, context, hit);
    }

    /** 只有外层那次原生 START 可以进入。监听器重入同一坐标也不能继承瞬破。 */
    @Inject(method = "handleBlockBreakAction", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$start(BlockPos pos, ServerboundPlayerActionPacket.Action action, Direction face,
                               int height, int sequence, CallbackInfo callback) {
        var removal = FoliaNativeRemoval.current();
        if (removal != null && (isDestroyingBlock || !removal.start(player, level, pos, action, face, sequence))) {
            callback.cancel();
        }
    }

    /** 创造直达破坏前也必须尊重左击时对手中物的否决。 */
    @Redirect(method = "handleBlockBreakAction", at = @At(value = "INVOKE",
            target = "Lorg/bukkit/event/player/PlayerInteractEvent;isCancelled()Z"), require = 1, allow = 1)
    private boolean teaneko$left(PlayerInteractEvent event) {
        return event.isCancelled() || FoliaNativeRemoval.current() != null
                && (event.useInteractedBlock() == Event.Result.DENY || event.useItemInHand() == Event.Result.DENY);
    }

    /** 只给真实伤害事件提供瞬破候选，不改玩家能力、工具或方块硬度。 */
    @Redirect(method = "handleBlockBreakAction", at = @At(value = "INVOKE",
            target = "Lorg/bukkit/craftbukkit/event/CraftEventFactory;callBlockDamageEvent("
                    + "Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;"
                    + "Lnet/minecraft/world/item/ItemStack;Z)Lorg/bukkit/event/block/BlockDamageEvent;"),
            require = 1, allow = 1)
    private BlockDamageEvent teaneko$instant(ServerPlayer actor, BlockPos pos, Direction face,
                                             ItemStack stack, boolean original) {
        return CraftEventFactory.callBlockDamageEvent(actor, pos, face, stack,
                original || FoliaNativeRemoval.current() != null);
    }

    /** 插件撤回瞬破时，即使原有速度足够也不得继续破坏或进入普通挖掘。 */
    @Redirect(method = "handleBlockBreakAction", at = @At(value = "INVOKE",
            target = "Lorg/bukkit/event/block/BlockDamageEvent;isCancelled()Z"), require = 1, allow = 1)
    private boolean teaneko$damage(BlockDamageEvent event) {
        return event.isCancelled() || FoliaNativeRemoval.current() != null && !event.getInstaBreak();
    }

    /** 旧块在左击中变为空气时，截在 #31 的续挖分支之前，绝不写入 destroyPos。 */
    @Inject(method = "handleBlockBreakAction", at = @At(value = "FIELD", ordinal = 1,
            target = "Lnet/minecraft/server/level/ServerPlayerGameMode;isDestroyingBlock:Z"),
            cancellable = true, require = 1, allow = 1)
    private void teaneko$noMining(CallbackInfo callback) {
        if (FoliaNativeRemoval.current() != null) {
            callback.cancel();
        }
    }

    /** #31 的创造、瞬破、停止挖掘三个调用点共用此处。拆除作用域只接受 START 可达的前两条。 */
    @Redirect(method = "handleBlockBreakAction", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayerGameMode;destroyAndAck("
                    + "Lnet/minecraft/core/BlockPos;ILjava/lang/String;)V"), require = 3, allow = 3)
    private void teaneko$destroy(ServerPlayerGameMode mode, BlockPos pos, int sequence, String reason) {
        var removal = FoliaNativeRemoval.current();
        if (removal == null || removal.permit()) {
            mode.destroyAndAck(pos, sequence, reason);
        }
    }

    /** 持有期间拒绝本次点击，不累计一个会在玩家离开后执行的破坏动作。 */
    @Inject(method = "destroyBlock", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$break(BlockPos pos, CallbackInfoReturnable<Boolean> callback) {
        var removal = FoliaNativeRemoval.current();
        if (removal != null && !removal.enter(player, level, pos) || FoliaContainerGuard.held(level, pos)
                || FoliaNativeRemoval.protectedAir(level, pos)) {
            player.connection.send(new ClientboundBlockUpdatePacket(level, pos));
            callback.setReturnValue(false);
        }
    }

    /** 只分派原事件一次。没有原生拆除许可的程序破坏同样受机器保护。 */
    @Redirect(method = "destroyBlock", at = @At(value = "INVOKE",
            target = "Lorg/bukkit/event/block/BlockBreakEvent;callEvent()Z"), require = 1, allow = 1)
    private boolean teaneko$dispatch(BlockBreakEvent event) {
        var removal = FoliaNativeRemoval.current();
        return removal == null ? FoliaPlacementUse.dispatchBreak(event, null) : removal.dispatch(event);
    }

    /** 在原版移块的唯一调用点复核并取得实效，不能依据外层 destroyBlock 的返回值。 */
    @Redirect(method = "destroyBlock", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;removeBlock(Lnet/minecraft/core/BlockPos;Z)Z"),
            require = 1, allow = 1)
    private boolean teaneko$remove(ServerLevel world, BlockPos pos, boolean moving) {
        var removal = FoliaNativeRemoval.current();
        return removal == null ? world.removeBlock(pos, moving) : removal.remove(world, pos, moving);
    }

    /** #31 即使移块返回假也会扣工具耐久。拆除失败在此返回，捕获列表由外层 finally 恢复。 */
    @Inject(method = "destroyBlock", at = @At(value = "FIELD",
            target = "Lnet/minecraft/SharedConstants;DEBUG_BLOCK_BREAK:Z"),
            cancellable = true, require = 1, allow = 1)
    private void teaneko$removed(BlockPos pos, CallbackInfoReturnable<Boolean> callback) {
        var removal = FoliaNativeRemoval.current();
        if (removal != null && !removal.removed()) {
            callback.setReturnValue(false);
        }
    }

    /** 物理更新允许插件切换玩家选槽。不得把刚换入的工具当成本次破坏使用的工具。 */
    @Redirect(method = "destroyBlock", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;mineBlock(Lnet/minecraft/world/level/Level;"
                    + "Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;"
                    + "Lnet/minecraft/world/entity/player/Player;)V"), require = 1, allow = 1)
    private void teaneko$mineBlock(ItemStack stack, Level world, BlockState state, BlockPos pos, Player actor) {
        var removal = FoliaNativeRemoval.current();
        if (removal == null || removal.originalTool() && actor.getMainHandItem() == stack) {
            stack.mineBlock(world, state, pos, actor);
        }
    }

    /** #31 第一次查询只决定载体自身的战利品。不能连同失去依附的地毯等物一起关闭。 */
    @Redirect(method = "destroyBlock", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lorg/bukkit/event/block/BlockBreakEvent;isDropItems()Z"), require = 1, allow = 1)
    private boolean teaneko$carrierDrops(BlockBreakEvent event) {
        return FoliaNativeRemoval.current() == null && event.isDropItems();
    }

    /** 仅有连锁掉落时沿用原生事件和最终取消裁定，不为已托管返还的实物再发空掉落事件。 */
    @Redirect(method = "destroyBlock", at = @At(value = "INVOKE",
            target = "Lorg/bukkit/craftbukkit/event/CraftEventFactory;handleBlockDropItemEvent("
                    + "Lorg/bukkit/block/Block;Lorg/bukkit/block/BlockState;"
                    + "Lnet/minecraft/server/level/ServerPlayer;Ljava/util/List;)V"), require = 1, allow = 1)
    private void teaneko$secondaryDrops(org.bukkit.block.Block block, org.bukkit.block.BlockState original,
                                        ServerPlayer actor, List<ItemEntity> drops) {
        if (FoliaNativeRemoval.current() == null || !drops.isEmpty()) {
            CraftEventFactory.handleBlockDropItemEvent(block, original, actor, drops);
        }
    }
}
