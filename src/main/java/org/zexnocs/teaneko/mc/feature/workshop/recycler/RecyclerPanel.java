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
 * @date 2026/12/28
 * @since MC-1.9.0
 * @version MC-1.11.0
 */
@TeaNekoInitializer(dependsOn = {FoliaMenuService.class, RecyclerInputs.class})
final class RecyclerPanel implements IWorkshopObserver, ITeaNekoInitializer, Listener {
    private static final String PREFIX = "recycler.teaneko.";
    private static final FoliaMenuSkin MAIN_SKIN = new FoliaMenuSkin(new NamespacedKey("teaneko", "recycler_live"), 3);
    private static final int DEPOSIT = 10;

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
     * 主窗只在实体域替换快照和待弃余凭据。机器通知可跨域合并，卸载重载即使沿用同一修订也撤回旧预估。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.10.0
     * @version MC-1.11.0
     */
    private static final class MainView {
        private final AtomicLong notifications = new AtomicLong();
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
            var caption = MAIN_SKIN.title(text(messages.text("item.teaneko.recycler.name")),
                    MAIN_SKIN.rows(), menus.hasMenuResources(viewer));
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

    /** 只识别选中的原槽副本。右键只会减少本次请求量，整叠身份仍须保留。 */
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
        var stack = source.stack();
        var ingredient = inputs.identify(stack);
        if (ingredient == null) {
            viewer.sendMessage(hint("none").color(RED));
            return null;
        }
        long total = page.stock.total(ingredient.value(), source.amount());
        long produced = total / THRESHOLD;
        long overflow = page.stock.productCount() + produced - CAPACITY;
        if (overflow > 0) {
            viewer.sendMessage(text(messages.format(PREFIX + "free_space", Map.of("amount", overflow)), RED));
        } else {
            var warning = text(messages.format(PREFIX + "before", Map.of("amount", source.amount(),
                    "yield", produced, "progress", total % THRESHOLD)), YELLOW);
            if (ingredient.value().tier() < 0 && source.amount() == source.count()) {
                warning = warning.appendNewline().append(hint("seed_empty").color(RED));
            }
            viewer.sendMessage(warning);
        }
        var existing = page.stock.product();
        var amber = existing == null ? StackSample.of(items.create(AMBER, 1)) : existing;
        return new Selection(page, source.slot(), source.count(), source.amount(), StackSample.of(stack),
                ingredient, amber);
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
        } else if (selected != null && page.equals(selected.page)) {
            preview(view, selected, buttons, details, textured);
        } else {
            buttons.put(DEPOSIT, stock.productCount() == CAPACITY ? named(Material.BARRIER, hint("full"))
                    : icon("ghost_recycler", Material.HOPPER, textured, hint("input"),
                            hint("choose"), hint("batch"), hint("seed"), hint("product"), hint("origin")));
            details.add(text(messages.format(PREFIX + "remaining", Map.of("remaining", THRESHOLD - stock.progress()))));
            details.add(hint("rules"));
            details.add(hint("carry"));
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
        buttons.put(13, icon("recycler_" + frame, Material.EXPERIENCE_BOTTLE, textured,
                progress(stock.progress()), details.toArray(Component[]::new)));
        var capacity = text(messages.format(PREFIX + "capacity",
                Map.of("amount", stock.productCount(), "capacity", CAPACITY)));
        if (stock.product() != null) {
            var outlet = described(stock.product().item(stock.productCount()), capacity, hint("output.take"));
            buttons.put(16, view.discard != null ? outlet : outlet.withAction(click -> submit(page, click, TAKE, null)));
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

    /** 在原图标后追加本批进度、种袋耗尽提示和原槽扣量。超容时仍展示整笔结果，撤下确认。 */
    private void preview(MainView view, Selection selected, Map<Integer, FoliaMenuButton> buttons,
                         List<Component> details, boolean textured) {
        var page = selected.page;
        var value = selected.ingredient.value();
        long total = page.stock.total(value, selected.amount);
        long produced = total / THRESHOLD;
        long overflow = page.stock.productCount() + produced - CAPACITY;
        int after = selected.count - selected.amount;
        var stack = selected.input.item(selected.amount);
        var hints = new ArrayList<Component>();
        if (overflow > 0) {
            hints.add(text(messages.format(PREFIX + "free_space", Map.of("amount", overflow)), RED));
            hints.add(text(messages.format(PREFIX + "selected", Map.of("amount", selected.amount))));
        } else {
            hints.add(text(messages.format(PREFIX + "deposit.confirm", Map.of("amount", selected.amount)), GOLD));
            if (after == 0 && value.tier() < 0) {
                var warning = hint("seed_empty").color(RED);
                hints.add(warning);
                buttons.put(4, icon("seed_low", Material.BARRIER, textured, warning, hint("consume")));
            }
            hints.add(hint("consume").color(YELLOW));
        }
        hints.add(text(messages.format(PREFIX + "slot", Map.of("before", selected.count,
                "amount", selected.amount, "after", after))));
        if (value.tier() < 0) {
            int level = selected.ingredient.potential();
            var seed = new SeedLines(messages, level, value.growth(), value.yield(), value.resistance(), WHITE);
            var stats = Map.of("growth", value.growth(), "yield", value.yield(), "resistance", value.resistance());
            var compact = new SeedLines(text(messages.format(PREFIX + "potential", Map.of("potential", level))),
                    text(messages.format(PREFIX + "strain", stats)));
            seed.appendMissing(stack, hints, compact);
        } else {
            hints.add(text(messages.format(PREFIX + "tier", Map.of("tier", value.tier()))));
        }
        hints.add(text(messages.format(PREFIX + "unit", Map.of("points", value.points())), GOLD));
        long need = Math.ceilDiv(THRESHOLD - page.stock.progress(), value.points());
        hints.add(text(messages.format(PREFIX + "need", Map.of("amount", need))));
        var input = described(stack, hints.toArray(Component[]::new));
        buttons.put(DEPOSIT, overflow > 0 ? input : input.withPlayerStage((click, viewer) -> {
            authorize(viewer, page.ref);
            var item = viewer.getInventory().getItem(selected.slot);
            if (!page.current(view.notifications.get(), workshop) || !selected.ingredient.equals(inputs.identify(item))) {
                viewer.sendMessage(hint("changed").color(RED));
                return completedFuture(null);
            }
            return submit(page, click, PUT, selected);
        }));
        details.add(text(messages.format(PREFIX + "gain", Map.of("points", total - page.stock.progress()))));
        details.add(text(messages.format(PREFIX + "yield", Map.of("amount", produced))));
        details.add(text(messages.format(PREFIX + "preview.balance", Map.of("progress", total % THRESHOLD))));
        details.add(overflow > 0 ? hint("full").color(RED) : hint("preview"));
        buttons.put(22, icon("button_cancel", Material.ARROW, textured, hint("reselect"))
                .withPlayerAction((click, viewer) -> authorize(viewer, page.ref)));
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
