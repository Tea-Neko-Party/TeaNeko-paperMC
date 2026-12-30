package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.util.Set;

/**
 * 由 Spring 收集的在线生产规则。不同机型可共用算法，每种机型只绑定一个已声明的库存字段。
 * 仅从不可变快照计算新状态，修订、报价、写入和恢复均由工坊处理。
 *
 * @param <T> 本机型的生产库存快照
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
public interface IWorkshopProduction<T extends IWorkshopProduction.IState> {
    /** @return 对应的实物机型 */
    NamespacedKey machine();

    /** @return 使用本规则的全部实物类型，默认仅绑定声明的单一机型 */
    default Set<NamespacedKey> machines() {
        return Set.of(machine());
    }

    /** @return 该机型在 {@link IWorkshopRecords} 中声明的库存字段名 */
    String field();

    /** @return 与库存字段完全一致的持久类型 */
    Class<T> type();

    /**
     * 在实物所在区域、机器开放之前只读核对本次装载的生产快照。需要还原物品的机型在此校验原件与登记身份。
     * 同一快照可能重复检查，禁止扣货、推进生产或改写存档。
     *
     * @param state 本次待上线的库存
     * @throws InvalidStateException 明确确认本机数据不符，保留原记录并隔离本机
     */
    default void validateLoad(T state) {
    }

    /**
     * 已确认属于单台机器的数据冲突。基础设施故障不能包装成局部冲突。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    final class InvalidStateException extends IllegalArgumentException {
        @Serial
        private static final long serialVersionUID = 1L;

        /** @param message 当前机器的校验失败原因 */
        public InvalidStateException(String message) {
            super(message);
        }

        /**
         * @param message 失效的库存内容
         * @param cause 解码或身份校验时的原始数据错误
         */
        public InvalidStateException(String message, Throwable cause) {
            super(message, cause);
        }
    }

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
