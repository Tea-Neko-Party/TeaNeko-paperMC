package org.zexnocs.folia.mixin;

import ca.spottedleaf.moonrise.common.util.TickThread;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.folia.placement.FoliaPlacementSequence;
import org.zexnocs.folia.storage.player.FoliaPlayerActions;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;
import org.zexnocs.folia.storage.player.IFoliaPlayerDeferred;

import static net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK;
import static net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.CHANGE_DESTROY_DIRECTION;
import static net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK;
import static net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK;

/**
 * 在网络包已切入玩家实体域后拒绝库存操作，避免只在 Netty 收包时检查造成排队漏洞。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.9.0
 */
@Mixin(value = ServerGamePacketListenerImpl.class, remap = false)
abstract class FoliaPlayerPacketMixin {
    @Shadow
    public ServerPlayer player;
    @Unique
    private final FoliaPlacementSequence teaneko$sequence = new FoliaPlacementSequence();

    /** 在任何一端修改前取消，结案时一次同步真实背包。 */
    @Inject(method = {"handleBundleItemSelectedPacket", "handlePickItemFromBlock", "handlePickItemFromEntity",
            "handleRenameItem", "handleSetBeaconPacket", "handleSelectTrade", "handleContainerSlotStateChanged",
            "handlePunch", "handlePlayerCommand", "handleAttack", "handleInteract", "handleContainerClick",
            "handlePlaceRecipe", "handleContainerButtonClick", "handleSetCreativeModeSlot", "handleChangeGameMode"},
            at = @At(value = "INVOKE", shift = At.Shift.AFTER, target = "Lnet/minecraft/network/protocol/PacketUtils;"
                    + "ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/"
                    + "PacketListener;Lnet/minecraft/server/level/ServerLevel;)V"),
            cancellable = true, require = 16, allow = 16)
    private void teaneko$packet(CallbackInfo callback) {
        if (FoliaPlayerStorage.held(player)) {
            callback.cancel();
        }
    }

    /** 选择格独立于背包内容。保留原版非法序号处理，在有效换格触发事件前回发服务器选择。 */
    @Inject(method = "handleSetCarriedItem", at = @At(value = "NEW",
            target = "org/bukkit/event/player/PlayerItemHeldEvent"), cancellable = true, require = 1, allow = 1)
    private void teaneko$select(CallbackInfo callback) {
        teaneko$sequence.reset();
        if (FoliaPlayerStorage.held(player)) {
            player.connection.send(new ClientboundSetHeldSlotPacket(player.getInventory().getSelectedSlot()));
            player.resetLastActionTime();
            callback.cancel();
        }
    }

    /** 此处已经确认预测序号并校验执行域、距离和命中点。回正点击位置和可能放置的邻格。 */
    @Inject(method = "handleUseItemOn", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/server/level/ServerPlayer;resetLastActionTime()V"),
            cancellable = true, require = 1, allow = 1)
    private void teaneko$place(ServerboundUseItemOnPacket packet, CallbackInfo callback) {
        boolean consumed = teaneko$sequence.follows(player, packet);
        if (consumed || FoliaPlayerStorage.held(player)) {
            if (consumed) {
                player.containerMenu.forceHeldSlot(InteractionHand.MAIN_HAND);
                player.containerMenu.forceHeldSlot(InteractionHand.OFF_HAND);
            }
            var hit = packet.hitResult();
            var pos = hit.getBlockPos();
            player.connection.send(new ClientboundBlockUpdatePacket(player.level(), pos));
            player.connection.send(new ClientboundBlockUpdatePacket(player.level(), pos.relative(hit.getDirection())));
            callback.cancel();
        }
    }

