package org.zexnocs.teaneko.mc.feature.breeding;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropPlant;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropPedigree;

import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;

/**
 * 一次生长周期。以二十分之一毫秒累计有效生长时间，只在邻草强度改变时写入时间锚点。
 *
 * @param duration 无干扰时的总生长毫秒数，存量在田植株保留原时长
 * @param weedLevel 本轮预定草级，零为健康，半程前不向玩家透露
 * @param since 最近一次速度变化、实际成熟或变草的时刻
 * @param units 该时刻的有效生长量，以二十分之一毫秒计。变草时停在半程
 * @param pressure 当时最强的邻草等级
 * @param active 按本次装配过滤的计算品系，存档与原种取回始终使用原始品系
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.7.0
 */
record CropPlant(UUID id, CropStrain strain, long plantedAt, @Nullable CropPedigree pedigree,
                 long duration, int weedLevel, long since, long units, int pressure,
                 CropStrain active) implements ICropPlant {
    static final int STAGES = 8;
    private static final int[] ORDINARY = {100, 75, 50, 25, 10};
    private static final int[] THORNS = {0, 0, 10, 25, 50};

    CropPlant {
        if (duration <= 0 || duration > Integer.MAX_VALUE * 1000L || plantedAt < 0 || since < plantedAt
                || since > Long.MAX_VALUE - 4 * duration || units < 0 || units > target(duration, weedLevel)
                || units == target(duration, weedLevel) && pressure != 0
                || pressure < 0 || pressure > 3 || weedLevel < 0 || weedLevel > 3
                || weedLevel > 0 && strain.weedChance() == 0) {
            throw new IllegalArgumentException("植株生长时间、进度或草级无效。");
        }
    }

    /** 播种或自然出苗时仅抽一次风险与草级，之后直接持久化结果。 */
    static CropPlant start(CropSpecies type, CropStrain strain, long now, @Nullable CropPedigree pedigree) {
        var id = UUID.randomUUID();
        var active = type.traits().effective(strain);
        int level = 0;
        double risk = strain.weedChance();
        if (risk > 0) {
            var random = new Random(id.getMostSignificantBits());
            if (random.nextDouble() < risk) {
                int high = Math.max(strain.growth(), strain.yield());
                int row = Math.min(4, (high - 101) / 20 + type.tier());
                int roll = random.nextInt(100);
                level = roll < ORDINARY[row] ? 1 : roll >= 100 - THORNS[row] ? 3 : 2;
                level = Math.max(1, level - active.level("clean"));
            }
        }
        return new CropPlant(id, strain, now, pedigree, active.growthMillis(), level, now, 0, 0, active);
    }

    /** 用原速度结清已过去的时间。已成熟或已变草的植株不再被拖慢。 */
    CropPlant affected(int strongest, long at) {
        if (strongest == pressure || at < since || at >= Math.min(matureAt(), weedAt())) {
            return this;
        }
        return new CropPlant(id, strain, plantedAt, pedigree, duration, weedLevel, at, elapsed(at), strongest, active);
    }

    long matureAt() {
        return weedLevel == 0 ? deadline(20 * duration) : Long.MAX_VALUE;
    }

    long weedAt() {
        return weedLevel == 0 ? Long.MAX_VALUE : deadline(10 * duration);
    }

    /** 预定变草的本轮只生长到半程，健康植株走完全程。 */
    private static long target(long duration, int weedLevel) {
        return (weedLevel == 0 ? 20 : 10) * duration;
    }

    boolean finished() {
        return units == target(duration, weedLevel);
    }

    /** 半程锚点尚未落盘时，须先核对比本株更早到达半程的邻草。 */
    boolean pendingWeed(long now) {
        return weedLevel > 0 && !finished() && weedAt() <= now;
    }

    /** 固定成熟或变草时刻。后续邻草增减、区块重载都不能再改变这段历史。 */
    CropPlant stopped() {
        long limit = target(duration, weedLevel);
        return new CropPlant(id, strain, plantedAt, pedigree, duration, weedLevel, deadline(limit), limit, 0, active);
    }

    /** 只展示已经发生的变草，不提前暴露半程判定。 */
    int weed(long now) {
        return now >= weedAt() ? weedLevel : 0;
    }

    /** 每毫秒走二十个单位，棘草扣十五个，耐阴每级只抵消损失的五分之一。 */
    int speed() {
        return 20 - pressure * (5 - active.level("shade"));
    }

    private long deadline(long target) {
        return since + Math.ceilDiv(target - units, speed());
    }

    private long elapsed(long now) {
        return Math.min(target(duration, weedLevel), units + Math.clamp(now - since, 0L, duration * 4) * speed());
    }

    int stage(long now) {
        return (int) (elapsed(now) * (STAGES - 1) / (20 * duration));
    }

    /** 半程对健康株和风险株都按相同的剩余速度计算。只有预定变草时才额外唤醒。 */
    long nextStageAt(long now) {
        long target = Math.ceilDiv(20 * duration * (stage(now) + 1), STAGES - 1);
        return Math.min(weedAt(), deadline(target));
    }

    /** 观察面板和田间提示同用已结算进度，不提前暴露半程判定。 */
    int percent(long now) {
        return (int) (elapsed(now) * 5 / duration);
    }

    /** 即使系统已预定变草，半程前也按当前速度估算正常成熟所需的秒数。 */
    long secondsLeft(long now) {
        return Math.max(0, Math.ceilDiv(deadline(20 * duration) - now, 1000L));
    }

    /** 护根只补偿潜力损失，三项仍按原草级折损。 */
    int retainedPotential() {
        return Math.min(strain.potential(), strain.potential() / (weedLevel + 1) + active.level("rooted"));
    }

    /** @return 以原株厚皮等级计算的单项丢失百分数，拔草面板与实际结算共用 */
    int lossPercent() {
        return weedLevel * (5 - active.level("rind")) * 5;
    }

    /** 按本株固定的独立随机序列返还退化种，满包重试和挖田都使用同一结果。 */
    CropStrain degraded() {
        int divisor = weedLevel + 1;
        var cultivation = new CropStrain.Cultivation(retainedPotential(), strain.baseSeconds());
        int max = cultivation.limit();
        var points = new CropStrain.Stats(Math.clamp(strain.growth() / divisor, 1, max),
                Math.clamp(strain.yield() / divisor, 1, max), Math.clamp(strain.resistance() / divisor, 1, max));
        var random = new Random(id.getLeastSignificantBits());
        var kept = new TreeMap<>(strain.traits());
        // 不带厚皮的存量株沿用原随机序列，满包后重试仍会获得相同的退化种。
        int tickets = active.level("rind") == 0 ? 4 : 20;
        int lost = lossPercent() * tickets / 100;
        kept.keySet().removeIf(key -> random.nextInt(tickets) < lost);
        var components = strain.components().without(CropStrain.HISTORY).with(CropStrain.CULTIVATION, cultivation)
                .with(CropStrain.STATS, points).with(CropStrain.TRAITS, new CropStrain.Traits(kept));
        return new CropStrain(strain.species(), components);
    }
}
