package org.zexnocs.folia.mixin;

import net.minecraft.server.dedicated.DedicatedServer;
import org.bukkit.craftbukkit.CraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.zexnocs.folia.storage.FoliaStorageRuntime;

/**
 * 插件正常请求停服与控制台共用一次排空，保留原版重启和强制退出入口。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = CraftServer.class, remap = false)
abstract class FoliaServerStopMixin {
    /** 目标是 #31 的 DedicatedServer.halt 单参调用。 */
    @Redirect(method = "shutdown()V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/dedicated/DedicatedServer;halt(Z)V"), require = 1, allow = 1)
    private void teaneko$shutdown(DedicatedServer server, boolean wait) {
        FoliaStorageRuntime.request(server);
    }
}
