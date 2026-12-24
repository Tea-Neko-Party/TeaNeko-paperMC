package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.feature.breeding.CropJournal.Icon;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain.Cultivation;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropForecast;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static java.util.Map.of;
import static net.kyori.adventure.text.Component.text;
import static org.zexnocs.teaneko.mc.feature.breeding.CropText.direction;
import static org.zexnocs.teaneko.mc.feature.breeding.CropText.percent;

/**
 * 一次接粉检测的面板快照。候选共用真实配对权重，排序与精度只影响显示。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.3.1
 * @version MC-1.7.0
 */
final class CropPrediction {
    private final CropJournal journal;
    private final CropLabels labels;
    private final List<Candidate> candidates;
    private final List<CropParent> parents;
    private final int highestParent;

    CropPrediction(CropBreeding breeding, CropJournal journal, List<CropParent> parents) {
        this.journal = journal;
        this.labels = journal.labels();
        this.parents = List.copyOf(parents);
        highestParent = parents.stream().mapToInt(parent -> parent.strain().potential()).max().orElseThrow();
        var forecast = breeding.forecast(parents);
        candidates = breeding.seedKeys().stream().filter(forecast::containsKey)
                .map(key -> new Candidate(breeding.species(key), forecast.get(key))).toList();
    }

    /** 中心以一次检测为分母，物种格和潜力格再分别说明条件概率。 */
    String place(Map<Integer, FoliaMenuButton> buttons, CropFieldState plot, long now, String rack) {
        double total = candidates.stream().mapToDouble(entry -> entry.odds().perCheck()).sum();
        var lines = new ArrayList<Component>();
        lines.add(journal.line("pollen.timing", of("current", parents.size(),
                "interval", Math.ceilDiv(plot.pollenDue() - plot.pollenSince(), 1000L))));
        if (parents.size() == 2) {
            int low = Math.min(parents.getFirst().strain().potential(), parents.getLast().strain().potential());
            lines.add(journal.line("pollen.parents", of("low", low, "high", highestParent)));
        }
        for (var entry : candidates) {
            lines.add(journal.line("pollen.result", of("species", entry.species().name(),
                    "odds", labels.odds(entry.odds().perCheck()))));
        }
        columns(buttons);
        lines.add(text(labels.field("pollen.none", of("odds", labels.odds(Math.max(0, 1 - total)))), labels.story));
        var center = labels.field("pollen.next", of("rack", rack,
                "seconds", Math.max(0, Math.ceilDiv(plot.pollenDue() - now, 1000L))));
        buttons.put(10, journal.button(Icon.FIELD_POLLEN, journal.focus(center), lines.toArray(Component[]::new)));
        buttons.put(22, axis(Icon.HOURGLASS, "growth", CropForecast::growth));
        buttons.put(23, axis(Icon.BASKET, "yield", CropForecast::yield));
        buttons.put(24, axis(Icon.SHIELD, "resistance", CropForecast::resistance));
        return labels.field("title.pollinating", of("rack", rack, "chance", percent(total)));
    }

    /** 每个候选的种袋与潜力占同一列。扩展超过三种时，按注册顺序追加到各列的说明中。 */
    private void columns(Map<Integer, FoliaMenuButton> buttons) {
        for (int column = 0; column < Math.min(3, candidates.size()); column++) {
            int slot = switch (candidates.size()) {
                case 1 -> 14;
                case 2 -> 13 + column * 2;
                default -> 13 + column;
            };
            var type = candidates.get(column).species();
            var details = new ArrayList<Component>();
            var levels = new ArrayList<Component>();
            for (int index = column; index < candidates.size(); index += 3) {
                var entry = candidates.get(index);
                details.addAll(candidate(entry));
                if (entry.odds().levels().size() > 1) {
                    levels.addAll(potential(entry));
                }
            }
            var name = details.removeFirst();
            buttons.put(slot, journal.seed(type, type.form().normalModel(), name, details));
            if (!levels.isEmpty()) {
                var title = levels.removeFirst();
                buttons.put(slot - 9, journal.button(Icon.GENES, title, levels.toArray(Component[]::new)));
            }
        }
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
        } else if (parents.stream().noneMatch(parent -> parent.strain().species().equals(type.initial().species()))) {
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

    /** 单档时只比较本项真实基准和两个未舍入的方向概率。跨级时三项复用潜力格的档次顺序。 */
    private FoliaMenuButton axis(Icon icon, String id, Function<CropForecast, CropForecast.Axis> select) {
        String stat = labels.field("stat." + id);
        var lines = new ArrayList<Component>();
        var title = labels.field("inherit.grouped", of("stat", stat));
        boolean multiple = candidates.stream().anyMatch(candidate -> candidate.odds().levels().size() > 1);
        if (multiple) {
            for (var entry : candidates) {
                var axis = select.apply(entry.odds());
                String species = entry.species().name();
                var baselines = points(entry.common(), axis);
                if (candidates.size() == 1) {
                    title = labels.field("inherit.main", of("species", species, "stat", stat));
                    lines.add(text(baselines, labels.body));
                    lines.add(text(labels.field("inherit.all"), labels.story));
                } else {
                    lines.add(journal.line("inherit.multiple", of("species", species, "baseline", baselines)));
                }
                lines.add(rates(axis.up(), axis.down()));
            }
        } else {
            var groups = new LinkedHashMap<Group, List<String>>();
            for (var entry : candidates) {
                var axis = select.apply(entry.odds());
                var group = new Group(axis.baselines().get(entry.low()), axis.up(), axis.down());
                groups.computeIfAbsent(group, ignored -> new ArrayList<>()).add(entry.species().name());
            }
            for (var entry : groups.entrySet()) {
                var group = entry.getKey();
                var names = entry.getValue();
                String value = span(group.baseline());
                if (groups.size() == 1) {
                    title = labels.field("inherit.name", of("stat", stat, "value", value));
                    String hint = names.size() == 1 ? labels.field("inherit.only", of("species", names.getFirst()))
                            : labels.field("inherit.shared", of("count", names.size()));
                    lines.add(text(hint, labels.story));
                } else {
                    String joined = names.stream().reduce((a, b) -> labels.field("inherit.names",
                            of("first", a, "second", b))).orElseThrow();
                    lines.add(journal.line("inherit.group", of("species", joined, "value", value)));
                }
                lines.add(rates(group.up(), group.down()));
            }
        }
        return journal.button(icon, text(title, labels.name), lines.toArray(Component[]::new));
    }

    private Component rates(double up, double down) {
        return journal.line("inherit.rates", of("up", direction(up), "even", direction(1 - up - down),
                "down", direction(down)));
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
     * 不比较恰好增减一点的细分，因为同组只展示基准和全部上调、下调的合计。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private record Group(CropForecast.Baseline baseline, double up, double down) {
    }
}
