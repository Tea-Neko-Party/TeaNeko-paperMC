package org.zexnocs.teaneko.mc.core.execution;

import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;

/**
 * 保存在线玩家的不可变身份，不向异步业务代码暴露 Bukkit 玩家对象。
 *
 * @param uuid 玩家 UUID
 * @param name 玩家名称
 * @param connectionId 目录为本次登录分配的标识，未绑定连接的身份引用为空
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
public record FoliaOnlinePlayerRef(UUID uuid, String name, @Nullable UUID connectionId) {
    /**
     * 创建只按玩家身份查找的引用。针对一次登录的操作应使用玩家目录发布的引用。
     *
     * @param uuid 玩家 UUID
     * @param name 玩家名称
     */
    public FoliaOnlinePlayerRef(UUID uuid, String name) {
        this(uuid, name, null);
    }

    public FoliaOnlinePlayerRef {
        Objects.requireNonNull(uuid, "玩家 UUID 不能为空。");
        Objects.requireNonNull(name, "玩家名称不能为空。");
    }

    /** 已按 UUID 找到在线句柄时，拒绝把上一轮登录的工作交给新连接。 */
    boolean accepts(FoliaOnlinePlayerRef current) {
        return connectionId == null || connectionId.equals(current.connectionId);
    }
}
