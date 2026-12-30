package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import org.bukkit.event.inventory.ClickType;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.feature.breeding.CropJournal.Icon;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain.Cultivation;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropForecast;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static java.util.Map.of;
import static net.kyori.adventure.text.Component.text;
import static org.zexnocs.teaneko.mc.feature.breeding.CropText.direction;
import static org.zexnocs.teaneko.mc.feature.breeding.CropText.percent;

/**
 * 一次接粉检测的面板快照。候选共用真实配对权重，排序与精度只影响显示。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.3.1
 * @version MC-1.13.0
 */
final class CropPrediction {
    private static final int COLUMNS = 3;
    private final CropJournal journal;
    private final CropLabels labels;
    private final Selection selection;
    private final int highestParent;

    CropPrediction(CropBreeding breeding, CropJournal journal, List<CropParent> parents, Selection selection) {
        this.journal = journal;
        this.labels = journal.labels();
        this.selection = selection;
        highestParent = parents.stream().mapToInt(parent -> parent.strain().potential()).max().orElseThrow();
        selection.update(breeding, parents);
    }

    /** 中心只概括整架的检测，具体结果分别在种袋、上方潜力和当前选中的三项基准中展示。 */
    String place(Map<Integer, FoliaMenuButton> buttons, CropFieldState plot, long now, String rack) {
        var parents = selection.parents;
        var candidates = selection.candidates;
        var lines = new ArrayList<Component>();
        lines.add(journal.line("pollen.timing", of("current", parents.size(),
                "interval", Math.ceilDiv(plot.pollenDue() - plot.pollenSince(), 1000L))));
        if (parents.size() == 2) {
            int low = Math.min(parents.getFirst().strain().potential(), parents.getLast().strain().potential());
            lines.add(journal.line("pollen.parents", of("low", low, "high", highestParent)));
        }
        lines.add(journal.line("pollen.overview", of("count", candidates.size(), "odds", labels.odds(selection.total))));
        if (candidates.size() > COLUMNS) {
            lines.add(journal.line("pollen.browse"));
        }
        lines.add(text(labels.field("pollen.none", of("odds", labels.odds(Math.max(0, 1 - selection.total)))),
                labels.story));
        var center = labels.field("pollen.next", of("rack", rack,
                "seconds", Math.max(0, Math.ceilDiv(plot.pollenDue() - now, 1000L))));
        buttons.put(10, journal.button(Icon.FIELD_POLLEN, journal.focus(center), lines.toArray(Component[]::new)));
        if (!candidates.isEmpty()) {
            columns(buttons);
            var active = candidates.get(selection.index);
            buttons.put(22, axis(Icon.HOURGLASS, "growth", active, active.odds().growth()));
            buttons.put(23, axis(Icon.BASKET, "yield", active, active.odds().yield()));
            buttons.put(24, axis(Icon.SHIELD, "resistance", active, active.odds().resistance()));
        }
        return labels.field("title.pollinating", of("rack", rack, "chance", percent(selection.total)));
    }

    /** 一列只对应一个候选。翻页选中该页首项，最后一页不足三列时仍按原有单列、双列布局居中。 */
    private void columns(Map<Integer, FoliaMenuButton> buttons) {
        var candidates = selection.candidates;
        int page = selection.index / COLUMNS;
        int pages = Math.ceilDiv(candidates.size(), COLUMNS);
        if (pages > 1) {
            var title = labels.field("candidate.page", of("page", page + 1, "pages", pages));
            buttons.put(8, journal.button(Icon.FAMILY, text(title, labels.action),
                    journal.line("candidate.turn")).withPlayerAction((click, player) -> {
                if (click.click() == ClickType.LEFT) {
                    selection.choose(candidates, (page + 1) % pages * COLUMNS);
                } else if (click.click() == ClickType.RIGHT) {
                    selection.choose(candidates, Math.floorMod(page - 1, pages) * COLUMNS);
                }
            }));
        }
        int start = page * COLUMNS;
        int count = Math.min(COLUMNS, candidates.size() - start);
        for (int column = 0; column < count; column++) {
            int slot = switch (count) {
                case 1 -> 14;
                case 2 -> 13 + column * 2;
                default -> 13 + column;
            };
            int index = start + column;
            var entry = candidates.get(index);
            var type = entry.species();
            var details = candidate(entry);
            var name = details.removeFirst();
            boolean selected = selection.index == index;
            var mutable = entry.odds().mutable();
            if (selected && mutable != null) {
                mutableDetails(details, mutable);
            }
            if (candidates.size() > 1) {
                details.add(text(labels.field(selected ? "candidate.selected" : "candidate.select"), labels.action));
            }
            var bag = journal.crop(type, type.form().normalModel(), name, details);
            if (!selected) {
                bag = bag.withPlayerAction((click, player) -> {
                    if (click.click() == ClickType.LEFT) {
                        selection.choose(candidates, index);
                    }
                });
            }
            buttons.put(slot, bag);
            if (entry.odds().levels().size() > 1) {
                var levels = potential(entry);
                var title = levels.removeFirst();
                buttons.put(slot - 9, journal.button(Icon.GENES, title, levels.toArray(Component[]::new)));
            }
        }
    }

