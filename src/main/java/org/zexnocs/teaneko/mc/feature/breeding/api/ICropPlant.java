package org.zexnocs.teaneko.mc.feature.breeding.api;

import org.zexnocs.teaneko.core.esc.EscComponents;
import org.zexnocs.teaneko.core.esc.IEscEntity;

import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * 田间植株的只读视图。每株有独立身份和播种时间，同品系共享组件，不向系统传递方块或玩家。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
public interface ICropPlant extends IEscEntity<UUID> {
    /** @return 播种或自然出苗时确定的品系 */
    CropStrain strain();

    /** @return 该株实际开始生长的毫秒时间戳 */
    long plantedAt();

    /** @return 随该株品系保存的组件快照 */
    @Override
    default EscComponents components() {
        return strain().components();
    }

    /**
     * 一次收获中的单粒留种。随机源由植株标识派生，重试时重建相同序列。
     *
     * @param index 从零开始的种子序号
     * @param random 仅供本次计算使用的随机源
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    record Seed(int index, RandomGenerator random) {
    }
}
