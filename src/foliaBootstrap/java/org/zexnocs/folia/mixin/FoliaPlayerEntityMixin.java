package org.zexnocs.folia.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.storage.player.FoliaPlayerActions;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;
import org.zexnocs.folia.storage.player.IFoliaPlayerDeferred;

import java.util.OptionalInt;
import java.util.function.Consumer;

/**
 * 保留原版每次命中的伤害、无敌时间和返回值，只在死亡将读取背包并生成掉落之前延后。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = ServerPlayer.class, remap = false)
abstract class FoliaPlayerEntityMixin implements IFoliaPlayerDeferred {
    @Unique
    private FoliaPlayerActions teaneko$pending;

    /** 跳过每刻的背包差量同步，终态发布时再发送完整视图。 */
    @Redirect(method = "tick", require = 1, allow = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;broadcastChanges()V"))
    private void teaneko$broadcast(AbstractContainerMenu menu) {
        if (!FoliaPlayerStorage.held((ServerPlayer) (Object) this)) {
            menu.broadcastChanges();
        }
    }

    @Override
    public FoliaPlayerActions teaneko$actions() {
        if (teaneko$pending == null) {
            teaneko$pending = new FoliaPlayerActions();
        }
        return teaneko$pending;
    }

    /** 原版在 die 返回后就会重置静音标志。死亡事件和掉落必须沿用原次命中的标志。 */
    @Inject(method = "die", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$death(DamageSource source, CallbackInfo callback) {
        var player = (ServerPlayer) (Object) this;
        if (FoliaPlayerStorage.held(player)) {
            boolean silent = player.silentDeath;
            teaneko$actions().defer(FoliaPlayerActions.Kind.DEATH, () -> {
                boolean current = player.silentDeath;
                player.silentDeath = silent;
                try {
                    player.die(source);
                } finally {
                    player.silentDeath = current;
                }
            });
            callback.cancel();
        }
    }

    /** 重生依赖前面的死亡回调，不能在落盘前清空原玩家对象。 */
    @Inject(method = "respawn(Ljava/util/function/Consumer;Lorg/bukkit/event/player/PlayerRespawnEvent$RespawnReason;)V",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$respawn(Consumer<ServerPlayer> continuation, PlayerRespawnEvent.RespawnReason reason,
                                  CallbackInfo callback) {
        var player = (ServerPlayer) (Object) this;
        if (FoliaPlayerStorage.held(player)) {
            teaneko$actions().defer(FoliaPlayerActions.Kind.RESPAWN, () -> {
                if (!player.isAlive() && !player.connection.isDisconnected()) {
                    player.respawn(continuation, reason);
                }
            });
            callback.cancel();
        }
    }

    /** 先拒绝从选中槽扣物。 */
    @Inject(method = "drop(Z)Z", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$dropSelected(CallbackInfoReturnable<Boolean> callback) {
        if (FoliaPlayerStorage.held((ServerPlayer) (Object) this)) {
            callback.setReturnValue(false);
        }
    }

    /** 在原生路径创建掉落实体之前阻断。 */
    @Inject(method = "drop(Lnet/minecraft/world/item/ItemStack;ZLnet/minecraft/util/Prediction;ZLjava/util/function/"
            + "Consumer;)Lnet/minecraft/world/entity/item/ItemEntity;",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$dropStack(CallbackInfoReturnable<ItemEntity> callback) {
        if (FoliaPlayerStorage.held((ServerPlayer) (Object) this)) {
            callback.setReturnValue(null);
        }
    }

    /** 防止在旧界面关窗退物之前开启另一个菜单。 */
    @Inject(method = "openMenu", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$open(CallbackInfoReturnable<OptionalInt> callback) {
        if (FoliaPlayerStorage.held((ServerPlayer) (Object) this)) {
            callback.setReturnValue(OptionalInt.empty());
        }
    }

    /** 已进入保护时不应存在消费动作，阻止迟到回调扣除实物。 */
    @Inject(method = "completeUsingItem()V", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$consume(CallbackInfo callback) {
        if (FoliaPlayerStorage.held((ServerPlayer) (Object) this)) {
            callback.cancel();
        }
    }
}
