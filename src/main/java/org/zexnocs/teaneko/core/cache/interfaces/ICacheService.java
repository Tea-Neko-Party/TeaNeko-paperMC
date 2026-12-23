package org.zexnocs.teaneko.core.cache.interfaces;

import java.time.Instant;

/**
 * 用于自动管理缓存的服务类接口。
 * 主要用于清理长时间未被访问的缓存资源。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.2
 * @version MC-1.0.0
 */
public interface ICacheService {
    /**
     * 新增缓存到缓存服务中进行管理
     *
     * @param cache 缓存对象
     */
    void addCache(ICacheContainer cache);

    /**
     * 按各容器的过期策略清理，同一轮使用相同时间。
     *
     * @param currentTime 本轮清理的时间基准
     */
    void autoCleanAll(Instant currentTime);

    /**
     * 尝试手动清理所有缓存
     * 取决于各个缓存对象是否参与强制清理
     */
    void manualCleanAll();
}
