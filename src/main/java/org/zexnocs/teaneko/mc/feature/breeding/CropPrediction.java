package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaPagedMenu;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropForecast;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.GRAY;
import static org.zexnocs.teaneko.mc.feature.breeding.CropJournal.*;
import static org.zexnocs.teaneko.mc.feature.breeding.CropText.percent;

/**
 * 在观察手册中选择子代，展示出苗后物种占比与该物种内的选育机会。翻页只使用本次预测结果。
 *
 * @param breeding 获取物种及形态声明
 * @param menus 保持同一观察会话的菜单服务
 * @param journal 与田间地图一致的图标和边框
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.1
 * @version MC-1.4.0
 */
record CropPrediction(CropBreeding breeding, FoliaMenuService menus, CropJournal journal) {
    /**
     * 右页一行能摆三袋种子。更多物种沿用通用分页菜单，避免截断低概率结果。
     *
     * @param buttons 当前手册的首页
     * @param forecasts 按所有合格配对加权合并的机会
     * @param home 返回原田间快照
     */
    void place(Map<Integer, FoliaMenuButton> buttons, Map<NamespacedKey, CropForecast> forecasts,
               FoliaMenuButton home) {
        var entries = forecasts.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.comparing(NamespacedKey::asString))).toList();
        if (entries.size() > 3) {
            buttons.put(24, journal.button(Icon.GENES, text("出苗预测 · " + entries.size() + " 种", HONEY),
                    text("点击下方手册选择物种。", CREAM)));
            buttons.put(33, journal.button(Icon.JOURNAL, text("全部子代", JADE),
                    text("点击查看各物种和遗传机会。", CREAM))
                    .withAction(click -> speciesPage(entries, home).show(click, 1)));
            return;
        }
        var lines = new ArrayList<Component>();
        int slot = entries.size() == 1 ? 33 : 32;
        for (var entry : entries) {
            var type = breeding.species(entry.getKey());
            lines.add(text(type.name() + "  " + percent(entry.getValue().chance()), JADE));
            buttons.put(slot, species(entry, home, null));
            slot += entries.size() == 2 ? 2 : 1;
        }
        lines.add(text("点击种子查看潜力、点数与特殊外观。", CREAM));
        buttons.put(24, journal.button(Icon.GENES, text("出苗后各族占比", HONEY), lines.toArray(Component[]::new)));
    }

    /** 从详情回到原来的目录页，保留同一个会话和亲本快照。 */
    private FoliaPagedMenu<Map.Entry<NamespacedKey, CropForecast>> speciesPage(
            List<Map.Entry<NamespacedKey, CropForecast>> entries, FoliaMenuButton home) {
        return new FoliaPagedMenu<>(menus, 5, text("预测物种", HONEY), entries, (entry, page) -> {
            var previous = journal.button(Icon.BACK, text("返回物种", JADE))
                    .withAction(click -> speciesPage(entries, home).show(click, page));
            return species(entry, home, previous);
        }, home);
    }

    /** 预测图标只代表物种，不暗示已确定子代的品系。 */
    private FoliaMenuButton species(Map.Entry<NamespacedKey, CropForecast> entry, FoliaMenuButton home,
                                    @Nullable FoliaMenuButton previous) {
        var type = breeding.species(entry.getKey());
        var odds = entry.getValue();
        return journal.seed(type, type.form().normalModel(),
                text(type.name() + " · " + percent(odds.chance()), HONEY),
                List.of(text("单次检测得到该物种 " + percent(odds.perCheck()), JADE),
                        text("点击查看起始潜力、突破和外观", CREAM)))
                .withAction(click -> menus.update(click.player(), click.sessionId(), details(entry, home, previous)));
    }

    /** 展开后每项都注明分母，避免把检测和出苗后的比例混淆。 */
    private Map<Integer, FoliaMenuButton> details(Map.Entry<NamespacedKey, CropForecast> entry,
                                                  FoliaMenuButton home, @Nullable FoliaMenuButton previous) {
        var buttons = journal.frame(false);
        var type = breeding.species(entry.getKey());
        var odds = entry.getValue();
        buttons.put(2, journal.button(Icon.POLLEN, text("每次检测", JADE),
                text("获得" + type.name() + " " + percent(odds.perCheck()), CREAM),
                text("获得该物种突破苗 " + percent(odds.perCheck() * odds.breakthrough()), JADE)));
        buttons.put(6, journal.button(Icon.PAW, text("已出该物种", HONEY),
                text("每株实际突破 " + percent(odds.breakthrough()), CREAM),
                text("越界后的难度系数 " + type.difficulty(), GRAY)));
        var levels = new ArrayList<Component>();
        odds.levels().forEach((level, weight) -> levels.add(text("潜力 " + level + " 级 · 上限 "
                + CropStrain.Cultivation.limit(level)
                + "  " + percent(weight), CREAM)));
        buttons.put(13, journal.seed(type, type.form().normalModel(),
                text(type.name() + " · " + type.tier() + " 阶 · 起始潜力", HONEY), levels));
        buttons.put(19, axis(Icon.HOURGLASS, "生长", odds.growth()));
        buttons.put(21, axis(Icon.BASKET, "产量", odds.yield()));
        buttons.put(23, axis(Icon.SHIELD, "抗性", odds.resistance()));
        buttons.put(25, journal.button(Icon.GENES, text("每株独立补正", HONEY),
                text("先按起始潜力限制双亲点数，再算基准。", CREAM),
                text("三项各抽一次，幅度为 −4 至 +4。", CREAM),
                text("升降概率尚未合并触底、封顶与突破变化。", GRAY)));
        buttons.put(31, journal.seed(type, type.form().curledModel(),
                text(type.form().curled() + " · " + type.exclusive().name(), HONEY), List.of(
                        text("该物种内 " + percent(odds.special()), JADE),
                        text("所有出苗中 " + percent(odds.chance() * odds.special()), CREAM),
                        text("已计入继承、首破、新增和脱落。", GRAY))));
        buttons.put(38, home);
        if (previous != null) {
            buttons.put(42, previous);
        }
        return buttons;
    }

    private FoliaMenuButton axis(Icon icon, String name, CropForecast.Axis odds) {
        String center = odds.low() == odds.high() ? String.valueOf(odds.low()) : odds.low() + "～" + odds.high();
        return journal.button(icon, text(name + " · 基准 " + center, HONEY),
                text("上调 " + percent(odds.up()) + "  最常见 +1 " + percent(odds.plusOne()), JADE),
                text("下调 " + percent(odds.down()) + "  最常见 −1 " + percent(odds.minusOne()), CORAL),
                text("不变 " + percent(1 - odds.up() - odds.down()), GRAY));
    }
}
