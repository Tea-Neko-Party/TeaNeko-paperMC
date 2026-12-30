package org.zexnocs.teaneko.mc.feature.workshop.recycler;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaChangeListeners;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaDepositMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.api.FoliaMenuSkin;
import org.zexnocs.teaneko.mc.feature.breeding.CropLabels.SeedLines;
import org.zexnocs.teaneko.mc.feature.workshop.api.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;
import static org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton.described;
import static org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton.named;
import static org.zexnocs.teaneko.mc.feature.workshop.recycler.RecyclerRecords.*;
import static org.zexnocs.teaneko.mc.feature.workshop.recycler.RecyclerStock.CAPACITY;
import static org.zexnocs.teaneko.mc.feature.workshop.recycler.RecyclerStock.THRESHOLD;

/**
 * 回收机在同一窗口原槽选料、预估并确认，放弃余量另行确认。只有不可变凭据进入同主队列。
 * 弃余复核也留在原窗，首次订阅就绪后才开放操作。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.14.0
 */
@TeaNekoInitializer(dependsOn = {FoliaMenuService.class, RecyclerInputs.class})
final class RecyclerPanel implements IWorkshopObserver, ITeaNekoInitializer, Listener {
    private static final String PREFIX = "recycler.teaneko.";
    private static final FoliaMenuSkin MAIN_SKIN = new FoliaMenuSkin(new NamespacedKey("teaneko", "recycler_live"), 3);
    private static final int DEPOSIT = 10;
    private static final int EXACT = 20;

    private final RegistrationSlot<Listener> listener = new RegistrationSlot<>("回收机选料", HandlerList::unregisterAll);
    private final FoliaChangeListeners<UUID> machines = new FoliaChangeListeners<>();
    private final FoliaChangeListeners<UUID> selectors = new FoliaChangeListeners<>();
    private final IWorkshop workshop;
    private final RecyclerInputs inputs;
    private final IFoliaItemRegistry items;
    private final FoliaMenuService menus;
    private final FoliaExecutionService execution;
    private final FoliaMessages messages;
    private final ILogger logger;

    RecyclerPanel(IWorkshop workshop, RecyclerInputs inputs, IFoliaItemRegistry items, FoliaMenuService menus,
                  FoliaExecutionService execution, RecyclerContent content, ILogger logger) {
        this.workshop = workshop;
        this.inputs = inputs;
        this.items = items;
        this.menus = menus;
        this.execution = execution;
        messages = content.messages;
        this.logger = logger;
    }

    /** {@inheritDoc} */
    @Override
    public void initialize(JavaPlugin plugin) {
        listener.register(() -> this, events -> plugin.getServer().getPluginManager().registerEvents(events, plugin));
    }

    /** 只通知正在查看回收机主窗的玩家，忽略装备和副手。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onSlotChange(PlayerInventorySlotChangeEvent event) {
        if (event.getSlot() >= 0 && event.getSlot() < 36) {
            selectors.changed(event.getPlayer().getUniqueId());
        }
    }

    /** {@inheritDoc} */
    @Override
    public void changed(MachineRef ref, Change change) {
        if (MACHINE.equals(ref.type())) {
            machines.changed(ref.instanceId());
        }
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        listener.close();
        selectors.close();
        machines.close();
    }

    /**
     * 凑枚时，没选够可以直接改点另一格。报过价后若原槽失效，则结束这次选择，不能自动改扣。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private enum Mode {
        NORMAL, PICK_PRODUCT, QUOTED
    }

    /**
     * 主窗只在实体域替换快照、投料方式和待弃余凭据。机器通知可跨域合并，卸载重载也撤回旧预估。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.10.0
     * @version MC-1.14.0
     */
    private static final class MainView {
        private final AtomicLong notifications = new AtomicLong();
        private Mode mode = Mode.NORMAL;
        private @Nullable Page page;
        private @Nullable Page discard;
    }

