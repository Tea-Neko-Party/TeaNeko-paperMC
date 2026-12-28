package org.zexnocs.teaneko.mc.core.npc.api;

import org.jspecify.annotations.Nullable;

/**
 * 管理查询使用的不可变快照。外观偏好与单个观察者的实际表现是两回事。
 *
 * @param record 已落盘档案
 * @param current 本代活体的最后采样位置，未到场时为空
 * @param state 当前停因或运行阶段
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public record FoliaNpcStatus(FoliaNpcRecord record, FoliaNpcRecord.@Nullable Anchor current, State state) {
    /**
     * 当前活体与移动阶段，等待路线、受阻和主人暂时不可用分别反馈。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    public enum State {
        DORMANT, STARTING, STOPPING, STAY, WALK, NEAR, WAIT, BLOCKED, AWAY
    }
}
