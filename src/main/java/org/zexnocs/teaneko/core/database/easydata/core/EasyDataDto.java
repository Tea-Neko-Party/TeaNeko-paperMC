package org.zexnocs.teaneko.core.database.easydata.core;

import lombok.AccessLevel;
import lombok.Getter;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.database.base.DatabaseTaskConfig;
import org.zexnocs.teaneko.core.database.base.interfaces.IDatabaseService;
import org.zexnocs.teaneko.core.database.easydata.BaseEasyDataRepository;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDto;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDtoTaskConfig;
import org.zexnocs.teaneko.core.database.easydata.core.exception.JsonSerializationFailedException;
import org.zexnocs.teaneko.core.framework.function.VoidCallable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * 单个目标的 EasyData 读写视图。刷新后原子替换缓存，写任务在事务提交后更新当前视图。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since 4.0.0
 * @version MC-1.8.0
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

    /// 全量刷新和条件写入发布后，先前排队的普通写入也必须按持久行更新缓存。
    @Getter(AccessLevel.NONE)
    private volatile long revision;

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
            revision++;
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
                objectMapper, this::ordinaryUpdate, this::conditionalUpdate);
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

    /** 普通写入在排队前记录代次，只有跨过刷新或条件发布时才需重查。 */
    private VoidCallable ordinaryUpdate(String key, @Nullable String value) {
        refreshIfNecessary();
        long baseline = revision;
        return () -> publish(key, value, baseline);
    }

    /** 条件写入在提交后读取持久行，排队时不捕获可能过期的值或缓存映射。 */
    private VoidCallable conditionalUpdate(String key) {
        refreshIfNecessary();
        return () -> publish(key, null, null);
    }

    /**
     * 事务已结束，回调顺序未必与提交顺序相同。只锁定当前目标，重读和发布不能被刷新或其他回调穿插。
     * 合并任务的下一个目标由其自己的回调处理，不嵌套持锁。
     *
     * @param key 已写入的键
     * @param update 普通写入值，删除时为空
     * @param baseline 普通写入组装时的缓存代次，条件写入传空并重读最新持久行
     */
    private void publish(String key, @Nullable String update, @Nullable Long baseline) {
        lock.lock();
        try {
            if (baseline == null) {
                revision++;
            }
            if (baseline == null || baseline != revision) {
                var row = repository.findByNamespaceAndTargetAndKey(namespace, target, key);
                update = row == null ? null : row.getValue();
            }
            if (update == null) {
                data.remove(key);
            } else {
                data.put(key, update);
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * 将目标的写入分成持久化和提交后缓存更新两步，合并任务时也保留这一顺序。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since 4.0.8
     * @version MC-1.8.0
     */
    public static class EasyDataDtoTaskConfig extends DatabaseTaskConfig implements IEasyDataDtoTaskConfig {
        private final BaseEasyDataRepository<?> repository;
        private final String namespace;
        private final String target;
        private final ObjectMapper objectMapper;
        private final BiFunction<String, @Nullable String, VoidCallable> ordinary;
        private final Function<String, VoidCallable> conditional;

        private EasyDataDtoTaskConfig(IDatabaseService databaseService, String taskName,
                                      BaseEasyDataRepository<?> repository, String namespace, String target,
                                      ObjectMapper objectMapper,
                                      BiFunction<String, @Nullable String, VoidCallable> ordinary,
                                      Function<String, VoidCallable> conditional) {
            super(databaseService, taskName);
            this.repository = repository;
            this.namespace = namespace;
            this.target = target;
            this.objectMapper = objectMapper;
            this.ordinary = ordinary;
            this.conditional = conditional;
        }

        /** {@inheritDoc} */
        @Override
        public <T> IEasyDataDtoTaskConfig set(String key, @Nullable T value) {
            if (value == null) {
                return remove(key);
            }
            String stored;
            try {
                stored = value instanceof String text ? text : objectMapper.writeValueAsString(value);
            } catch (JacksonException exception) {
                throw new JsonSerializationFailedException(
                        "键 %s 的值序列化失败，类型为 %s。".formatted(key, value.getClass().getName()), exception);
            }
            var update = ordinary.apply(key, stored);
            addTransactionTask(() -> repository.updateDataObjectData(namespace, target, key, stored));
            addCacheTask(update);
            return this;
        }

        /** {@inheritDoc} */
        @Override
        public IEasyDataDtoTaskConfig replaceIfEqual(String key, @Nullable String expected, @Nullable String update) {
            var change = Objects.equals(expected, update) ? null : conditional.apply(key);
            addTransactionTask(() -> repository.replaceIfEqual(namespace, target, key, expected, update));
            if (change != null) {
                addCacheTask(change);
            }
            return this;
        }

        /** {@inheritDoc} */
        @Override
        public IEasyDataDtoTaskConfig remove(String key) {
            var update = ordinary.apply(key, null);
            addTransactionTask(() -> repository.deleteByNamespaceAndTargetAndKey(namespace, target, key));
            addCacheTask(update);
            return this;
        }
    }
}
