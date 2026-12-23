package org.zexnocs.teaneko.core.database.easydata.api;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.database.base.interfaces.IDatabaseTaskConfig;
import org.zexnocs.teaneko.core.database.easydata.core.exception.JsonSerializationFailedException;

/**
 * 配置当前目标的键值写入，沿用数据库任务的事务与缓存更新顺序。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.8
 * @version MC-1.0.0
 */
public interface IEasyDataDtoTaskConfig extends IDatabaseTaskConfig {
    /**
     * 设置值，并在数据库中进行更新。
     * 如果值为 null，则删除该键。
     * @param key 键。
     * @param value 值。
     * @param <T> 类型。
     * @return 当前任务配置
     * @throws JsonSerializationFailedException 值无法序列化时抛出
     */
    <T> IEasyDataDtoTaskConfig set(String key, @Nullable T value) throws JsonSerializationFailedException;

    /**
     * 设置布尔值。
     * @param key 键。
     * @param value 值。
     * @return 当前任务配置
     */
    default IEasyDataDtoTaskConfig setBoolean(String key, boolean value) throws JsonSerializationFailedException {
        return set(key, value);
    }

    /**
     * 删除键。
     * @param key 键。
     * @return 当前任务配置
     */
    IEasyDataDtoTaskConfig remove(String key);
}
