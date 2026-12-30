package org.zexnocs.teaneko.mc.feature.breeding;

import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 一株的真实散存、整份复合和逐项留量。折色展开与可支出份额彼此独立。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
record ElementStock(List<BigDecimal> loose, Map<String, Integer> compounds, Map<String, Integer> reserves) {
    static final List<String> BASE = List.of("wind", "water", "fire", "earth", "order", "change");
    static final List<Recipe> RECIPES = List.of(
            new Recipe("life", "water", "earth", 1),
            new Recipe("tide", "wind", "water", 1),
            new Recipe("hot_wind", "wind", "fire", 1),
            new Recipe("flow", "wind", "change", 1),
            new Recipe("precision", "earth", "order", 1),
            new Recipe("smelting", "fire", "change", 1),
            new Recipe("rhythm", "order", "change", 1),
            new Recipe("rain", "life", "tide", 2),
            new Recipe("sprout", "life", "hot_wind", 2),
            new Recipe("forge", "hot_wind", "smelting", 2),
            new Recipe("mechanism", "precision", "flow", 2),
            new Recipe("engraving", "precision", "rhythm", 2),
            new Recipe("spring", "rain", "sprout", 3),
            new Recipe("furnace", "forge", "sprout", 3),
            new Recipe("pivot", "mechanism", "engraving", 3));
    static final List<String> ITEMS = java.util.stream.Stream.concat(BASE.stream(),
            RECIPES.stream().map(Recipe::item)).toList();
    static final BigDecimal WIND = BigDecimal.valueOf(24, 1);

    /**
     * 传代和同株合拆共用的唯一直接成分表。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    record Recipe(String item, String first, String second, int tier) {
    }

    ElementStock {
        loose = List.copyOf(loose);
        compounds = Map.copyOf(compounds);
        reserves = Map.copyOf(reserves);
        if (loose.size() != BASE.size() || loose.stream().anyMatch(n -> n.signum() < 0)
                || compounds.entrySet().stream().anyMatch(e -> tier(e.getKey()) <= 0 || e.getValue() <= 0)) {
            throw new IllegalArgumentException("散存或复合元素登记无效。");
        }
        for (var entry : reserves.entrySet()) {
            int index = BASE.indexOf(entry.getKey());
            int count = entry.getValue();
            if (count <= 0 || (index < 0 ? compounds.getOrDefault(entry.getKey(), 0) < count
                    : loose.get(index).compareTo(BigDecimal.valueOf(count)) < 0)) {
                throw new IllegalArgumentException("留量必须在本株真实库存内。");
            }
        }
    }

    static int tier(String item) {
        int index = ITEMS.indexOf(item);
        return index < 0 ? -1 : index < BASE.size() ? 0 : RECIPES.get(index - BASE.size()).tier();
    }

    BigDecimal amount(String id) {
        int index = BASE.indexOf(id);
        return index >= 0 ? loose.get(index) : BigDecimal.valueOf(compounds.getOrDefault(id, 0));
    }

    BigDecimal available(String id) {
        return amount(id).subtract(BigDecimal.valueOf(reserves.getOrDefault(id, 0)));
    }

    BigDecimal occupied() {
        return loose.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                .add(BigDecimal.valueOf(compounds.values().stream().mapToLong(Integer::longValue).sum()));
    }

    /** 实风加空位须够借粉一次，复合中的风不能抵扣。 */
    boolean fits(int capacity) {
        return occupied().add(WIND.subtract(loose.getFirst()).max(BigDecimal.ZERO))
                .compareTo(BigDecimal.valueOf(capacity)) <= 0;
    }

    /** 只接已经选明的原项，任何用途都不能把保护量算入支出。 */
    ElementStock spend(Map<String, Integer> out) {
        var values = new ArrayList<>(loose);
        var next = new HashMap<>(compounds);
        for (var entry : out.entrySet()) {
            String id = entry.getKey();
            int n = entry.getValue();
            if (n <= 0 || available(id).compareTo(BigDecimal.valueOf(n)) < 0) {
                throw new IllegalArgumentException("指定项的可用实存不足。");
            }
            int index = BASE.indexOf(id);
            if (index >= 0) {
                values.set(index, values.get(index).subtract(BigDecimal.valueOf(n)));
            } else {
                next.computeIfPresent(id, (key, count) -> count == n ? null : count - n);
            }
        }
        return new ElementStock(values, next, reserves);
    }

    ElementStock spendWind() {
        var values = new ArrayList<>(loose);
        values.set(0, loose.getFirst().subtract(WIND));
        return new ElementStock(values, compounds, reserves);
    }

    /** 由高阶向低阶拆完，供显色和拆解共用。 */
    List<BigDecimal> expanded() {
        var totals = new HashMap<>(compounds);
        for (var recipe : RECIPES.reversed()) {
            int n = totals.getOrDefault(recipe.item(), 0);
            if (n > 0) {
                totals.merge(recipe.first(), n, Math::addExact);
                totals.merge(recipe.second(), n, Math::addExact);
            }
        }
        var values = new ArrayList<>(loose);
        for (int i = 0; i < BASE.size(); i++) {
            values.set(i, values.get(i).add(BigDecimal.valueOf(totals.getOrDefault(BASE.get(i), 0))));
        }
        return List.copyOf(values);
    }

    /** 把子代整份入账或单株合拆所得并回原株，直接保留原散项尾数。 */
    static ElementStock received(Map<String, Integer> inputs) {
        var amounts = new HashMap<>(inputs);
        var loose = BASE.stream().map(id -> BigDecimal.valueOf(amounts.getOrDefault(id, 0))).toList();
        amounts.keySet().removeAll(BASE);
        return new ElementStock(loose, amounts, Map.of());
    }

    /** 先合并同阶需求再支出，保证两个分支共享的中间料只用一次。 */
    @Nullable ElementStock convert(String target, int count, boolean split, int tier, int capacity) {
        int targetTier = tier(target);
        if (count <= 0 || count > capacity || targetTier <= 0 || targetTier > tier) {
            return null;
        }
        var used = new HashMap<String, Integer>();
        var needs = new HashMap<String, Integer>();
        needs.put(target, count);
        if (!split) {
            for (var recipe : RECIPES.reversed()) {
                int needed = needs.getOrDefault(recipe.item(), 0);
                if (needed == 0) {
                    continue;
                }
                int existing = target.equals(recipe.item()) ? 0 : Math.min(needed, available(recipe.item()).intValue());
                if (existing > 0) {
                    used.put(recipe.item(), existing);
                }
                needs.remove(recipe.item());
                int missing = needed - existing;
                if (missing > 0) {
                    needs.merge(recipe.first(), missing, Integer::sum);
                    needs.merge(recipe.second(), missing, Integer::sum);
                }
            }
        }
        for (var entry : needs.entrySet()) {
            if (available(entry.getKey()).compareTo(BigDecimal.valueOf(entry.getValue())) < 0) {
                return null;
            }
            used.put(entry.getKey(), entry.getValue());
        }
        var left = spend(used);
        var values = new ArrayList<>(left.loose());
        var products = new HashMap<>(left.compounds());
        if (split) {
            var parts = received(needs).expanded();
            for (int i = 0; i < BASE.size(); i++) {
                values.set(i, values.get(i).add(parts.get(i)));
            }
        } else {
            products.merge(target, count, Integer::sum);
        }
        var result = new ElementStock(values, products, reserves);
        return result.fits(capacity) ? result : null;
    }
}
