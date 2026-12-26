package org.zexnocs.teaneko.mc.feature.workshop.machine;

import org.bukkit.NamespacedKey;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;

import java.util.Set;

/**
 * 在线与离线恢复使用同一份机型目录。空机只保存公共身份和修订，不声明库存、生产或网络字段。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@Component
final class MachineRecords implements IWorkshopRecords {
    /** {@inheritDoc} */
    @Override
    public Set<NamespacedKey> machines() {
        return MachineContent.TYPES.keySet();
    }
}
