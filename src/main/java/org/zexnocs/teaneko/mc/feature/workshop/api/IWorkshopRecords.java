package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;

/**
 * 业务模块声明可恢复的记录类型。仅在异步读档时解码，不从存档反射加载类型。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public interface IWorkshopRecords {
    /**
     * @param type 机器类型
     * @param key 该实例内的字段名
     * @return 由本模块维护的具体记录类型，其他字段返回空
     */
    @Nullable Class<?> recordType(NamespacedKey type, String key);
}
