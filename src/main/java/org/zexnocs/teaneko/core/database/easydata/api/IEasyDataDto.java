package org.zexnocs.teaneko.core.database.easydata.api;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.database.easydata.core.exception.JsonSerializationFailedException;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * 同一命名空间和目标下的键值视图，写入通过 {@link IEasyDataDtoTaskConfig} 提交。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.8
 * @version MC-1.0.0
 */
public interface IEasyDataDto {
    /**
     * 获取命名空间。
     */
    String getNamespace();

    /**
     * 获取 target。
     */
    String getTarget();

    /**
     * 从数据库中刷新数据。
     */
    void refresh();

    /**
     * 是否包含某个键。
     * @param key 键。
     * @return 是否包含。
     */
    boolean has(String key);

    /**
     * 根据键获取字符串值。
     * 如果不存在则返回 {@code null}。
     * @param key 键。
     * @return 字符串值。
     */
    @Nullable
    String get(String key);

    /**
     * 根据键、类型和默认值获取值。
     * 目标类型为字符串时直接读取，其他类型按 JSON 解析。
     * 如果不存在则返回默认值。
     * @param key 键。
     * @param clazz 类型。
     * @param defaultValue 默认值。
     * @return 值。
     * @param <T> 类型。
     * @throws JsonSerializationFailedException JSON 解析失败时抛出。
     */
    @Nullable
    <T> T get(String key, @NonNull Class<T> clazz, @Nullable T defaultValue) throws JsonSerializationFailedException;

    /**
     * 根据键和类型获取值。
     * 默认值为 null。
     * @param key 键。
     * @param clazz 类型。
     * @return 值。
     * @param <T> 类型。
     */
    @Nullable
    default <T> T get(String key, @NonNull Class<T> clazz) throws JsonSerializationFailedException {
        return get(key, clazz, null);
    }

    /**
     * 根据键和默认值获取值。
     * 默认值不能为null。
     * @param key 键。
     * @param defaultValue 默认值。
     */
    @NonNull
    @SuppressWarnings("unchecked")
    default <T> T get(String key, @NonNull T defaultValue) throws JsonSerializationFailedException {
        return Objects.requireNonNull(get(key, (Class<T>) defaultValue.getClass(), defaultValue));
    }

    /**
     * 根据键获取只读列表。
     *
     * @param key 键
     * @param clazz List 中元素的类型
     */
    <T> List<T> getList(String key, @NonNull Class<T> clazz) throws JsonSerializationFailedException;

    /**
     * 根据键获取布尔值。
     * 如果不存在则返回false。
     * @param key 键。
     * @return 布尔值。
     */
    default boolean getBoolean(String key) {
        return Boolean.TRUE.equals(get(key, Boolean.class, false));
    }

    /**
     * 获取所有值为 value 的 key。
     *
     * @param value 值。
     * @return 包含所有 key 的集合。
     */
    List<String> getKeysByValue(String value);

    /**
     * @return 当前键集合的不可变副本
     */
    @NonNull
    Collection<String> keySet();

    /**
     * 创建写任务，配置完成后通过 {@code push()} 或 {@code pushWithFuture()} 提交。
     * @param taskName 任务名称。
     * @return 任务。
     */
    IEasyDataDtoTaskConfig getTaskConfig(String taskName);
}
