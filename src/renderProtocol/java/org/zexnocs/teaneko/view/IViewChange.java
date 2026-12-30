package org.zexnocs.teaneko.view;

import java.util.Objects;
import java.util.UUID;

/**
 * 一次单格变更。完整条目携带实物与部件身份。仅当双方共享同一层的基准时才可沿用原身份。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.4.0
 * @version MC-1.14.0
 */
public sealed interface IViewChange {
    /** @return 服务端场景修订 */
    long revision();

    /** @return 基础模型序号，−1 表示撤下原实例 */
    int base();

    /** @return 上层模型序号，−1 表示无上层 */
    int detail();

    /** @return 上层第一附属件序号，−1 表示清空 */
    int extraA();

    /** @return 上层第二附属件序号，−1 表示清空 */
    int extraB();

    /** @return 瞬时摆幅 */
    float radians();

    /** @return 每段插值刻数，零表示静态 */
    int ticks();

    /**
     * 单格公开外观。模型引用以本轮双方校验过的目录为准，移除沿用原实例与修订。
     * 没有上层时复用基础实例，不传第二个标识。动画只随实时变更下发。
     *
     * @param instance 放置实例
     * @param revision 场景修订
     * @param base 基础模型序号，−1 表示撤下原实例
     * @param detail 上层模型序号，−1 表示没有上层
     * @param part 上层实例
     * @param radians 瞬时摆幅
     * @param ticks 每段插值刻数，零表示静态
     * @param extraA 第一附属件序号，−1 表示清空
     * @param extraB 第二附属件序号，−1 表示清空
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.4.0
     * @version MC-1.14.0
     */
    record ViewCell(UUID instance, long revision, int base, int detail, UUID part, float radians, int ticks,
                    int extraA, int extraB) implements IViewChange {
        /** 无附属件的完整外观。 */
        public ViewCell(UUID instance, long revision, int base, int detail, UUID part, float radians, int ticks) {
            this(instance, revision, base, detail, part, radians, ticks, -1, -1);
        }

        /** @throws IllegalArgumentException 模型、身份、修订或动画参数无法表达合法外观 */
        public ViewCell {
            Objects.requireNonNull(instance, "缺少放置实例。");
            Objects.requireNonNull(part, "缺少部件实例。");
            if (detail < 0 && !part.equals(instance)) {
                throw new IllegalArgumentException("缺少上层时不能指定其他部件。");
            }
            validate(revision, base, detail, radians, ticks, extraA, extraB);
        }

        /** 完整外观和省略身份的增量共用模型与动作约束。 */
        static void validate(long revision, int base, int detail, float radians, int ticks, int extraA, int extraB) {
            if (revision <= 0 || base < -1 || base >= 65_535 || detail < -1 || detail >= 65_535
                    || extraA < -1 || extraA >= 65_535 || extraB < -1 || extraB >= 65_535
                    || detail < 0 && (extraA >= 0 || extraB >= 0)
                    || base < 0 && detail >= 0 || detail < 0 && ticks != 0
                    || !Float.isFinite(radians) || radians < 0 || radians > Math.PI || ticks < 0
                    || (ticks == 0) != (radians == 0)) {
                throw new IllegalArgumentException("无效的单格外观。");
            }
        }

        /** @return 重连、补发或刷新边缘时的静态副本 */
        public ViewCell steady() {
            return ticks == 0 ? this : new ViewCell(instance, revision, base, detail, part, 0, 0, extraA, extraB);
        }
    }

    /**
     * 仅更新原有部件的外观，或去掉原上层。补种、换株、移除整个实例仍须携带身份。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.4.0
     * @version MC-1.14.0
     */
    record Update(long revision, int base, int detail, float radians, int ticks,
                  int extraA, int extraB) implements IViewChange {
        /** 原有普通更新也明确清空两个附属件。 */
        public Update(long revision, int base, int detail, float radians, int ticks) {
            this(revision, base, detail, radians, ticks, -1, -1);
        }

        public Update {
            if (base < 0) {
                throw new IllegalArgumentException("移除实物必须带上原实例。");
            }
            ViewCell.validate(revision, base, detail, radians, ticks, extraA, extraB);
        }
    }
}
