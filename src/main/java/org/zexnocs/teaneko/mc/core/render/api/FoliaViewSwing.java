package org.zexnocs.teaneko.mc.core.render.api;

/**
 * 一次性的局部摆动。只有被指定的独立部件参与，停止后从最新快照恢复。
 *
 * @param radians 绕模型底部左右偏转的最大弧度
 * @param ticks 每段插值的持续刻数
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
public record FoliaViewSwing(float radians, int ticks) {
    /** @throws IllegalArgumentException 角度超出半圈或任一参数非正 */
    public FoliaViewSwing {
        if (!Float.isFinite(radians) || radians <= 0 || radians > Math.PI || ticks <= 0) {
            throw new IllegalArgumentException("摆动需要正的插值时长，以及不大于半圈的正弧度。");
        }
    }
}