    /**
     * 选料和弃余只对当前加载代次、当前修订有效，不能等异步通知到达后才撤销确认。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.9.0
     * @version MC-1.11.0
     */
    private record Page(MachineRef ref, long revision, long loadEpoch, RecyclerStock stock, long notifications) {
        /** 选料到确认之间既不能换机，也不能把旧选料套在新的库存上。 */
        private boolean current(long latest, IWorkshop workshop) {
            return notifications == latest && revision == workshop.revision(ref)
                    && loadEpoch >= 0 && loadEpoch == workshop.loadEpoch(ref);
        }
    }

    /**
     * 原料始终保留完整单件组件和原整叠数量，右键选一件也不放宽复核。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.10.0
     */
    private record Selection(Page page, int slot, int count, int amount, StackSample input,
                             RecyclerInputs.Ingredient ingredient, StackSample amber) {
    }

    /** 机器失效或玩家失去权限时，立即关闭窗口并终止本次绘制。 */
    private void authorize(Player viewer, MachineRef ref) {
        if (!workshop.authorized(viewer, ref)) {
            viewer.sendMessage(text(messages.text("workshop.teaneko.error.denied"), RED));
            viewer.closeInventory();
            throw new CancellationException("回收机已离线或玩家失去权限。");
        }
    }

    private Component hint(String name) {
        return text(messages.text(PREFIX + name), WHITE);
    }

    private Component progress(long value) {
        return text(messages.format(PREFIX + "progress", Map.of("progress", value, "threshold", THRESHOLD)), GOLD);
    }

    /** 开窗时先授权再订阅本机和玩家背包，弃余复核不更换窗口或重复注册。 */
    void open(MachineRef ref, FoliaOnlinePlayerRef player) {
        var view = new MainView();
        var menu = new FoliaDepositMenu<Selection>(Set.of(DEPOSIT),
                (viewer, source) -> select(ref, view, viewer, source),
                (viewer, selected) -> draw(ref, view, viewer, selected));
        menus.openSession(player, "", viewer -> {
            authorize(viewer, ref);
            var name = messages.format(PREFIX + "exact.title", Map.of("name", messages.text("item.teaneko.recycler.name")));
            var caption = MAIN_SKIN.title(text(name), MAIN_SKIN.rows(), menus.hasMenuResources(viewer));
            return new FoliaMenu(caption, MAIN_SKIN.rows(), Map.of());
        }).thenCompose(session ->
                menus.watchDepositForViewer(player, session.id(), null, signal -> {
                    var machine = machines.watch(ref.instanceId(), () -> {
                        view.notifications.incrementAndGet();
                        signal.run();
                    });
                    try {
                        var inventory = selectors.watch(player.uuid(), signal);
                        return () -> {
                            try {
                                inventory.close();
                            } finally {
                                machine.close();
                            }
                        };
                    } catch (RuntimeException failure) {
                        try {
                            machine.close();
                        } catch (Exception cleanup) {
                            failure.addSuppressed(cleanup);
                        }
                        throw failure;
                    }
                }, menu)).whenComplete((ignored, error) -> {
            if (error != null && !(TaskFuture.unwrapException(error) instanceof CancellationException)) {
                logger.error("猫猫工坊", "打开回收机失败：" + ref, TaskFuture.unwrapException(error));
            }
        });
    }

