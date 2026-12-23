package org.zexnocs.teaneko.core.database.itemdata.interfaces;

import org.zexnocs.teaneko.core.database.itemdata.data.ItemDataObject;
import org.zexnocs.teaneko.core.database.itemdata.exception.InvalidMetadataTypeException;
import org.zexnocs.teaneko.core.database.itemdata.metadata.IItemMetadata;

import java.util.UUID;

/**
 * 从物品标识或已有记录构建可提交数据库任务的物品视图。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
public interface IItemDataDtoService {
    /**
     * 创建一个新的物品数据传输对象<br>
     * 不需要进行解析，没有 UUID、metadata、数量。
     *
     * @param namespace 物品数据的命名空间
     * @param ownerId   物品数据的拥有者 UUID
     * @param type      物品数据的类型
     * @param clazz     物品元数据类型的类对象
     * @return 物品数据传输对象
     */
    <T extends IItemMetadata> IItemDataDTO<T> createItemDataDto(
            String namespace, UUID ownerId, String type, Class<T> clazz);

    /**
     * 按请求的元数据类型解析数据库记录。
     *
     * @param itemDataObject 物品数据对象
     * @param clazz          物品元数据类型的类对象
     * @return 物品数据传输对象
     * @throws InvalidMetadataTypeException 无效的物品元数据类型异常，可能出现的情况：
     * - 元数据类型在扫描的类中未找到
     * - clazz 与 itemDataObject 中的元数据类型不匹配
     */
    <T extends IItemMetadata> IItemDataDTO<T> createItemDataDto(ItemDataObject itemDataObject, Class<T> clazz)
            throws InvalidMetadataTypeException;
}
