package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.api.FoliaMenuSkin;
import org.zexnocs.teaneko.mc.feature.breeding.CropJournal.Icon;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.HybridSnapshot;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

import static java.util.Map.of;
import static net.kyori.adventure.text.Component.text;

/**
 * 用本次收到的田间快照绘制三行箱子。九宫格北朝上，所有操作只针对中心田。
 * 确认页面保留玩家看到的选择，取消后重新订阅现场。
 *
 * @param rules 本帧查看来历及确认定收共用的有效规则
 * @param selection 当前观察窗口独有的候选视图和选择
 * @param pending 仍针对原目标有效的待确认动作
 * @param modify 在玩家实体域内复核所选操作、田块、架子及植株身份
 * @param navigate 在原窗口切换至确认页面，传入空动作时退出确认
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.1.0
 * @version MC-1.14.0
 */
record CropInspection(CropBreeding breeding, CropJournal journal,
                      CropFieldState plot, Map<Integer, CropPlant> neighbors, long now,
                      HybridSnapshot rules, CropPrediction.Selection selection, @Nullable Choice pending,
                      BiConsumer<Player, Action> modify,
                      BiFunction<FoliaMenuClick, @Nullable Choice, CompletionStage<Void>> navigate) {
    private static final FoliaMenuSkin SKIN = new FoliaMenuSkin(new NamespacedKey("teaneko", "field_inspection"), 3);

    /**
     * 明确记录点击时的意图，禁止在复核时将过期操作改为其他动作。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.6.0
     * @version MC-1.13.0
     */
    enum Action {
        REAP, DESTROY, UPROOT, REMOVE, RESTORE, FIX, RECEIVE, SEAL, LAST
    }

    /**
     * 原窗口的一次明确选择。只在选样和末粒确认时携带定收批次中的真实品系。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    record Choice(Action action, @Nullable CropStrain seed) {
    }

    /** 菜单不持有会继续变化的地块、玩家或库存。 */
    FoliaMenu layout() {
        var labels = journal.labels();
        var rack = labels.messages.text("item.teaneko.crop_rack.name");
        var buttons = journal.frame();
        if (plot.harvest() != null) {
            selection.clear();
            harvest(buttons, plot.harvest());
            return new FoliaMenu(SKIN.title(text(labels.field("title.inspection")), 3, journal.textured()), 3, buttons);
        }
        var parents = neighbors(buttons);
        var plant = plot.plant();
        if (plant != null || !plot.supported() || parents.size() < 2) {
            selection.clear();
        }
        String title;
        if (plant != null) {
            var type = breeding.species(plant.strain().species());
            title = new CropDetails(journal, labels, breeding, neighbors, now, rules).show(buttons, type, plant);
            plantActions(buttons, plant, type.name(), rack);
        } else if (plot.supported()) {
            title = parents.size() >= 2
                    ? new CropPrediction(breeding, journal, parents, selection).place(buttons, plot, now, rack)
                    : waiting(buttons, parents, rack);
        } else {
            title = labels.field("title.empty");
            buttons.put(10, journal.button(Icon.BED, journal.focus(title), journal.line("empty.sow"),
                    journal.line("empty.build", of("rack", rack)), journal.line("empty.noPollen")));
            buttons.put(13, journal.button(Icon.SPROUT, text(labels.field("sow"), labels.name),
                    journal.line("sow.how"), journal.line("sow.starter")));
            buttons.put(15, journal.button(Icon.FIELD_RACK, text(labels.field("build"), labels.name),
                    journal.line("build.how", of("rack", rack)), journal.line("build.parents")));
            var restore = journal.button(Icon.HOE, text(labels.field("action.restore"), labels.warning),
                    journal.line("action.restoreCost"), journal.line("action.ask"));
            prompt(buttons, Action.RESTORE, 26, restore, text(labels.field("confirm.restore"), labels.danger),
                    journal.line("confirm.cost"));
        }
        if (plot.supported()) {
            Component keep;
            if (plant == null) {
                keep = journal.line("action.stop");
            } else if (plant.weed(now) > 0) {
                keep = journal.line("action.keepWeed", of("weed", labels.weed(plant.weed(now))));
            } else {
                keep = journal.line("action.keepPlant", of("species", breeding.species(plant.strain().species()).name()));
            }
            var remove = journal.button(Icon.ACTION_REMOVE,
                    text(labels.field("action.remove", of("rack", rack)), labels.action),
                    journal.line("action.getRack", of("rack", rack)), keep);
            buttons.put(26, pending == null ? submit(remove, Action.REMOVE) : remove);
        }
        if (plant != null && plant.weed(now) == 0) {
            buttons.put(7, journal.progress(title, plant.percent(now)));
        } else if (plant != null || plot.pollenDue() >= 0) {
            buttons.put(7, journal.button(Icon.HOURGLASS, text(title, labels.name)));
        }
        return new FoliaMenu(SKIN.title(text(labels.field("title.inspection")), 3, journal.textured()), 3, buttons);
    }

    /** 仅中心株、正在检测的空架和等待页实际列出的未成熟亲本带有倒计时。 */
    long nextChangeAt() {
        if (plot.harvest() != null) {
            return Long.MAX_VALUE;
        }
        var plant = plot.plant();
        if (plant != null) {
            return plant.nextProgressAt(now, true);
        }
        if (!plot.supported()) {
            return Long.MAX_VALUE;
        }
        if (plot.pollenDue() > now) {
            return plot.pollenDue() - (Math.ceilDiv(plot.pollenDue() - now, 1000L) - 1L) * 1000L;
        }
        long missing = 2 - neighbors.values().stream().filter(other -> other.matureAt() <= now).count();
        long next = Long.MAX_VALUE;
        for (int slot = 0; slot < 9 && missing > 0; slot++) {
            var neighbor = neighbors.get(slot);
            if (neighbor != null && neighbor.weed(now) == 0 && neighbor.matureAt() > now) {
                next = Math.min(next, neighbor.nextProgressAt(now, false));
                missing--;
            }
        }
        return next;
    }

    /** 保留普通收获，另给合格的成熟株提供需确认的留样入口。幼苗仍只能二次确认后清除。 */
    private void plantActions(Map<Integer, FoliaMenuButton> buttons, CropPlant plant, String species, String rack) {
        var labels = journal.labels();
        Component kept = plot.supported() ? journal.line("action.keepBoth", of("rack", rack))
                : journal.line("action.keepField");
        if (plant.weed(now) > 0) {
            String weed = labels.weed(plant.weed(now));
            buttons.put(17, submit(journal.button(Icon.ACTION_UPROOT,
                    text(labels.field("action.uproot", of("weed", weed)), labels.action),
                    journal.line("action.getSeed", of("species", species)), kept), Action.UPROOT));
        } else if (plant.matureAt() <= now) {
            var reap = journal.button(Icon.ACTION_REAP,
                    text(labels.field("action.reap", of("species", species)), labels.action),
                    journal.line("action.gain"), kept);
            buttons.put(17, pending == null ? submit(reap, Action.REAP) : reap);
            if (CropSamples.eligible(plant, rules, now)) {
                prompt(buttons, Action.FIX, 16, journal.button(Icon.FAMILY,
                                text(labels.field("sample.start"), labels.action),
                                journal.line("sample.startHint"), journal.line("sample.fixHint")),
                        text(labels.field("sample.fix"), labels.action), journal.line("sample.fixHint"));
            }
        } else {
            var cost = text(labels.field("action.loss"), labels.danger);
            var name = text(labels.field("action.destroy", of("species", species)), labels.danger);
            var confirm = text(labels.field("confirm.destroy", of("species", species)), labels.danger);
            var lines = new ArrayList<Component>(4);
            lines.add(cost);
            var baseline = plant.pedigree() == null ? null : plant.pedigree().baseline();
            var strain = plant.strain();
            // 旧档分别按三维折算基准和子株潜力，两者相差一级也不能证明发生过突破。
            if (baseline != null && !baseline.components().has(CropStrain.HISTORY)
                    && !strain.components().has(CropStrain.HISTORY)
                    && strain.potential() == baseline.potential() + 1) {
                lines.add(journal.line("action.breakthrough", of("from", baseline.potential(), "to", strain.potential())));
            }
            lines.add(kept);
            lines.add(journal.line("action.ask"));
            var shears = journal.button(Icon.SHEARS, name, lines.toArray(Component[]::new));
            prompt(buttons, Action.DESTROY, 17, shears, confirm, cost);
        }
    }

    /** 只展示已经保存的整批实收；选择和取消不会重新判产或预扣物品。 */
    private void harvest(Map<Integer, FoliaMenuButton> buttons, CropLot lot) {
        var labels = journal.labels();
        if (!lot.published()) {
            buttons.put(10, journal.button(Icon.HOURGLASS, journal.focus(labels.field("sample.busy"))));
            return;
        }
        var plant = Objects.requireNonNull(plot.plant());
        var type = breeding.species(plant.strain().species());
        var result = lot.result();
        buttons.put(10, journal.button(Icon.BASKET, journal.focus(labels.field("sample.title")),
                journal.line("sample.products", of("product", type.product().name(), "products", result.products())),
                result.seeds() == 0 ? journal.line("sample.zero")
                        : journal.line("sample.total", of("seeds", result.seeds()))));
        buttons.put(5, new FoliaMenuButton(type.product().factory().apply(journal.items(), result.products())));
        int extra = 6;
        for (var material : result.extras()) {
            buttons.put(extra++, new FoliaMenuButton(ItemStack.of(material)));
        }
        // 每株两次结籽及额外结籽按原顺序分组。图标仅取图案和属性，不复制可播种物品。
        int index = 0;
        for (var group : lot.groups().entrySet()) {
            var seed = group.getKey();
            int count = group.getValue();
            var lines = new ArrayList<>(labels.seedLore(type, seed));
            lines.add(journal.line("growth.base", of("seconds", seed.baseSeconds())));
            lines.add(journal.line("sample.group", of("count", count, "left", count - 1)));
            boolean selected = pending != null && seed.equals(pending.seed());
            lines.add(selected ? text(labels.field("sample.selected", of("left", result.seeds() - 1)), labels.action)
                    : journal.line("sample.choose"));
            var button = journal.crop(type, type.model(seed),
                    text(type.seedName(), selected ? labels.action : labels.name), lines);
            buttons.put(13 + index / 3 * 9 + index % 3, button.withAction(click -> click.click() == ClickType.LEFT
                    ? navigate.apply(click, new Choice(Action.SEAL, seed)) : CompletableFuture.completedFuture(null)));
            index++;
        }
        if (pending == null || pending.seed() == null) {
            buttons.put(25, submit(journal.button(Icon.ACTION_REAP, text(labels.field("sample.all"), labels.action),
                    journal.line("sample.allHint")), Action.RECEIVE));
            return;
        }
        buttons.put(26, journal.button(Icon.BACK, text(labels.field("confirm.cancel"), labels.action),
                journal.line("confirm.back")).withAction(click -> navigate.apply(click, null)));
        boolean last = result.seeds() == 1;
        boolean confirmed = pending.action() == Action.LAST;
        var seed = pending.seed();
        var details = new ArrayList<>(labels.seedLore(type, seed));
        details.add(journal.line("growth.base", of("seconds", seed.baseSeconds())));
        details.add(last ? text(labels.field("sample.last"), labels.danger)
                : journal.line("sample.selected", of("left", result.seeds() - 1)));
        var seal = journal.crop(type, type.model(seed), text(labels.field("sample.seal"),
                last ? labels.danger : labels.action), details);
        if (last && !confirmed) {
            buttons.put(17, seal.withAction(click -> click.click() == ClickType.LEFT
                    ? navigate.apply(click, new Choice(Action.LAST, seed)) : CompletableFuture.completedFuture(null)));
        } else {
            buttons.put(confirmed ? 8 : 17, submit(seal, pending.action()));
        }
    }

    /** 只展示实际植株。读不到的邻位不推断为可用空田，杂草不能供粉。 */
    private List<CropParent> neighbors(Map<Integer, FoliaMenuButton> buttons) {
        var labels = journal.labels();
        var parents = new ArrayList<CropParent>();
        for (int slot = 0; slot < 9; slot++) {
            var neighbor = neighbors.get(slot);
            if (neighbor == null || slot == 4) {
                continue;
            }
            String direction = labels.direction(slot);
            var strain = neighbor.strain();
            var type = breeding.species(strain.species());
            int grade = neighbor.weed(now);
            String title;
            var lines = new ArrayList<Component>();
            if (grade > 0) {
                title = labels.field("neighbor.weed", of("direction", direction, "weed", labels.weed(grade)));
                lines.add(journal.line("weed.sterile"));
                lines.add(journal.line("weed.speed", of("speed", (4 - grade) * 25)));
            } else {
                boolean ready = neighbor.matureAt() <= now;
                if (ready) {
                    parents.add(new CropParent(slot, strain, neighbor.matureAt()));
                }
                title = journal.textured() ? labels.field("neighbor", of("direction", direction, "species", type.name()))
                        : labels.field("neighbor.status", of("direction", direction, "species", type.name(),
                        "state", labels.field(ready ? "neighbor.ripe" : "neighbor.immature")));
                lines.add(journal.line(ready ? "neighbor.ready"
                        : neighbor.pressure() > 0 ? "neighbor.slowed" : "neighbor.growing"));
                lines.add(journal.line("neighbor.level", of("potential", strain.potential())));
            }
            buttons.put(slot / 3 * 9 + slot % 3, journal.plant(type, neighbor, now, false,
                    text(title, labels.name), lines));
        }
        return parents;
    }

    /** 缺少亲本时给出已成熟和仍在生长的邻位，不虚构一次接粉机会。 */
    private String waiting(Map<Integer, FoliaMenuButton> buttons, List<CropParent> parents, String rack) {
        var labels = journal.labels();
        int missing = 2 - parents.size();
        String title = labels.field("title.waiting", of("rack", rack, "missing", missing));
        var lines = new ArrayList<Component>();
        lines.add(journal.line("wait.count", of("current", parents.size(), "missing", missing)));
        lines.add(journal.line("wait.where"));
        int growing = 0;
        for (int slot = 0; slot < 9 && growing < missing; slot++) {
            var plant = neighbors.get(slot);
            if (plant == null || plant.weed(now) > 0 || plant.matureAt() <= now || slot == 4) {
                continue;
            }
            var name = breeding.species(plant.strain().species()).name();
            buttons.put(13 + growing++, journal.button(Icon.HOURGLASS,
                    text(labels.field("wait.notReady", of("species", name)), labels.warning),
                    journal.line("wait.growing", of("direction", labels.direction(slot), "species", name)),
                    journal.line("guide.wait", of("species", name, "seconds", plant.secondsLeft(now)))));
        }
        if (growing < missing) {
            buttons.put(15, journal.button(Icon.SPROUT, text(labels.field("wait.need"), labels.action),
                    journal.line("wait.blank"), journal.line("wait.start")));
        }
        lines.add(text(labels.field("wait.stopped"), labels.story));
        buttons.put(10, journal.button(Icon.FIELD_RACK, journal.focus(title), lines.toArray(Component[]::new)));
        return title;
    }

    /** 只有左键可提交操作。会话身份由菜单服务在实体域内复核。 */
    private FoliaMenuButton submit(FoliaMenuButton button, Action action) {
        return button.withPlayerAction((click, player) -> {
            if (click.click() == ClickType.LEFT) {
                modify.accept(player, action);
            }
        });
    }

    /** 取消键放在原位，确认键移至右上角，避免双击原位直接提交。 */
    private void prompt(Map<Integer, FoliaMenuButton> original, Action action, int slot, FoliaMenuButton button,
                        Component confirm, Component cost) {
        var labels = journal.labels();
        if (pending != null && pending.action() == action) {
            original.put(slot, journal.button(Icon.BACK, text(labels.field("confirm.cancel"), labels.action),
                    journal.line("confirm.back")).withAction(click -> navigate.apply(click, null)));
            original.put(8, submit(journal.button(Icon.ACTION_CONFIRM, confirm, cost), action));
        } else {
            original.put(slot, button.withAction(click -> click.click() == ClickType.LEFT
                    ? navigate.apply(click, new Choice(action, null)) : CompletableFuture.completedFuture(null)));
        }
    }
}
