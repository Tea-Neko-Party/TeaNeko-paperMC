package org.zexnocs.teaneko.core.database.itemdata.metadata;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.reload.AbstractScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IClassScanner;

import java.util.HashMap;
import java.util.Map;

/**
 * 同时构建物品元数据的持久化标识和 Java 类型索引。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Service
public class ItemMetadataScanner extends AbstractScanner<ItemMetadataScanner.Index> {
    private final IClassScanner classScanner;

    public ItemMetadataScanner(IClassScanner classScanner) {
        this.classScanner = classScanner;
    }

    /** 不允许同一持久化标识指向不同类型。 */
    @Override
    protected Index scan() {
        var byType = new HashMap<String, Class<?>>();
        var byClass = new HashMap<Class<?>, String>();
        classScanner.getClassesWithAnnotation(ItemMetadata.class).forEach((type, annotation) -> {
            var previous = byType.putIfAbsent(annotation.value(), type);
            if (previous != null) {
                throw new IllegalStateException("物品元数据标识重复：" + annotation.value()
                        + "，" + previous.getName() + "、" + type.getName());
            }
            byClass.put(type, annotation.value());
        });
        return new Index(Map.copyOf(byType), Map.copyOf(byClass));
    }

    /**
     * @param type 持久化标识
     * @return 元数据类型，未注册时为空
     */
    public @Nullable Class<?> getClassFromType(@Nullable String type) {
        return type == null || type.isEmpty() ? null : snapshot().byType().get(type);
    }

    /**
     * @param type 元数据类型
     * @return 持久化标识，未注册时为空
     */
    public @Nullable String getTypeFromClass(@Nullable Class<?> type) {
        return type == null ? null : snapshot().byClass().get(type);
    }

    /**
     * 元数据的双向只读索引。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    record Index(Map<String, Class<?>> byType, Map<Class<?>, String> byClass) {
    }
}
