package org.zexnocs.teaneko.mc.feature.breeding;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropPedigree;

import java.util.UUID;

/**
 * 一株定植后的作物。独立标识使旧检查菜单不能清除下一株，即使两株属于同一品系。
 *
 * @param id 本次种植的唯一标识
 * @param strain 本次种植的固定品系
 * @param plantedAt 播种或自然出苗的毫秒时间戳
 * @param pedigree 自然出苗记录，手动播种时为空
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.3.1
 */
record CropPlant(UUID id, CropStrain strain, long plantedAt, @Nullable CropPedigree pedigree) {
    static final int STAGES = 8;

    /** @return 成熟的绝对时间，卸载期间不需要保持区块加载 */
    long matureAt() {
        return plantedAt + strain.growthSeconds() * 1000L;
    }

    /**
     * 以播种或自然出苗的时间为起点，最后一阶段从成熟时刻开始。离线后直接显示当前阶段。
     *
     * @param now 当前毫秒时间戳
     * @return 零至七的生长阶段
     */
    int stage(long now) {
        long duration = matureAt() - plantedAt;
        long elapsed = Math.clamp(now - plantedAt, 0L, duration);
        return (int) (elapsed * (STAGES - 1) / duration);
    }

    /**
     * 阶段边界向上取整，与阶段计算的向下取整配对，避免在同一阶段反复唤醒。
     *
     * @param now 成熟前的当前毫秒时间戳
     * @return 下一次外观变化的绝对时间，单位为毫秒
     */
    long nextStageAt(long now) {
        return plantedAt + Math.ceilDiv((matureAt() - plantedAt) * (stage(now) + 1), STAGES - 1);
    }

    /**
     * @param now 田间观察时刻
     * @return 供快捷观察与菜单共用的阶段、进度和剩余时间
     */
    String progress(long now) {
        long duration = matureAt() - plantedAt;
        long elapsed = Math.clamp(now - plantedAt, 0L, duration);
        String remaining = elapsed == duration ? "已成熟" : "还需 " + Math.ceilDiv(duration - elapsed, 1000L) + " 秒";
        return "阶段 " + stage(now) + "/" + (STAGES - 1) + " · " + elapsed * 100 / duration + "% · " + remaining;
    }
}
