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
import java.util.TreeMap;

/**
 * 每对亲本独用的组限与总限。固定参考版先算普通概率再按组共享易变。
 * 保留早期的分层分配和整组等比缩放，按配置版本选择。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
final class HybridAllocation {
    private final double sprout;
    private final HybridConfig.Rules rules;
    private final double speciesMultiplier;
    private final List<Share> all = new ArrayList<>();
    private final Map<String, List<Share>> groups = new LinkedHashMap<>();
    private final Map<Integer, Double> references = new TreeMap<>();
    /**
     * 预览和实算共用的出苗后份额。没有易变加成时，普通份额与最终份额相同。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    record Distribution(Map<NamespacedKey, Double> targets, Map<NamespacedKey, Double> ordinary) {
    }

    HybridAllocation(double sprout, HybridConfig.Rules rules, boolean sameSpecies) {
        this.sprout = sprout;
        this.rules = rules;
        speciesMultiplier = sameSpecies ? rules.sameSpecies() : 1;
    }

    /** 只有实际入选的普通阶才贡献一次默认需求。二阶及以上按阶位升序累加。 */
    void reference(int tier, double total, double retain, double bloom) {
        references.computeIfAbsent(tier,
                key -> total * rules.formula().base(key) * retain * speciesMultiplier * bloom * sprout);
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
    Distribution distribute(int mutable) {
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
        Map<NamespacedKey, Double> ordinary = Map.of();
        if (rules.formula().extension()) {
            ordinary = extended(mutable);
        } else if (rules.diversity()) {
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
        var targets = Collections.unmodifiableMap(result);
        return new Distribution(targets, ordinary.isEmpty() ? targets : ordinary);
    }

    /**
     * 按固定参考核定普通额度，普通概率与易变等级无关。候选一直保存出苗后份额，
     * 与组限比较、计算剩余增幅时才乘本对出苗率，避免往返换算破坏并列。
     */
    private Map<NamespacedKey, Double> extended(int mutable) {
        for (var group : groups.entrySet()) {
            String pool = group.getKey();
            var members = group.getValue();
            double cap = rules.limits().get(pool);
            if (pool.equals("intro") || cap == 0) {
                proportional(members, cap);
                continue;
            }
            double reference = 0;
            for (var tier : references.entrySet()) {
                if (pool.equals("first") == (tier.getKey() == 1)) {
                    reference += tier.getValue();
                }
            }
            if (!Double.isFinite(reference)) {
                throw new IllegalArgumentException(HybridConfig.RESOURCE + " $.rules.reference 参考总额溢出。");
            }
            if (reference > cap) {
                double scale = cap / reference;
                for (var member : members) {
                    member.scale(scale, sprout);
                }
            }
            double demand = sum(members, 0, members.size(), 0, sprout, 1);
            if (!Double.isFinite(demand)) {
                throw new IllegalArgumentException(HybridConfig.RESOURCE + " $.rules.formula.q 普通需求总额溢出。");
            }
            double retained = Math.min(reference, cap);
            double minimum = retained > 0 ? Math.min(rules.minReserve(), cap / retained - 1) : rules.minReserve();
            double reserve = Math.min(rules.maxReserve(), Math.max(minimum, demand / cap - 1));
            double limit = cap / (1 + reserve);
            if (demand > limit) {
                compete(members, demand, limit);
                proportional(members, limit);
            }
        }
        double cap = rules.shareCap() * sprout;
        proportional(all, cap / (1 + rules.maxReserve()));
        var formula = rules.formula();
        double gain = formula.mutable(mutable, 1);
        if (gain == 0) {
            return Map.of();
        }
        // 仅在易变生效时保留同一次实际分配的普通值，预测无需去掉性状重跑扩展。
        var plain = new LinkedHashMap<NamespacedKey, Double>();
        for (var member : all) {
            plain.put(member.child, member.amount);
        }
        double maximum = formula.mutable(3, 1);
        double used = 0;
        double extra = 0;
        var increments = new LinkedHashMap<String, Double>();
        for (var group : groups.entrySet()) {
            var members = group.getValue();
            double total = sum(members, 0, members.size(), 0, sprout, 1);
            double delta = Math.min(maximum * total, Math.max(0, rules.limits().get(group.getKey()) - total));
            used += total;
            extra += delta;
            increments.put(group.getKey(), delta);
        }
        if (extra == 0 || used >= cap) {
            return Collections.unmodifiableMap(plain);
        }
        double fraction = gain / maximum * Math.min(1, (cap - used) / extra);
        for (var group : groups.entrySet()) {
            double delta = increments.get(group.getKey());
            if (delta == 0) {
                continue;
            }
            var members = group.getValue();
            double total = sum(members, 0, members.size(), 0, sprout, 1);
            double factor = 1 + fraction * delta / total;
            for (var member : members) {
                member.amount *= factor;
            }
            proportional(members, rules.limits().get(group.getKey()));
        }
        proportional(all, cap);
        return Collections.unmodifiableMap(plain);
    }

    /** 高需求可完整保留时整档扣除，其余按 q(q+m) 分配。约去公共最大值，避免微小需求直接平方。 */
    private void compete(List<Share> members, double demand, double left) {
        var ranked = new ArrayList<>(members);
        ranked.sort((a, b) -> Double.compare(b.amount * sprout, a.amount * sprout));
        double maximum = ranked.getFirst().amount * sprout;
        double mean = demand / ranked.size();
        var factors = new double[ranked.size()];
        for (int i = 0; i < ranked.size(); i++) {
            factors[i] = ranked.get(i).amount * sprout / maximum + mean / maximum;
        }
        for (int i = 0; i < ranked.size();) {
            double weight = 0;
            for (int j = i; j < ranked.size(); j++) {
                weight += ranked.get(j).amount * sprout * factors[j];
            }
            if (!Double.isFinite(weight)) {
                throw new IllegalArgumentException(HybridConfig.RESOURCE + " $.rules.formula.q 竞争权重合计溢出。");
            }
            if (weight == 0) {
                break;
            }
            double lambda = left / weight;
            if (lambda * factors[i] >= 1) {
                double amount = ranked.get(i).amount * sprout;
                do {
                    left -= amount;
                    i++;
                } while (i < ranked.size() && ranked.get(i).amount * sprout == amount);
                continue;
            }
            for (; i < ranked.size(); i++) {
                ranked.get(i).scale(lambda * factors[i], sprout);
            }
        }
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
     * @date 2026/12/29
     * @since MC-1.8.0
     * @version MC-1.13.0
     */
    private static final class Share {
        private final NamespacedKey child;
        private final double score;
        private final double retain;
        private final double bloom;
        private double amount;

        /** 正额度内的竞争不能因下溢把可达目标变为零。 */
        private void scale(double factor, double sprout) {
            double reduced = amount * factor;
            if (amount > 0 && (!(reduced * sprout > 0) || !Double.isFinite(reduced))) {
                throw new IllegalArgumentException(HybridConfig.RESOURCE + " $.rules 目标 " + child + " 的需求缩放越界。");
            }
            amount = reduced;
        }

        private Share(NamespacedKey child, double score, double weight, double retain, double bloom) {
            this.child = child;
            this.score = score;
            this.amount = weight;
            this.retain = retain;
            this.bloom = bloom;
        }
    }
}
