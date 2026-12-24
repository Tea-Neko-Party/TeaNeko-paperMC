package org.zexnocs.teaneko.core.esc;

import java.util.Objects;
import java.util.Set;

/**
 * 一项按组件匹配的同步计算。系统只读取实体与事件，显式返回交给下一项的结果。
 *
 * @param id 系统标识，在同一条执行链中唯一
 * @param priority 优先级，数值大的先执行
 * @param requires 本系统依赖的全部组件
 * @param operation 无共享可变状态的计算
 * @param <E> 实体类型
 * @param <C> 本次事件的上下文类型
 * @param <R> 计算结果类型
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
public record EscSystem<E extends IEscEntity<?>, C, R>(String id, int priority, Set<EscComponent<?>> requires,
                                                       IOperation<E, C, R> operation) {
    /** @throws IllegalArgumentException 标识缺少命名空间或包含非法字符 */
    public EscSystem {
        if (!EscComponent.ID.matcher(id).matches()) {
            throw new IllegalArgumentException("系统标识无效：" + id);
        }
        requires = Set.copyOf(requires);
        Objects.requireNonNull(operation, "缺少系统计算逻辑。");
    }

    /**
     * 在调用方执行域内完成一次计算，不保留上下文。
     *
     * @param <E> 实体类型
     * @param <C> 事件类型
     * @param <R> 结果类型
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    @FunctionalInterface
    public interface IOperation<E, C, R> {
        /**
         * @param entity 同一事件内稳定的实体快照
         * @param context 事件参数
         * @param current 上一项给出的结果
         * @return 供后续系统继续处理的非空结果
         */
        R apply(E entity, C context, R current);
    }
}
