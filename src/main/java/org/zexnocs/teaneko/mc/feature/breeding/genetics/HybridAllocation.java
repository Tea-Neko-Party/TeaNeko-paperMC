package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridConfig;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 每对亲本独用的两级分配。新版先折算全部倍率，再按每检概率对三池及总和分别等比缩放。
 * 旧版仍分层消耗额度。两版都按分数降序、同分按完整标识升序累加。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.9.0
 */
final class HybridAllocation {
    private final double sprout;
    private final HybridConfig.Rules rules;
    private final double speciesMultiplier;
    private final List<Share> all = new ArrayList<>();
    private final Map<String, List<Share>> groups = new LinkedHashMap<>();

    HybridAllocation(double sprout, HybridConfig.Rules rules, boolean sameSpecies) {
        this.sprout = sprout;
        this.rules = rules;
        speciesMultiplier = sameSpecies ? rules.sameSpecies() : 1;
    }

    /** 无组限的目标也加入总限，不与其他组互借额度。 */
    void add(NamespacedKey child, @Nullable String pool, double score, double weight, double retain, double bloom) {
        var share = new Share(child, score, weight, retain, bloom);
        all.add(share);
        if (pool != null && rules.limits().containsKey(pool)) {
            groups.computeIfAbsent(pool, ignored -> new ArrayList<>()).add(share);
        }
    }

    /** 预览与抽取都使用最终的出苗后份额。分组只引用同一批对象，不能用旧权重再次计算总额。 */
    Map<NamespacedKey, Double> distribute() {
        if (!rules.diversity()) {
            groups.forEach((key, members) -> allocate(members, rules.limits().get(key), key));
            allocate(all, rules.shareCap(), null);
            correct(all, rules.shareCap(), 1);
        }
        for (var entry : all) {
            double chance = entry.amount * entry.retain * speciesMultiplier * entry.bloom;
            if (!Double.isFinite(chance)) {
                throw new IllegalArgumentException(HybridConfig.RESOURCE
                        + " $.rules.formula 目标 " + entry.child + " 的权重溢出。");
            }
            if (entry.amount > 0 && entry.retain > 0 && speciesMultiplier > 0 && entry.bloom > 0
                    && sprout > 0 && chance * sprout == 0) {
                throw new IllegalArgumentException(HybridConfig.RESOURCE
                        + " $.rules.formula 目标 " + entry.child + " 的最终每检概率下溢。");
            }
            entry.amount = chance;
        }
        if (rules.diversity()) {
            groups.forEach((key, members) -> proportional(members, rules.limits().get(key)));
            proportional(all, rules.shareCap() * sprout);
        } else {
            groups.forEach((key, members) -> correct(members, rules.limits().get(key), sprout));
        }
        var result = new LinkedHashMap<NamespacedKey, Double>();
        for (var entry : all) {
            if (entry.amount > 0) {
                result.put(entry.child, entry.amount);
            }
        }
        return Collections.unmodifiableMap(result);
    }

    /** 不按分数抢占额度。最后一位舍入越限时统一下调系数，保留每个正概率目标和并列关系。 */
    private void proportional(List<Share> entries, double limit) {
        double total = sum(entries, 0, entries.size(), 0, sprout, 1);
        if (!Double.isFinite(total)) {
            throw new IllegalArgumentException(HybridConfig.RESOURCE + " $.rules.formula.q 每检概率之和溢出。");
        }
        if (total <= limit) {
            return;
        }
        double scale = limit / total;
        if (sum(entries, 0, entries.size(), 0, sprout, scale) > limit) {
            scale = Math.nextDown(scale);
            if (sum(entries, 0, entries.size(), 0, sprout, scale) > limit) {
                scale = fittingScale(entries, 0, entries.size(), 0, sprout, scale, limit);
            }
        }
        for (var entry : entries) {
            double reduced = entry.amount * scale;
            if (limit > 0 && entry.amount > 0 && reduced * sprout == 0) {
                throw new IllegalArgumentException(HybridConfig.RESOURCE
                        + " $.rules 目标 " + entry.child + " 等比缩放后下溢。");
            }
            entry.amount = reduced;
        }
    }

