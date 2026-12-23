package org.zexnocs.teaneko.core.database.itemdata;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.zexnocs.teaneko.core.database.itemdata.data.ItemDataObject;
import org.zexnocs.teaneko.core.database.itemdata.exception.InvalidMetadataTypeException;
import org.zexnocs.teaneko.core.database.itemdata.interfaces.IItemDataCreateService;
import org.zexnocs.teaneko.core.database.itemdata.interfaces.IItemDataDTO;
import org.zexnocs.teaneko.core.database.itemdata.metadata.ItemMetadataScanner;

/**
 * 在同一数据库事务内查找或创建物品记录，复用命名空间、拥有者和物品类型的唯一约束。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Service
public class ItemDataCreateService implements IItemDataCreateService {
    private final ItemDataRepository itemDataRepository;
    private final ItemMetadataScanner itemMetadataScanner;

    public ItemDataCreateService(ItemDataRepository itemDataRepository,
                                 ItemMetadataScanner itemMetadataScanner) {
        this.itemDataRepository = itemDataRepository;
        this.itemMetadataScanner = itemMetadataScanner;
    }

    /**
     * 按拥有者、命名空间和物品类型查找记录。只有缺失时才在当前事务中创建。
     *
     * @param dto 提供物品标识、初始数量和元数据类型的视图
     * @return 已有或刚创建的持久化记录
     */
    @Override
    @Transactional
    public ItemDataObject createIfAbsent(IItemDataDTO<?> dto) throws InvalidMetadataTypeException {
        var ownerId = dto.getOwnerId();
        var namespace = dto.getNamespace();
        var type = dto.getType();
        var clazz = dto.getMetadataClass();

        var existing = itemDataRepository.findByOwnerIdAndNamespaceAndType(ownerId, namespace, type);
        if (existing != null) {
            return existing;
        }
        var metadataType = itemMetadataScanner.getTypeFromClass(clazz);
        var itemDataObject =
                ItemDataObject.builder()
                        .ownerId(ownerId)
                        .namespace(namespace)
                        .type(type)
                        .metadataType(metadataType)
                        .metadata(null)
                        .count(dto.getCount())
                        .build();
        return itemDataRepository.save(itemDataObject);
    }
}
