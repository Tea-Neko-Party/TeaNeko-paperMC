package org.zexnocs.teaneko.mc.feature.breeding;

import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * 田地独立持有植株与当前检测窗口。架子可以和自然子代共存，拆架只结束接粉。
 *
 * @param supported 田上是否有配套的杂交架
 * @param emptySince 最近一次腾空、搭架或开田的时间
 * @param pollenSince 当前这段等待的开始时间，未计时为负一
 * @param pollenDue 开始等待时确定的检测时间，未计时为负一
 * @param harvest 已定收但尚未结清的整批产物，必须对应当前成熟株
 * @param owner 在田噬元种的种植者，随取回解除
 * @param element 独占无架田的噬元种，暂停和成熟时仍占用
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.1.0
 * @version MC-1.14.0
 */
record CropFieldState(boolean supported, long emptySince, long pollenSince, long pollenDue,
                      @Nullable CropPlant plant, @Nullable CropLot harvest,
                      @Nullable UUID owner, @Nullable ElementPlant element) {
    CropFieldState(boolean supported, long emptySince, long pollenSince, long pollenDue,
                   @Nullable CropPlant plant, @Nullable CropLot harvest) {
        this(supported, emptySince, pollenSince, pollenDue, plant, harvest, null, null);
    }

    CropFieldState(boolean supported, long emptySince, long pollenSince, long pollenDue, @Nullable CropPlant plant) {
        this(supported, emptySince, pollenSince, pollenDue, plant, null);
    }

    CropFieldState {
        if ((owner == null) != (element == null) || element != null && (supported || plant != null || harvest != null)) {
            throw new IllegalArgumentException("噬元种须绑定种植者并独占无架育种田。");
        }
        if (emptySince < 0 || pollenSince < -1 || pollenSince == -1 && pollenDue != -1
                || pollenSince >= 0 && (!supported || plant != null || pollenSince < emptySince
                || pollenDue <= pollenSince || pollenDue - pollenSince > 10_000)
                || plant != null && (plant.plantedAt() < emptySince || supported && plant.pedigree() == null)) {
            throw new IllegalArgumentException("育种田的占用、植株或计时数据不一致。");
        }
        if (harvest != null && (plant == null || plant.pedigree() == null || !plant.finished()
                || plant.weedLevel() != 0 || plant.matureAt() > harvest.harvestedAt()
                || plant.pedigree().first().slot() == plant.pedigree().second().slot()
                || plant.pedigree().first().strain().species().equals(plant.pedigree().second().strain().species())
                || harvest.groups().keySet().stream().anyMatch(seed -> !seed.species().equals(plant.strain().species())))) {
            throw new IllegalArgumentException("定收记录与成熟株或真实双亲不符。");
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

    /** 普通出苗及生长更新都不能覆盖噬元种。 */
    CropFieldState planted(CropPlant plant) {
        if (element != null) {
            throw new IllegalStateException("不能用普通植株覆盖在田噬元种。");
        }
        return new CropFieldState(supported, emptySince, -1, -1, plant);
    }

    /** 仅空田能接收新株，原地更新必须保留种植者与终身株号。 */
    CropFieldState planted(UUID planter, ElementPlant value) {
        if (element != null && (!planter.equals(owner) || !element.origin().plantId().equals(value.origin().plantId()))) {
            throw new IllegalStateException("不能更换在田噬元种或种植者。");
        }
        return new CropFieldState(supported, emptySince, pollenSince, pollenDue, plant, harvest, planter, value);
    }
}
