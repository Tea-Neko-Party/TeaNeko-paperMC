package org.zexnocs.teaneko.mc.feature.breeding;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * 传代预览与提交复核共用的实物报价。只有封单调用 resolve 产生一次确定的出生后像。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
final class ElementPairing {
    private ElementPairing() {
    }

    /**
     * 原田的实点快照，含完整植株修订和载入代次。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    record Parent(FoliaBlockPosition soil, FoliaBlockInstance field, UUID owner, ElementPlant plant, long epoch) {
        int limit() {
            return plant.stock().occupied().intValue() / 2;
        }

        boolean adjacent(FoliaBlockPosition rack) {
            return soil.worldId().equals(rack.worldId()) && soil.y() == rack.y()
                    && Math.max(Math.abs((long) soil.x() - rack.x()), Math.abs((long) soil.z() - rack.z())) == 1;
        }
    }

    /**
     * 两边分别明交的原项，升级目标、习性均须主动选择。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    record Choice(EmptyRack rack, Parent main, Parent mate, Map<String, Integer> mainOut,
                  Map<String, Integer> mateOut, @Nullable String upgrade, @Nullable ElementDirection direction) {
        Choice {
            mainOut = Map.copyOf(mainOut);
            mateOut = Map.copyOf(mateOut);
        }

        /** 满足两亲各交一种，不得把同一亲的两项凑作双亲定向或升级。 */
        boolean paid(String first, String second, int min) {
            return mainOut.getOrDefault(first, 0) >= min && mateOut.getOrDefault(second, 0) >= min
                    || mateOut.getOrDefault(first, 0) >= min && mainOut.getOrDefault(second, 0) >= min;
        }

        int base() {
            int a = main.plant().origin().capacity();
            int b = mate.plant().origin().capacity();
            return (2 * Math.min(a, b) + Math.max(a, b)) / 15 * 5;
        }
    }

    /**
     * 交前定价、两份独立结余和合成后的子粒实存。概率在零至一之间。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    record Quote(Choice choice, int base, int cost, int tier, ElementStock mainLeft, ElementStock mateLeft,
                 ElementStock child, double chance) {
    }

    /**
     * 本号实际出生的后代，供成交单和携带物共用。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    record Result(ElementPlant child) {
    }

    /** @return 实物、种阶、习性或容量任一不符时无报价 */
    static @Nullable Quote quote(Choice choice) {
        var a = choice.main();
        var b = choice.mate();
        var main = a.plant().origin();
        var mate = b.plant().origin();
        if (!a.owner().equals(b.owner()) || !a.adjacent(choice.rack().soil()) || !b.adjacent(choice.rack().soil())
                || a.soil().equals(b.soil()) || a.field().instanceId().equals(b.field().instanceId())
                || main.plantId().equals(mate.plantId()) || !a.plant().mature() || !b.plant().mature()) {
            return null;
        }
        int base = choice.base();
        int level = Math.min(main.tier(), mate.tier());
        var incoming = new HashMap<String, Integer>();
        for (var parent : java.util.List.of(a, b)) {
            var out = parent == a ? choice.mainOut() : choice.mateOut();
            int remaining = parent.limit();
            if (out.isEmpty()) {
                return null;
            }
            for (var entry : out.entrySet()) {
                int n = entry.getValue();
                if (n <= 0 || n > remaining
                        || parent.plant().stock().available(entry.getKey()).compareTo(BigDecimal.valueOf(n)) < 0) {
                    return null;
                }
                remaining -= n;
                incoming.merge(entry.getKey(), n, Integer::sum);
            }
        }
        if (incoming.values().stream().mapToInt(Integer::intValue).sum() > base) {
            return null;
        }
        if (choice.upgrade() != null) {
            var recipe = ElementStock.RECIPES.stream().filter(r -> r.item().equals(choice.upgrade())).findFirst()
                    .orElse(null);
            if (recipe == null || recipe.tier() != level + 1 || base < 60 + 20 * level
                    || !choice.paid(recipe.first(), recipe.second(), 8)) {
                return null;
            }
            boolean forward = choice.mainOut().getOrDefault(recipe.first(), 0) >= 8
                    && choice.mateOut().getOrDefault(recipe.second(), 0) >= 8;
            int pairs = Math.min(choice.mainOut().get(forward ? recipe.first() : recipe.second()),
                    choice.mateOut().get(forward ? recipe.second() : recipe.first()));
            incoming.merge(recipe.first(), -pairs, Integer::sum);
            incoming.merge(recipe.second(), -pairs, Integer::sum);
            incoming.values().removeIf(n -> n == 0);
            incoming.merge(recipe.item(), pairs, Integer::sum);
            level++;
        }
        for (var id : incoming.keySet()) {
            if (ElementStock.tier(id) > level) {
                return null;
            }
        }
        var direction = choice.direction();
        boolean range = base >= 85 && base <= 95;
        boolean directed = false;
        if (direction != null) {
            boolean inherited = direction.equals(main.direction()) || direction.equals(mate.direction());
            boolean repeated = sameWay(main.direction(), direction) || sameWay(mate.direction(), direction);
            directed = range && choice.paid(direction.from(), direction.to(), 1)
                    && direction.full() == repeated;
            if (!directed && !inherited) {
                return null;
            }
        }
        var child = ElementStock.received(incoming);
        if (!child.fits(directed ? base + 5 : base)) {
            return null;
        }
        var first = a.plant().stock();
        var second = b.plant().stock();
        double fill = Math.min(first.occupied().doubleValue() / main.capacity(),
                second.occupied().doubleValue() / mate.capacity());
        double factor = (base - 100) / 100.0;
        double chance = range ? directed ? 1 : 0 : base == 200 ? 0 : fill * fill * (base <= 80
                ? 0.80 - 0.01 * (base - 60) : 0.40 / (1 + 3 * factor * factor));
        return new Quote(choice, base, base < 80 ? 1 : base < 100 ? 2 : 3, level, first.spend(choice.mainOut()),
                second.spend(choice.mateOut()), child, chance);
    }

    static boolean sameWay(@Nullable ElementDirection previous, ElementDirection chosen) {
        return previous != null && previous.from().equals(chosen.from()) && previous.to().equals(chosen.to());
    }

    /** 仅在实际封单时确定一次容量。定向和封顶不消耗随机数。 */
    static Result resolve(Quote quote, UUID childId, RandomGenerator random) {
        var choice = quote.choice();
        boolean expand = quote.chance() == 1 || quote.chance() > 0 && random.nextDouble() < quote.chance();
        return new Result(ElementPlant.child(childId, choice.main().plant().origin(), choice.mate().plant().origin(),
                quote.tier(), quote.base() + (expand ? 5 : 0), quote.child(), choice.direction()));
    }
}
