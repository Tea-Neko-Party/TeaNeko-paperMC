package org.zexnocs.teaneko.mc.feature.breeding.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 固定跨运行时的分支边界和次正规值。数值对照直接比较位值，不使用显示精度。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class HybridMathTest {
    @Test
    void logarithmsAndPowersRoundOnlyAtTheOperatorBoundary() {
        assertEquals(0x3ff193ea7aad030bL, Double.doubleToRawLongBits(HybridMath.ln(3)));
        assertEquals(0x4004e16c4580d5d8L, Double.doubleToRawLongBits(HybridMath.ln(13.6)));
        assertEquals(0x3fe4fec56d5cfaadL, Double.doubleToRawLongBits(HybridMath.pow(0.9, 4)));
        assertEquals(-8, HybridMath.pow(-2, 3));
        assertEquals(1, HybridMath.pow(0, 0));
        assertEquals(0, HybridMath.pow(0, 0.5));
        assertEquals(Double.MIN_VALUE, HybridMath.pow(2, -1074));
        assertEquals(-744.4400719213812, HybridMath.ln(Double.MIN_VALUE));
        assertThrows(ArithmeticException.class, () -> HybridMath.ln(0));
        assertThrows(ArithmeticException.class, () -> HybridMath.pow(0, -1));
        assertThrows(ArithmeticException.class, () -> HybridMath.pow(-2, 0.5));
        assertThrows(ArithmeticException.class, () -> HybridMath.pow(2, -1075));
        assertThrows(ArithmeticException.class, () -> HybridMath.pow(2, 1024));
        assertThrows(ArithmeticException.class, () -> HybridMath.pow(Double.MIN_VALUE, 2));
    }
}
