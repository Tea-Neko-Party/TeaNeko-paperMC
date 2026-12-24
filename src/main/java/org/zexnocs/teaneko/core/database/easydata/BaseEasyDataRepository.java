package org.zexnocs.teaneko.core.database.easydata;

import jakarta.persistence.LockModeType;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.transaction.annotation.Transactional;
import org.zexnocs.teaneko.core.database.easydata.api.BaseEasyDataObject;
import org.zexnocs.teaneko.core.database.easydata.core.exception.EasyDataConflictException;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataFactory;

import java.util.List;
import java.util.Objects;

/**
 * 以命名空间、目标和键定位唯一行，提供普通写入与带前提的事务写入。
 *
 * @param <T> 对应的 EasyDataObject
 * @author zExNocs
 * @date 2026/12/25
 * @since 4.0.8
 * @version MC-1.8.0
 */
@NoRepositoryBean
public interface BaseEasyDataRepository<T extends BaseEasyDataObject>
        extends JpaRepository<T, Long>, IEasyDataFactory<T> {
    /**
     * 通过命名空间和对象获取数据对象。
     * @param namespace 命名空间。
     * @param target 对象。
     * @return 数据对象。
     */
    List<T> findByNamespaceAndTarget(String namespace, String target);

    /**
     * 通过命名空间和对象和键获取数据对象的值。
     * @param namespace 命名空间。
     * @param target 对象。
     * @param key 键。
     */
    @Nullable T findByNamespaceAndTargetAndKey(String namespace, String target, String key);

    /** @return 本次事务锁定的原始行，尚未创建时为空 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Nullable T findLockedByNamespaceAndTargetAndKey(String namespace, String target, String key);

    /**
     * 在同一事务精确核对旧值。不存在的行只能首次插入，由唯一约束仲裁并发创建。
     *
     * @param namespace 命名空间
     * @param target 数据目标
     * @param key 数据键
     * @param expected 期望原文，空表示必须不存在
     * @param update 新值，空表示删除
     * @throws EasyDataConflictException 原始值与读取时不一致，整笔事务回滚
     */
    @Transactional
    default void replaceIfEqual(String namespace, String target, String key,
                                @Nullable String expected, @Nullable String update) {
        T row = findLockedByNamespaceAndTargetAndKey(namespace, target, key);
        if (!Objects.equals(expected, row == null ? null : row.getValue())) {
            throw new EasyDataConflictException();
        }
        if (Objects.equals(expected, update)) {
            return;
        }
        if (row == null) {
            save(create(namespace, target, key, Objects.requireNonNull(update)));
        } else if (update == null) {
            delete(row);
        } else {
            row.setValue(update);
        }
    }

    /**
     * 通过命名空间和对象和键来删除数据对象的值。
     * @param namespace 命名空间。
     * @param target 对象。
     * @param key 键。
     */
    @Transactional
    void deleteByNamespaceAndTargetAndKey(String namespace, String target, String key);

    /**
     * 通过命名空间和对象和键来修改数据对象的值。
     * @param namespace 命名空间。
     * @param target 对象。
     * @param key 键。
     * @param value 值。
     */
    @Transactional
    default void updateDataObjectData (String namespace,
                                       String target,
                                       String key,
                                       String value) {
        // 如果值为空则删除数据对象。
        if (value == null) {
            deleteByNamespaceAndTargetAndKey(namespace, target, key);
            return;
        }
        T existing = findByNamespaceAndTargetAndKey(namespace, target, key);
        if (existing == null) {
            // 如果数据对象不存在则创建一个新的数据对象。
            existing = create(namespace, target, key, value);
        } else {
            // 如果数据对象存在则修改数据对象的值。
            existing.setValue(value);
        }
        // 可以会抛出唯一冲突和乐观锁冲突，不过会在重试层处理。
        save(existing);
    }
}
