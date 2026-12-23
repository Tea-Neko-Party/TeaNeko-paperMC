package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaPagedMenu;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropForecast;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.GRAY;
import static org.zexnocs.teaneko.mc.feature.breeding.CropJournal.*;

/**
 * 在观察手册中选择子代，展示物种与四个位点的联合概率和条件概率。翻页只使用本次预测结果。
 *
 * @param breeding 获取物种及形态声明
 * @param menus 保持同一观察会话的菜单服务
 * @param journal 与田间地图一致的图标和边框
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.1
 * @version MC-1.3.2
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
        lines.add(text("点击下方种子，查看四个位点。", CREAM));
        buttons.put(24, journal.button(Icon.GENES, text("出苗预测", HONEY), lines.toArray(Component[]::new)));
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
        return journal.seed(type, type.form().normalModel(), 1,
                text(type.name() + " · " + percent(odds.chance()), HONEY),
                List.of(text("每次出苗得到" + type.form().curled() + " · " + percent(odds.form().recessive()), JADE),
                        text("点击查看遗传机会", CREAM)))
                .withAction(click -> menus.update(click.player(), click.sessionId(), details(entry, home, previous)));
    }

    /** 联合概率直接展示，只有已知物种一列才除以该物种的总概率。 */
    private Map<Integer, FoliaMenuButton> details(Map.Entry<NamespacedKey, CropForecast> entry,
                                                  FoliaMenuButton home, @Nullable FoliaMenuButton previous) {
        var buttons = journal.frame(false);
        var type = breeding.species(entry.getKey());
        var odds = entry.getValue();
        double chance = odds.chance();
        buttons.put(2, journal.button(Icon.GENES, text("每次出苗", JADE),
                text("左列包含抽中该物种的机会。", CREAM)));
        buttons.put(6, journal.button(Icon.PAW, text("已出该物种", HONEY),
                text("右列只比较同种子代。", CREAM)));
        buttons.put(13, journal.seed(type, type.form().normalModel(), 1,
                text(type.name() + " · " + percent(chance), HONEY),
                List.of(text("下方依次是生长、产量、抗性和形态。", CREAM))));
        buttons.put(19, locus(Icon.HOURGLASS, "生长", "匀速", "后期加速", odds.growth(), chance));
        buttons.put(21, locus(Icon.BASKET, "产量", "独立增产", "累计增产", odds.yield(), chance));
        buttons.put(23, locus(Icon.SHIELD, "抗性", "常规波动", "低波动", odds.resistance(), chance));
        buttons.put(25, locus(Icon.SPROUT, "形态", type.form().normal(), type.form().curled(), odds.form(), chance));
        String trait = type.traits().get(type.form().trait()).name();
        double target = odds.curledAtLeast(8);
        buttons.put(31, journal.seed(type, type.form().curledModel(), 1,
                text(type.form().curled() + "且有效" + trait + " ≥ 8", HONEY), List.of(
                        text("每次出苗  " + percent(target), JADE),
                        text("已出该物种  " + percent(target / chance), HONEY),
                        text("计入取整、低波动和升降。", GRAY),
                        text("按将来只有两株配对估算。", GRAY))));
        buttons.put(38, previous == null ? home : previous);
        if (previous != null) {
            buttons.put(40, home);
        }
        return buttons;
    }

    /** @return 同一位点中显性不携带、显性携带与隐性表现的两列机会 */
    private FoliaMenuButton locus(Icon icon, String name, String normal, String special,
                                  CropForecast.Distribution odds, double chance) {
        return journal.button(icon, text(name + " · " + normal + " / " + special, HONEY),
                text("每次出苗  /  已出该物种", GRAY),
                text(normal + "不携带  " + percent(odds.dominant()) + "  /  " + percent(odds.dominant() / chance), JADE),
                text(normal + "携带  " + percent(odds.carrier()) + "  /  " + percent(odds.carrier() / chance), HONEY),
                text(special + "  " + percent(odds.recessive()) + "  /  " + percent(odds.recessive() / chance), CREAM));
    }

    private static String percent(double probability) {
        return String.format(Locale.ROOT, "%.2f%%", probability * 100);
    }
}
