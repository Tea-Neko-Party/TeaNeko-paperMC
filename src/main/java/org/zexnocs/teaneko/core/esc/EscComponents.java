package org.zexnocs.teaneko.core.esc;

import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * 组件快照。按稳定标识排列以便持久化，读取时还要求声明一致，避免同名扩展误读数据。
 * 共享快照不持有调度器和可变业务对象。添加、替换和移除均返回新快照。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
public final class EscComponents {
    private final Map<String, Entry<?>> entries;

    /**
     * @param initial 首批组件，可以为空
     * @throws IllegalArgumentException 同一标识出现多次
     */
    public EscComponents(Entry<?>... initial) {
        var values = new TreeMap<String, Entry<?>>();
        for (var entry : initial) {
            String id = entry.component().id();
            if (values.putIfAbsent(id, entry) != null) {
                throw new IllegalArgumentException("实体组件重复：" + id);
            }
        }
        entries = Collections.unmodifiableMap(values);
    }

    private EscComponents(TreeMap<String, Entry<?>> values) {
        entries = Collections.unmodifiableMap(values);
    }

    /** @return 按标识排序的只读条目 */
    public Collection<Entry<?>> entries() {
        return entries.values();
    }

    /**
     * @param component 所需组件
     * @return 实体是否包含该声明
     * @throws IllegalArgumentException 标识相同但声明不同
     */
    public boolean has(EscComponent<?> component) {
        return lookup(component) != null;
    }

    /** 标识只用于定位条目，不能让另一份声明冒用同一类型或持久标识。 */
    private @Nullable Entry<?> lookup(EscComponent<?> component) {
        var entry = entries.get(component.id());
        if (entry != null && entry.component() != component) {
            throw new IllegalArgumentException("组件标识绑定了其他声明：" + component.id());
        }
        return entry;
    }

    /**
     * @param component 可选组件
     * @param <T> 组件值类型
     * @return 存在时返回声明类型的值
     */
    public <T> Optional<T> find(EscComponent<T> component) {
        var entry = lookup(component);
        return entry == null ? Optional.empty() : Optional.of(component.type().cast(entry.value()));
    }

    /**
     * @param component 必需组件
     * @param <T> 组件值类型
     * @return 组件值
     * @throws NoSuchElementException 当前实体没有此组件
     */
    public <T> T require(EscComponent<T> component) {
        var entry = lookup(component);
        if (entry == null) {
            throw new NoSuchElementException("缺少实体组件：" + component.id());
        }
        return component.type().cast(entry.value());
    }

    /**
     * @param component 要添加或替换的声明
     * @param value 只读组件值
     * @param <T> 组件值类型
     * @return 更新后的快照
     */
    public <T> EscComponents with(EscComponent<T> component, T value) {
        var entry = new Entry<>(component, value);
        if (entry.equals(lookup(component))) {
            return this;
        }
        var values = new TreeMap<>(entries);
        values.put(component.id(), entry);
        return new EscComponents(values);
    }

    /**
     * @param component 要移除的声明
     * @return 不再包含该组件的快照
     */
    public EscComponents without(EscComponent<?> component) {
        if (!has(component)) {
            return this;
        }
        var values = new TreeMap<>(entries);
        values.remove(component.id());
        return new EscComponents(values);
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return this == other || other instanceof EscComponents snapshot && entries.equals(snapshot.entries);
    }

    @Override
    public int hashCode() {
        return entries.hashCode();
    }

    /**
     * 组件声明与值的强类型绑定。
     *
     * @param component 组件声明
     * @param value 不可变值
     * @param <T> 组件值类型
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    public record Entry<T>(EscComponent<T> component, T value) {
        /** @throws ClassCastException 值的实际类型与声明不一致 */
        public Entry {
            component.type().cast(Objects.requireNonNull(value, "组件值不能为空。"));
        }
    }
}
