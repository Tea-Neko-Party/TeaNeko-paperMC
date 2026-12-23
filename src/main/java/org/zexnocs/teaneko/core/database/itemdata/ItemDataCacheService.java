package org.zexnocs.teaneko.core.database.itemdata;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.cache.ConcurrentMapCacheContainer;
import org.zexnocs.teaneko.core.cache.interfaces.ICacheService;
import org.zexnocs.teaneko.core.database.itemdata.interfaces.IItemDataCacheService;
import org.zexnocs.teaneko.core.database.itemdata.interfaces.IItemDataDTO;
import org.zexnocs.teaneko.core.framework.pair.HashPair;
import org.zexnocs.teaneko.core.framework.pair.Pair;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按拥有者保存物品视图和已加载的类型集合，读取类型时合并本地新建的物品。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Service
public class ItemDataCacheService implements IItemDataCacheService {

    private final ConcurrentMapCacheContainer<Pair<String, UUID>, CacheHolder> itemDataDtoCache;

    @Autowired
    public ItemDataCacheService(ICacheService iCacheService) {
        this.itemDataDtoCache = ConcurrentMapCacheContainer.of(iCacheService);
    }

    /** 将视图加入当前拥有者的缓存。单个视图无法代表该拥有者的全部类型。 */
    @Override
    public void putCache(IItemDataDTO<?> dto) {
        var key = new HashPair<>(dto.getNamespace(), dto.getOwnerId());
        itemDataDtoCache.compute(key, (ignored, current) -> {
            var holder = current == null ? new CacheHolder() : current;
            holder.views.put(dto.getType(), dto);
            return holder;
        });
    }

    /** 保留数据库查询的不可变结果，独立于后续加入的物品视图。 */
    @Override
    public void putTypes(String namespace, UUID ownerId, Set<String> types) {
        var key = new HashPair<>(namespace, ownerId);
        var snapshot = Set.copyOf(types);
        itemDataDtoCache.compute(key, (ignored, current) -> {
            var holder = current == null ? new CacheHolder() : current;
            holder.loadedTypes = snapshot;
            return holder;
        });
    }

    @Override
    public @Nullable IItemDataDTO<?> getCache(String namespace, UUID ownerId, String type) {
        var holder = itemDataDtoCache.get(new HashPair<>(namespace, ownerId));
        return holder == null ? null : holder.views.get(type);
    }

    /**
     * @return 合并数据库结果与本地视图的不可变副本，尚未加载完整列表时返回 {@code null}
     */
    @Override
    public @Nullable Set<String> getTypes(String namespace, UUID ownerId) {
        var holder = itemDataDtoCache.get(new HashPair<>(namespace, ownerId));
        if (holder == null) {
            return null;
        }
        var loaded = holder.loadedTypes;
        if (loaded == null) {
            return null;
        }
        var types = new HashSet<>(loaded);
        types.addAll(holder.views.keySet());
        return Set.copyOf(types);
    }

    /**
     * 同一拥有者的物品视图和最近一次完整类型查询，空集合表示查询已完成。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since 4.1.3
     * @version MC-1.0.0
     */
    private static final class CacheHolder {
        private final Map<String, IItemDataDTO<?>> views = new ConcurrentHashMap<>();
        private volatile @Nullable Set<String> loadedTypes;
    }
}
