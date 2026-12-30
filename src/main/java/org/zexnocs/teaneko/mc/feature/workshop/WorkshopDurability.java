package org.zexnocs.teaneko.mc.feature.workshop;

import org.zexnocs.teaneko.mc.core.storage.FoliaDataCheckpoint;

import javax.sql.DataSource;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 在主库正式核对前封锁工坊原号。只读核账不创建本对象，确认后不驻留历史操作。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.12.0
 * @version MC-1.14.0
 */
final class WorkshopDurability extends FoliaDataCheckpoint {
    private final Set<UUID> pending = ConcurrentHashMap.newKeySet();

    WorkshopDurability(DataSource source) {
        super(source);
    }

    /** 同号不能在完成持久核对前再次提交或按可见回执发布。 */
    void begin(UUID operation) {
        if (!pending.add(operation)) {
            throw new IllegalStateException("工坊原号尚未完成持久核对：" + operation);
        }
    }

    void requireVerified(UUID operation) {
        if (pending.contains(operation)) {
            throw new IllegalStateException("工坊原号尚未完成持久核对：" + operation);
        }
    }

    void verified(UUID operation) {
        pending.remove(operation);
    }
}
