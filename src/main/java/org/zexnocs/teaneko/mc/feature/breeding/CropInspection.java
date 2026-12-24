package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.DARK_GREEN;
import static net.kyori.adventure.text.format.NamedTextColor.GRAY;
import static org.zexnocs.teaneko.mc.feature.breeding.CropJournal.*;

/**
 * 只用本次检查的不可变快照在玩家实体域绘制田间九宫格。北朝上，修改动作另行核对实例与植株。
 *
 * @param breeding 物种和遗传规则
 * @param items 当前物品注册表
 * @param menus 管理当前观察会话的菜单服务
 * @param journal 本次查看使用的图标与边框
 * @param plot 育种田状态
 * @param neighbors 周围已种植的作物
 * @param now 查看时间
 * @param modify 重新核对目标后清苗或恢复普通耕地的实体动作
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.4.0
 */
record CropInspection(CropBreeding breeding, IFoliaItemRegistry items, FoliaMenuService menus, CropJournal journal,
                      CropFieldState plot, Map<Integer, CropPlant> neighbors, long now, Consumer<Player> modify) {
    private static final List<String> DIRECTIONS = List.of("西北", "北", "东北", "西", "中心", "东", "西南", "南", "东南");

    /** 左页始终北朝上，右页根据田块状态展示接粉、收成或杂交架提示。 */
    FoliaMenu layout() {
        var buttons = journal.frame(true);
        var mature = new ArrayList<CropParent>();
        neighbors.forEach((slot, neighbor) -> {
            if (neighbor.matureAt() <= now) {
                mature.add(new CropParent(slot, neighbor.strain(), neighbor.matureAt()));
            }
        });
        map(buttons, mature.size());
        var plant = plot.plant();
        String state;
        if (plant != null) {
            var type = breeding.species(plant.strain().species());
            String progress = plant.matureAt() <= now ? "已成熟" : plant.stage(now) + "/" + (CropPlant.STAGES - 1);
            state = plant.weed(now) > 0 ? plant.weedName() : type.name() + " · " + progress;
            if (plot.supported()) {
                state = "杂交架 · " + state;
            }
            occupied(buttons, type, plant);
        } else if (plot.supported()) {
            state = mature.size() >= 2 ? "杂交架 · 接粉" : "杂交架 · 等待亲本";
            pollen(buttons, mature);
        } else {
            state = "空育种田";
            buttons.put(20, journal.button(Icon.BED, text("中央 · 空育种田", JADE),
                    text("可直接播种，留空不会自行出苗。", CREAM)));
            buttons.put(15, journal.sample(items.create(NekoCrops.RACK, 1), Material.OAK_FENCE_GATE,
                    text("搭设杂交架", HONEY), text(NekoCrops.RACK_RECIPE, JADE),
                    text("合成后，持杂交架右键这格空田。", CREAM),
                    text("架旁种一株小麦、一朵蒲公英。", GRAY)));
            buttons.put(24, sowing());
            buttons.put(42, journal.button(Icon.HOE, text("恢复普通耕地", CORAL),
                    text("已用基肥不返还。", GRAY), text("左键执行", CORAL)).withPlayerAction(this::modifyOnLeft));
        }
        buttons.put(6, journal.button(Icon.PAW, text("育种田 · " + state, HONEY),
                text("指向图标查看详情。", CREAM), text("重新打开可查看最新进度。", GRAY)));
        buttons.put(38, journal.button(Icon.JOURNAL, text("田间小抄", JADE),
                text("持种右键空田播种，搭架后接粉。", CREAM),
                text("空手右键查看进度，成熟后收获。", CREAM),
                text("/guide → 杂交选育", HONEY)));
        return new FoliaMenu(text("育种田  ·  " + state, DARK_GREEN), 5, buttons);
    }

    /** 地图只标记实际邻株。没有植株的格子不推断它是耕地或可播种的位置。 */
    private void map(Map<Integer, FoliaMenuButton> buttons, int mature) {
        buttons.put(2, journal.button(Icon.COMPASS, text("↑ 北方 · 周围八格", HONEY),
                text("正中是正在查看的育种田。", CREAM),
                text("相同高度的斜角也能传粉。", GRAY),
                text("已成熟 " + mature + " 株 · 杂草不供粉", JADE)));
        neighbors.forEach((slot, neighbor) -> {
            var strain = neighbor.strain();
            var type = breeding.species(strain.species());
            boolean ready = neighbor.matureAt() <= now;
            var hints = new ArrayList<Component>();
            if (neighbor.weed(now) > 0) {
                buttons.put(grid(slot), journal.button(Icon.SHEARS,
                        text(DIRECTIONS.get(slot) + " · " + neighbor.weedName(), CORAL),
                        text("原植株 " + type.name() + " · 不供粉", CREAM),
                        text("邻株剩余速度 " + (4 - neighbor.weedLevel()) * 25 + "%", CORAL)));
                return;
            }
            hints.add(text(ready ? "已成熟 · 可供粉" : neighbor.progress(now), ready ? JADE : CREAM));
            hints.add(text(type.appearance(strain) + " · " + CropText.potential(strain), HONEY));
            hints.add(text("生长 " + strain.growth() + "  产量 " + strain.yield() + "  抗性 " + strain.resistance(), CREAM));
            strain.traits().forEach((key, value) -> hints.add(text(CropText.trait(type, key, value), CREAM)));
            for (var attribute : strain.attributes()) {
                hints.add(text(attribute.describe(strain.components()), JADE));
            }
            boolean locked = ready && strain.level("locked") > 0;
            if (locked) {
                hints.add(text("有这株参与的配对不会出现新物种。", CORAL));
            }
            buttons.put(grid(slot), journal.seed(type, type.model(strain),
                    text(DIRECTIONS.get(slot) + " · " + type.name() + (locked ? " · 锁变" : ""),
                            locked ? CORAL : ready ? JADE : HONEY), hints));
        });
        for (int slot = 0; slot < DIRECTIONS.size(); slot++) {
            if (slot != 4 && !buttons.containsKey(grid(slot))) {
                buttons.put(grid(slot), journal.button(Icon.PLOT, text(DIRECTIONS.get(slot) + " · 无植株", GRAY)));
            }
        }
    }

    /** 接粉时间与出苗预测都使用打开时的同一批亲本，不提前抽取子代。 */
    private void pollen(Map<Integer, FoliaMenuButton> buttons, List<CropParent> mature) {
        buttons.put(20, journal.sample(items.create(NekoCrops.RACK, 1), Material.OAK_FENCE_GATE,
                text("中央 · 杂交架", JADE), text("收获留架，单独拆架留苗。", CREAM)));
        buttons.put(23, journal.button(Icon.POLLEN, text("花粉来源 · " + mature.size() + " 株", HONEY),
                text("同高八邻格内的成熟植株等权配对。", CREAM),
                text("每次选两株，供粉不消耗亲本。", GRAY)));
        buttons.put(25, sowing());
        if (mature.size() < 2) {
            buttons.put(15, journal.button(Icon.HOURGLASS, text("还缺 " + (2 - mature.size()) + " 株成熟亲本", HONEY),
                    text("凑齐两株后开始计时。", CREAM)));
            buttons.put(24, journal.button(Icon.GENES, text("等待配对", CREAM),
                    text("开始接粉后，这里会列出可能的子代。", GRAY)));
            buttons.put(33, journal.sample(items.create(NekoCrops.FERTILIZER, 1), Material.BONE_MEAL,
                    text("第一次杂交", JADE), text("开三格育种田，在一格搭架。", CREAM),
                    text("两旁分别种小麦和蒲公英。", CREAM),
                    text("初始配对出苗后，双尾麦占 20%。", HONEY)));
            return;
        }
        var forecasts = breeding.forecast(mature);
        double chance = forecasts.values().stream().mapToDouble(value -> value.perCheck()).sum();
        buttons.put(15, journal.button(Icon.HOURGLASS, text("下次检测 " + seconds(plot.pollenDue()) + " 秒", JADE),
                text("本次出苗机会 " + CropText.percent(chance), HONEY),
                text("到点按当时的成熟亲本重新选对。", GRAY),
                text("少于两株成熟亲本时重新计时。", GRAY)));
        var prediction = new CropPrediction(breeding, menus, journal);
        var home = journal.button(Icon.BACK, text("返回田间", JADE))
                .withAction(click -> menus.update(click.player(), click.sessionId(), layout().buttons()));
        prediction.place(buttons, forecasts, home);
    }

    /** 空田和搭架状态共用播种说明，已架设的田块需要先拆架。 */
    private FoliaMenuButton sowing() {
        return journal.button(Icon.SPROUT, text("直接播种", JADE),
                text(plot.supported() ? "先拆下杂交架。" : "不搭架时直接右键播种。", CREAM),
                text("用普通麦种、蒲公英或品系种子。", GRAY),
                text("/recipes 左键杂交架可看配方。", GRAY));
    }

    /** 收成只展示当前风险和正常收获概率。这里不计算本株的随机结果。 */
    private void occupied(Map<Integer, FoliaMenuButton> buttons, CropSpecies type, CropPlant plant) {
        var strain = plant.strain();
        var model = type.model(strain);
        var birth = plant.pedigree();
        boolean mature = plant.matureAt() <= now;
        buttons.put(20, journal.seed(type, model, text("中央 · " + type.name(), HONEY),
                List.of(text(type.appearance(strain), JADE), text(plant.progress(now), CREAM))));
        buttons.put(34, traits(type, plant));
        buttons.put(32, journal.button(Icon.GENES, text(type.name() + " · " + type.tier() + " 阶", HONEY),
                text(CropText.potential(strain), JADE),
                text(type.appearance(strain) + " · " + CropText.risk(strain), CREAM),
                text(plot.supported() ? "拆下杂交架会留下本株。"
                        : plant.weed(now) > 0 ? "拔除杂草后可以重新播种。" : "成熟后可为邻架供粉。", GRAY)));
        if (plant.weed(now) > 0) {
            buttons.put(15, journal.button(Icon.SHEARS, text(plant.weedName(), CORAL),
                    text("原植株 " + type.name() + " · 不产出、不供粉", CREAM),
                    text("相邻八格生长速度剩余 " + (4 - plant.weedLevel()) * 25 + "%", CORAL),
                    text("空手左键或右键拔草，保留田地与架子。", JADE)));
            buttons.put(24, journal.button(Icon.BASKET, text("徒手拔除 · 返一粒退化种", HONEY),
                    text("潜力和三项保留 1/" + (plant.weedLevel() + 1) + "，按新上限截断。", CREAM),
                    text("已有特性各有 " + plant.weedLevel() * 25 + "% 机会消失。", GRAY),
                    text("救株需 " + plant.weedLevel() + " 份除草剂（暂未开放）。", GRAY)));
            return;
        }
        buttons.put(15, journal.button(Icon.HOURGLASS, text(mature ? "已成熟 · 可供粉" : "正在生长", JADE),
                text(plant.progress(now), CREAM), text("基础 " + strain.baseSeconds() + " 秒 · 本轮无干扰 "
                        + CropText.duration(plant.duration()), GRAY)));
        buttons.put(23, journal.seed(type, model, text(type.seedName() + " · 独立两次", HONEY), List.of(
                text("每次结籽 " + CropText.percent(strain.seedChance()), JADE), text(CropText.seeds(strain), HONEY),
                text("保留物种、潜力、时长、三项和已有特性。", GRAY))));
        buttons.put(24, journal.button(Icon.BASKET, text("预计收获", HONEY),
                text("左侧留种  ·  右侧产物", CREAM),
                text("不结籽也照常收产物。", GRAY),
                text(mature ? "关闭窗口，空手右键收获。" : "成熟后空手右键收获。", JADE)));
        var product = type.product();
        buttons.put(25, journal.sample(product.factory().apply(items, 1), Material.HAY_BLOCK,
                text(product.name() + " × 1", HONEY),
                text(CropText.percent(strain.extraYield()) + " 机会再得 1 " + product.unit(), HONEY),
                text("产物不带品系，可以合堆。", GRAY)));

        if (birth == null) {
            buttons.put(33, journal.button(Icon.JOURNAL, text("手动播种", HONEY),
                    text("沿用播种时的品系。", CREAM), text("手动播种没有自然配对记录。", GRAY)));
        } else {
            buttons.put(33, journal.button(Icon.JOURNAL, text("自然出苗 · 亲本记录", HONEY),
                    text(parentName(birth.first()) + " × " + parentName(birth.second()), JADE),
                    text("出生记录 · 生长 / 产量 / 抗性均值", GRAY),
                    text(String.format(Locale.ROOT, "%.2f / %.2f / %.2f",
                            birth.growth(), birth.yield(), birth.resistance()), CREAM)));
            if (!mature) {
                buttons.put(42, journal.button(Icon.SHEARS, text("清除幼苗", CORAL),
                        text("不掉落种子和产物。", CORAL), text(plot.supported() ? "保留杂交架，重新等待花粉。" : "保留育种田。", GRAY),
                        text("左键执行", CORAL)).withPlayerAction(this::modifyOnLeft));
            }
        }
    }

    /** 自然出苗的箭头与本次起始潜力下的遗传基准比较。 */
    private FoliaMenuButton traits(CropSpecies type, CropPlant plant) {
        var strain = plant.strain();
        var birth = plant.pedigree();
        var base = birth == null ? strain : birth.baseline();
        var stats = new ArrayList<Component>();
        stats.add(stat("生长", strain.growth(), base.growth()));
        stats.add(stat("产量", strain.yield(), base.yield()));
        stats.add(stat("抗性", strain.resistance(), base.resistance()));
        strain.traits().forEach((name, value) -> stats.add(text(CropText.trait(type, name, value), JADE)));
        for (var attribute : strain.attributes()) {
            stats.add(text(attribute.describe(strain.components()), JADE));
        }
        if (birth != null) {
            stats.add(text("箭头相对本次遗传基准。", GRAY));
        }
        return journal.button(Icon.SPROUT, text(type.name() + " · 品系", HONEY), stats.toArray(Component[]::new));
    }

    /** 两种田间操作共用左键限制。目标和权限仍由田块服务在执行时复核。 */
    private void modifyOnLeft(FoliaMenuClick click, Player player) {
        if (click.click() == ClickType.LEFT) {
            modify.accept(player);
        }
    }

    private String parentName(CropParent parent) {
        return DIRECTIONS.get(parent.slot()) + " " + breeding.species(parent.strain().species()).name();
    }

    private long seconds(long deadline) {
        return Math.max(0, Math.ceilDiv(deadline - now, 1000L));
    }

    private static int grid(int slot) {
        return 10 + slot / 3 * 9 + slot % 3;
    }

    private static Component stat(String label, int value, int baseline) {
        if (value == baseline) {
            return text(label + "  " + value, CREAM);
        }
        return text(label + " " + value + (value > baseline ? " ↑" : " ↓"), value > baseline ? JADE : CORAL);
    }
}
