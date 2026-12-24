package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;

import java.util.UUID;

import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.*;

/**
 * 固定各机允许恢复的物流字段。业务读档只从这些已知类型解码，不执行存档指定的类名。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Component
final class LogisticsRecords implements IWorkshopRecords {
    /** {@inheritDoc} */
    @Override
    public @Nullable Class<?> recordType(NamespacedKey type, String key) {
        if (SILO.equals(type) && SiloStock.KEY.equals(key)) {
            return SiloStock.class;
        }
        if (COLLECTOR.equals(type) && NetworkRoutes.Handover.KEY.equals(key)) {
            return NetworkRoutes.Handover.class;
        }
        if ("remove_confirmation".equals(key) && (COLLECTOR.equals(type) || HUB.equals(type) || SILO.equals(type))) {
            return UUID.class;
        }
        if (!NetworkRoutes.KEY.equals(key)) {
            return null;
        }
        if (NetworkRoutes.PLANTER.equals(type)) {
            return NetworkRoutes.Binding.class;
        }
        if (COLLECTOR.equals(type)) {
            return NetworkRoutes.Collector.class;
        }
        if (SILO.equals(type)) {
            return NetworkRoutes.Membership.class;
        }
        return HUB.equals(type) ? NetworkRoutes.Hub.class : null;
    }
}
