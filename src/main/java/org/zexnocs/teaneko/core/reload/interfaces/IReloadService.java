package org.zexnocs.teaneko.core.reload.interfaces;

import org.zexnocs.teaneko.core.reload.api.IReloadable;

/**
 * 管理可重载组件，按登记时的优先级从高到低同步重载。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.2
 * @version MC-1.0.0
 */
public interface IReloadService {
    /**
     * 同步初始化组件，成功后加入下一轮重载。
     *
     * @param reloadable 由调用方管理生命周期的组件
     * @throws IllegalStateException 同一实例已登记、正在初始化或服务已经关闭
     */
    void addReloadable(IReloadable reloadable);

    /**
     * 使用本轮开始时的组件快照，单个组件失败不影响其余组件。
     *
     * @throws IllegalStateException 已有批次正在进行或服务已经关闭
     */
    void reloadAll();
}
