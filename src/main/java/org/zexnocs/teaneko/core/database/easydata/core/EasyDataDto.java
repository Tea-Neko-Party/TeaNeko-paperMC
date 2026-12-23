package org.zexnocs.teaneko.core.database.easydata.core;

import lombok.Getter;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.database.base.DatabaseTaskConfig;
import org.zexnocs.teaneko.core.database.base.interfaces.IDatabaseService;
import org.zexnocs.teaneko.core.database.easydata.BaseEasyDataRepository;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDto;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDtoTaskConfig;
import org.zexnocs.teaneko.core.database.easydata.core.exception.JsonSerializationFailedException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * 单个目标的 EasyData 读写视图。刷新后原子替换缓存，写任务在事务提交后更新当前视图。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Getter
public class EasyDataDto implements IEasyDataDto {
    /// 当前上下文的数据库服务。
    private final IDatabaseService databaseService;

    /// 数据库类
    private final BaseEasyDataRepository<?> repository;

    /// 任务链命名空间
    private final String taskStageNamespace;

    /// 命名空间
    private final String namespace;

    /// 命名空间内的目标。
    private final String target;

    /// 首次读取时再从仓库加载数据。
    private volatile Map<String, String> data;

    /// 与读取端共用的序列化器。
    private final ObjectMapper objectMapper;

    /// 锁，防止多线程同时刷新数据导致重复刷新和数据不一致
    private final ReentrantLock lock = new ReentrantLock();

    /**
     * @param databaseService 当前上下文的数据库服务
     * @param repository 目标实体的仓库
     * @param taskStageNamespace 任务阶段命名空间
     * @param namespace 数据命名空间
     * @param target 数据所属目标
     * @param objectMapper 读写共用的序列化器
     */
    protected EasyDataDto(IDatabaseService databaseService, BaseEasyDataRepository<?> repository,
                          String taskStageNamespace, String namespace, String target, ObjectMapper objectMapper) {
        this.databaseService = databaseService;
        this.repository = repository;
        this.taskStageNamespace = taskStageNamespace;
        this.namespace = namespace;
        this.target = target;
        this.objectMapper = objectMapper;
    }

    /**
     * 从数据库中加载数据。
     */
    @Override
    public void refresh() {
        lock.lock();
        try {
            // 用临时局部变量构造新数据，避免构建过程中 data 被其他线程访问
            Map<String, String> newData = new ConcurrentHashMap<>();
            // 从数据库加载数据
            var dataList = repository.findByNamespaceAndTarget(namespace, target);
            for (var dto : dataList) {
                newData.put(dto.getKey(), dto.getValue());
            }
            // 原子性地替换 data 引用
            this.data = newData;
        } finally {
            lock.unlock();
        }
    }

    /**
     * 锁内复核首次加载，避免同一目标被多个读者重复查询。
     */
    protected void refreshIfNecessary() {
        lock.lock();
        try {
            if (data == null) {
                refresh();
            }
        } finally {
            lock.unlock();
        }
    }

    /** {@inheritDoc} */
    @Override
    public boolean has(String key) {
        return currentData().containsKey(key);
    }

    /** {@inheritDoc} */
    @Override
    public @Nullable String get(String key) {
        return currentData().get(key);
    }

    /** {@inheritDoc} */
    @Override
    public <T> @Nullable T get(String key, @NonNull Class<T> clazz, @Nullable T defaultValue) {
        var values = currentData();
        if (key == null) {
            return defaultValue;
        }
        if (clazz == Void.class) {
            return null;
        }
        String value = values.get(key);
        if (value == null) {
            return defaultValue;
        }
        if (clazz == String.class) {
            return clazz.cast(value);
        }
        try {
            return objectMapper.readValue(value, clazz);
        } catch (JacksonException exception) {
            throw new JsonSerializationFailedException(
                    "键 %s 的值无法解析为 %s。".formatted(key, clazz.getName()), exception);
        }
    }

    /** {@inheritDoc} */
    @Override
    public <T> List<T> getList(String key, @NonNull Class<T> clazz) throws JsonSerializationFailedException {
        String value = currentData().get(key);
        if (value == null) {
            return List.of();
        }
        try {
            return objectMapper.readerForListOf(clazz).readValue(value);
        } catch (JacksonException exception) {
            throw new JsonSerializationFailedException(
                    "键 %s 的值无法解析为 List<%s>。".formatted(key, clazz.getName()), exception);
        }
    }

    /** {@inheritDoc} */
    @Override
    public List<String> getKeysByValue(String value) {
        List<String> keys = new ArrayList<>();
        for (var entry : currentData().entrySet()) {
            if (entry.getValue().equals(value)) {
                keys.add(entry.getKey());
            }
        }
        return keys;
    }

    /**
     * 获取所有键。
     * @return 所有键。
     */
    @NonNull
    @Override
    public Collection<String> keySet() {
        // 返回不可变快照，避免与并发写入共享实时视图。
        return Set.copyOf(currentData().keySet());
    }

    /**
     * 获取 EasyDataDto 任务配置对象。
     *
     * @param taskName 任务名称。
     * @return EasyDataDto 任务配置对象。
     */
    @Override
    public IEasyDataDtoTaskConfig getTaskConfig(String taskName) {
        return new EasyDataDtoTaskConfig(databaseService, taskName, repository, namespace, target,
                objectMapper, this::currentData);
    }

    /**
     * 每次操作取最新的缓存，避免创建写任务后刷新视图导致提交结果写入旧映射。
     *
     * @return 当前目标已加载的键值
     */
    private Map<String, String> currentData() {
        refreshIfNecessary();
        return data;
    }

    /**
     * 将目标的写入分成持久化和提交后缓存更新两步，合并任务时也保留这一顺序。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since 4.0.8
     * @version MC-1.0.0
     */
    public static class EasyDataDtoTaskConfig extends DatabaseTaskConfig implements IEasyDataDtoTaskConfig {
        private final BaseEasyDataRepository<?> repository;
        private final String namespace;
        private final String target;
        private final ObjectMapper objectMapper;
        private final Supplier<Map<String, String>> cache;

        private EasyDataDtoTaskConfig(IDatabaseService databaseService, String taskName,
                                      BaseEasyDataRepository<?> repository, String namespace, String target,
                                      ObjectMapper objectMapper, Supplier<Map<String, String>> cache) {
            super(databaseService, taskName);
            this.repository = repository;
            this.namespace = namespace;
            this.target = target;
            this.objectMapper = objectMapper;
            this.cache = cache;
        }

        /** {@inheritDoc} */
        @Override
        public <T> IEasyDataDtoTaskConfig set(String key, @Nullable T value) {
            if (value == null) {
                return remove(key);
            }
            // 在组装任务时完成首次加载，提交后的缓存更新不再查询数据库。
            cache.get();
            String stored;
            try {
                stored = value instanceof String text ? text : objectMapper.writeValueAsString(value);
            } catch (JacksonException exception) {
                throw new JsonSerializationFailedException(
                        "键 %s 的值序列化失败，类型为 %s。".formatted(key, value.getClass().getName()), exception);
            }
            addTransactionTask(() -> repository.updateDataObjectData(namespace, target, key, stored));
            addCacheTask(() -> cache.get().put(key, stored));
            return this;
        }

        /** {@inheritDoc} */
        @Override
        public IEasyDataDtoTaskConfig remove(String key) {
            cache.get();
            addTransactionTask(() -> repository.deleteByNamespaceAndTargetAndKey(namespace, target, key));
            addCacheTask(() -> cache.get().remove(key));
            return this;
        }
    }
}
