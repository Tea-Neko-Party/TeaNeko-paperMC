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
 * 一次生长周期。以四分之一毫秒累计有效生长时间，只在邻草强度改变时写入时间锚点。
 *
 * @param duration 无干扰时的总生长毫秒数，存量在田植株保留原时长
 * @param weedLevel 本轮预定草级，零为健康，半程前不向玩家透露
 * @param since 最近一次速度变化、实际成熟或变草的时刻
 * @param units 该时刻的有效生长量，以四分之一毫秒计。变草时停在半程
 * @param pressure 当时最强的邻草等级
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.4.0
 */
record CropPlant(UUID id, CropStrain strain, long plantedAt, @Nullable CropPedigree pedigree,
                 long duration, int weedLevel, long since, long units, int pressure) implements ICropPlant {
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
        int level = 0;
        double risk = strain.weedChance();
        if (risk > 0) {
            var random = new Random(id.getMostSignificantBits());
            if (random.nextDouble() < risk) {
                int high = Math.max(strain.growth(), strain.yield());
                int row = Math.min(4, (high - 101) / 20 + type.tier());
                int roll = random.nextInt(100);
                level = roll < ORDINARY[row] ? 1 : roll >= 100 - THORNS[row] ? 3 : 2;
                level = Math.max(1, level - strain.level("clean"));
            }
        }
        return new CropPlant(id, strain, now, pedigree, strain.growthMillis(), level, now, 0, 0);
    }

    /** 用原速度结清已过去的时间。已成熟或已变草的植株不再被拖慢。 */
    CropPlant affected(int strongest, long at) {
        if (strongest == pressure || at < since || at >= Math.min(matureAt(), weedAt())) {
            return this;
        }
        return new CropPlant(id, strain, plantedAt, pedigree, duration, weedLevel, at, elapsed(at), strongest);
    }

    long matureAt() {
        return weedLevel == 0 ? deadline(4 * duration) : Long.MAX_VALUE;
    }

    long weedAt() {
        return weedLevel == 0 ? Long.MAX_VALUE : deadline(2 * duration);
    }

    /** 预定变草的本轮只生长到半程，健康植株走完全程。 */
    private static long target(long duration, int weedLevel) {
        return (weedLevel == 0 ? 4 : 2) * duration;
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
        return new CropPlant(id, strain, plantedAt, pedigree, duration, weedLevel, deadline(limit), limit, 0);
    }

    /** 只展示已经发生的变草，不提前暴露半程判定。 */
    int weed(long now) {
        return now >= weedAt() ? weedLevel : 0;
    }

    private long deadline(long target) {
        return since + Math.ceilDiv(target - units, 4 - pressure);
    }

    private long elapsed(long now) {
        return Math.min(target(duration, weedLevel), units + Math.clamp(now - since, 0L, duration * 4) * (4 - pressure));
    }

    int stage(long now) {
        return (int) (elapsed(now) * (STAGES - 1) / (4 * duration));
    }

    /** 半程对健康株和风险株都按相同的剩余速度计算。只有预定变草时才额外唤醒。 */
    long nextStageAt(long now) {
        long target = Math.ceilDiv(4 * duration * (stage(now) + 1), STAGES - 1);
        return Math.min(weedAt(), deadline(target));
    }

    String progress(long now) {
        if (weed(now) > 0) {
            return weedName() + " · 已停止生长";
        }
        long left = deadline(4 * duration) - now;
        String remaining = left <= 0 ? "已成熟" : "预计还需 " + Math.ceilDiv(left, 1000L) + " 秒";
        String speed = pressure > 0 && left > 0 ? " · 速度 " + (4 - pressure) * 25 + "%" : "";
        return "阶段 " + stage(now) + "/7 · " + elapsed(now) * 25 / duration + "% · " + remaining + speed;
    }

    String weedName() {
        return switch (weedLevel) {
            case 1 -> "一级普通杂草";
            case 2 -> "二级蔓草";
            case 3 -> "三级棘草";
            default -> throw new IllegalStateException("健康植株没有草级。");
        };
    }

    /** 按本株固定的独立随机序列返还退化种，满包重试和挖田都使用同一结果。 */
    CropStrain degraded() {
        int divisor = weedLevel + 1;
        var cultivation = new CropStrain.Cultivation(strain.potential() / divisor, strain.baseSeconds());
        int max = cultivation.limit();
        var points = new CropStrain.Stats(Math.clamp(strain.growth() / divisor, 1, max),
                Math.clamp(strain.yield() / divisor, 1, max), Math.clamp(strain.resistance() / divisor, 1, max));
        var random = new Random(id.getLeastSignificantBits());
        var kept = new TreeMap<>(strain.traits());
        kept.keySet().removeIf(key -> random.nextInt(4) < weedLevel);
        var components = strain.components().without(CropStrain.HISTORY).with(CropStrain.CULTIVATION, cultivation)
                .with(CropStrain.STATS, points).with(CropStrain.TRAITS, new CropStrain.Traits(kept));
        return new CropStrain(strain.species(), components);
    }
}
