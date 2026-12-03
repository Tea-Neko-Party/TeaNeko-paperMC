package org.zexnocs.teaneko.mc.core.execution;

import java.util.Objects;
import java.util.UUID;

/**
 * 保存在线玩家的不可变身份，不向异步业务代码暴露 Bukkit 玩家对象。
 *
 * @param uuid 玩家 UUID
 * @param name 玩家名称
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaOnlinePlayerRef(UUID uuid, String name) {
    public FoliaOnlinePlayerRef {
        Objects.requireNonNull(uuid, "玩家 UUID 不能为空。");
        Objects.requireNonNull(name, "玩家名称不能为空。");
    }
}
