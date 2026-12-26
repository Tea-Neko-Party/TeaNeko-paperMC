package org.zexnocs.teaneko.mc.feature.breeding.config;

import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * 两端约定的有限步定点算法。中间整数除法向零截断，只有算子出口舍入到 binary64。
 * 固定展开顺序是为了让条件分支及并列排名可复现，不对任意实数作正确舍入保证。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class HybridMath {
    private static final int DIGITS = 40;
    private static final BigInteger UNIT = BigInteger.TEN.pow(DIGITS);
    private static final BigInteger LEADING = BigInteger.ONE.shiftLeft(52);
    private static final BigInteger LN_TWO = series(UNIT.divide(BigInteger.valueOf(3)));

    private HybridMath() {
    }

    /** 约定的奇次项累加，包含第 85 次幂。每次乘方都先回到相同的定点尺度。 */
    private static BigInteger series(BigInteger term) {
        var square = term.multiply(term).divide(UNIT);
        var sum = BigInteger.ZERO;
        for (int i = 1; i <= 85 && term.signum() != 0; i += 2) {
            sum = sum.add(term.divide(BigInteger.valueOf(i)));
            term = term.multiply(square).divide(UNIT);
        }
        return sum.shiftLeft(1);
    }

    /** 乘除二均精确。次正规数先移入正规区间，保留完整尾数。 */
    private static BigInteger logarithm(double value) {
        if (!(value > 0) || !Double.isFinite(value)) {
            throw new ArithmeticException("对数参数须为正有限数。");
        }
        int exponent = Math.getExponent(value);
        double fraction = Math.scalb(value, -exponent);
        if (fraction < 1) {
            int adjustment = Math.getExponent(fraction);
            exponent += adjustment;
            fraction = Math.scalb(fraction, -adjustment);
        }
        var mantissa = BigInteger.valueOf((long) (fraction * 0x1p52));
        var ratio = mantissa.subtract(LEADING).multiply(UNIT).divide(mantissa.add(LEADING));
        return series(ratio).add(LN_TWO.multiply(BigInteger.valueOf(exponent)));
    }

    /** 显式对数节点在此舍入。幂的中间对数直接保留定点值。 */
    static double ln(double value) {
        return new BigDecimal(logarithm(value), DIGITS).doubleValue();
    }

    /**
     * 常见平方只做一次乘法。其他幂先按二进制指数拆分，再展开余量，避免运算顺序改变临界比较。
     *
     * @throws ArithmeticException 定义域无效、溢出或非零结果下溢
     */
    static double pow(double base, double exponent) {
        if (exponent == 0) {
            return 1;
        }
        if (base == 0 && exponent > 0) {
            return 0;
        }
        if (base == 0 || base < 0 && exponent != Math.rint(exponent)) {
            throw new ArithmeticException("幂的底数与指数不相容。");
        }
        if (exponent == 1 || exponent == 2) {
            return nonzero(exponent == 1 ? base : base * base);
        }
        // 此处须保留指数的精确二进制值。额度仲裁使用的最短往返十进制不适用于幂。
        var scaled = new BigDecimal(logarithm(Math.abs(base))).multiply(new BigDecimal(exponent)).toBigInteger();
        var parts = scaled.divideAndRemainder(LN_TWO);
        if (parts[1].signum() < 0) {
            parts[0] = parts[0].subtract(BigInteger.ONE);
            parts[1] = parts[1].add(LN_TWO);
        }
        if (parts[0].compareTo(BigInteger.valueOf(-1075)) < 0 || parts[0].compareTo(BigInteger.valueOf(1023)) > 0) {
            throw new ArithmeticException("幂结果超出可表示范围。");
        }
        int shift = parts[0].intValueExact();
        var term = UNIT;
        var sum = UNIT;
        for (int i = 1; i <= 36 && term.signum() != 0; i++) {
            term = term.multiply(parts[1]).divide(UNIT.multiply(BigInteger.valueOf(i)));
            sum = sum.add(term);
        }
        var decimal = shift < 0
                ? new BigDecimal(sum.multiply(BigInteger.valueOf(5).pow(-shift)), DIGITS - shift)
                : new BigDecimal(sum.shiftLeft(shift), DIGITS);
        double result = nonzero(decimal.doubleValue());
        return base < 0 && exponent % 2 != 0 ? -result : result;
    }

    private static double nonzero(double result) {
        if (!Double.isFinite(result) || result == 0) {
            throw new ArithmeticException("非零幂结果溢出或下溢。");
        }
        return result;
    }
}
