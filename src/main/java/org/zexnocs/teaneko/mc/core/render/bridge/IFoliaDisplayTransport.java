package org.zexnocs.teaneko.mc.core.render.bridge;

import org.bukkit.entity.Player;

import java.util.UUID;

/**
 * 由独立引导提供的原版通信能力。插件只在玩家实体域借用当前玩家，订阅句柄不保留玩家。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
public interface IFoliaDisplayTransport {
    /**
     * @param player 当前连接的玩家
     * @param pack 配套资源包标识
     * @param digest 配套资源包 SHA-1
     * @param observer 本连接和世界独有的通知接收端，注册时会收到已有状态
     * @return 本次订阅独占的展示连接
     * @throws IllegalStateException 该连接未经过早期引导或已有订阅
     */
    IFoliaDisplayConnection observe(Player player, UUID pack, String digest, IFoliaViewObserver observer);
}
