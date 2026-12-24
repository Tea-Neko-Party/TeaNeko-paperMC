package org.zexnocs.teaneko.mc.feature.workshop.api;

/**
 * 提交后在异步域接收实例失效或刷新信号。通知可合并，接收者须以当前实存为准。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public interface IWorkshopObserver {
    /**
     * 实例生命周期与业务变化。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    enum Change {
        LOADED, UNLOADED, UPDATED, REMOVED
    }

    /**
     * @param ref 发生变化的实例，移除后仍保留原身份
     * @param change 变化种类
     */
    void changed(MachineRef ref, Change change);

    /** 在异步域通知启动补扫完成。只需重新唤醒此前等待完整来源的收货端。 */
    default void ready() {
    }

    /**
     * 实物破坏已经确认，删除登记之前在所属事务中解除关系，不访问世界或提交新操作。
     *
     * @param ref 仍能读取旧状态的实例
     * @param edit 允许写入其他同主成员的本次事务
     */
    default void removing(MachineRef ref, IWorkshopEdit edit) {
    }
}
