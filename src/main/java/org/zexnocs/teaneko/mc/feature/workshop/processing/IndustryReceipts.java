package org.zexnocs.teaneko.mc.feature.workshop.processing;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.ElementSupply;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionStage;

/**
 * 田间只读查询同主邻机的授权和开批回执。恢复从正式原号取证，不重发开批。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
@Component
record IndustryReceipts(IWorkshop workshop, IndustryLine line) implements ElementSupply.IReceipts {
    /** 田间恢复可能晚于同一块里的机器。原号清标后只重读原机，不按坐标寻找替代机。 */
    @Override
    public void changed(UUID machineId) {
        var ref = workshop.find(machineId);
        if (ref != null && IndustryRecords.TYPES.contains(ref.type())) {
            line.signal(ref);
        }
    }

    /** {@inheritDoc} */
    @Override
    public boolean bound(FoliaBlockPosition soil, UUID owner, UUID fieldId, UUID plantId,
                         @Nullable UUID exceptMachine) {
        // 补扫前或停用中没有完整可用的机具目录，不能据空目录放行田间解绑定。
        if (!workshop.ready()) {
            return true;
        }
        for (var ref : workshop.machines(owner)) {
            var at = ref.position();
            if (ref.instanceId().equals(exceptMachine) || !IndustryRecords.TYPES.contains(ref.type())
                    || !soil.worldId().equals(at.worldId()) || at.y() != soil.y()
                    || at.chunkX() != soil.chunkX() || at.chunkZ() != soil.chunkZ()
                    || Math.max(Math.abs(at.x() - soil.x()), Math.abs(at.z() - soil.z())) != 1) {
                continue;
            }
            IndustryStock stock;
            try {
                stock = IndustryRecords.read(workshop, ref);
            } catch (IllegalStateException removed) {
                // 枚举目录后，未授权的相邻空机可能已被拆除。存量机读取失败不能当作没有授权。
                if (workshop.revision(ref) >= 0) {
                    throw removed;
                }
                continue;
            }
            var source = stock.source();
            if (source != null && source.soil().equals(soil) && source.fieldId().equals(fieldId)
                    && source.plantId().equals(plantId)) {
                return true;
            }
        }
        return false;
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<@Nullable Boolean> committed(UUID owner, UUID machineId, UUID opId, List<String> arguments) {
        var request = new WorkshopRequest(opId, IndustryRecords.START, arguments);
        return workshop.receipt(owner, machineId, request).thenApply(receipt ->
                receipt.isEmpty() ? Boolean.FALSE : IndustryLine.payment(opId, receipt.get()));
    }
}
