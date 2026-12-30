package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.jspecify.annotations.Nullable;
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
import org.zexnocs.teaneko.mc.feature.breeding.ElementPractice.Status;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionStage;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static net.kyori.adventure.text.Component.text;

/**
 * 成熟闲株的留用、合拆和解种预览。每次操作在原窗重算一份整株后像，确认只提交所见修订。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
@org.springframework.stereotype.Component
record ElementStockMenu(CropField field, ElementGeneration generation, ElementPractice practice,
                        ElementSupply supply, PollenLoans loans, FoliaMenuService menus,
                        FoliaExecutionService execution, FoliaPlayerDirectory players, FoliaBlockService blocks,
                        IFoliaItemRegistry items, CropLabels labels, ILogger logger) {
    /**
     * 四个原窗操作。只有解种会消耗整株。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private enum Action {
        KEEP(1, Icon.SHIELD, "legacy.keep"),
        FUSE(3, Icon.GENES, "legacy.fuse"),
        SPLIT(5, Icon.SHEARS, "legacy.split"),
        SACRIFICE(7, Icon.TRAIT_LEGACY, "legacy.sacrifice");

        final int slot;
        final Icon icon;
        final String key;

        Action(int slot, Icon icon, String key) {
            this.slot = slot;
            this.icon = icon;
            this.key = key;
        }
    }

    /**
     * 绑定打开时的原田和整株。窗口及异步回执都不保留玩家、方块或物品引用。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private record Target(FoliaOnlinePlayerRef actor, FoliaBlockPosition pos, FoliaBlockInstance instance,
                          long epoch, ElementPlant plant) {
    }

    /**
     * 本人已核准的原株进入预览，供给中或已借粉的原株须先撤销授权。
     *
     * @param player 玩家实体域内的操作者
     * @param soil 当前可触及的育种田
     * @param instance 田实例
     * @param plant 管理窗口所见的原株
     */
    void open(Player player, Block soil, FoliaBlockInstance instance, ElementPlant plant) {
        var target = new Target(players.referenceOf(player), FoliaBlockPosition.capture(soil), instance,
                field.epoch(instance), plant);
        if (!available(player, soil, target)) {
            return;
        }
        menus.openForViewer(target.actor(), "", viewer -> new FoliaMenu(text(labels.field("legacy.manage")), 3,
                layout(viewer, target, Action.KEEP, 0, null, 0))).whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.error("育种田", "打开噬元种库存菜单失败。", TaskFuture.unwrapException(failure));
            }
        });
    }

    /** 进入和关窗后复核同一原田、修订与授权，供株或借粉不得和本次确认共用库存。 */
    private boolean available(Player player, Block soil, Target target) {
        var instance = target.instance();
        var actor = target.actor();
        var plant = target.plant();
        if (!plant.mature() || !actor.equals(players.referenceOf(player)) || !CropField.reachable(player, soil)
                || soil.getType() != instance.carrier() || blocks.find(soil).filter(instance::equals).isEmpty()
                || field.epoch(instance) != target.epoch() || field.busy(soil, instance)) {
            player.sendMessage(labels.field("initial.changed"));
            return false;
        }
        var plot = field.read(soil, instance);
        if (!actor.uuid().equals(plot.owner()) || !plant.equals(plot.element())) {
            player.sendMessage(labels.field("initial.changed"));
            return false;
        }
        var id = plant.origin().plantId();
        if (loans.active(id) || supply.bound(soil, instance, actor.uuid(), id)) {
            player.sendMessage(labels.field("legacy.busy"));
            return false;
        }
        return true;
    }

    /** 切页和换目标都从原株重算。留用调到目标总量，合拆调本次份数。 */
    private Map<Integer, FoliaMenuButton> layout(Player viewer, Target target, Action action,
                                                int page, @Nullable String selected, int count) {
        var plant = target.plant();
        var origin = plant.origin();
        var stock = plant.stock();
        var names = new ElementReadings(labels);
        var journal = new CropJournal(menus.hasMenuResources(viewer), labels, items);
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        for (var mode : Action.values()) {
            var title = text(labels.field(mode.key), mode == action ? labels.action : labels.body);
            var button = mode == Action.SACRIFICE
                    ? journal.button(mode.icon, title, journal.line("legacy.teacher"), journal.line("legacy.teacherMore"))
                    : journal.button(mode.icon, title, journal.line("legacy.adjust"));
            buttons.put(mode.slot, button.withAction(click ->
                    menus.updateForViewer(click.player(), click.sessionId(), null,
                            current -> layout(current, target, mode, 0, null, 0))));
        }
        buttons.put(25, journal.button(Icon.BACK, text(labels.field("initial.cancel"), labels.body))
                .withPlayerAction((click, player) -> player.closeInventory()));
        if (action == Action.SACRIFICE) {
            var status = practice.status(target.actor().uuid());
            boolean canSacrifice = status == Status.NONE && plant.canTeach(target.actor().uuid());
            var title = canSacrifice ? text(labels.field("legacy.loss"), labels.danger)
                    : text(labels.field("initial.stock", Map.of("stored", stock.occupied().stripTrailingZeros().toPlainString(),
                            "capacity", origin.capacity())), labels.name);
            var details = new ArrayList<Component>();
            details.add(names.rank(origin));
            names.append(details, stock, false);
            buttons.put(11, journal.button(Icon.BASKET, title, details.toArray(Component[]::new)));
            var message = switch (status) {
                case LEARNED -> "legacy.learned";
                case TRIAL -> "legacy.trial";
                case PRACTICE -> "legacy.pending";
                case BUSY -> "initial.check";
                case NONE -> "legacy.teacher";
            };
            var hints = new ArrayList<Component>();
            if (status == Status.NONE) {
                hints.add(journal.line("legacy.teacherMore"));
                hints.add(journal.line("legacy.chance", Map.of("chance", ElementPractice.TRIAL_PERCENT)));
            } else if (status == Status.PRACTICE || status == Status.TRIAL) {
                hints.add(journal.line("legacy.practiceNext"));
            }
            if (status != Status.LEARNED && status != Status.BUSY) {
                hints.add(journal.line("legacy.learn"));
                hints.add(journal.line("legacy.learnMore"));
            }
            buttons.put(15, journal.button(Icon.TRAIT_LEGACY, text(labels.field(message), labels.name),
                    hints.toArray(Component[]::new)));
            if (canSacrifice) {
                buttons.put(22, journal.button(Icon.ACTION_CONFIRM, text(labels.field("legacy.giveUp"), labels.danger),
                                journal.line("legacy.loss"), journal.line("legacy.pending"))
                        .withPlayerStage((click, player) -> confirm(click, player, target, null)));
            }
            return buttons;
        }

        var options = ElementStock.ITEMS.stream().filter(id -> switch (action) {
            case KEEP -> stock.amount(id).compareTo(BigDecimal.ONE) >= 0;
            case FUSE -> ElementStock.tier(id) > 0 && ElementStock.tier(id) <= origin.tier();
            case SPLIT -> stock.compounds().containsKey(id);
            case SACRIFICE -> false;
        }).toList();
        if (options.isEmpty()) {
            buttons.put(13, journal.button(Icon.BASKET, text(labels.field("legacy.blocked"), labels.warning)));
            return buttons;
        }
        int pages = Math.ceilDiv(options.size(), 6);
        if (pages > 1) {
            buttons.put(16, journal.button(Icon.BACK, text(labels.field("legacy.page",
                            Map.of("page", page + 1, "pages", pages)), labels.action))
                    .withAction(click -> menus.updateForViewer(click.player(), click.sessionId(), null,
                            current -> layout(current, target, action, (page + 1) % pages, null, 0))));
        }
        for (int i = 0; i < 6 && page * 6 + i < options.size(); i++) {
            var id = options.get(page * 6 + i);
            int initial = action == Action.KEEP ? stock.reserves().getOrDefault(id, 0) : 0;
            int value = id.equals(selected) ? count : initial;
            var title = labels.field("initial.amount", Map.of("element", names.item(id), "value", value));
            buttons.put(10 + i, journal.button(action.icon, text(title, id.equals(selected) ? labels.action : labels.body),
                    names.available(stock, id), journal.line("legacy.adjust")).withAction(click -> {
                if (!click.click().isLeftClick() && !click.click().isRightClick()) {
                    return completedFuture(null);
                }
                int limit = switch (action) {
                    case KEEP -> stock.amount(id).intValue();
                    case SPLIT -> stock.available(id).intValue();
                    default -> origin.capacity();
                };
                int step = click.click().isShiftClick() ? 8 : 1;
                int next = Math.clamp(value + (click.click().isLeftClick() ? step : -step), 0, limit);
                return menus.updateForViewer(click.player(), click.sessionId(), null,
                        current -> layout(current, target, action, page, id, next));
            }).withShiftClicks());
        }
        if (selected == null) {
            return buttons;
        }
        ElementStock after;
        if (action == Action.KEEP) {
            var reserves = new HashMap<>(stock.reserves());
            if (count == 0) {
                reserves.remove(selected);
            } else {
                reserves.put(selected, count);
            }
            after = new ElementStock(stock.loose(), stock.compounds(), reserves);
        } else {
            after = stock.convert(selected, count, action == Action.SPLIT, origin.tier(), origin.capacity());
        }
        if (after == null || stock.equals(after)) {
            buttons.put(22, journal.button(Icon.TRAIT_LOCKED, text(labels.field("legacy.blocked"), labels.warning)));
            return buttons;
        }
        var preview = new ArrayList<Component>();
        if (action == Action.KEEP) {
            preview.add(text(names.item(selected), labels.name));
            preview.add(names.available(after, selected));
        } else {
            var costs = new ArrayList<String>();
            var gains = new ArrayList<String>();
            for (var id : ElementStock.ITEMS) {
                var change = after.amount(id).subtract(stock.amount(id));
                if (change.signum() != 0) {
                    var line = labels.field("initial.amount", Map.of("element", names.item(id),
                            "value", change.abs().stripTrailingZeros().toPlainString()));
                    (change.signum() > 0 ? gains : costs).add(line);
                }
            }
            var separator = labels.messages.text("guide.teaneko.trait.separator");
            preview.add(journal.line("legacy.exchange", Map.of("cost", String.join(separator, costs),
                    "gain", String.join(separator, gains))));
        }
        preview.add(journal.line("initial.stock", Map.of("stored", after.occupied().stripTrailingZeros().toPlainString(),
                "capacity", origin.capacity())));
        buttons.put(22, journal.button(Icon.ACTION_CONFIRM, text(labels.field("legacy.apply"), labels.action),
                        preview.toArray(Component[]::new))
                .withPlayerStage((click, player) -> confirm(click, player, target, after)));
        return buttons;
    }

    /** 空后像只由明确的舍株确认触发。其他操作交付一份已核对容量和留量的整株后像。 */
    private CompletionStage<Void> confirm(FoliaMenuClick click, Player player, Target target, @Nullable ElementStock after) {
        if (click.click() != ClickType.LEFT || !target.actor().equals(click.player())) {
            return completedFuture(null);
        }
        player.closeInventory();
        var pos = target.pos();
        var world = player.getWorld();
        if (!pos.worldId().equals(world.getUID()) || !Bukkit.isOwnedByCurrentRegion(world, pos.chunkX(), pos.chunkZ())
                || !world.isChunkLoaded(pos.chunkX(), pos.chunkZ())) {
            player.sendMessage(labels.field("initial.changed"));
            return completedFuture(null);
        }
        var soil = world.getBlockAt(pos.x(), pos.y(), pos.z());
        if (!available(player, soil, target)) {
            return completedFuture(null);
        }
        var plant = target.plant();
        if (after == null && (practice.status(target.actor().uuid()) != Status.NONE
                || !plant.canTeach(target.actor().uuid()))) {
            player.sendMessage(labels.field("initial.changed"));
            return completedFuture(null);
        }
        var result = after == null ? generation.sacrifice(player, soil, target.instance(), plant)
                : generation.change(player, soil, target.instance(), plant, plant.withStock(after));
        return result.thenCompose(outcome -> execution.runForPlayer(target.actor(), viewer -> {
            var key = switch (outcome) {
                case COMMITTED -> after != null ? "legacy.applied"
                        : practice.status(target.actor().uuid()) == Status.TRIAL ? "legacy.trial" : "legacy.pending";
                case UNCERTAIN -> "initial.check";
                default -> "initial.changed";
            };
            viewer.sendMessage(labels.field(key));
            if (outcome == Outcome.COMMITTED && after == null) {
                viewer.sendMessage(labels.field("legacy.practiceNext"));
            }
        }));
    }
}