    /** 只识别选中的原槽副本。凑枚用投前余点定量，不足时保留待选意图，不切回整叠或借用旁格。 */
    private @Nullable Selection select(MachineRef ref, MainView view, Player viewer,
                                       FoliaDepositMenu.Selection source) {
        authorize(viewer, ref);
        if (view.discard != null) {
            return null;
        }
        var page = view.page;
        if (page == null || !page.current(view.notifications.get(), workshop)) {
            viewer.sendMessage(hint("changed").color(RED));
            return null;
        }
        if (page.stock.productCount() == CAPACITY) {
            viewer.sendMessage(hint("full").color(RED));
            return null;
        }
        boolean exact = view.mode == Mode.PICK_PRODUCT;
        if (exact && source.click() != ClickType.LEFT) {
            viewer.sendMessage(hint("exact.right").color(RED));
            return null;
        }
        var stack = source.stack();
        var ingredient = inputs.identify(stack);
        if (ingredient == null) {
            viewer.sendMessage(hint(exact ? "exact.product" : "none").color(RED));
            return null;
        }
        int amount = exact ? page.stock.amountToNext(ingredient.value()) : source.amount();
        if (amount == 0) {
            viewer.sendMessage(hint("exact.product").color(RED));
            return null;
        }
        if (amount > source.count()) {
            viewer.sendMessage(text(messages.format(PREFIX + "exact.short", Map.of("count", source.count(),
                    "need", amount, "missing", amount - source.count())), RED));
            return null;
        }
        long total = page.stock.total(ingredient.value(), amount);
        long produced = total / THRESHOLD;
        long overflow = page.stock.productCount() + produced - CAPACITY;
        if (overflow > 0) {
            viewer.sendMessage(text(messages.format(PREFIX + "free_space", Map.of("amount", overflow)), RED));
        } else if (exact) {
            view.mode = Mode.QUOTED;
            viewer.sendMessage(text(messages.format(PREFIX + "exact.before", Map.of("before", source.count(),
                    "amount", amount, "after", source.count() - amount, "current", page.stock.progress(),
                    "yield", produced, "progress", total % THRESHOLD)), YELLOW));
        } else {
            var warning = text(messages.format(PREFIX + "before", Map.of("amount", amount,
                    "yield", produced, "progress", total % THRESHOLD)), YELLOW);
            if (ingredient.value().tier() < 0 && amount == source.count()) {
                warning = warning.appendNewline().append(hint("seed_empty").color(RED));
            }
            viewer.sendMessage(warning);
        }
        var existing = page.stock.product();
        var amber = existing == null ? StackSample.of(items.create(AMBER, 1)) : existing;
        return new Selection(page, source.slot(), source.count(), amount, StackSample.of(stack), ingredient, amber);
    }

