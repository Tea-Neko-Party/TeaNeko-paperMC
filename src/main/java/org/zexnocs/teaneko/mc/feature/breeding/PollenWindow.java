package org.zexnocs.teaneko.mc.feature.breeding;

import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.HybridSnapshot;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.random.RandomGenerator;

/**
 * 按亲本成熟的时间边界结算空架，保留本段已经固定的检测期限。未搭架的田没有接粉时钟。
 *
 * @param state 检测后应保存的田块，可能已有一株自然子代
 * @param parents 当前参与传粉的成熟亲本
 * @param next 下一段截止时间或第二株成熟时间，没有待办时为最大值
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.1.0
 * @version MC-1.14.0
 */
record PollenWindow(CropFieldState state, List<CropParent> parents, long next) {
    /**
     * 在原架合并自然与借粉的截止。只投递检测意向，实际验权和抽取归玩家域。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    static final class Loan {
        final UUID source;
        volatile long due;
        private final Runnable request;
        final Consumer<Boolean> revoke;

        Loan(UUID source, long due, Runnable request, Consumer<Boolean> revoke) {
            this.source = source;
            this.due = due;
            this.request = request;
            this.revoke = revoke;
        }

        long next(long now) {
            if (now >= due) {
                request.run();
                return Long.MAX_VALUE;
            }
            return due;
        }
    }

    /**
     * 每次等待只在开始时计算绒长。检测时才选择亲本，新加入的一株可以被选中，却不能缩短当前等待。
     * 离田期间一次最多跨过八个成熟边界，首次成功后立即停止。所有分段共用外层结算的规则。
     */
    static PollenWindow calculate(CropFieldState plot, List<CropParent> neighbors, long now, CropBreeding breeding,
                                  HybridSnapshot snapshot, RandomGenerator random) {
        if (!plot.supported() || plot.plant() != null) {
            return new PollenWindow(plot, List.of(), Long.MAX_VALUE);
        }
        var ordered = neighbors.stream().sorted(Comparator.comparingLong(CropParent::matureAt)
                .thenComparingInt(CropParent::slot)).toList();
        long second = ordered.size() < 2 ? Long.MAX_VALUE : ordered.get(1).matureAt();
        if (second > now) {
            var reset = plot.pollenSince() < 0 ? plot : plot.cleared(now);
            return new PollenWindow(reset, List.of(), second);
        }
        long start = plot.pollenSince();
        long due = plot.pollenDue();
        // 邻田和空架可能来自不同次区块保存。不能让替补亲本参加它成熟以前的旧检测。
        if (start < 0 || due < second) {
            start = Math.max(plot.emptySince(), second);
            due = start + interval(ordered, start, breeding);
        }
        int count = 2;
        while (due <= now) {
            while (count < ordered.size() && ordered.get(count).matureAt() <= due) {
                count++;
            }
            var active = ordered.subList(0, count);
            long end = count < ordered.size() ? Math.min(now, ordered.get(count).matureAt() - 1) : now;
            long step = interval(active, due, breeding);
            long attempts = 1 + (end - due) / step;
            var success = breeding.detect(active, attempts, random, snapshot);
            if (success != null) {
                long at = due + (success.attempt() - 1) * step;
                var child = CropPlant.start(breeding.species(success.strain().species()), success.strain(),
                        at, success.pedigree());
                return new PollenWindow(plot.planted(child), List.copyOf(active), Long.MAX_VALUE);
            }
            start = due + (attempts - 1) * step;
            due = start + step;
        }
        var current = ordered.stream().takeWhile(parent -> parent.matureAt() <= now).toList();
        var next = new CropFieldState(true, plot.emptySince(), start, due, null);
        return new PollenWindow(next, current, due);
    }

    /** 仅取等待开始时已经成熟的最强加速，单位毫秒。 */
    static long interval(List<CropParent> ordered, long start, CropBreeding breeding) {
        int reduction = 0;
        for (var parent : ordered) {
            if (parent.matureAt() > start) {
                break;
            }
            var strain = parent.strain();
            var type = breeding.species(strain.species());
            var active = type.traits().effective(strain);
            int value = type.pollenSeconds().applyAsInt(active) + active.level("fluff");
            if (value < 0 || value >= 10) {
                throw new IllegalArgumentException("接粉缩时必须在零至九秒之间：" + strain.species());
            }
            reduction = Math.max(reduction, value);
        }
        return (10 - reduction) * 1000L;
    }
}
