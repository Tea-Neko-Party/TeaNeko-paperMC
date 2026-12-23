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
import org.zexnocs.teaneko.mc.feature.breeding.api.CropGenes;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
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
 * @version MC-1.3.2
 */
record CropInspection(CropBreeding breeding, IFoliaItemRegistry items, FoliaMenuService menus, CropJournal journal,
                      CropFieldState plot, List<CropParent> neighbors, long now, Consumer<Player> modify) {
    private static final List<String> DIRECTIONS = List.of("西北", "北", "东北", "西", "中心", "东", "西南", "南", "东南");

    /** 左页始终北朝上，右页根据田块状态展示接粉、收成或作物架提示。 */
    FoliaMenu layout() {
        var buttons = journal.frame(true);
        var mature = neighbors.stream().filter(parent -> parent.matureAt() <= now).toList();
        map(buttons, mature.size());
        var plant = plot.plant();
        String state;
        if (plot.supported()) {
            state = "支撑架";
            buttons.put(20, journal.sample(items.create(NekoCrops.RACK, 1), Material.OAK_FENCE_GATE,
                    text("中央 · 作物架", HONEY), text("占用一格育种田。", GRAY)));
            buttons.put(15, journal.button(Icon.POLLEN, text("暂停接粉", HONEY),
                    text("空架不接粉，叠架也不能杂交。", GRAY)));
            buttons.put(24, journal.button(Icon.BED, text("保留育种田", JADE),
                    text("拆下作物架，空田就能重新接粉。", CREAM)));
            buttons.put(33, sowing());
        } else if (plant == null) {
            state = mature.size() >= 2 ? "正在接粉" : "等待花粉";
            empty(buttons, mature);
        } else {
            var type = breeding.species(plant.strain().species());
            String progress = plant.matureAt() <= now ? "已成熟" : plant.stage(now) + "/" + (CropPlant.STAGES - 1);
            state = type.name() + " · " + progress;
            occupied(buttons, type, plant);
        }
        buttons.put(6, journal.button(Icon.PAW, text("育种田 · " + state, HONEY),
                text("指向图标查看详情。", CREAM), text("重新打开可查看最新进度。", GRAY)));
        buttons.put(38, journal.button(Icon.JOURNAL, text("田间小抄", JADE),
                text("持种右键空田播种，留空可接粉。", CREAM),
                text("空手右键查看进度，成熟后收获。", CREAM),
                text("/guide → 杂交选育", HONEY)));
        return new FoliaMenu(text("育种田  ·  " + state, DARK_GREEN), 5, buttons);
    }

    /** 地图只标记实际邻株。没有植株的格子不推断它是耕地或可播种的位置。 */
    private void map(Map<Integer, FoliaMenuButton> buttons, int mature) {
        buttons.put(2, journal.button(Icon.COMPASS, text("↑ 北方 · 周围八格", HONEY),
                text("正中是正在查看的育种田。", CREAM),
                text("相同高度的斜角也能传粉。", GRAY),
                text("已成熟 " + mature + " 株  ·  生长中 " + (neighbors.size() - mature) + " 株", JADE)));
        for (var parent : neighbors) {
            var strain = parent.strain();
            var type = breeding.species(strain.species());
            boolean ready = parent.matureAt() <= now;
            var hints = new ArrayList<Component>();
            hints.add(text(ready ? "已成熟 · 可供粉" : "还需 " + seconds(parent.matureAt()) + " 秒成熟",
                    ready ? JADE : CREAM));
            hints.add(text(type.appearance(strain), HONEY));
            hints.add(text("生长 " + strain.growth() + "  产量 " + strain.yield() + "  抗性 " + strain.resistance(), CREAM));
            var current = type.express(strain, Math.max(2, mature));
            strain.traits().forEach((key, value) -> {
                int effective = current.traits().get(key);
                String change = effective == value ? "" : " → " + effective;
                hints.add(text(type.traits().get(key).name() + " " + value + change, CREAM));
            });
            hints.add(text(strain.genes().notation(), GRAY));
            buttons.put(grid(parent.slot()), journal.seed(type, type.model(strain), 1,
                    text(DIRECTIONS.get(parent.slot()) + " · " + type.name(), ready ? JADE : HONEY), hints));
        }
        for (int slot = 0; slot < DIRECTIONS.size(); slot++) {
            if (slot != 4 && !buttons.containsKey(grid(slot))) {
                buttons.put(grid(slot), journal.button(Icon.PLOT, text(DIRECTIONS.get(slot) + " · 无植株", GRAY)));
            }
        }
    }

    /** 接粉时间与出苗预测都使用打开时的同一批亲本，不提前抽取子代。 */
    private void empty(Map<Integer, FoliaMenuButton> buttons, List<CropParent> mature) {
        buttons.put(20, journal.button(Icon.BED, text("中央 · 空育种田", JADE),
                text("可以直接播种，也可以留空接粉。", CREAM)));
        buttons.put(23, journal.button(Icon.POLLEN, text("花粉来源 · " + mature.size() + " 株", HONEY),
                text("同高八邻格内，成熟植株都能供粉。", CREAM),
                text("实际配对只选两株，亲本会保留。", GRAY)));
        buttons.put(25, sowing());
        buttons.put(42, journal.button(Icon.HOE, text("恢复普通耕地", CORAL),
                text("结束本轮接粉，已用基肥不返还。", GRAY),
                text("左键执行", CORAL)).withPlayerAction(this::modifyOnLeft));
        if (mature.size() < 2) {
            buttons.put(15, journal.button(Icon.HOURGLASS, text("还缺 " + (2 - mature.size()) + " 株成熟亲本", HONEY),
                    text("凑齐两株后开始计时。", CREAM)));
            buttons.put(24, journal.button(Icon.GENES, text("等待配对", CREAM),
                    text("开始接粉后，这里会列出可能的子代。", GRAY)));
            buttons.put(33, journal.sample(items.create(NekoCrops.FERTILIZER, 1), Material.BONE_MEAL,
                    text("第一次杂交", JADE), text("开三格育种田，中间留空。", CREAM),
                    text("两旁分别种小麦和蒲公英。", CREAM),
                    text("只有这两株成熟时，必出双尾麦。", HONEY)));
            return;
        }
        var window = PollenWindow.calculate(plot, neighbors, now, breeding);
        buttons.put(15, journal.button(Icon.HOURGLASS, text("约 " + seconds(window.due()) + " 秒后出苗", JADE),
                text("亲本变化时，等待时间会重算。", GRAY),
                text("少于两株成熟亲本时重新计时。", GRAY)));
        var prediction = new CropPrediction(breeding, menus, journal);
        var home = journal.button(Icon.BACK, text("返回田间", JADE))
                .withAction(click -> menus.update(click.player(), click.sessionId(), layout().buttons()));
        prediction.place(buttons, breeding.forecast(mature), home);
    }

    /** 空田和搭架状态共用播种说明，已架设的田块需要先拆架。 */
    private FoliaMenuButton sowing() {
        return journal.button(Icon.SPROUT, text("直接播种", JADE),
                text(plot.supported() ? "先拆下作物架。" : "出苗前可改为手动播种。", CREAM),
                text("用普通麦种、蒲公英或品系种子。", GRAY));
    }

    /** 收成只展示保底与各自的增收概率。这里不计算本株的随机结果。 */
    private void occupied(Map<Integer, FoliaMenuButton> buttons, CropSpecies type, CropPlant plant) {
        var strain = plant.strain();
        var model = type.model(strain);
        var birth = plant.pedigree();
        boolean mature = plant.matureAt() <= now;
        buttons.put(20, journal.seed(type, model, 1, text("中央 · " + type.name(), HONEY),
                List.of(text(type.appearance(strain), JADE), text(plant.progress(now), CREAM))));
        buttons.put(15, journal.button(Icon.HOURGLASS, text(mature ? "已成熟 · 可供粉" : "正在生长", JADE),
                text(plant.progress(now), CREAM), text("成熟用时 " + strain.growthSeconds() + " 秒", GRAY)));
        int seeds = type.seedCount(strain);
        buttons.put(23, journal.seed(type, model, seeds, text(type.seedName() + " × " + seeds, HONEY), List.of(
                text(type.appearance(strain), JADE), text(strain.extraYieldPercent() + "% 机会再得 1 粒", HONEY),
                text("种子保留本株全部属性与基因。", GRAY))));
        buttons.put(24, journal.button(Icon.BASKET, text("预计收获", HONEY),
                text("左侧留种  ·  右侧产物", CREAM),
                text("两项分别判定增收。", GRAY),
                text(mature ? "关闭窗口，空手右键收获。" : "成熟后空手右键收获。", JADE)));
        var product = type.product();
        buttons.put(25, journal.sample(product.factory().apply(items, 1), Material.HAY_BLOCK,
                text(product.name() + " × 1", HONEY),
                text(strain.extraYieldPercent() + "% 机会再得 1 " + product.unit(), HONEY),
                text("产物不带品系，可以合堆。", GRAY)));

        buttons.put(32, genes(type, strain));
        if (birth == null) {
            buttons.put(33, journal.button(Icon.JOURNAL, text("手动播种", HONEY),
                    text("沿用播种时的品系。", CREAM), text("手动播种没有自然配对记录。", GRAY)));
        } else {
            buttons.put(33, journal.button(Icon.JOURNAL, text("自然出苗 · 亲本记录", HONEY),
                    text(parentName(birth.first()) + " × " + parentName(birth.second()), JADE),
                    text("全部亲本均值 · 生长 / 产量 / 抗性", GRAY),
                    text(String.format(Locale.ROOT, "%.2f / %.2f / %.2f",
                            birth.growth(), birth.yield(), birth.resistance()), CREAM)));
            if (!mature) {
                buttons.put(42, journal.button(Icon.SHEARS, text("清除幼苗", CORAL),
                        text("不掉落种子和产物。", CORAL), text("保留育种田，重新等待花粉。", GRAY),
                        text("左键执行", CORAL)).withPlayerAction(this::modifyOnLeft));
            }
        }
        buttons.put(34, traits(type, plant));
    }

    /** 手动播种不虚构性状变化，箭头只与自然出苗时的取整基准比较。 */
    private FoliaMenuButton traits(CropSpecies type, CropPlant plant) {
        var strain = plant.strain();
        var birth = plant.pedigree();
        var base = birth == null ? strain : birth.baseline();
        var stats = new ArrayList<Component>();
        stats.add(stat("生长", strain.growth(), base.growth()));
        stats.add(stat("产量", strain.yield(), base.yield()));
        stats.add(stat("抗性", strain.resistance(), base.resistance()));
        var pair = type.express(strain, 2);
        var group = type.express(strain, 3);
        strain.traits().forEach((name, value) -> {
            var trait = type.traits().get(name);
            stats.add(stat(trait.name(), value, base.traits().get(name)));
            int two = pair.traits().get(name);
            int many = group.traits().get(name);
            if (two != many) {
                stats.add(text("两株按 " + two + " 点，三株起按 " + many + " 点。", HONEY));
            } else if (two != value) {
                stats.add(text(type.form().curled() + " +" + (two - value) + "，有效值 " + two, HONEY));
            }
            stats.add(text(trait.effect().apply(two), JADE));
        });
        if (birth != null) {
            stats.add(text("箭头相对本次取整后的起算值。", GRAY));
        }
        return journal.button(Icon.SPROUT, text(type.name() + " · 品系", HONEY), stats.toArray(Component[]::new));
    }

    /** 田间只用基础生长和产量，尚未开放的栽培效果单独列出。 */
    private FoliaMenuButton genes(CropSpecies type, CropStrain strain) {
        var genes = strain.genes();
        return journal.button(Icon.GENES, text("遗传 · " + genes.notation(), HONEY),
                text(type.appearance(strain), JADE),
                text(genes.resistance() == CropGenes.Pair.RECESSIVE
                        ? "低波动 · 专属性状升降概率减半" : "常规波动 · 取全体亲本平均抗性", CREAM),
                text("田间按基础生长计时，每点产量增加 5% 增收机会。", GRAY),
                text("后续栽培特性 · 田间不生效", HONEY),
                text(genes.growth() == CropGenes.Pair.RECESSIVE
                        ? "后期加速 · 首轮生长 −1，此后 +2" : "匀速生长 · 每轮按基础值", GRAY),
                text(genes.yield() == CropGenes.Pair.RECESSIVE
                        ? "累计增产 · 每次计 " + strain.yield() + " 点，满 20 点增产"
                        : "独立增产 · 每株每轮 " + strain.extraYieldPercent() + "%", GRAY));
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
