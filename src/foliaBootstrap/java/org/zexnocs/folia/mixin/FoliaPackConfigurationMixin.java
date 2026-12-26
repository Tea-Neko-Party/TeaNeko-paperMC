package org.zexnocs.folia.mixin;

import io.papermc.paper.connection.PaperConfigurationTask;
import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.MinecraftServer.ServerResourcePackInfo;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.minecraft.server.network.config.ServerResourcePackConfigurationTask;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.zexnocs.folia.FoliaRenderChannel;

import java.util.Optional;
import java.util.Queue;

/**
 * Folia 26.3 #31 在注册表同步和可选行为准则之后、Paper 配置之前处理资源包。
 * 利用已有往返询问客户端，在原任务位置决定是否创建推包任务，不增加配置等待。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = ServerConfigurationPacketListenerImpl.class, remap = false)
abstract class FoliaPackConfigurationMixin extends ServerCommonPacketListenerImpl {
    @Unique
    private @Nullable ServerResourcePackInfo teaneko$pendingPack;

    protected FoliaPackConfigurationMixin(MinecraftServer server, Connection connection, CommonListenerCookie cookie) {
        super(server, connection, cookie);
    }

    /** 只延后已登记且与原版配置匹配的任务。其他包直接交还原版入队。 */
    @Redirect(method = "addOptionalTasks()V", require = 1, allow = 1,
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/server/MinecraftServer;getServerResourcePack()Ljava/util/Optional;"))
    private Optional<ServerResourcePackInfo> teaneko$offerPack(MinecraftServer source) {
        var pack = source.getServerResourcePack();
        if (pack.isPresent()) {
            var views = connection.channel.pipeline().get(FoliaRenderChannel.class);
            var offer = views == null ? null : views.offerPack(pack.get());
            if (offer != null) {
                teaneko$pendingPack = pack.get();
                send(offer);
                return Optional.empty();
            }
        }
        return pack;
    }

    /** 未确认时先执行原版任务，保留其 URL、提示和强制策略。后续任务仍留在原队列。 */
    @Redirect(method = "startNextTask()V", require = 1, allow = 1,
            at = @At(value = "INVOKE", target = "Ljava/util/Queue;poll()Ljava/lang/Object;"))
    private @Nullable Object teaneko$selectPack(Queue<ConfigurationTask> tasks) {
        if (teaneko$pendingPack != null && tasks.peek() instanceof PaperConfigurationTask) {
            var pack = teaneko$pendingPack;
            teaneko$pendingPack = null;
            var views = connection.channel.pipeline().get(FoliaRenderChannel.class);
            if (views == null || !views.selectPack(pack)) {
                return new ServerResourcePackConfigurationTask(pack);
            }
        }
        return tasks.poll();
    }
}
