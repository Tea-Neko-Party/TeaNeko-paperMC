package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;

/**
 * 一种机型可选的在线生产规则。由 Spring 收集，每种机型只绑定一个已声明的库存字段。
 * 仅从不可变快照计算新状态，修订、报价、写入和恢复均由工坊处理。
 *
 * @param <T> 本机型的生产库存快照
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public interface IWorkshopProduction<T extends IWorkshopProduction.IState> {
    /** @return 对应的实物机型 */
    NamespacedKey machine();

    /** @return 该机型在 {@link IWorkshopRecords} 中声明的库存字段名 */
    String field();

    /** @return 与库存字段完全一致的持久类型 */
    Class<T> type();

    /**
     * 在同主队列中结算已到期的生产，不访问世界或外部库存。
     *
     * @param state 已提交的快照
     * @param now 当前毫秒时间
     * @return 结算后的快照，无变化时返回原值
     */
    T advanceTo(T state, long now);

    /**
     * 在本笔操作内按已核实的报价扣减，可同时处理腾出空间引发的生产变化。
     *
     * @param state 原报价对应的快照
     * @param amount 实际接纳件数，正数且不超过报价
     * @param now 尚未到达下一结算点的操作时间，单位为毫秒
     * @return 已精确扣减的库存快照
     */
    T takeProduct(T state, int amount, long now);

    /**
     * 只向工坊提供可交付的成品和截止时间。无货时的报价也有期限。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    interface IState {
        /** @return 下一次必须结算的毫秒时间，无定时任务时为 {@link Long#MAX_VALUE} */
        long nextAt();

        /** @return 可交付的单件样品，无货时为空 */
        @Nullable StackSample product();

        /** @return 与样品对应的实存数量，无货时为零 */
        int productCount();
    }
}