    /** 混合等级只列合并后的突变部分。先用原值判断是否封顶，舍入会掩盖增益时保留完整精度。 */
    private void mutableDetails(List<Component> lines, CropForecast.Mutable mutable) {
        if (mutable.level() > 0) {
            lines.add(journal.line("mutable.limit", of("level", labels.field("mutable.level." + mutable.level()),
                    "limit", NekoTraits.mutableLimit(mutable.limit()))));
        }
        if (mutable.ordinary() == mutable.actual()) {
            lines.add(journal.line("mutable.capped"));
            return;
        }
        String before = CropText.decimal(mutable.ordinary() * 100, 6);
        String after = CropText.decimal(mutable.actual() * 100, 6);
        if (before.equals("0") || before.equals(after)) {
            before = BigDecimal.valueOf(mutable.ordinary()).movePointRight(2).stripTrailingZeros().toString();
            after = BigDecimal.valueOf(mutable.actual()).movePointRight(2).stripTrailingZeros().toString();
        }
        lines.add(journal.line("mutable.actual", of("before", before, "after", after)));
    }

    /** 只有确实不能突破时才解释原因，不把小概率四舍五入成无机会。 */
    private List<Component> candidate(Candidate entry) {
        var type = entry.species();
        var odds = entry.odds();
        var lines = new ArrayList<Component>();
        lines.add(text(labels.field("candidate.name", of("species", type.name(),
                "odds", labels.odds(odds.perCheck()))), labels.name));
        lines.add(journal.line("candidate.share", of("odds", labels.odds(odds.chance()))));
        if (entry.low() == entry.high()) {
            lines.add(text(labels.messages.format("seed.teaneko.potential",
                    of("potential", entry.low(), "cap", Cultivation.limit(entry.low()))), labels.body));
        } else {
            lines.add(journal.line("candidate.range", of("low", entry.low(), "high", entry.high())));
        }
        if (odds.breakthrough() > 0) {
            lines.add(journal.line("candidate.break", of("species", type.name(),
                    "odds", labels.odds(odds.breakthrough()))));
        } else if (selection.parents.stream().noneMatch(parent ->
                parent.strain().species().equals(type.initial().species()))) {
            lines.add(journal.line("candidate.new"));
        } else if (entry.high() < highestParent) {
            lines.add(journal.line("candidate.below"));
        } else {
            lines.add(journal.line(entry.high() == Cultivation.MAX ? "candidate.cap" : "candidate.within"));
        }
        if (!type.traits().plants().isEmpty()) {
            lines.add(journal.line("candidate.form", of("species", type.name(), "form", type.form().curled(),
                    "odds", labels.odds(odds.special()))));
        }
        return lines;
    }

    /** 只把相邻的两档写成区间，未列入常见档的最高级仍包含在其余合计中。 */
    private List<Component> potential(Candidate entry) {
        var levels = entry.odds().levels();
        var main = entry.common();
        String name = entry.species().name();
        var title = labels.field("potential.name", of("species", name));
        boolean pair = main.size() >= 2 && levels.size() > 2 && Math.abs(main.get(0) - main.get(1)) == 1;
        if (pair) {
            int a = main.get(0);
            int b = main.get(1);
            title = labels.field("potential.pair", of("species", name, "low", Math.min(a, b),
                    "high", Math.max(a, b), "chance", percent(levels.get(a) + levels.get(b))));
        }
        var lines = new ArrayList<Component>();
        lines.add(text(title, labels.name));
        for (int level : main) {
            lines.add(journal.line("potential.main", of("potential", level,
                    "odds", labels.odds(levels.get(level)), "cap", Cultivation.limit(level))));
        }
        if (!pair || main.size() == 3) {
            double rest = levels.entrySet().stream().filter(e -> !main.contains(e.getKey()))
                    .mapToDouble(Map.Entry::getValue).sum();
            if (rest > 0) {
                lines.add(journal.line("potential.rest", of("odds", labels.odds(rest))));
            }
        }
        if (!main.contains(entry.high())) {
            lines.add(text(labels.field("potential.best", of("potential", entry.high(),
                    "odds", labels.odds(levels.get(entry.high())))), labels.story));
        }
        return lines;
    }

    /** 仅用当前种袋的基准和方向概率。跨级时三项复用该种潜力格的档次顺序。 */
    private FoliaMenuButton axis(Icon icon, String id, Candidate entry, CropForecast.Axis axis) {
        String stat = labels.field("stat." + id);
        String species = entry.species().name();
        var rates = journal.line("inherit.rates", of("up", direction(axis.up()),
                "even", direction(1 - axis.up() - axis.down()), "down", direction(axis.down())));
        if (entry.low() == entry.high()) {
            String value = span(axis.baselines().get(entry.low()));
            String title = labels.field("inherit.name", of("stat", stat, "value", value));
            String hint = labels.field("inherit.only", of("species", species));
            return journal.button(icon, text(title, labels.name), text(hint, labels.story), rates);
        }
        String title = labels.field("inherit.main", of("species", species, "stat", stat));
        return journal.button(icon, text(title, labels.name), text(points(entry.common(), axis), labels.body),
                text(labels.field("inherit.all"), labels.story), rates);
    }

