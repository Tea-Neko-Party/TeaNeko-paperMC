package org.zexnocs.teaneko.core.database.itemdata.interfaces;

import org.zexnocs.teaneko.core.database.itemdata.data.ItemDataObject;
import org.zexnocs.teaneko.core.database.itemdata.exception.InvalidMetadataTypeException;

/**
 * 在物品事务中取得或创建持久化记录。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.8
 * @version MC-1.0.0
 */
public interface IItemDataCreateService {
    /**
     * 按拥有者、命名空间和物品类型查找记录。只有缺失时才在当前事务中创建。
     *
     * @param dto 提供物品标识、初始数量和元数据类型的视图
     * @return 已有或刚创建的持久化记录
     */
    ItemDataObject createIfAbsent(IItemDataDTO<?> dto) throws InvalidMetadataTypeException;
}