    /** 多层分配逐项核对最短十进制的余额。仅仲裁是否耗尽，正常正余额的比例仍按原次序计算。 */
    private void allocate(List<Share> entries, double limit, @Nullable String pool) {
        double used = 0;
        var balance = entries.size() > 1 && entries.getFirst().score != entries.getLast().score
                ? decimal(limit) : null;
        for (int start = 0; start < entries.size();) {
            int end = layerEnd(entries, start);
            double left = Math.max(0, limit - used);
            if (balance != null) {
                if (balance.signum() <= 0) {
                    left = 0;
                } else if (left == 0) {
                    left = balance.doubleValue();
                    if (left == 0) {
                        throw new IllegalArgumentException(HybridConfig.RESOURCE + " $.rules 分层正余额下溢。");
                    }
                }
            }
            double total = 0;
            for (int i = start; i < end; i++) {
                var entry = entries.get(i);
                double demand = pool != null ? sprout * entry.amount * entry.retain * entry.bloom : entry.amount;
                if (left > 0 && demand == 0 && sprout > 0 && entry.amount > 0 && entry.retain > 0 && entry.bloom > 0) {
                    throw new IllegalArgumentException(HybridConfig.RESOURCE + " $.rules.formula.q 组 " + pool
                            + " 的目标 " + entry.child + " 每检需求下溢。");
                }
                total += demand;
                if (balance != null && end < entries.size()) {
                    balance = balance.subtract(decimal(demand));
                }
            }
            if (!Double.isFinite(total)) {
                String scope = pool == null ? "总限" : "组 " + pool;
                throw new IllegalArgumentException(HybridConfig.RESOURCE + " $.rules.formula.q " + scope
                        + " 的 " + entries.get(start).score + " 分层权重之和溢出。");
            }
            double scale = total == 0 ? 0 : Math.min(1, left / total);
            for (int i = start; i < end; i++) {
                var entry = entries.get(i);
                double before = entry.amount;
                entry.amount *= scale;
                if (left > 0 && total > 0 && before > 0 && entry.amount == 0) {
                    String scope = pool == null ? "$.rules.shareCap" : "$.rules.pools." + pool;
                    throw new IllegalArgumentException(HybridConfig.RESOURCE + " " + scope
                            + " 的目标 " + entry.child + " 缩放后下溢。");
                }
            }
            used = total >= left ? limit : Math.min(limit, used + total);
            start = end;
        }
    }

    /** 两端使用最短往返小数。Java 的次正规数可能多保留一位，须核对一位表示能否还原原值。 */
    private static BigDecimal decimal(double value) {
        var shortest = BigDecimal.valueOf(value).stripTrailingZeros();
        if (value < Double.MIN_NORMAL && shortest.precision() == 2) {
            var single = new BigDecimal(value).round(new MathContext(1, RoundingMode.HALF_EVEN));
            if (single.doubleValue() == value) {
                return single;
            }
        }
        return shortest;
    }

    /** 仅在实际浮点累加越界时修正末层，所有同分目标共用一个比例，不删除正常微小概率。 */
    private static void correct(List<Share> entries, double limit, double multiplier) {
        double used = 0;
        for (int start = 0; start < entries.size();) {
            int end = layerEnd(entries, start);
            double sum = sum(entries, start, end, used, multiplier, 1);
            if (sum > limit) {
                if (sum - limit > 1e-12) {
                    throw new IllegalArgumentException(HybridConfig.RESOURCE + " $.rules 分配超出允许的舍入误差。");
                }
                double left = Math.max(0, limit - used);
                double total = sum(entries, start, end, 0, multiplier, 1);
                // 真耗尽已在分配时处理。二进制余额恰为零仍可能容下正项，从最大可用比例向下找。
                double scale = Math.nextDown(left == 0 ? 1 : Math.min(1, left / total));
                if (sum(entries, start, end, used, multiplier, scale) > limit) {
                    // 正有限数的原始位序与数值序相同。按位二分，避免大同分层反复逐位递减。
                    scale = fittingScale(entries, start, end, used, multiplier, scale, limit);
                }
                for (int i = start; i < end; i++) {
                    var entry = entries.get(i);
                    if (entry.amount * multiplier > 0 && (entry.amount * scale) * multiplier == 0) {
                        throw new IllegalArgumentException(HybridConfig.RESOURCE
                                + " $.rules 舍入修正导致可达目标消失：" + entry.child);
                    }
                    entry.amount *= scale;
                }
                sum = sum(entries, start, end, used, multiplier, 1);
                if (sum > limit) {
                    throw new IllegalArgumentException(HybridConfig.RESOURCE + " $.rules 舍入修正后仍超过限额。");
                }
            }
            used = sum;
            start = end;
        }
    }

    /** 正双精度数的位表示单调递增，二分找到整批不超限的最大缩放值。 */
    private static double fittingScale(List<Share> entries, int start, int end, double used, double multiplier,
                                       double scale, double limit) {
        long low = 0;
        long high = Double.doubleToRawLongBits(scale);
        while (low + 1 < high) {
            long mid = low + (high - low) / 2;
            if (sum(entries, start, end, used, multiplier, Double.longBitsToDouble(mid)) <= limit) {
                low = mid;
            } else {
                high = mid;
            }
        }
        return Double.longBitsToDouble(low);
    }

    private static int layerEnd(List<Share> entries, int start) {
        int end = start + 1;
        while (end < entries.size() && entries.get(start).score == entries.get(end).score) {
            end++;
        }
        return end;
    }

    private static double sum(List<Share> entries, int start, int end, double used, double multiplier, double scale) {
        for (int i = start; i < end; i++) {
            used += (entries.get(i).amount * scale) * multiplier;
        }
        return used;
    }

    /**
     * 仅在本次分配中可变，按组和全部候选引用同一条记录。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private static final class Share {
        private final NamespacedKey child;
        private final double score;
        private final double retain;
        private final double bloom;
        private double amount;

        private Share(NamespacedKey child, double score, double weight, double retain, double bloom) {
            this.child = child;
            this.score = score;
            this.amount = weight;
            this.retain = retain;
            this.bloom = bloom;
        }
    }
}
