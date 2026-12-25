package org.zexnocs.teaneko.core.database.easydata.core;

import lombok.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.cache.ConcurrentMapCacheContainer;
import org.zexnocs.teaneko.core.cache.interfaces.ICacheService;
import org.zexnocs.teaneko.core.database.base.interfaces.IDatabaseService;
import org.zexnocs.teaneko.core.database.easydata.BaseEasyDataRepository;
import org.zexnocs.teaneko.core.database.easydata.api.BaseEasyDataObject;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyData;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDto;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.framework.pair.HashPair;
import org.zexnocs.teaneko.core.framework.pair.Pair;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按实体和命名空间隔离 EasyData 缓存，绑定当前上下文的数据库服务。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since 4.0.8
 * @version MC-1.8.0
 */
@Service("easyDataService")
public class EasyDataService implements IEasyDataService {
    /// EasyData 数据库扫描器
    private final EasyDataRepositoryScanner easyDataRepositoryScanner;

    /// 数据库服务
    private final IDatabaseService databaseService;

    /// 同一实体的不同命名空间各自维护目标缓存。
    private final ConcurrentMapCacheContainer<Pair<String, String>, EasyDataCache> easyDataCache;

    /// 按实体缓存任务阶段命名空间。
    private final Map<Class<? extends BaseEasyDataObject>, String> taskStageNamespaceCache = new ConcurrentHashMap<>();

    private final ObjectMapper objectMapper;

    /**
     * @param cacheService 统一缓存管理器
     * @param databaseService 当前上下文的数据库服务
     * @param easyDataRepositoryScanner 数据仓库索引
     * @param objectMapper 业务数据序列化器
     */
    @Autowired
    public EasyDataService(ICacheService cacheService,
                           IDatabaseService databaseService,
                           EasyDataRepositoryScanner easyDataRepositoryScanner,
                           @Qualifier("customObjectMapper") ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.databaseService = databaseService;
        this.easyDataRepositoryScanner = easyDataRepositoryScanner;
        this.easyDataCache = ConcurrentMapCacheContainer.of(cacheService);
    }

    /** {@inheritDoc} */
    @Override
    @NonNull
    public IEasyDataDto getEasyData(IEasyData easyData, String target) {
        return namespaceCache(easyData).get(target);
    }

    /** {@inheritDoc} */
    @Override
    @NonNull
    public IEasyDataDto createUncached(IEasyData easyData, String target) {
        return namespaceCache(easyData).create(target);
    }

    /** {@inheritDoc} */
    @Override
    public Map<String, Map<String, String>> snapshot(IEasyData easyData, @Nullable Set<String> targets) {
        var namespace = Objects.requireNonNull(easyData.getNamespace(), "核对持久行需要指定命名空间。");
        if (targets != null && targets.isEmpty()) {
            return Map.of();
        }
        var repository = easyDataRepositoryScanner.getRepository(easyData.getEntityClass());
        var rows = targets == null ? repository.findByNamespace(namespace)
                : repository.findByNamespaceAndTargetIn(namespace, Set.copyOf(targets));
        var result = new HashMap<String, Map<String, String>>();
        for (var row : rows) {
            var values = result.computeIfAbsent(row.getTarget(), ignored -> new HashMap<>());
            if (values.putIfAbsent(row.getKey(), row.getValue()) != null) {
                throw new IllegalStateException("同一目标出现重复的持久键：" + row.getTarget() + "/" + row.getKey());
            }
        }
        result.replaceAll((target, values) -> Map.copyOf(values));
        return Map.copyOf(result);
    }

    /**
     * @param easyData 绑定实体和命名空间的业务入口
     * @return 复用同一仓库和任务阶段的命名空间缓存
     */
    private EasyDataCache namespaceCache(IEasyData easyData) {
        var entity = easyData.getEntityClass();
        var namespace = easyData.getNamespace();
        var key = HashPair.of(entity.getName(), namespace);
        return easyDataCache.computeIfAbsent(key, ignored -> {
            String stage = taskStageNamespaceCache.computeIfAbsent(entity, type -> {
                var annotation = easyData.getClass().getAnnotation(EasyData.class);
                return annotation == null || annotation.value().isEmpty()
                        ? IDatabaseService.TASK_STAGE_NAMESPACE : annotation.value();
            });
            return new EasyDataCache(databaseService, easyDataRepositoryScanner.getRepository(entity),
                    stage, namespace, objectMapper);
        });
    }

    /**
     * 一个命名空间内的视图工厂，仅保留需要共享的目标。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since 4.0.8
     * @version MC-1.8.0
     */
    public static class EasyDataCache {
        private final Map<String, IEasyDataDto> data = new ConcurrentHashMap<>();
        private final IDatabaseService databaseService;
        private final BaseEasyDataRepository<?> repository;
        private final String taskStageNamespace;
        private final String namespace;
        private final ObjectMapper objectMapper;

        private EasyDataCache(IDatabaseService databaseService, BaseEasyDataRepository<?> repository,
                              String taskStageNamespace, String namespace, ObjectMapper objectMapper) {
            this.databaseService = databaseService;
            this.repository = repository;
            this.taskStageNamespace = taskStageNamespace;
            this.namespace = namespace;
            this.objectMapper = objectMapper;
        }

        /**
         * @param target 命名空间内的目标
         * @return 当前缓存中的目标数据视图
         */
        @NonNull
        public IEasyDataDto get(String target) {
            return data.computeIfAbsent(target, this::create);
        }

        private IEasyDataDto create(String target) {
            return new EasyDataDto(databaseService, repository, taskStageNamespace, namespace, target, objectMapper);
        }
    }
}
