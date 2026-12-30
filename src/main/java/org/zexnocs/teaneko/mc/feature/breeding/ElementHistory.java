package org.zexnocs.teaneko.mc.feature.breeding;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 单株本人的跨轮解种依据与本轮实收。每位种植者只留两处有效田和最近一次实传生命的成交号。
 * 当前轮按段保留自产余量，跨轮或换人清空，携带时不结算。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
record ElementHistory(long round, @Nullable UUID owner, boolean practice, boolean trial, boolean resting,
                      Map<UUID, Evidence> evidence, List<Harvest> receipts) {
    static final ElementHistory EMPTY = new ElementHistory(0, null, false, false, false, Map.of(), List.of());

    ElementHistory {
        evidence = Collections.unmodifiableMap(new LinkedHashMap<>(evidence));
        receipts = List.copyOf(receipts);
        if (round < 0 || (owner == null) != (round == 0) || receipts.size() > 4
                || resting && (practice || receipts.size() == 4)
                || owner == null && (practice || trial || resting || !evidence.isEmpty() || !receipts.isEmpty())) {
            throw new IllegalArgumentException("噬元种的轮次、持有人或实收经历无效。");
        }
    }

    /**
     * 实际传出生命的孩子及两处有实收的田。原地换方块只算一次。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    record Evidence(@Nullable UUID lifeChild, List<FoliaBlockPosition> fields) {
        Evidence {
            fields = List.copyOf(fields);
            if (fields.size() > 2 || fields.size() == 2 && fields.getFirst().equals(fields.getLast())) {
                throw new IllegalArgumentException("实收经历的两处田位重复或数量越界。");
            }
        }
    }

    /**
     * 一段的本地自产净余和当时的邻格实收。移景借入的量不记在这块田里。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    record Harvest(FoliaBlockPosition soil, List<BigDecimal> local, List<BigDecimal> neighbors) {
        Harvest {
            local = List.copyOf(local);
            neighbors = List.copyOf(neighbors);
            if (local.size() != 6 || neighbors.size() != 6 || local.stream().anyMatch(v -> v.signum() < 0)
                    || neighbors.stream().anyMatch(v -> v.signum() < 0)) {
                throw new IllegalArgumentException("噬元种的段末实收无效。");
            }
        }
    }

    /**
     * 用上一段实收的邻格项替换新田的另一邻格项。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    record Shift(String from, String to) {
        Shift {
            if (!ElementStock.BASE.contains(from) || !ElementStock.BASE.contains(to) || from.equals(to)) {
                throw new IllegalArgumentException("移景须选两种不同的基础元素。");
            }
        }
    }

    /** 原地接段不耗机会，首次异地即使主动放弃也不再重选。 */
    boolean moved(ElementEnvironment env) {
        return !receipts.isEmpty() && !receipts.getLast().soil().equals(env.soil());
    }

    /** @return 仅本人首次异地接段能选的替换和实际可借量 */
    Map<Shift, BigDecimal> shifts(UUID player, ElementEnvironment env, int absorbMask) {
        if (!trial || !player.equals(owner) || !moved(env)) {
            return Map.of();
        }
        var options = new LinkedHashMap<Shift, BigDecimal>();
        var previous = receipts.getLast().neighbors();
        for (int i = 0; i < 6; i++) {
            if ((absorbMask & (1 << i)) == 0 || previous.get(i).signum() == 0) {
                continue;
            }
            for (int j = 0; j < 6; j++) {
                var amount = previous.get(i).min(env.neighbors().get(j));
                if (i != j && (absorbMask & (1 << j)) != 0 && amount.signum() > 0) {
                    options.put(new Shift(ElementStock.BASE.get(i), ElementStock.BASE.get(j)), amount);
                }
            }
        }
        return Collections.unmodifiableMap(options);
    }

    /** 只记成交实际扣掉的生命，保留以往的两地实收凭据。 */
    ElementHistory retire(UUID player, UUID child, boolean life, boolean learned) {
        var updated = evidence;
        if (life) {
            var previous = evidence.get(player);
            updated = new LinkedHashMap<>(evidence);
            updated.put(player, new Evidence(child, previous == null ? List.of() : previous.fields()));
        }
        return new ElementHistory(Math.incrementExact(round), player, false, learned, true, updated, List.of());
    }

    /** 按段末实际入株记录经历，满储或跳过的零收入段只留下空的上一段。 */
    ElementHistory receive(Harvest harvest, boolean mature) {
        var updated = evidence;
        var previous = evidence.get(owner);
        var fields = previous == null ? List.<FoliaBlockPosition>of() : previous.fields();
        if (fields.size() < 2 && !fields.contains(harvest.soil())
                && harvest.local().stream().anyMatch(value -> value.signum() > 0)) {
            var next = new ArrayList<>(fields);
            next.add(harvest.soil());
            updated = new LinkedHashMap<>(evidence);
            updated.put(owner, new Evidence(previous == null ? null : previous.lifeChild(), next));
        }
        var gains = new ArrayList<>(receipts);
        gains.add(harvest);
        return new ElementHistory(round, owner, practice, !mature && trial, !mature && resting, updated, gains);
    }

    /** 本轮同项收入按段次先耗，拆回或解留不增加自产。 */
    ElementHistory spend(ElementStock before, ElementStock after) {
        if (!practice) {
            return this;
        }
        var costs = new ArrayList<BigDecimal>(6);
        for (int i = 0; i < 6; i++) {
            costs.add(before.loose().get(i).subtract(after.loose().get(i)).max(BigDecimal.ZERO));
        }
        var gains = new ArrayList<Harvest>();
        for (var receipt : receipts) {
            var local = new ArrayList<>(receipt.local());
            for (int i = 0; i < 6; i++) {
                var spent = local.get(i).min(costs.get(i));
                if (spent.signum() > 0) {
                    local.set(i, local.get(i).subtract(spent));
                    costs.set(i, costs.get(i).subtract(spent));
                }
            }
            gains.add(new Harvest(receipt.soil(), local, receipt.neighbors()));
        }
        return new ElementHistory(round, owner, practice, trial, resting, evidence, gains);
    }

    /** 先逐田合并同项净余，两个不同田位各须能独立交足一份不同项。 */
    boolean learns(UUID player, Map<String, Integer> out, ElementStock stock) {
        if (!practice || !player.equals(owner)) {
            return false;
        }
        var contributions = new LinkedHashMap<FoliaBlockPosition, Map<String, BigDecimal>>();
        for (var receipt : receipts) {
            var site = contributions.computeIfAbsent(receipt.soil(), ignored -> new LinkedHashMap<>());
            for (int i = 0; i < 6; i++) {
                var key = ElementStock.BASE.get(i);
                if (out.getOrDefault(key, 0) > 0 && stock.available(key).compareTo(BigDecimal.ONE) >= 0) {
                    site.merge(key, receipt.local().get(i), BigDecimal::add);
                }
            }
        }
        var seen = new LinkedHashMap<String, FoliaBlockPosition>();
        for (var site : contributions.entrySet()) {
            for (var gain : site.getValue().entrySet()) {
                if (gain.getValue().compareTo(BigDecimal.ONE) < 0) {
                    continue;
                }
                for (var prior : seen.entrySet()) {
                    if (!gain.getKey().equals(prior.getKey()) && !site.getKey().equals(prior.getValue())) {
                        return true;
                    }
                }
                seen.putIfAbsent(gain.getKey(), site.getKey());
            }
        }
        return false;
    }
}
