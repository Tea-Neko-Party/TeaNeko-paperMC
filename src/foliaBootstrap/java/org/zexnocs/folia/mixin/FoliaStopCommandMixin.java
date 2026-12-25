package org.zexnocs.folia.mixin;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.commands.StopCommand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.zexnocs.folia.storage.FoliaStorageRuntime;

/**
 * 保留 stop 原版权限和反馈，接管其唯一一次正常停服调用。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = StopCommand.class, remap = false)
abstract class FoliaStopCommandMixin {
    /** 原请求内同步关准入，原始 halt 仅由独立引导续行。 */
    @Redirect(method = "lambda$register$0(Lcom/mojang/brigadier/context/CommandContext;)I",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;halt(Z)V"),
            require = 1, allow = 1)
    private static void teaneko$stop(MinecraftServer server, boolean wait) {
        FoliaStorageRuntime.request(server);
    }
}
