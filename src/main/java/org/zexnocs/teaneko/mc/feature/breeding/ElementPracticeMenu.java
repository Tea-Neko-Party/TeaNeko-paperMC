package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange.Outcome;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.CropJournal.Icon;
import org.zexnocs.teaneko.mc.feature.breeding.ElementHistory.Shift;
import org.zexnocs.teaneko.mc.feature.breeding.ElementPractice.Status;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionStage;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static net.kyori.adventure.text.Component.text;
import static org.zexnocs.teaneko.mc.feature.breeding.ElementReadings.SOURCES;

/**
 * 播种与原株续养共用的带练选择。预览不占田、不耗试用，只有确认后才进入原种取或续养结算。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
@Component
record ElementPracticeMenu(CropField field, ElementTransfers transfers, ElementGeneration generation,
                           ElementPractice practice, FoliaMenuService menus, FoliaExecutionService execution,
                           FoliaPlayerDirectory players, FoliaBlockService blocks, IFoliaItemRegistry items,
                           CropLabels labels, ILogger logger) {

    /**
     * 仅保留本次玩家连接、田位、原株、原始供给和独占的原槽副本。续养从原田取株，没有手中物品。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private record Page(FoliaOnlinePlayerRef actor, FoliaBlockPosition soil, FoliaBlockInstance instance,
                        long epoch, CropFieldState plot, ElementPlant plant, ElementEnvironment env,
                        Status status, int slot, @Nullable ItemStack original) {
    }

    /**
     * 从本人已获准的主手种植进入。成熟移栽不另开轮次，未到首次异地接段不消耗本轮替换。
     *
     * @param player 玩家实体域内的本次操作者
     * @param soil 已可触及的无架空田
     * @param instance 点击时的田实例
     * @param slot 原热栏槽
     * @param original 原槽实粒的独立副本
     */
    void sow(Player player, Block soil, FoliaBlockInstance instance, int slot, ItemStack original) {
        var actor = players.referenceOf(player);
        var plant = transfers.carried(original);
        if (plant == null || !CropSampleItem.stillHeld(player.getInventory(), slot, original)
                || !CropField.reachable(player, soil) || field.busy(soil, instance) || CropField.covered(soil)) {
            player.sendMessage(labels.field("initial.changed"));
            return;
        }
        var plot = field.current(soil, instance, System.currentTimeMillis());
        if (plot.supported() || plot.element() != null || plot.plant() != null || plot.harvest() != null) {
            player.sendMessage(labels.field("initial.changed"));
            return;
        }
        var status = practice.status(actor.uuid());
        if (status == Status.BUSY) {
            player.sendMessage(labels.field("initial.check"));
            return;
        }
        var history = plant.history();
        boolean selecting = plant.completed() == 0 && status != Status.NONE;
        boolean moving = !plant.mature() && history.trial() && actor.uuid().equals(history.owner());
        ElementEnvironment env = null;
        if (selecting || moving) {
            env = ElementEnvironment.capture(soil, plant.origin());
            if (env == null) {
                player.sendMessage(labels.field("initial.check"));
                return;
            }
        }
        CompletionStage<Void> result;
        if (env != null && (selecting || history.moved(env))) {
            var page = new Page(actor, FoliaBlockPosition.capture(soil), instance, field.epoch(instance),
                    plot, plant, env, status, slot, original);
            result = menus.openForViewer(actor, "", viewer -> layout(page, viewer, !selecting));
        } else {
            result = report(actor, transfers.sow(player, soil, instance, slot, original), false);
        }
        result.whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.error("育种田", "打开移景选择或反馈播种结果失败。", TaskFuture.unwrapException(failure));
            }
        });
    }

    /**
     * 仅成熟未满株可续养，已会者本轮选择带上后才能在首次异地时选用移景。
     *
     * @param before 原田菜单已核实的整株快照
     * @return 本次开窗或续养及反馈的完成阶段
     */
    CompletionStage<Void> renew(Player player, Block soil, FoliaBlockInstance instance, ElementPlant before) {
        var actor = players.referenceOf(player);
        var status = practice.status(actor.uuid());
        if (status == Status.BUSY) {
            player.sendMessage(labels.field("initial.check"));
            return completedFuture(null);
        }
        if (!before.mature() || before.full() || !CropField.reachable(player, soil) || field.busy(soil, instance)) {
            player.sendMessage(labels.field("initial.changed"));
            return completedFuture(null);
        }
        var plot = field.current(soil, instance, System.currentTimeMillis());
        if (!actor.uuid().equals(plot.owner()) || !before.equals(plot.element())) {
            player.sendMessage(labels.field("initial.changed"));
            return completedFuture(null);
        }
        if (status == Status.NONE) {
            return report(actor, generation.renew(player, soil, instance, before, false), true);
        }
        var env = ElementEnvironment.capture(soil, before.origin());
        if (env == null) {
            player.sendMessage(labels.field("initial.check"));
            return completedFuture(null);
        }
        var page = new Page(actor, FoliaBlockPosition.capture(soil), instance, field.epoch(instance), plot, before,
                env, status, -1, null);
        return menus.openForViewer(actor, "", viewer -> layout(page, viewer, false));
    }

    /** 最多六项各替换另外五项。按上段实收的材料展示，数值明确标出本段当地减项和借入增项。 */
    private FoliaMenu layout(Page page, Player viewer, boolean moving) {
        var journal = new CropJournal(menus.hasMenuResources(viewer), labels, items);
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        int rows;
        int cancel;
        if (!moving) {
            rows = 3;
            cancel = 22;
            buttons.put(11, journal.button(Icon.SPROUT, text(labels.field("legacy.usual"), labels.action))
                    .withPlayerStage((click, player) -> choose(page, click, player, false, null)));
            var hint = page.status() == Status.TRIAL ? "legacy.useTrial" : "legacy.noTrial";
            var action = page.status() == Status.LEARNED
                    ? journal.button(Icon.GENES, text(labels.field("legacy.carryShift"), labels.action))
                    : journal.button(Icon.GENES, text(labels.field("legacy.practice"), labels.action),
                            text(labels.field(hint), labels.warning), journal.line("legacy.learn"),
                            journal.line("legacy.learnMore"));
            buttons.put(15, action.withPlayerStage((click, player) -> choose(page, click, player, true, null)));
        } else {
            var plant = page.plant();
            var options = plant.history().shifts(page.actor().uuid(), page.env(), plant.absorbMask());
            rows = Math.max(2, Math.ceilDiv(options.size(), 7) + 1);
            int last = 9 * (rows - 1);
            cancel = last + 6;
            buttons.put(last + 2, journal.button(Icon.SPROUT, text(labels.field("legacy.usual"), labels.action),
                            text(labels.field("legacy.skip"), labels.warning))
                    .withPlayerStage((click, player) -> choose(page, click, player, false, null)));
            int index = 0;
            var names = new ElementReadings(labels);
            for (var entry : options.entrySet()) {
                var shift = entry.getKey();
                int add = ElementStock.BASE.indexOf(shift.from());
                var name = labels.field("legacy.shift", Map.of("from", names.item(shift.to()),
                        "to", names.item(shift.from()), "amount", entry.getValue().stripTrailingZeros().toPlainString()));
                int slot = 9 * (index / 7) + index % 7 + 1;
                buttons.put(slot, FoliaMenuButton.named(SOURCES.get(add), text(name, labels.action))
                        .withPlayerStage((click, player) -> choose(page, click, player, false, shift)));
                index++;
            }
        }
        buttons.put(cancel, journal.button(Icon.BACK, text(labels.field("initial.cancel"), labels.body))
                .withPlayerAction((click, player) -> player.closeInventory()));
        return new FoliaMenu(text(labels.field(page.status() == Status.LEARNED
                ? "legacy.learned" : "legacy.pending")), rows, buttons);
    }

    /** 关窗监听器也可能改手、改田。先关闭再复核本次连接、原田、环境、原槽和凭证，无效时原样退出。 */
    private CompletionStage<Void> choose(Page page, FoliaMenuClick click, Player player,
                                         boolean train, @Nullable Shift shift) {
        if (click.click() != ClickType.LEFT || !page.actor().equals(click.player())) {
            return completedFuture(null);
        }
        player.closeInventory();
        var pos = page.soil();
        var world = player.getWorld();
        if (!page.actor().equals(players.referenceOf(player)) || !pos.worldId().equals(world.getUID())
                || !Bukkit.isOwnedByCurrentRegion(world, pos.chunkX(), pos.chunkZ())
                || !world.isChunkLoaded(pos.chunkX(), pos.chunkZ())) {
            player.sendMessage(labels.field("initial.changed"));
            return completedFuture(null);
        }
        var block = world.getBlockAt(pos.x(), pos.y(), pos.z());
        var instance = page.instance();
        if (block.getType() != instance.carrier() || !CropField.reachable(player, block)
                || blocks.find(block).filter(instance::equals).isEmpty() || field.epoch(instance) != page.epoch()
                || field.busy(block, instance) || CropField.covered(block) || !page.plot().equals(field.read(block, instance))
                || practice.status(page.actor().uuid()) != page.status()
                || !page.env().equals(ElementEnvironment.capture(block, page.plant().origin()))) {
            player.sendMessage(labels.field("initial.changed"));
            return completedFuture(null);
        }
        var original = page.original();
        if (original == null) {
            return report(page.actor(), generation.renew(player, block, instance, page.plant(), train), true);
        }
        if (!CropSampleItem.stillHeld(player.getInventory(), page.slot(), original)
                || !page.plant().equals(transfers.carried(original))) {
            player.sendMessage(labels.field("initial.changed"));
            return completedFuture(null);
        }
        return report(page.actor(), transfers.sow(player, block, instance, page.slot(), original, train, shift), false);
    }

    /** 回执未证时不宣告已开段。反馈只发给原连接，关窗不影响已进入核账的动作。 */
    private CompletionStage<Void> report(FoliaOnlinePlayerRef actor, CompletionStage<Outcome> result, boolean renew) {
        return result.handle((outcome, failure) -> {
            if (failure != null) {
                logger.error("育种田", "噬元种开段结果尚未核实。", TaskFuture.unwrapException(failure));
                return "initial.check";
            }
            return switch (outcome) {
                case COMMITTED -> renew ? "legacy.renewed" : "initial.sown";
                case UNCERTAIN -> "initial.check";
                default -> "initial.changed";
            };
        }).thenCompose(key -> execution.runForPlayer(actor, viewer -> viewer.sendMessage(labels.field(key))));
    }
}
