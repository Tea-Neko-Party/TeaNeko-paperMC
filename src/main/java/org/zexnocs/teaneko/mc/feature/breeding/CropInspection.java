package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.api.FoliaMenuSkin;
import org.zexnocs.teaneko.mc.feature.breeding.CropJournal.Icon;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
 * @param pending 仍针对原目标有效的待确认动作
 * @param modify 在玩家实体域内复核所选操作、田块、架子及植株身份
 * @param navigate 在原窗口切换至确认页面，传入空动作时退出确认
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
record CropInspection(CropBreeding breeding, IFoliaItemRegistry items, CropJournal journal,
                      CropFieldState plot, Map<Integer, CropPlant> neighbors, long now, @Nullable Action pending,
                      BiConsumer<Player, Action> modify,
                      BiFunction<FoliaMenuClick, @Nullable Action, CompletionStage<Void>> navigate) {
    private static final FoliaMenuSkin SKIN = new FoliaMenuSkin(new NamespacedKey("teaneko", "field_inspection"), 3);

    /**
     * 明确记录点击时的意图，禁止在复核时将过期操作改为其他动作。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.6.0
     */
    enum Action {
        REAP, DESTROY, UPROOT, REMOVE, RESTORE
    }

    /** 菜单不持有会继续变化的地块、玩家或库存。 */
    FoliaMenu layout() {
        var labels = journal.labels();
        var rack = labels.messages.text("item.teaneko.crop_rack.name");
        var buttons = journal.frame();
        var parents = neighbors(buttons);
        var plant = plot.plant();
        String title;
        if (plant != null) {
            var type = breeding.species(plant.strain().species());
            title = new CropDetails(journal, labels, items, breeding, neighbors, now).show(buttons, type, plant);
            plantActions(buttons, plant, type.name(), rack);
        } else if (plot.supported()) {
            title = parents.size() >= 2 ? new CropPrediction(breeding, journal, parents).place(buttons, plot, now, rack)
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

    /** 按中心植株的可见状态选择唯一动作。未成熟植株只能在原窗二次确认后清除。 */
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
            buttons.put(17, submit(journal.button(Icon.ACTION_REAP,
                    text(labels.field("action.reap", of("species", species)), labels.action),
                    journal.line("action.gain"), kept), Action.REAP));
        } else {
            var cost = text(labels.field("action.loss"), labels.danger);
            var name = text(labels.field("action.destroy", of("species", species)), labels.danger);
            var confirm = text(labels.field("confirm.destroy", of("species", species)), labels.danger);
            prompt(buttons, Action.DESTROY, 17, journal.button(Icon.SHEARS, name,
                    cost, kept, journal.line("action.ask")), confirm, cost);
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
        for (int slot = 0; slot < 9; slot++) {
            var plant = neighbors.get(slot);
            if (plant == null || plant.weed(now) > 0 || slot == 4) {
                continue;
            }
            var name = breeding.species(plant.strain().species()).name();
            boolean ready = plant.matureAt() <= now;
            var direction = labels.direction(slot);
            lines.add(journal.line(ready ? "wait.ready" : "wait.growing", of("direction", direction, "species", name)));
            if (!ready && growing < missing) {
                buttons.put(13 + growing++, journal.button(Icon.HOURGLASS,
                        text(labels.field("wait.notReady", of("species", name)), labels.warning),
                        journal.line("wait.growing", of("direction", direction, "species", name)),
                        journal.line("guide.wait", of("species", name, "seconds", plant.secondsLeft(now)))));
            }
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
        if (pending == action) {
            original.put(slot, journal.button(Icon.BACK, text(labels.field("confirm.cancel"), labels.action),
                    journal.line("confirm.back")).withAction(click -> navigate.apply(click, null)));
            original.put(8, submit(journal.button(Icon.ACTION_CONFIRM, confirm, cost), action));
        } else {
            original.put(slot, button.withAction(click -> click.click() == ClickType.LEFT
                    ? navigate.apply(click, action) : CompletableFuture.completedFuture(null)));
        }
    }
}