    /** 预估不覆盖实存出口。仅在没有选料和成品时保留独立弃余入口。 */
    private Map<Integer, FoliaMenuButton> draw(MachineRef ref, MainView view, Player viewer,
                                               @Nullable Selection selected) {
        authorize(viewer, ref);
        long notifications = view.notifications.get();
        long loadEpoch = workshop.loadEpoch(ref);
        long revision = workshop.revision(ref);
        var stock = workshop.read(ref, FIELD, RecyclerStock.class, RecyclerStock.empty());
        var page = new Page(ref, revision, loadEpoch, stock, notifications);
        if (!page.current(view.notifications.get(), workshop)) {
            view.page = null;
            return Map.of(13, named(Material.CLOCK, text(messages.text("workshop.teaneko.error.busy"), YELLOW)));
        }
        view.page = page;
        boolean quoted = selected != null && page.equals(selected.page);
        if (view.mode == Mode.QUOTED && !quoted) {
            view.mode = Mode.NORMAL;
            viewer.sendMessage(hint("changed").color(RED));
        }
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        boolean textured = menus.hasMenuResources(viewer);
        int frame = (int) Math.ceilDiv(stock.progress() * 8, THRESHOLD);
        var details = new ArrayList<Component>();
        if (view.discard != null) {
            var original = view.discard;
            var warning = text(messages.format(PREFIX + "discard_warning", Map.of("progress", original.stock.progress())), RED);
            buttons.put(21, icon("button_cancel", Material.ARROW, textured, hint("cancel"))
                    .withPlayerAction((click, owner) -> {
                        authorize(owner, ref);
                        if (click.click() == ClickType.LEFT) {
                            view.discard = null;
                        }
                    }));
            buttons.put(23, !page.equals(original) ? named(Material.BARRIER, hint("changed"))
                    : icon("button_discard", Material.RED_DYE, textured, hint("discard_confirm"), warning)
                            .withPlayerStage((click, owner) -> {
                                authorize(owner, ref);
                                if (click.click() != ClickType.LEFT || !original.equals(view.discard)
                                        || !original.current(view.notifications.get(), workshop)) {
                                    return completedFuture(null);
                                }
                                view.discard = null;
                                return submit(original, click, DISCARD, null);
                            }));
            details.add(warning);
        } else if (quoted) {
            preview(view, selected, buttons, details, textured);
        } else if (view.mode == Mode.PICK_PRODUCT) {
            buttons.put(DEPOSIT, stock.productCount() == CAPACITY ? named(Material.BARRIER, hint("full"))
                    : icon("ghost_recycler", Material.HOPPER, textured, hint("input"), hint("exact.prompt")));
            details.add(text(messages.format(PREFIX + "remaining", Map.of("remaining", THRESHOLD - stock.progress()))));
        } else {
            buttons.put(DEPOSIT, stock.productCount() == CAPACITY
                    ? named(Material.BARRIER, hint("full"), List.of(text(messages.format(PREFIX + "free_space",
                            Map.of("amount", 1)), RED).decoration(ITALIC, false)))
                    : icon("ghost_recycler", Material.HOPPER, textured, hint("input"),
                            hint("choose"), hint("batch"), hint("seed"), hint("product"), hint("origin")));
            details.add(text(messages.format(PREFIX + "remaining", Map.of("remaining", THRESHOLD - stock.progress()))));
            details.add(hint("rules"));
            details.add(hint("carry"));
            if (stock.productCount() < CAPACITY) {
                buttons.put(EXACT, named(Material.TARGET, hint("exact.open"), List.of(hint("exact.prompt")))
                        .withPlayerAction((click, owner) -> {
                            authorize(owner, ref);
                            if (click.click() == ClickType.LEFT && page.current(view.notifications.get(), workshop)) {
                                view.mode = Mode.PICK_PRODUCT;
                                owner.sendMessage(hint("exact.prompt").color(YELLOW));
                            }
                        }));
            }
            if (stock.productCount() == 0 && stock.progress() > 0 && ref.ownerId().equals(viewer.getUniqueId())) {
                var warning = text(messages.format(PREFIX + "discard_warning", Map.of("progress", stock.progress())), RED);
                buttons.put(22, icon("button_discard", Material.CAULDRON, textured, hint("discard"), warning)
                        .withPlayerAction((click, owner) -> {
                            authorize(owner, ref);
                            if (click.click() == ClickType.LEFT && page.current(view.notifications.get(), workshop)) {
                                view.discard = page;
                                owner.sendMessage(warning);
                            }
                        }));
            }
        }
        if (view.mode != Mode.NORMAL) {
            buttons.put(EXACT, icon("quota", Material.PAPER, textured, hint("exact.choose")));
        }
        if (quoted || view.mode == Mode.PICK_PRODUCT) {
            var cancel = hint(view.mode == Mode.NORMAL ? "reselect" : "exact.cancel");
            buttons.put(22, icon("button_cancel", Material.ARROW, textured, cancel)
                    .withPlayerAction((click, owner) -> {
                        authorize(owner, ref);
                        if (quoted || click.click() == ClickType.LEFT) {
                            view.mode = Mode.NORMAL;
                        }
                    }));
        }
        buttons.put(13, icon("recycler_" + frame, Material.EXPERIENCE_BOTTLE, textured,
                progress(stock.progress()), details.toArray(Component[]::new)));
        var capacity = text(messages.format(PREFIX + "capacity",
                Map.of("amount", stock.productCount(), "capacity", CAPACITY)));
        if (stock.product() != null) {
            var outlet = described(stock.product().item(stock.productCount()), capacity, hint("output.take"));
            buttons.put(16, view.discard != null ? outlet : outlet.withPlayerStage((click, owner) -> {
                authorize(owner, ref);
                view.mode = Mode.NORMAL;
                return submit(page, click, TAKE, null);
            }));
        } else {
            buttons.put(16, named(Material.CHEST, hint("output.empty"), List.of(capacity)));
        }
        return buttons;
    }

    /** 图形与实物分开创建。无包时仍提供相同读数和操作说明。 */
    private FoliaMenuButton icon(String model, Material fallback, boolean textured, Component name, Component... hints) {
        var item = WorkshopIcons.icon(model, fallback, textured);
        if (!item.editMeta(meta -> {
            meta.itemName(name);
            meta.lore(List.of(hints));
        })) {
            throw new IllegalStateException("无法创建回收机菜单图标：" + model);
        }
        return new FoliaMenuButton(item);
    }

