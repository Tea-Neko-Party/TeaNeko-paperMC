package org.zexnocs.folia.mixin;

import io.papermc.paper.threadedregions.RegionizedWorldData;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;

/**
 * 断开处理、移出连接表、移除区块票必须由同一轮原版断线分支完整执行。
 * 有待执行动作时把连接留在原区域，解锁后的第一轮由 Folia 自行保存和拆除。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = RegionizedWorldData.class, remap = false)
abstract class FoliaPlayerRegionMixin {
    /** 仅影响本轮是否进入断开分支，不改变连接对网络、业务和实体调度器报告的真实状态。 */
    @Redirect(method = "tickConnections", require = 1, allow = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/network/Connection;isConnected()Z"))
    private boolean teaneko$keep(Connection connection) {
        return connection.isConnected() || FoliaPlayerStorage.deferDisconnect(connection);
    }

    /** 已经关闭的连接不能继续处理网络请求；另一条路径还须覆盖 tick 中途才断开的情形。 */
    @Redirect(method = "tickConnections", require = 1, allow = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/network/Connection;tick()V"))
    private void teaneko$tick(Connection connection) {
        if (connection.isConnected() || !FoliaPlayerStorage.deferDisconnect(connection)) {
            connection.tick();
        }
    }
}
