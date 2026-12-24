package org.zexnocs.teaneko.mc.feature.breeding;

import org.jspecify.annotations.Nullable;

/**
 * 田地独立持有植株与当前检测窗口。架子可以和自然子代共存，拆架只结束接粉。
 *
 * @param supported 田上是否有配套的杂交架
 * @param emptySince 最近一次腾空、搭架或开田的时间
 * @param pollenSince 当前这段等待的开始时间，未计时为负一
 * @param pollenDue 开始等待时确定的检测时间，未计时为负一
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.4.0
 */
record CropFieldState(boolean supported, long emptySince, long pollenSince, long pollenDue, @Nullable CropPlant plant) {
    CropFieldState {
        if (emptySince < 0 || pollenSince < -1 || pollenSince == -1 && pollenDue != -1
                || pollenSince >= 0 && (!supported || plant != null || pollenSince < emptySince
                || pollenDue <= pollenSince || pollenDue - pollenSince > 10_000)
                || plant != null && (plant.plantedAt() < emptySince || supported && plant.pedigree() == null)) {
            throw new IllegalArgumentException("育种田的占用、植株或计时数据不一致。");
        }
    }

    static CropFieldState empty(long now) {
        return new CropFieldState(false, now, -1, -1, null);
    }

    static CropFieldState rack(long now) {
        return new CropFieldState(true, now, -1, -1, null);
    }

    /** 收获、清苗和拔草保留架子，腾空前的时间不得计入下一轮。 */
    CropFieldState cleared(long now) {
        return supported ? rack(now) : empty(now);
    }

    CropFieldState planted(CropPlant plant) {
        return new CropFieldState(supported, emptySince, -1, -1, plant);
    }
}
