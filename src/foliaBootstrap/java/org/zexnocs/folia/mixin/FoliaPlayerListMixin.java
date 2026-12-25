package org.zexnocs.folia.mixin;

import net.kyori.adventure.text.Component;
import net.minecraft.network.Connection;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.PlayerList;
import org.bukkit.event.player.PlayerLoginEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;

import java.net.SocketAddress;

/**
 * 用实际玩家实体区分登录代次。在原版离服保存完成捕获后才撤销本代写权。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = PlayerList.class, remap = false)
abstract class FoliaPlayerListMixin {
    /** 先按原版重复登录语义拒绝忙碌连接。#31 的原生 LoginResult 构造器仍只接受旧事件的结果枚举。 */
    @SuppressWarnings("deprecation")
    @Inject(method = "canPlayerLogin", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$login(SocketAddress address, NameAndId profile, Connection connection,
                                CallbackInfoReturnable<PlayerList.LoginResult> callback) {
        if (FoliaPlayerStorage.busy(profile.id())) {
            callback.setReturnValue(new PlayerList.LoginResult(
                    net.minecraft.network.chat.Component.translatable("multiplayer.disconnect.duplicate_login"),
                    PlayerLoginEvent.Result.KICK_OTHER));
        }
    }

    /** 在任何登录事件及内嵌保存之前绑定实体。 */
    @Inject(method = "placeNewPlayer", at = @At("HEAD"), require = 1, allow = 1)
    private void teaneko$enter(Connection connection, ServerPlayer player,
                               CommonListenerCookie cookie, CallbackInfo callback) {
        FoliaPlayerStorage.enter(player);
    }

    /** 原生文件仍有在途写者时，下一次登录继续由装档入口拒绝。 */
    @Inject(method = "remove(Lnet/minecraft/server/level/ServerPlayer;Lnet/kyori/adventure/text/Component;)"
            + "Lnet/kyori/adventure/text/Component;", at = @At("RETURN"), require = 1, allow = 1)
    private void teaneko$leave(ServerPlayer player, Component message, CallbackInfoReturnable<Component> callback) {
        FoliaPlayerStorage.leave(player);
    }
}
