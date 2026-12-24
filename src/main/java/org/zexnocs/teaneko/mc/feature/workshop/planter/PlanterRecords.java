package org.zexnocs.teaneko.mc.feature.workshop.planter;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;

/**
 * 盆模块只声明自己的生产存档，出货关系由物流模块独立声明。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Component
final class PlanterRecords implements IWorkshopRecords {
    @Override
    public @Nullable Class<?> recordType(NamespacedKey type, String key) {
        return PlanterContent.PLANTER.equals(type) && "growth".equals(key) ? PlanterCycle.State.class : null;
    }
}
