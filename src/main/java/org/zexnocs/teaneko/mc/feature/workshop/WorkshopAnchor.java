package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;

import java.util.UUID;

/**
 * 区块内的单个放置或拆除凭证。原空壳机型的新放置单独标记，避免断电补录时误当成旧壳。
 * 同一位置只占一个字段。新版凭据只能续办原号，旧标记不能签发返还权。
 *
 * @param ref 本次放置的身份
 * @param operation 放置预留号或实际拆除操作号
 * @param removalRevision 零表示仍在原位，正数是验空拆除时锁定的机器修订
 * @param receipt 新版实际移块的完整凭据，历史标记和放置为空
 * @param legacyShell 两种旧空壳的原放置锚点，仅用于区分原号补录格式
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
record WorkshopAnchor(MachineRef ref, UUID operation, long removalRevision, @Nullable WorkshopReturn receipt,
                      boolean legacyShell) {
    WorkshopAnchor(MachineRef ref, UUID operation, long removalRevision) {
        this(ref, operation, removalRevision, null, false);
    }

    WorkshopAnchor(WorkshopReturn receipt) {
        this(receipt.ref(), receipt.removal(), receipt.revision(), receipt, false);
    }

    private static boolean upgraded(MachineRef ref) {
        var tier = PlanterTier.find(ref.type());
        return tier != null && tier != PlanterTier.BASIC;
    }

    String encode() {
        if (receipt != null) {
            return receipt.encode();
        }
        String data = ref.ownerId() + "|" + ref.instanceId() + "|" + operation + "|" + ref.type();
        if (removalRevision != 0) {
            return "remove1|" + data + "|" + removalRevision;
        }
        return (upgraded(ref) && !legacyShell ? "2|" : "1|") + data;
    }

    /** 对载入的文本做严格复核，拒绝把损坏的拆除标记解释成放置。 */
    static WorkshopAnchor decode(FoliaBlockPosition position, String encoded) {
        if (encoded.startsWith(WorkshopReturn.PREFIX)) {
            var result = WorkshopReturn.decode(encoded);
            if (!result.ref().position().equals(position)) {
                throw new IllegalArgumentException("拆机凭据不属于本世界或本格。");
            }
            return new WorkshopAnchor(result);
        }
        var parts = encoded.split("[|]", -1);
        boolean removal = parts.length == 6 && parts[0].equals("remove1");
        if (!removal && !(parts.length == 5 && (parts[0].equals("1") || parts[0].equals("2")))) {
            throw new IllegalArgumentException("工坊锚点的版本或字段数无效。");
        }
        var type = NamespacedKey.fromString(parts[4]);
        long revision = removal ? Long.parseLong(parts[5]) : 0;
        if (type == null || removal && revision < 1) {
            throw new IllegalArgumentException("工坊锚点的类型或拆除修订无效。");
        }
        var ref = new MachineRef(position, type, UUID.fromString(parts[2]), UUID.fromString(parts[1]));
        var anchor = new WorkshopAnchor(ref, UUID.fromString(parts[3]), revision, null,
                parts[0].equals("1") && upgraded(ref));
        if (!encoded.equals(anchor.encode())) {
            throw new IllegalArgumentException("工坊锚点存在不规范的身份或修订。");
        }
        return anchor;
    }
}
