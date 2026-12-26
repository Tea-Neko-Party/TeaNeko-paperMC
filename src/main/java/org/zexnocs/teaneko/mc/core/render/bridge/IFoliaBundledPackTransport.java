package org.zexnocs.teaneko.mc.core.render.bridge;

import org.bukkit.entity.Player;

import java.util.UUID;

/**
 * 独立引导可选的配置期资源协商。旧引导只提供原版推包观察。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public interface IFoliaBundledPackTransport extends IFoliaDisplayTransport {
    /**
     * 在绑定展示观察者前登记当前资源包，解除订阅后关闭。引导还会核对原版配置，不改变其他包的下发规则。
     *
     * @param pack 配套资源包标识
     * @param digest 配套资源包 SHA-1
     * @param fingerprint 全部资源的 SHA-256 小写十六进制
     * @return 仅可撤销本次登记的幂等关闭句柄
     * @throws IllegalArgumentException 摘要或指纹格式错误
     * @throws IllegalStateException 已有活动登记
     */
    AutoCloseable registerPack(UUID pack, String digest, String fingerprint);

    /**
     * 只在对应玩家实体域查询。与展示观察者使用同一份连接事实，其他资源包的回执不计入。
     *
     * @param player 当前连接的玩家
     * @param pack 配套资源包标识
     * @param digest 配套资源包 SHA-1
     * @return 本次连接的配套内置资源仍有效，或收到对应 ID 和摘要的真实加载回执
     */
    boolean resourcesAvailable(Player player, UUID pack, String digest);
}
