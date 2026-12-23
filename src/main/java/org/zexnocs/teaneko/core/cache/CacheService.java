package org.zexnocs.teaneko.core.cache;

import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.cache.interfaces.ICacheContainer;
import org.zexnocs.teaneko.core.cache.interfaces.ICacheService;
import org.zexnocs.teaneko.core.framework.lifecycle.CallbackRegistry;

import java.time.Instant;

/**
 * 管理当前上下文注册的缓存容器。只负责清理策略的分发，清理周期由调度模块控制。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.2
 * @version MC-1.0.0
 */
@Service
public class CacheService implements ICacheService, AutoCloseable {
    private final CallbackRegistry<ICacheContainer> containers = new CallbackRegistry<>();

    /**
     * 注册与关闭互斥，避免上下文关闭后仍保留新容器。
     *
     * @param cache 当前上下文管理的缓存容器
     * @throws IllegalStateException 服务已经关闭时抛出
     */
    @Override
    public void addCache(ICacheContainer cache) {
        containers.register(cache);
    }

    /** {@inheritDoc} */
    @Override
    public void autoCleanAll(Instant currentTime) {
        containers.dispatch(cache -> cache.autoClean(currentTime));
    }

    /** {@inheritDoc} */
    @Override
    public void manualCleanAll() {
        containers.dispatch(ICacheContainer::manualClean);
    }

    /** 释放借用的容器引用，容器中的数据和资源仍由各自的持有者管理。 */
    @Override
    public void close() {
        containers.close();
    }
}
