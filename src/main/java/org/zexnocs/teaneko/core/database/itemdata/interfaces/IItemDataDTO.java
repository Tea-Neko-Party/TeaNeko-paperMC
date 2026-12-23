package org.zexnocs.teaneko.core.database.itemdata.interfaces;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.database.itemdata.metadata.IItemMetadata;

import java.util.UUID;

/**
 * 物品数量与元数据的读取契约。写入通过关联的数据库任务提交。
 *
 * @param <T> 元数据类型
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
public interface IItemDataDTO<T extends IItemMetadata> {
    /**
     * 获取拥有者 ID
     * @return 拥有者 UUID
     */
    UUID getOwnerId();

    /**
     * 获取命名空间
     * @return 命名空间
     */
    String getNamespace();

    /**
     * 获取类型
     * @return 类型
     */
    String getType();

    /**
     * 获取元数据
     * @return 元数据
     */
    @Nullable
    T getMetadata();

    /**
     * @return 元数据类型，未声明元数据的记录可以为空
     */
    @Nullable Class<?> getMetadataClass();

    /**
     * 获取物品数量
     * @return 物品数量
     */
    int getCount();

    /**
     * 获取数据库任务用于上传数据到数据库
     * @param taskName 任务名称
     * @return 数据库任务配置接口
     */
    IItemDataDtoTaskConfig<T> getDatabaseTaskConfig(String taskName);
}
