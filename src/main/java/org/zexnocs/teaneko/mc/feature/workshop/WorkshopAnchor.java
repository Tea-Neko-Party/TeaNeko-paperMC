package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;

import java.util.UUID;

/**
 * 区块内的单个放置或拆除凭证。放置保留旧编码，拆除只在验空并解除实物身份之后写入。
 * 同一位置只占一个字段，任何恢复都不得从凭证还原物品或补发掉落。
 *
 * @param ref 本次放置的身份
 * @param operation 放置预留号或实际拆除操作号
 * @param removalRevision 零表示仍在原位，正数是验空拆除时锁定的机器修订
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
record WorkshopAnchor(MachineRef ref, UUID operation, long removalRevision) {
    String encode() {
        String data = ref.ownerId() + "|" + ref.instanceId() + "|" + operation + "|" + ref.type();
        return removalRevision == 0 ? "1|" + data : "remove1|" + data + "|" + removalRevision;
    }

    /** 对载入的文本做严格复核，拒绝把损坏的拆除标记解释成放置。 */
    static WorkshopAnchor decode(FoliaBlockPosition position, String encoded) {
        var parts = encoded.split("[|]", -1);
        boolean removal = parts.length == 6 && parts[0].equals("remove1");
        if (!removal && !(parts.length == 5 && parts[0].equals("1"))) {
            throw new IllegalArgumentException("工坊锚点的版本或字段数无效。");
        }
        var type = NamespacedKey.fromString(parts[4]);
        long revision = removal ? Long.parseLong(parts[5]) : 0;
        if (type == null || removal && revision < 1) {
            throw new IllegalArgumentException("工坊锚点的类型或拆除修订无效。");
        }
        var ref = new MachineRef(position, type, UUID.fromString(parts[2]), UUID.fromString(parts[1]));
        var anchor = new WorkshopAnchor(ref, UUID.fromString(parts[3]), revision);
        if (!encoded.equals(anchor.encode())) {
            throw new IllegalArgumentException("工坊锚点存在不规范的身份或修订。");
        }
        return anchor;
    }
}