    /** 原格只显示本笔代价和投后差额。计价明细留在进度格，超容不提供确认。 */
    private void preview(MainView view, Selection selected, Map<Integer, FoliaMenuButton> buttons,
                         List<Component> details, boolean textured) {
        var page = selected.page;
        var value = selected.ingredient.value();
        long total = page.stock.total(value, selected.amount);
        long produced = total / THRESHOLD;
        long balance = total % THRESHOLD;
        long overflow = page.stock.productCount() + produced - CAPACITY;
        int after = selected.count - selected.amount;
        var stack = selected.input.item(selected.amount);
        boolean exact = view.mode == Mode.QUOTED;
        if (exact) {
            var title = messages.format(PREFIX + "exact.submit", Map.of("amount", selected.amount));
            if (!stack.editMeta(meta -> meta.itemName(text(title, GOLD)))) {
                throw new IllegalStateException("无法标出回收机单格凑枚的交料数量。");
            }
        }
        var hints = new ArrayList<Component>();
        if (overflow > 0) {
            hints.add(text(messages.format(PREFIX + "free_space", Map.of("amount", overflow)), RED).decoration(ITALIC, false));
            hints.add(text(messages.format(PREFIX + "selected", Map.of("amount", selected.amount)), WHITE)
                    .decoration(ITALIC, false));
        } else {
            var source = selected.slot < 9
                    ? messages.format(PREFIX + "source.hotbar", Map.of("slot", selected.slot + 1))
                    : messages.format(PREFIX + "source.bag",
                            Map.of("row", selected.slot / 9, "column", selected.slot % 9 + 1));
            hints.add(text(messages.format(PREFIX + "preview.slot", Map.of("source", source, "before", selected.count,
                    "amount", selected.amount, "after", after)), WHITE).decoration(ITALIC, false));
            if (after == 0 && value.tier() < 0) {
                var warning = hint("seed_empty").color(RED).decoration(ITALIC, false);
                hints.add(warning);
                buttons.put(4, icon("seed_low", Material.BARRIER, textured, warning,
                        hint("consume").decoration(ITALIC, false)));
            }
            String result = exact ? "exact.result" : "preview.result";
            hints.add(text(messages.format(PREFIX + result, Map.of("yield", produced, "progress", balance)), GOLD)
                    .decoration(ITALIC, false));
            if (overflow == 0) {
                hints.add(hint("after_full").color(GRAY).decoration(ITALIC, false));
            } else {
                long need = Math.ceilDiv(THRESHOLD - balance, value.points());
                var key = value.tier() < 0 ? "need.seed" : "preview.need";
                hints.add(text(messages.format(PREFIX + key, Map.of("amount", need)), GRAY).decoration(ITALIC, false));
            }
            hints.add(text(messages.format(PREFIX + "preview.confirm", Map.of("amount", selected.amount)), WHITE)
                    .decoration(ITALIC, false));
            hints.add(hint("change.hint").color(GRAY).decoration(ITALIC, false));
        }
        if (value.tier() < 0) {
            int level = selected.ingredient.potential();
            var seed = new SeedLines(messages, level, value.growth(), value.yield(), value.resistance(), WHITE);
            var stats = Map.of("growth", value.growth(), "yield", value.yield(), "resistance", value.resistance());
            var compact = new SeedLines(text(messages.format(PREFIX + "potential", Map.of("potential", level)), WHITE)
                    .decoration(ITALIC, false), text(messages.format(PREFIX + "strain", stats), WHITE)
                    .decoration(ITALIC, false));
            seed.appendMissing(stack, hints, compact);
        } else {
            details.add(text(messages.format(PREFIX + "tier", Map.of("tier", value.tier())), WHITE)
                    .decoration(ITALIC, false));
        }
        var input = described(stack, hints.toArray(Component[]::new));
        buttons.put(DEPOSIT, overflow > 0 ? input : input.withPlayerStage((click, viewer) -> {
            authorize(viewer, page.ref);
            view.mode = Mode.NORMAL;
            var item = viewer.getInventory().getItem(selected.slot);
            if (!page.current(view.notifications.get(), workshop) || !selected.ingredient.equals(inputs.identify(item))) {
                viewer.sendMessage(hint("changed").color(RED));
                return completedFuture(null);
            }
            return submit(page, click, PUT, selected);
        }));
        details.add(text(messages.format(PREFIX + "unit", Map.of("points", value.points())), GOLD));
        details.add(text(messages.format(PREFIX + "gain", Map.of("points", total - page.stock.progress())), WHITE));
        details.add(text(messages.format(PREFIX + "yield", Map.of("amount", produced)), GOLD));
        details.add(text(messages.format(PREFIX + "preview.balance", Map.of("progress", balance)), WHITE));
        details.add(overflow > 0 ? hint("full").color(RED) : hint("preview"));
        details.replaceAll(line -> line.decoration(ITALIC, false));
    }

