package org.zexnocs.folia.mixin;

import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.folia.FoliaRenderChannel;
import org.zexnocs.folia.recipe.FoliaRecipeSession;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;

/**
 * 在 Folia 26.3 Build 31 的连接激活后、登录配置前挂接观察器。目标变动时要求启动失败。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.3.2
 * @version MC-1.11.0
 */
@Mixin(value = Connection.class, remap = false)
abstract class FoliaConnectionMixin {
    /** 观察器位于原版包处理器之前，出站以成功写入为准，入站继续交给原版处理。 */
    @Inject(method = "channelActive(Lio/netty/channel/ChannelHandlerContext;)V",
            at = @At("RETURN"), require = 1, allow = 1)
    private void teaneko$onActive(ChannelHandlerContext context, CallbackInfo callback) {
        context.pipeline().addBefore(context.name(), "teaneko_views", new FoliaRenderChannel());
        context.pipeline().addBefore(context.name(), "teaneko_recipes", new FoliaRecipeSession());
    }

    /** 处理连接时恰好断线的两条路径，也须把完整的原版移除链留到同一轮区域清理。 */
    @Redirect(method = "tick()V", require = 2, allow = 2,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/network/Connection;handleDisconnection()V"))
    private void teaneko$disconnect(Connection connection) {
        if (!FoliaPlayerStorage.deferDisconnect(connection)) {
            connection.handleDisconnection();
        }
    }
}
