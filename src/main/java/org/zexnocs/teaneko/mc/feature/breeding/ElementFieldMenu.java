package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.CropJournal.Icon;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.util.Objects.requireNonNull;
import static net.kyori.adventure.text.Component.text;
import static org.zexnocs.teaneko.mc.feature.breeding.ElementReadings.SOURCES;

/**
 * 种植者在原田查看六项实存、安排下段吸收和移栽。借粉授权与取回交付仍由各自的结算入口处理。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
@org.springframework.stereotype.Component
record ElementFieldMenu(CropField field, ElementTransfers transfers, PollenLoans loans, CropBreeding breeding,
                        FoliaMenuService menus, FoliaExecutionService execution, FoliaPlayerDirectory players,
                        FoliaBlockService blocks, IFoliaItemRegistry items, CropLabels labels, ILogger logger,
                        ElementSupply supply, ElementStockMenu stockMenu, ElementPracticeMenu practice) {
    private static final List<String> STAGES = List.of("initial.root", "initial.leaf", "initial.bud", "initial.bloom");
    private static final List<Integer> SLOTS = List.of(10, 11, 12, 14, 15, 16);

    /**
     * 只从原田本次获准的右键进入。打开请求绑定原连接，后续不保留实体或方块。
     *
     * @param player 玩家实体域内的种植者
     * @param soil 当前可触及的田块
     * @param instance 当前田实例
     * @param shown 已结清到期段的田间快照
     */
    void open(Player player, Block soil, FoliaBlockInstance instance, CropFieldState shown) {
        if (!player.getUniqueId().equals(shown.owner())) {
            player.sendMessage(labels.field("initial.owner"));
            return;
        }
        if (!CropField.reachable(player, soil) || field.busy(soil, instance)) {
            player.sendMessage(labels.field("initial.changed"));
            return;
        }
        var actor = players.referenceOf(player);
        var page = new Page(actor, FoliaBlockPosition.capture(soil), instance, requireNonNull(shown.element()));
        menus.openSession(actor, "", viewer -> new FoliaMenu(text(labels.field("initial.monitor")), 3,
                        layout(page, viewer, System.currentTimeMillis())))
                .thenCompose(session -> menus.watchForViewer(actor, session.id(), null,
                        refresh -> subscribe(page, refresh), viewer -> refresh(page, viewer)))
                .whenComplete((ignored, failure) -> {
                    if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                        logger.error("育种田", "打开噬元种管理界面失败。", TaskFuture.unwrapException(failure));
                    }
                });
    }

    /**
     * 一次登录内的单株视图。只有田间通知要求重读，倒计时按当前段快照更新。
     * 页面状态只在玩家实体域使用，其他执行域仅标记变化和请求刷新。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private static final class Page {
        private final FoliaOnlinePlayerRef actor;
        private final FoliaBlockPosition position;
        private final FoliaBlockInstance instance;
        private final UUID plantId;
        private final StageScope deadlines = new StageScope();
        private final AtomicBoolean dirty = new AtomicBoolean(true);
        private ElementPlant plant;
        private long confirmRevision = -1;
        private Runnable signal;
        private @Nullable CompletableFuture<Void> timer;

        Page(FoliaOnlinePlayerRef actor, FoliaBlockPosition position, FoliaBlockInstance instance, ElementPlant plant) {
            this.actor = actor;
            this.position = position;
            this.instance = instance;
            this.plant = plant;
            plantId = plant.origin().plantId();
        }
    }

    /** 原窗口失效时一同撤回田间通知和下次倒计时。 */
    private AutoCloseable subscribe(Page page, Runnable refresh) {
        page.signal = refresh;
        var fields = field.watch(page.position, () -> {
            page.dirty.set(true);
            refresh.run();
        });
        return () -> {
            try (fields; page.deadlines) {
                // 关窗和换页共享同一组资源。
            }
        };
    }

    /** 持区与加载状态先于取块，玩家不得通过旧窗操作异地或重放后的田。 */
    private @Nullable Block soil(Page page, Player viewer) {
        var world = viewer.getWorld();
        if (!page.position.worldId().equals(world.getUID())
                || !Bukkit.isOwnedByCurrentRegion(world, page.position.chunkX(), page.position.chunkZ())
                || !world.isChunkLoaded(page.position.chunkX(), page.position.chunkZ())) {
            return null;
        }
        var block = world.getBlockAt(page.position.x(), page.position.y(), page.position.z());
        return block.getType() == page.instance.carrier() && blocks.find(block).filter(page.instance::equals).isPresent()
                && CropField.reachable(viewer, block) && !field.busy(block, page.instance) ? block : null;
    }

    /** 首次订阅后重读，防止打开和订阅之间错过一次入账。 */
    private Map<Integer, FoliaMenuButton> refresh(Page page, Player viewer) {
        if (page.timer != null) {
            page.timer.cancel(false);
            page.timer = null;
        }
        long now = System.currentTimeMillis();
        if (page.dirty.getAndSet(false)) {
            var block = soil(page, viewer);
            var current = block == null ? null : field.read(block, page.instance);
            if (current == null || !page.actor.uuid().equals(current.owner()) || current.element() == null
                    || !page.plantId.equals(current.element().origin().plantId())) {
                viewer.closeInventory();
                throw new CancellationException("噬元种管理目标已变或不再可达。");
            }
            page.plant = current.element();
        }
        if (page.plant.running() != null && page.plant.running().endsAt() > now) {
            long delay = (page.plant.running().endsAt() - now - 1) % 1000 + 1;
            page.timer = page.deadlines.track(execution.runForPlayerLater(page.actor, Math.ceilDiv(delay, 50),
                    ignored -> page.signal.run()));
            page.timer.whenComplete((ignored, failure) -> {
                if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                    logger.error("育种田", "更新噬元种剩余时间失败。", TaskFuture.unwrapException(failure));
                }
            });
        }
        return layout(page, viewer, now);
    }

    /** 第一行显示品系、阶段和实存，第二行用六种真实邻格材料选择，最后一行安排原株用途。 */
    private Map<Integer, FoliaMenuButton> layout(Page page, Player viewer, long now) {
        var journal = new CropJournal(menus.hasMenuResources(viewer), labels, items);
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        var shown = page.plant;
        var seed = shown.origin().seed();
        var type = breeding.species(seed.species());
        var details = new ArrayList<>(labels.seedLore(type, seed));
        var readings = new ElementReadings(labels);
        details.add(readings.rank(shown.origin()));
        var direction = shown.origin().direction();
        if (direction != null) {
            details.add(journal.line(direction.full() ? "legacy.inherit" : "legacy.direction",
                    Map.of("from", readings.item(direction.from()), "to", readings.item(direction.to()))));
        }
        buttons.put(1, journal.crop(type, type.model(seed), text(type.seedName(), labels.name), details));
        var status = new ArrayList<Component>();
        String title;
        if (shown.running() != null) {
            var stage = labels.field(STAGES.get(shown.completed()));
            long seconds = Math.max(0L, Math.ceilDiv(shown.running().endsAt() - now, 1000L));
            title = labels.field("initial.stage", Map.of("stage", stage,
                    "time", labels.field("initial.duration", Map.of("seconds", seconds))));
            if (shown.pauseAfter()) {
                status.add(journal.line("initial.pending", Map.of("stage", stage)));
            }
        } else if (shown.mature()) {
            title = labels.field("initial.mature");
        } else {
            title = labels.field(shown.pauseAfter() ? "initial.paused" : "initial.sampling");
            status.add(journal.line(STAGES.get(shown.completed())));
        }
        if (shown.reserved()) {
            status.add(text(labels.field("initial.reserve"), labels.warning));
        }
        buttons.put(4, journal.button(Icon.HOURGLASS, text(title, labels.name), status.toArray(Component[]::new)));
        var total = shown.stock().occupied();
        var stock = labels.field("initial.stock", Map.of("stored", total.stripTrailingZeros().toPlainString(),
                "capacity", shown.origin().capacity()));
        var stockLines = new ArrayList<Component>();
        var selected = new ArrayList<String>(SOURCES.size());
        var income = shown.income();
        boolean confirming = page.confirmRevision == shown.revision();
        boolean borrowing = loans.active(page.plantId);
        for (int i = 0; i < SOURCES.size(); i++) {
            var element = labels.field("initial.element" + i);
            var amount = labels.field("initial.amount", Map.of("element", element,
                    "value", shown.stored().get(i).stripTrailingZeros().toPlainString()));
            stockLines.add(text(amount, labels.body));
            boolean enabled = (shown.absorbMask() & (1 << i)) != 0;
            if (enabled) {
                selected.add(element);
            }
            var lines = new ArrayList<Component>();
            lines.add(journal.line(enabled ? "initial.on" : "initial.off"));
            if (shown.running() != null) {
                var gain = labels.field("initial.amount", Map.of("element", element,
                        "value", income.get(i).stripTrailingZeros().toPlainString()));
                lines.add(journal.line("initial.supply", Map.of("items", gain)));
                lines.add(journal.line("initial.next"));
            }
            if (!confirming) {
                lines.add(journal.line("initial.change"));
            }
            var button = FoliaMenuButton.named(SOURCES.get(i), text(amount, enabled ? labels.action : labels.body), lines);
            buttons.put(SLOTS.get(i), confirming ? button : button.withPlayerStage((click, player) ->
                    act(page, click, player, shown, borrowing)));
        }
        readings.append(stockLines, shown.stock(), true);
        buttons.put(7, journal.button(Icon.BASKET, text(stock, labels.name), stockLines.toArray(Component[]::new)));
        buttons.put(13, journal.button(Icon.GENES, text(labels.field("initial.absorb"), labels.name),
                journal.line("initial.source"), journal.line("initial.skip")));
        if (confirming) {
            buttons.put(25, journal.button(Icon.BACK, text(labels.field("initial.cancel"), labels.action))
                    .withPlayerAction((click, player) -> {
                        page.confirmRevision = -1;
                        page.signal.run();
                    }));
            buttons.put(22, journal.button(Icon.ACTION_CONFIRM, text(labels.field("initial.confirmTake"), labels.danger),
                    journal.line("initial.carry"), journal.line("initial.revoke"))
                    .withPlayerStage((click, player) -> act(page, click, player, shown, borrowing)));
            return buttons;
        }
        if (shown.running() != null) {
            var pause = labels.field(shown.pauseAfter() ? "initial.unpause" : "initial.pause");
            buttons.put(19, journal.button(Icon.HOURGLASS, text(pause, labels.action))
                    .withPlayerStage((click, player) -> act(page, click, player, shown, borrowing)));
        } else if (shown.mature() || shown.pauseAfter()) {
            if (shown.mature() && shown.full()) {
                buttons.put(19, journal.button(Icon.SPROUT, text(labels.field("initial.full"), labels.body)));
            } else {
                String key = shown.mature() ? "initial.renew" : "initial.resume";
                var hints = new ArrayList<Component>(2);
                hints.add(journal.line(shown.mature() ? "initial.renewHint" : "initial.source"));
                if (shown.mature()) {
                    var elements = selected.isEmpty() ? labels.field("initial.none")
                            : String.join(labels.messages.text("guide.teaneko.trait.separator"), selected);
                    hints.add(journal.line("initial.renewSelection", Map.of("elements", elements)));
                }
                buttons.put(19, journal.button(Icon.SPROUT, text(labels.field(key), labels.action),
                                hints.toArray(Component[]::new))
                        .withPlayerStage((click, player) -> act(page, click, player, shown, borrowing)));
            }
            var take = labels.field(shown.mature() ? "initial.stop" : "initial.take");
            buttons.put(25, journal.button(Icon.BASKET, text(take, labels.action),
                    journal.line("initial.carry"), journal.line("initial.revoke"))
                    .withPlayerAction((click, player) -> {
                        if (click.click() == ClickType.LEFT && page.signal != null) {
                            page.confirmRevision = shown.revision();
                            page.signal.run();
                        }
                    }));
        }
        if (shown.mature()) {
            buttons.put(23, journal.button(Icon.GENES, text(labels.field("legacy.manage"), labels.action),
                    journal.line("legacy.sacrifice")).withPlayerStage((click, player) ->
                    act(page, click, player, shown, borrowing)));
            var wind = ElementPlant.WIND_COST;
            var missing = wind.subtract(shown.stock().available("wind"));
            var hint = borrowing ? journal.line("initial.waiting")
                    : missing.signum() > 0 ? journal.line("initial.noWind", Map.of("missing",
                            missing.stripTrailingZeros().toPlainString())) : journal.line("initial.select");
            var borrow = labels.field(borrowing ? "initial.cancelBorrow" : "initial.borrow");
            var button = journal.button(Icon.FIELD_POLLEN, text(borrow, labels.action), hint,
                    journal.line("initial.wind", Map.of("wind", wind)), journal.line("initial.range"));
            buttons.put(21, missing.signum() > 0 && !borrowing ? button
                    : button.withPlayerStage((click, player) -> act(page, click, player, shown, borrowing)));
        }
        return buttons;
    }

    /** 点击绑定所见的修订和原动作。关窗可能触发其他监听，因此跳转或交付先关窗再复核原田。 */
    private CompletionStage<Void> act(Page page, FoliaMenuClick click, Player player,
                                      ElementPlant shown, boolean borrowing) {
        if (click.click() != ClickType.LEFT || page.deadlines.isClosed() || !page.actor.equals(click.player())) {
            return CompletableFuture.completedFuture(null);
        }
        boolean take = click.slot() == 22;
        boolean borrow = click.slot() == 21;
        if (take || borrow && !borrowing) {
            player.closeInventory();
        }
        var block = soil(page, player);
        long now = System.currentTimeMillis();
        var plot = block == null ? null : field.current(block, page.instance, now);
        if (plot == null || !page.actor.uuid().equals(plot.owner()) || plot.element() == null
                || !page.plantId.equals(plot.element().origin().plantId()) || shown.revision() != plot.element().revision()
                || borrowing != loans.active(page.plantId) || take && page.confirmRevision != shown.revision()) {
            player.sendMessage(labels.field("initial.changed"));
            return CompletableFuture.completedFuture(null);
        }
        if (supply.bound(block, page.instance, page.actor.uuid(), page.plantId)) {
            player.sendMessage(labels.field("legacy.busy"));
            return CompletableFuture.completedFuture(null);
        }
        if (click.slot() == 23) {
            if (borrowing) {
                player.sendMessage(labels.field("legacy.busy"));
            } else {
                stockMenu.open(player, block, page.instance, shown);
            }
            return CompletableFuture.completedFuture(null);
        }
        if (take) {
            loans.cancel(page.plantId);
            return transfers.take(player, block, page.instance, page.plantId, shown.revision()).thenCompose(outcome -> {
                String key = switch (outcome) {
                    case COMMITTED -> "initial.taken";
                    case FULL -> "initial.bagFull";
                    case REJECTED -> "initial.changed";
                    case UNCERTAIN -> "initial.check";
                };
                return execution.runForPlayer(page.actor, current -> current.sendMessage(labels.field(key)));
            });
        }
        if (borrow) {
            if (borrowing) {
                loans.cancel(page.plantId);
                player.sendMessage(labels.field("initial.cancelled"));
            } else {
                loans.select(player, block, page.instance, plot);
            }
            return CompletableFuture.completedFuture(null);
        }
        ElementPlant next;
        if (click.slot() == 19) {
            if (shown.running() != null) {
                next = shown.withPauseAfter(!shown.pauseAfter());
            } else {
                if (shown.mature()) {
                    if (borrowing) {
                        player.sendMessage(labels.field("legacy.busy"));
                        return CompletableFuture.completedFuture(null);
                    }
                    return practice.renew(player, block, page.instance, shown);
                }
                var env = ElementEnvironment.capture(block, shown.origin());
                if (env == null) {
                    player.sendMessage(labels.field("initial.check"));
                    return CompletableFuture.completedFuture(null);
                }
                next = shown.start(now, env, breeding, page.actor.uuid(), false, false, null);
            }
        } else {
            next = shown.withAbsorbMask(shown.absorbMask() ^ (1 << SLOTS.indexOf(click.slot())));
        }
        loans.cancel(page.plantId);
        field.updateElement(block, page.instance, plot.planted(page.actor.uuid(), next), now);
        return CompletableFuture.completedFuture(null);
    }
}
