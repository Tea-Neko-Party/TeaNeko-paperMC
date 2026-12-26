package org.zexnocs.teaneko.mc.feature.workshop.recycler;

/**
 * 玩家域核验并随请求封存的计分依据。种袋只用三项原始点数，收成只用对应物种的阶位。
 *
 * @param tier 产物阶位，种袋为负一
 * @param growth 种袋生长，产物为零
 * @param yield 种袋产量，产物为零
 * @param resistance 种袋抗性，产物为零
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
record RecyclerValue(int tier, int growth, int yield, int resistance) {
    /** 离线核账也必须拒绝混入另一种计分方式的字段。 */
    RecyclerValue {
        if (tier == -1) {
            if (growth < 1 || growth > 200 || yield < 1 || yield > 200 || resistance < 1 || resistance > 200) {
                throw new IllegalArgumentException("回收种袋的三项点数必须各在 1 至 200 之间。");
            }
        } else if (tier < 0 || tier > 3 || growth != 0 || yield != 0 || resistance != 0) {
            throw new IllegalArgumentException("回收产物的阶位或计分参数无效。");
        }
    }

    /** @return 规则第一版中单件可累积的整数进度 */
    long points() {
        return switch (tier) {
            case -1 -> 20_000L + growth * (401 - growth) + yield * (401 - yield) + resistance * (401 - resistance);
            case 0 -> 10_000L;
            case 1 -> 25_000L;
            case 2 -> 35_000L;
            case 3 -> 40_000L;
            default -> throw new IllegalStateException("回收机没有该阶位的计分规则。");
        };
    }
}