    /** 投料必须原槽足额成交，领取按可装量扣实存。弃余独立提交，不能附带物品交付。 */
    private CompletionStage<Void> submit(Page page, FoliaMenuClick click, String action, @Nullable Selection selected) {
        var player = click.player();
        var stock = page.stock;
        int max = click.click() == ClickType.RIGHT ? 1 : stock.productCount();
        var request = switch (action) {
            case PUT -> put(click.clickId(), page.revision, selected.slot, selected.count, selected.amount,
                    selected.input, selected.ingredient.value(), selected.amber);
            case TAKE -> take(click.clickId(), page.revision, stock.product(), max);
            case DISCARD -> WorkshopRequest.of(click.clickId(), DISCARD, Long.toString(page.revision),
                    Integer.toString(stock.version()), Long.toString(stock.progress()));
            default -> throw new IllegalArgumentException("未知回收机操作。");
        };
        var noSpace = new AtomicBoolean();
        return workshop.submit(page.ref, player, request, edit -> {
            if (!edit.require(page.ref, page.revision, true) || workshop.loadEpoch(page.ref) != page.loadEpoch) {
                return completedFuture(0);
            }
            var current = edit.read(page.ref, FIELD, RecyclerStock.class, RecyclerStock.empty());
            if (!current.equals(stock)) {
                return completedFuture(0);
            }
            if (DISCARD.equals(action)) {
                if (!player.uuid().equals(page.ref.ownerId()) || current.productCount() != 0
                        || current.progress() == 0) {
                    return completedFuture(0);
                }
                edit.write(page.ref, FIELD, RecyclerStock.empty());
                return completedFuture(1);
            }
            if (selected != null) {
                var next = current.recycle(selected.ingredient.value(), selected.amount, selected.amber);
                if (next == null) {
                    return completedFuture(0);
                }
                var deposit = edit.deposit(selected.slot, selected.input, selected.count, selected.amount);
                return deposit.thenApply(amount -> {
                    if (amount != selected.amount) {
                        return 0;
                    }
                    edit.write(page.ref, FIELD, next);
                    return amount;
                });
            }
            return edit.withdraw(current.product(), max).thenApply(amount -> {
                if (amount == 0) {
                    noSpace.set(true);
                    return 0;
                }
                edit.write(page.ref, FIELD, current.withdraw(amount));
                return amount;
            });
        }).thenCompose(receipt -> {
            String reason = switch (receipt.status()) {
                case COMMITTED -> null;
                case UNCERTAIN -> "pending";
                case REJECTED -> noSpace.get() ? "no_space" : "changed";
            };
            return reason == null ? CompletableFuture.<Void>completedFuture(null)
                    : execution.runForPlayer(player,
                            viewer -> viewer.sendMessage(text(messages.text(PREFIX + reason), RED)));
        }).exceptionallyCompose(error -> {
            if (TaskFuture.unwrapException(error) instanceof RejectedExecutionException) {
                return execution.runForPlayer(player,
                        viewer -> viewer.sendMessage(text(messages.text(PREFIX + "pending"), RED)));
            }
            return CompletableFuture.failedFuture(error);
        });
    }
}
