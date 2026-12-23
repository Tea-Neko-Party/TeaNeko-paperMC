package org.zexnocs.teaneko.mc.feature.breeding;

import org.jspecify.annotations.Nullable;

/**
 * 一格育种田的持久状态。空田可以直接播种或自然出苗，搭架后暂停接粉。
 * 出生记录跟随植株，与这格田是否搭架无关。
 *
 * @param supported 是否有作物架占用这一格
 * @param emptySince 最近一次开田或腾空时间，避免追溯此前的花粉
 * @param pollenSince 当前连续授粉开始时间，未开始时为负一
 * @param plant 当前植株，空田时为空
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.2.0
 */
record CropFieldState(boolean supported, long emptySince, long pollenSince, @Nullable CropPlant plant) {
    /** @throws IllegalArgumentException 田间占用、播种或授粉时间相互矛盾 */
    CropFieldState {
        if (emptySince < 0 || pollenSince != -1 && (supported || plant != null || pollenSince < emptySince)
                || plant != null && (supported || plant.plantedAt() < emptySince)) {
            throw new IllegalArgumentException("育种田的占用、植株或计时数据不一致。");
        }
    }

    /** 创建可以播种和接粉的空田。 */
    static CropFieldState empty(long now) {
        return new CropFieldState(false, now, -1, null);
    }
}
