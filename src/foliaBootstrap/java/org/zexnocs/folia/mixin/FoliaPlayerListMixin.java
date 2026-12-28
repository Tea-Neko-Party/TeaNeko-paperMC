package org.zexnocs.folia.mixin;

import ca.spottedleaf.moonrise.common.util.TickThread;
import net.kyori.adventure.text.Component;
import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.PlayerList;
import org.bukkit.event.player.PlayerLoginEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.recipe.FoliaRecipeRuntime;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;

import java.net.SocketAddress;

/**
 * 跟随玩家列表的登录、保存和配方广播边界。离服保存完成捕获后才撤销本代写权。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
@Mixin(value = PlayerList.class, remap = false)
abstract class FoliaPlayerListMixin {
    @Shadow @Final private MinecraftServer server;

    /** #31 在广播原版配方之前已完成注册表、标签和配方的最终化，重载事件在广播之后才触发。 */
    @Inject(method = "reloadRecipes()V", at = @At("HEAD"), require = 1, allow = 1)
    private void teaneko$reloadRecipes(CallbackInfo callback) {
        // 第三方可能在非刻线程直接调用广播。此时不读活表，换代后的包由连接按身份退回原版。
        if (TickThread.isTickThread()) {
            FoliaRecipeRuntime.refresh(server);
        }
    }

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
