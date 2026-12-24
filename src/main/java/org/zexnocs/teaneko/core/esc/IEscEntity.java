package org.zexnocs.teaneko.core.esc;

/**
 * 按业务身份提供只读组件快照。实体的生存期和唤醒时机由所属模块管理。
 *
 * @param <I> 实体标识类型
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
public interface IEscEntity<I> {
    /** @return 当前执行域内用于识别实体的稳定标识 */
    I id();

    /** @return 本次计算使用的不可变组件集合 */
    EscComponents components();
}
