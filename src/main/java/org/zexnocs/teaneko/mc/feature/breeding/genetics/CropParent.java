package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;

import java.util.UUID;

/**
 * 出苗时的亲本快照。保留朝北九宫格的原编号，借粉时以九为起点再编五乘五格的外圈。
 *
 * @param slot 相对目标杂交架的格号，中心格不可用
 * @param strain 品系
 * @param matureAt 成熟的毫秒时间戳
 * @param fieldId 借粉时的原田实例号
 * @param plantId 借粉时的原株号
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.1.0
 * @version MC-1.14.0
 */
public record CropParent(int slot, CropStrain strain, long matureAt, @Nullable UUID fieldId, @Nullable UUID plantId) {
    /** 普通供粉和历史记录只允许原八邻。 */
    public CropParent(int slot, CropStrain strain, long matureAt) {
        this(slot, strain, matureAt, null, null);
    }

    /** @throws IllegalArgumentException 非法相对格号、身份不全或远亲缺失来历 */
    public CropParent {
        int outer = slot - 9;
        if ((fieldId == null) != (plantId == null) || slot < 0 || slot == 4 || slot > 33
                || slot >= 9 && (fieldId == null || Math.max(Math.abs(outer % 5 - 2), Math.abs(outer / 5 - 2)) != 2)) {
            throw new IllegalArgumentException("亲本位置无效或缺少借粉来历。");
        }
    }

    /**
     * 借粉两亲均按实际位移登记。目标架和远亲都紧邻供能株，彼此最多相隔两格。
     *
     * @param dx 相对目标架向东的格数
     * @param dz 相对目标架向南的格数
     * @param strain 原品系
     * @param matureAt 成熟时刻
     * @param fieldId 原田实例号
     * @param plantId 原株号
     * @return 出苗时随遗传顺序一起保存的快照
     * @throws IllegalArgumentException 亲本位于目标架或超出借粉范围
     */
    public static CropParent borrow(int dx, int dz, CropStrain strain, long matureAt, UUID fieldId, UUID plantId) {
        if (dx < -2 || dx > 2 || dz < -2 || dz > 2) {
            throw new IllegalArgumentException("亲本超出隔畦借粉范围。");
        }
        int slot = Math.abs(dx) == 2 || Math.abs(dz) == 2 ? 9 + (dz + 2) * 5 + dx + 2 : (dz + 1) * 3 + dx + 1;
        return new CropParent(slot, strain, matureAt, fieldId, plantId);
    }

    /** @return 相对目标架向东的格数 */
    public int dx() {
        return slot < 9 ? slot % 3 - 1 : (slot - 9) % 5 - 2;
    }

    /** @return 相对目标架向南的格数 */
    public int dz() {
        return slot < 9 ? slot / 3 - 1 : (slot - 9) / 5 - 2;
    }
}
