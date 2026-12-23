package org.zexnocs.teaneko.core.framework.lifecycle;

/**
 * 使用 Lambda 表达式实现的可暂停对象。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.2
 * @version MC-1.0.0
 */
@FunctionalInterface
public interface ILambdaPausable extends IPausable {
    /** @throws UnsupportedOperationException 该接口仅支持查询暂停状态 */
    @Override
    default void pause() {
        throw new UnsupportedOperationException("函数式暂停状态只允许查询，不能主动暂停。");
    }

    /** @throws UnsupportedOperationException 该接口仅支持查询暂停状态 */
    @Override
    default void resume() {
        throw new UnsupportedOperationException("函数式暂停状态只允许查询，不能主动恢复。");
    }
}
