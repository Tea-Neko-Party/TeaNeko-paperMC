package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.Objects;
import java.util.UUID;

/**
 * 工坊实物引用。重放同类型的机器也必须取得新实例。
 *
 * @param position 现场位置，含世界
 * @param type 机器身份
 * @param instanceId 放置实例
 * @param ownerId 放置人
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public record MachineRef(FoliaBlockPosition position, NamespacedKey type, UUID instanceId, UUID ownerId) {
    public MachineRef {
        Objects.requireNonNull(position);
        Objects.requireNonNull(type);
        Objects.requireNonNull(instanceId);
        Objects.requireNonNull(ownerId);
    }
}
