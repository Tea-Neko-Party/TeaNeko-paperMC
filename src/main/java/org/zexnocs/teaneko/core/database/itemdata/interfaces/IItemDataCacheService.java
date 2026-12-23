package org.zexnocs.teaneko.core.database.itemdata.interfaces;

import org.jspecify.annotations.Nullable;

import java.util.Set;
import java.util.UUID;

/**
 * 按命名空间、拥有者和类型缓存物品视图。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.8
 * @version MC-1.0.0
 */
public interface IItemDataCacheService {
    /**
     * 创建物品数据传输对象 DTO 的缓存
     *
     * @param dto 物品数据对象
     */
    void putCache(IItemDataDTO<?> dto);

    /**
     * 保存本次查询得到的完整物品类型列表。
     *
     * @param namespace 物品命名空间
     * @param ownerId   物品拥有者 ID
     * @param types     物品类型集合
     */
    void putTypes(String namespace, UUID ownerId, Set<String> types);

    /**
     * 按拥有者和类型查找已缓存的物品视图。
     *
     * @param namespace 物品命名空间
     * @param ownerId   用户 ID
     * @param type      类型
     * @return 物品数据传输对象
     */
    @Nullable IItemDataDTO<?> getCache(String namespace, UUID ownerId, String type);

    /**
     * 根据 (namespace, ownerId) 获取物品类型集合
     *
     * @param namespace 物品命名空间
     * @param ownerId   物品拥有者 ID
     * @return 当前类型集合的不可变副本，尚未加载完整列表时返回 {@code null}
     */
    @Nullable Set<String> getTypes(String namespace, UUID ownerId);
}
