package org.zexnocs.teaneko.mc.feature.breeding;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 种袋、田间手册和操作提示共用的品系说明，数值仅在此处为显示取整。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.6.0
 */
final class CropText {
    private CropText() {
    }

    /** 数值只在展示的最后一步舍入，单位和标点留给语言模板。 */
    static String decimal(double value, int places) {
        return BigDecimal.valueOf(value).setScale(places, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    static String percent(double probability) {
        return decimal(probability * 100, 2);
    }

    static String direction(double probability) {
        return decimal(probability * 100, 1);
    }
}
