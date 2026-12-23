package org.zexnocs.teaneko.core.database.itemdata;

import org.zexnocs.teaneko.core.database.itemdata.interfaces.IItemDataDtoTaskConfig;
import org.zexnocs.teaneko.core.database.itemdata.metadata.IItemMetadata;

/**
 * 为可写的物品缓存对象创建事务任务。只有提交后更新缓存的实现需要访问具体类型。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.8
 * @version MC-1.0.0
 */
public interface IItemDataConfigService {

    /**
     * 构建物品数据传输对象任务配置
     * @param itemDataDTO 物品数据传输对象
     * @param taskName 任务名称
     * @return 物品数据传输对象任务配置
     * @param <T> 物品元数据类型
     */
    <T extends IItemMetadata> IItemDataDtoTaskConfig<T> buildDatabaseTaskConfig(
            ItemDataDTO<T> itemDataDTO, String taskName);
}
