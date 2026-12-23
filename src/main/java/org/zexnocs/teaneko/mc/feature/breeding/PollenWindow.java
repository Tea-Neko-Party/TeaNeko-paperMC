package org.zexnocs.teaneko.mc.feature.breeding;

import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 空育种田的一次计时计算。恢复时按成熟先后重放时间边界，截止之后才开花的植株不参与过去的配对。
 *
 * @param start 两株持续合格的起点，负一表示尚未开始
 * @param due 按现有成熟亲本计算的出苗时间，未开始时为最大值
 * @param parents 本轮有效亲本
 * @param next 下一次会改变计算结果的成熟或出苗时间，没有待办时为最大值
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.2.0
 */
record PollenWindow(long start, long due, List<CropParent> parents, long next) {
    /**
     * 未满两株时重置时钟。有两株以上时保留既有起点，新增绒长不能把出苗时间追溯到它开花之前。
     *
     * @param plot 正在等待花粉的空田
     * @param neighbors 同高度八格内的植株，包括尚未成熟的植株
     * @param now 当前毫秒时间戳
     * @param breeding 物种声明与规则
     * @return 可供唤醒、检查和实际出苗共同使用的时间窗
     */
    static PollenWindow calculate(CropFieldState plot, List<CropParent> neighbors, long now, CropBreeding breeding) {
        var ordered = neighbors.stream().sorted(Comparator.comparingLong(CropParent::matureAt)).toList();
        if (ordered.size() < 2 || ordered.get(1).matureAt() > now) {
            long next = ordered.size() < 2 ? Long.MAX_VALUE : ordered.get(1).matureAt();
            return new PollenWindow(-1, Long.MAX_VALUE, List.of(), next);
        }
        long start = plot.pollenSince() < 0
                ? Math.max(plot.emptySince(), ordered.get(1).matureAt()) : plot.pollenSince();
        long due = Long.MAX_VALUE;
        long next = Long.MAX_VALUE;
        var parents = new ArrayList<CropParent>();
        for (var parent : ordered) {
            if (parent.matureAt() > now || parent.matureAt() > due) {
                next = parent.matureAt();
                break;
            }
            parents.add(parent);
            if (parents.size() >= 2) {
                // 抱绒的效果随目标田亲本数变化，加入第三株时已有花的贡献也要重算。
                int bonus = 0;
                for (var current : parents) {
                    var strain = current.strain();
                    var type = breeding.species(strain.species());
                    int reduction = type.pollenSeconds().applyAsInt(type.express(strain, parents.size()));
                    if (reduction < 0 || reduction >= 60) {
                        throw new IllegalArgumentException("花粉缩减秒数必须在零至五十九之间：" + strain.species());
                    }
                    bonus = Math.max(bonus, reduction);
                }
                due = Math.max(parent.matureAt(), start + (60L - bonus) * 1000);
            }
        }
        return new PollenWindow(start, due, List.copyOf(parents), Math.min(next, due));
    }
}
