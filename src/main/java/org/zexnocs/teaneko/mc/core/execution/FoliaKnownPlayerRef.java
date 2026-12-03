package org.zexnocs.teaneko.mc.core.execution;

import java.util.Objects;
import java.util.UUID;

/**
 * 保存服务器已知玩家的不可变身份，可安全传入异步指令方法。
 *
 * @param uuid 玩家 UUID
 * @param name 最近一次已知名称
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaKnownPlayerRef(UUID uuid, String name) {
    public FoliaKnownPlayerRef {
        Objects.requireNonNull(uuid, "玩家 UUID 不能为空。");
        Objects.requireNonNull(name, "玩家名称不能为空。");
    }
}
