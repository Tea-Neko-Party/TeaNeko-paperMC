package org.zexnocs.teaneko.core.database.itemdata;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.cache.CacheService;
import org.zexnocs.teaneko.core.database.itemdata.interfaces.IItemDataCacheService;
import org.zexnocs.teaneko.core.database.itemdata.interfaces.IItemDataDTO;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证缓存只使用物品视图的公开契约，按拥有者合并数据库类型和本地视图。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class ItemDataCacheServiceTest {
    @Test
    void mergesPartialViewsWithLoadedTypesWithoutExposingMutableSets() {
        try (var caches = new CacheService()) {
            IItemDataCacheService cache = new ItemDataCacheService(caches);
            var owner = UUID.randomUUID();
            IItemDataDTO<?> local = mock(IItemDataDTO.class);
            when(local.getNamespace()).thenReturn("test");
            when(local.getOwnerId()).thenReturn(owner);
            when(local.getType()).thenReturn("local");
            cache.putCache(local);
            assertSame(local, cache.getCache("test", owner, "local"));
            assertNull(cache.getTypes("test", owner));
            assertNull(cache.getCache("other", owner, "local"));

            var loaded = new HashSet<>(Set.of("stored"));
            cache.putTypes("test", owner, loaded);
            loaded.clear();
            var snapshot = cache.getTypes("test", owner);
            assertNotNull(snapshot);
            assertEquals(Set.of("stored", "local"), snapshot);
            assertThrows(UnsupportedOperationException.class, () -> snapshot.add("outside"));

            cache.putTypes("test", owner, Set.of());
            assertEquals(Set.of("local"), cache.getTypes("test", owner));
            assertEquals(Set.of("stored", "local"), snapshot);
            assertNull(cache.getTypes("test", UUID.randomUUID()));
        }
    }
}