    /** 同一级有多对亲本时保留区间，不能把不同潜力的上下界当作该级基准。 */
    private String points(List<Integer> main, CropForecast.Axis axis) {
        int first = main.getFirst();
        String value = span(axis.baselines().get(first));
        if (main.size() == 1) {
            return labels.field("inherit.single", of("level", first, "value", value));
        }
        int second = main.get(1);
        String other = span(axis.baselines().get(second));
        if (main.size() == 2) {
            return labels.field("inherit.pair", of("first", first, "firstValue", value,
                    "second", second, "secondValue", other));
        }
        int third = main.get(2);
        return labels.field("inherit.trio", of("first", first, "firstValue", value,
                "second", second, "secondValue", other, "third", third, "thirdValue", span(axis.baselines().get(third))));
    }

    private String span(CropForecast.Baseline points) {
        return points.low() == points.high() ? String.valueOf(points.low())
                : labels.field("inherit.span", of("low", points.low(), "high", points.high()));
    }

    /**
     * 一个物种的完整分布和按条件概率排序的常见起始等级，累计达九成五或三档即止。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private record Candidate(CropSpecies species, CropForecast odds, List<Integer> common, int low, int high) {
        Candidate(CropSpecies species, CropForecast odds) {
            this(species, odds, commonLevels(odds.levels()), odds.levels().keySet().stream().min(Integer::compareTo)
                    .orElseThrow(), odds.levels().keySet().stream().max(Integer::compareTo).orElseThrow());
        }

        private static List<Integer> commonLevels(Map<Integer, Double> levels) {
            var ordered = levels.entrySet().stream().sorted(Map.Entry.<Integer, Double>comparingByValue(
                    Comparator.reverseOrder()).thenComparing(Map.Entry.comparingByKey())).limit(3).toList();
            var common = new ArrayList<Integer>(3);
            double cumulative = 0;
            for (var entry : ordered) {
                common.add(entry.getKey());
                cumulative += entry.getValue();
                if (cumulative >= 0.95) {
                    break;
                }
            }
            return List.copyOf(common);
        }
    }

    /**
     * 每个观察窗口的独立选择。仅在查看者实体域使用，翻页和秒级刷新共享整架预测，不抽取子代。
     * 亲本变化后按物种身份找回选择，原候选不再可用时回到首项。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.8.0
     * @version MC-1.9.0
     */
    static final class Selection {
        private final Runnable refresh;
        private List<CropParent> parents = List.of();
        private List<Candidate> candidates = List.of();
        private long generation;
        private double total;
        private int index;

        Selection(Runnable refresh) {
            this.refresh = refresh;
        }

        /** 多目标规则按未舍入的每检概率降序排列，同率保留登记顺序。排序后再定位原选中的物种。 */
        private void update(CropBreeding breeding, List<CropParent> mature) {
            var snapshot = breeding.snapshot();
            if (generation == snapshot.generation() && parents.equals(mature)) {
                return;
            }
            var previous = candidates.isEmpty() ? null : candidates.get(index).species().initial().species();
            var forecast = breeding.forecast(mature, snapshot);
            var keys = breeding.seedKeys().stream().filter(forecast::containsKey);
            if (snapshot.config().rules().diversity()) {
                keys = keys.sorted(Comparator.comparingDouble(key -> -forecast.get(key).perCheck()));
            }
            var ordered = keys.toList();
            var next = ordered.stream().map(key -> new Candidate(breeding.species(key), forecast.get(key))).toList();
            parents = List.copyOf(mature);
            generation = snapshot.generation();
            candidates = next;
            total = candidates.stream().mapToDouble(candidate -> candidate.odds().perCheck()).sum();
            index = previous == null ? 0 : Math.max(0, ordered.indexOf(previous));
        }

        private void choose(List<Candidate> expected, int target) {
            if (expected != candidates) {
                return;
            }
            index = target;
            refresh.run();
        }

        /** 订阅与首屏之间的发布也会失效，旧会话由菜单层解除。 */
        AutoCloseable watch(CropBreeding breeding, Runnable signal) {
            var handle = breeding.watchRules(signal);
            try {
                if (generation != 0 && generation != breeding.snapshot().generation()) {
                    signal.run();
                }
                return handle;
            } catch (RuntimeException failure) {
                try {
                    handle.close();
                } catch (Exception closeFailure) {
                    failure.addSuppressed(closeFailure);
                }
                throw failure;
            }
        }

        /** 架子拆除、已经出苗或供粉不足时，下一次预测从新一轮首项开始。 */
        void clear() {
            generation = 0;
            parents = List.of();
            candidates = List.of();
            index = 0;
            total = 0;
        }
    }
}
