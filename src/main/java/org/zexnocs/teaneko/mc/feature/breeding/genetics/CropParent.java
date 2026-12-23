package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;

/**
 * 一株邻格作物的不可变快照。位置按朝北九宫格从左到右排列，中心格不参与配对。
 *
 * @param slot 零到八之间且不为四的相对格号
 * @param strain 品系
 * @param matureAt 成熟的毫秒时间戳
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
public record CropParent(int slot, CropStrain strain, long matureAt) {
    /** @throws IllegalArgumentException 位置不在八邻格内 */
    public CropParent {
        if (slot < 0 || slot > 8 || slot == 4) {
            throw new IllegalArgumentException("作物亲本必须位于中心周围的八格。");
        }
    }
}
