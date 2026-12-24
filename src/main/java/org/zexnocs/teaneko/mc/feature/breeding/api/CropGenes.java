package org.zexnocs.teaneko.mc.feature.breeding.api;

import java.util.Objects;
import java.util.random.RandomGenerator;
import java.util.regex.Pattern;

/**
 * 旧品系的四个位点及可选扩展的遗传算法。新一代普通种子只按三项点数和特性选育。
 *
 * @param growth 生长方式
 * @param yield 增产方式
 * @param resistance 专属性状波动
 * @param form 由物种解释的形态
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.4.0
 */
public record CropGenes(Pair growth, Pair yield, Pair resistance, Pair form) {
    private static final Pattern FORMAT = Pattern.compile("[Gg]{2} [Yy]{2} [Rr]{2} [Tt]{2}");

    public CropGenes {
        Objects.requireNonNull(growth, "缺少生长基因。");
        Objects.requireNonNull(yield, "缺少产量基因。");
        Objects.requireNonNull(resistance, "缺少抗性基因。");
        Objects.requireNonNull(form, "缺少形态基因。");
    }

    /**
     * @param notation 按生长、产量、抗性、形态排列的四对基因，例如 Gg Yy Rr Tt
     * @return 规范化的基因型
     * @throws IllegalArgumentException 位点顺序、分隔或字母错误
     */
    public static CropGenes parse(String notation) {
        if (!FORMAT.matcher(notation).matches()) {
            throw new IllegalArgumentException("作物基因型应依次包含生长、产量、抗性和形态四对基因。");
        }
        return new CropGenes(read(notation, 0), read(notation, 3), read(notation, 6), read(notation, 9));
    }

    private static Pair read(String text, int offset) {
        return Pair.of(Character.isUpperCase(text.charAt(offset)), Character.isUpperCase(text.charAt(offset + 1)));
    }

    /** @return 历史品系存档使用的固定格式，杂合位点统一大写在前 */
    public String notation() {
        return growth.symbol('G') + " " + this.yield.symbol('Y') + " " + resistance.symbol('R')
                + " " + form.symbol('T');
    }

    /**
     * 同一次出苗的四个位点都从同一对亲本独立抽取。
     *
     * @param other 已抽中的另一株
     * @param random 本次出苗的随机源
     * @return 子代基因型
     */
    public CropGenes combine(CropGenes other, RandomGenerator random) {
        return new CropGenes(growth.combine(other.growth, random), this.yield.combine(other.yield, random),
                resistance.combine(other.resistance, random), form.combine(other.form, random));
    }

    /**
     * 三种可传递的状态。大写与小写各一份时，显示显性外形并保留隐性信息。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.1.0
     * @version MC-1.4.0
     */
    public enum Pair {
        DOMINANT(0), CARRIER(0.5), RECESSIVE(1);

        private final double recessiveChance;

        Pair(double recessiveChance) {
            this.recessiveChance = recessiveChance;
        }

        /** @return 向子代传下一份隐性基因的概率 */
        public double recessiveChance() {
            return recessiveChance;
        }

        private static Pair of(boolean a, boolean b) {
            if (a != b) {
                return CARRIER;
            }
            return a ? DOMINANT : RECESSIVE;
        }

        private boolean transmit(RandomGenerator random) {
            return this == DOMINANT || this == CARRIER && random.nextBoolean();
        }

        /**
         * 附加位点可以复用与基础基因相同的传递方式。
         *
         * @param other 另一亲本同一位点的基因
         * @param random 本次出苗的随机源
         * @return 规范化的子代基因
         */
        public Pair combine(Pair other, RandomGenerator random) {
            return of(transmit(random), other.transmit(random));
        }

        private String symbol(char letter) {
            char lower = Character.toLowerCase(letter);
            return new String(new char[]{this == RECESSIVE ? lower : letter, this == DOMINANT ? letter : lower});
        }
    }
}