    /** 只在原版即将分派真实交互时关联预测序号，不重放任何网络包或交互事件。 */
    @Redirect(method = "handleUseItemOn", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayerGameMode;useItemOn("
                    + "Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/level/Level;"
                    + "Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/InteractionHand;"
                    + "Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"),
            require = 1, allow = 1)
    private InteractionResult teaneko$useItemOn(ServerPlayerGameMode mode, ServerPlayer actor, Level level,
                                                ItemStack stack, InteractionHand hand, BlockHitResult hit,
                                                ServerboundUseItemOnPacket packet) {
        return teaneko$sequence.useItemOn(mode, actor, level, stack, hand, hit, packet.sequence());
    }

    /** 直接使用物品也有客户端预测，先由原版检查限流并登记序号。 */
    @Inject(method = "handleUseItem", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;ackBlockChangesUpTo(I)V"),
            cancellable = true, require = 1, allow = 1)
    private void teaneko$use(ServerboundUseItemPacket packet, CallbackInfo callback) {
        if (teaneko$sequence.follows(player, packet)) {
            player.containerMenu.forceHeldSlot(packet.hand());
            callback.cancel();
        } else if (FoliaPlayerStorage.held(player)) {
            callback.cancel();
        }
    }

    /** 破坏类动作与丢弃、换手共用同一入口。只有破坏需要确认预测，未加载或超出范围的格不读取。 */
    @Inject(method = "handlePlayerAction", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/game/ServerboundPlayerActionPacket;"
                    + "getPos()Lnet/minecraft/core/BlockPos;"), cancellable = true, require = 1, allow = 1)
    private void teaneko$action(ServerboundPlayerActionPacket packet, CallbackInfo callback) {
        teaneko$sequence.reset();
        if (!FoliaPlayerStorage.held(player)) {
            return;
        }
        var action = packet.getAction();
        if (action == START_DESTROY_BLOCK || action == CHANGE_DESTROY_DIRECTION
                || action == STOP_DESTROY_BLOCK || action == ABORT_DESTROY_BLOCK) {
            player.connection.ackBlockChangesUpTo(packet.getSequence());
            var pos = packet.getPos();
            var level = player.level();
            if (TickThread.isTickThreadFor(level, pos.getX() >> 4, pos.getZ() >> 4, 8)
                    && player.isWithinBlockInteractionRange(pos, 1.0) && level.isLoaded(pos)) {
                player.connection.send(new ClientboundBlockUpdatePacket(level, pos));
            }
        }
        callback.cancel();
    }

    /** 关窗不应将临时物品退回在途背包，待原票释放后再关闭同一个菜单。 */
    @Inject(method = "handleContainerClose(Lnet/minecraft/network/protocol/game/ServerboundContainerClosePacket;"
            + "Lorg/bukkit/event/inventory/InventoryCloseEvent$Reason;)V",
            at = @At(value = "INVOKE", shift = At.Shift.AFTER, target = "Lnet/minecraft/network/protocol/PacketUtils;"
                    + "ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/"
                    + "PacketListener;Lnet/minecraft/server/level/ServerLevel;)V"),
            cancellable = true, require = 1, allow = 1)
    private void teaneko$close(ServerboundContainerClosePacket packet, InventoryCloseEvent.Reason reason,
                               CallbackInfo callback) {
        if (FoliaPlayerStorage.held(player)) {
            int menu = player.containerMenu.containerId;
            ((IFoliaPlayerDeferred) player).teaneko$actions().defer(FoliaPlayerActions.Kind.CLOSE, () -> {
                if (player.containerMenu.containerId == menu && !player.connection.isDisconnected()) {
                    player.connection.handleContainerClose(packet, reason);
                }
            });
            callback.cancel();
        }
    }

    /** 编辑书本经过文本过滤，必须在过滤结束后再次复核。聊天命令保留原版签名和权限链。 */
    @Inject(method = {"updateBookContents", "signBook"},
            at = @At("HEAD"), cancellable = true, require = 2, allow = 2)
    private void teaneko$lateAction(CallbackInfo callback) {
        if (FoliaPlayerStorage.held(player)) {
            callback.cancel();
        }
    }
}
