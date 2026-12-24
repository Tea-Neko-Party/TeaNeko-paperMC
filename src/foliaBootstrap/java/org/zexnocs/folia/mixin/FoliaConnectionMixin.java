package org.zexnocs.folia.mixin;

import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.folia.FoliaRenderChannel;

/**
 * 在 Folia 26.3 Build 31 的连接激活后、登录配置前挂接观察器。目标变动时要求启动失败。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
@Mixin(value = Connection.class, remap = false)
abstract class FoliaConnectionMixin {
    /** 观察器位于原版包处理器之前，出站以成功写入为准，入站继续交给原版处理。 */
    @Inject(method = "channelActive(Lio/netty/channel/ChannelHandlerContext;)V",
            at = @At("RETURN"), require = 1, allow = 1)
    private void teaneko$onActive(ChannelHandlerContext context, CallbackInfo callback) {
        context.pipeline().addBefore(context.name(), "teaneko_views", new FoliaRenderChannel());
    }
}
