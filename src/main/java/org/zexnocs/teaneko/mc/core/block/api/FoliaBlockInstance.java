package org.zexnocs.teaneko.mc.core.block.api;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;

import java.util.Objects;
import java.util.UUID;

/**
 * 标识一次具体放置，防止迟到操作误用同位置后来放置的方块。
 *
 * @param type 扩展的方块类型
 * @param instanceId 本次放置的唯一标识
 * @param carrier 存档时的原版载体
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaBlockInstance(NamespacedKey type, UUID instanceId, Material carrier) {
    public FoliaBlockInstance {
        Objects.requireNonNull(type, "方块类型不能为空。");
        Objects.requireNonNull(instanceId, "方块实例不能为空。");
        Objects.requireNonNull(carrier, "方块载体不能为空。");
    }
}
