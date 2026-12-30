package org.zexnocs.teaneko.mc.feature.workshop.processing;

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
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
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
import org.zexnocs.teaneko.mc.feature.workshop.api.IShipment;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingStock.Feed;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingDisplay.PREFIX;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecords.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingStock.*;

/**
 * 加工面板在同一窗口分开显示实存和待投原料。选料只记下原槽和报价，确认后按原修订提交。
 * 先核验权限并打开空窗口，机器、背包和物流订阅都就绪后才显示操作。收集与补料共用本机物流入口。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.14.0
 */
@TeaNekoInitializer(dependsOn = {FoliaMenuService.class, IFoliaItemRegistry.class})
final class ProcessingPanel implements IWorkshopObserver, ITeaNekoInitializer, Listener {
    private static final int DEPOSIT = 10;
    private final RegistrationSlot<Listener> listener = new RegistrationSlot<>("加工机投料", HandlerList::unregisterAll);
    private final FoliaChangeListeners<UUID> changes = new FoliaChangeListeners<>();
    private final FoliaChangeListeners<UUID> selectors = new FoliaChangeListeners<>();
    private final IWorkshop workshop;
    private final IShipment shipment;
    private final IFoliaItemRegistry items;
    private final FoliaMenuService menus;
    private final FoliaExecutionService execution;
    private final FoliaMessages labels;
    private final ILogger logger;
    private final IndustryPanel industry;

    ProcessingPanel(IWorkshop workshop, IShipment shipment, IFoliaItemRegistry items, FoliaMenuService menus,
                    FoliaExecutionService execution, ProcessingContent content, ILogger logger, IndustryPanel industry) {
        this.workshop = workshop;
        this.shipment = shipment;
        this.items = items;
        this.menus = menus;
        this.execution = execution;
        labels = content.messages;
        this.logger = logger;
        this.industry = industry;
    }

    /** {@inheritDoc} */
    @Override
    public void initialize(JavaPlugin plugin) {
        listener.register(() -> this, events -> plugin.getServer().getPluginManager().registerEvents(events, plugin));
    }

    /** @param event 仅本人储物格变化时重新核对选料 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onSlotChange(PlayerInventorySlotChangeEvent event) {
        if (event.getSlot() >= 0 && event.getSlot() < 36) {
            selectors.changed(event.getPlayer().getUniqueId());
        }
    }

    /** 只通知当前实物的观察者，避免同主其他机器结算打断选料。 */
    @Override
    public void changed(MachineRef ref, Change change) {
        if (ref.type().equals(ProcessingRecipe.Machines.GRINDER) || ref.type().equals(ProcessingRecipe.Machines.EXTRACTOR)) {
            changes.changed(ref.instanceId());
        }
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        listener.close();
        selectors.close();
        changes.close();
    }

    /** 首次打开由实物入口授权，实际渲染时再次核对连接、归属与距离。 */
    void open(MachineRef ref, FoliaOnlinePlayerRef player) {
        show(ref, player, null).whenComplete((ignored, error) -> {
            if (error != null && !(TaskFuture.unwrapException(error) instanceof CancellationException)) {
                logger.error("猫猫工坊", "打开加工机面板失败：" + ref, TaskFuture.unwrapException(error));
            }
        });
    }

    /** 工艺切换时只替换发起操作的窗口，原菜单已关闭则不重新打开。 */
    private CompletionStage<Void> show(MachineRef ref, FoliaOnlinePlayerRef player, @Nullable FoliaMenuClick source) {
        if (!ProcessingProduct.MACHINES.contains(ref.type()) || ProcessingProduct.wet(workshop, ref)) {
            return industry.open(ref, player, source, selectors, click -> show(ref, player, click));
        }
        var view = new MainView(ref, player);
        var menu = new FoliaDepositMenu<Deposit>(Set.of(DEPOSIT),
                (viewer, selection) -> select(view, viewer, selection),
                (viewer, deposit) -> draw(view, viewer, deposit));
        var title = text(labels.text("item.teaneko." + ref.type().getKey() + ".name"));
        var skin = new FoliaMenuSkin(new NamespacedKey("teaneko", ref.type().getKey() + "_live"), 3);
        Function<Player, FoliaMenu> layout = viewer -> {
            authorize(viewer, ref);
            return new FoliaMenu(skin.title(title, skin.rows(), menus.hasMenuResources(viewer)), skin.rows(), Map.of());
        };
        var opened = source == null ? menus.openSession(player, "", layout) : menus.replaceForViewer(source, "", layout);
        return opened.thenCompose(session -> menus.watchDepositForViewer(player, session.id(), null, signal -> {
            view.refresh = signal;
            try {
                view.machine = changes.watch(ref.instanceId(), () -> {
                    // 卸载后再加载可能沿用原修订。即使两次刷新合并，也不能沿用先前的投料确认。
                    view.notifications.incrementAndGet();
                    signal.run();
                });
                view.inventory = selectors.watch(player.uuid(), signal);
                view.shipping = shipment.watch(ref, signal);
                return view;
            } catch (RuntimeException failure) {
                try {
                    view.close();
                } catch (Exception cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        }, menu));
    }

    /** 失去权限时停止提供库存投影。 */
    private void authorize(Player player, MachineRef ref) {
        if (!workshop.authorized(player, ref)) {
            player.sendMessage(text(labels.text("workshop.teaneko.error.denied"), RED));
            player.closeInventory();
            throw new CancellationException("加工机已离线或操作权限失效。");
        }
    }

    /**
     * 一次主窗口的选料和刷新预约。只在玩家域绘制，离开此页由菜单服务取消预约并退订。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.9.0
     * @version MC-1.11.0
     */
    private static final class MainView implements AutoCloseable {
        private final MachineRef ref;
        private final FoliaOnlinePlayerRef player;
        private final StageScope timers = new StageScope();
        private final AtomicLong notifications = new AtomicLong();
        private @Nullable AutoCloseable machine;
        private @Nullable AutoCloseable inventory;
        private @Nullable AutoCloseable shipping;
        private @Nullable CompletableFuture<Void> timer;
        private @Nullable Runnable refresh;
        private @Nullable Page page;

        private MainView(MachineRef ref, FoliaOnlinePlayerRef player) {
            this.ref = ref;
            this.player = player;
        }

        /** 订阅中途失败或离开主窗口时，逐项释放已经取得的句柄和预约。 */
        @Override
        public void close() throws Exception {
            try (var machines = machine; var slots = inventory; var routes = shipping) {
                timers.close();
            }
        }
    }

    /** 投料报价只对同一修订有效。结算截止后等提交通知，不轮询未提交写集。 */
    private Map<Integer, FoliaMenuButton> draw(MainView view, Player viewer, @Nullable Deposit deposit) {
        var ref = view.ref;
        authorize(viewer, ref);
        if (view.timer != null) {
            view.timer.cancel(false);
            view.timer = null;
        }
        long notifications = view.notifications.get();
        long loadEpoch = workshop.loadEpoch(ref);
        long current = workshop.revision(ref);
        var stock = workshop.read(ref, FIELD, ProcessingStock.class, EMPTY);
        long now = System.currentTimeMillis();
        boolean stable = current == workshop.revision(ref) && notifications == view.notifications.get()
                && loadEpoch >= 0 && loadEpoch == workshop.loadEpoch(ref);
        if (!stable || !stock.editableAt(now) || ProcessingProduct.wet(workshop, ref)) {
            view.page = null;
            // 回拨后空闲或满仓的机器没有结算通知，单独预约到库存生效时再读一次。
            if (stable && now < stock.at()) {
                refreshAfter(view, stock.at() - now);
            }
            return Map.of(13, FoliaMenuButton.named(Material.CLOCK,
                    text(labels.text("workshop.teaneko.error.busy"), YELLOW)));
        }
        var display = new ProcessingDisplay(labels, menus.hasMenuResources(viewer));
        var page = new Page(ref, current, loadEpoch, stock, notifications);
        view.page = page;
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        var feed = stock.feed();
        String machine = ref.type().getKey();
        boolean selected = deposit != null && page.equals(deposit.page);
        if (selected) {
            buttons.put(DEPOSIT, preview(view, display, deposit));
            if (stock.inputCount() > 0) {
                // 同品追加时保留原料槽实存，另列本次实扣。动作栏被小屏箱窗遮挡时仍能直接核数。
                var receipt = WorkshopIcons.icon("read_receipt", Material.PAPER, display.textured());
                receipt.setAmount(deposit.amount);
                receipt.editMeta(meta -> meta.itemName(text(labels.format(PREFIX + "confirm",
                        Map.of("amount", deposit.amount)), GOLD)));
                buttons.put(4, FoliaMenuButton.described(receipt, display.hint("not_deposited")));
            }
            buttons.put(25, display.icon("button_cancel", Material.RED_DYE, "back")
                    .withPlayerAction((click, owner) -> authorize(owner, ref)));
        } else {
            var player = view.player;
            buttons.put(22, shipment.button(ref, player, display.textured(), () -> open(ref, player)));
            if (ref.type().equals(ProcessingRecipe.Machines.EXTRACTOR)) {
                buttons.put(4, industry.mode(ref, current, loadEpoch, true, click -> show(ref, player, click)));
            }
            if (feed == null) {
                buttons.put(DEPOSIT, display.icon("ghost_" + machine, Material.HOPPER, "input.empty",
                        display.hint("deposit"), display.hint("preview_here")));
            } else {
                String advice = stock.legacyInput() ? "legacy.blocked" : stock.blocked() ? "blocked"
                        : stock.inputSpace(feed) == 0 ? "input.full" : "input.add";
                buttons.put(DEPOSIT, FoliaMenuButton.described(feed.sample().item(stock.inputCount()),
                        stored(stock), display.hint(advice)));
            }
        }
        if (stock.available() > 0) {
            var refund = WorkshopIcons.icon("button_return", Material.HOPPER, display.textured());
            refund.setAmount(stock.available());
            refund.editMeta(meta -> meta.itemName(display.hint("input.return")));
            buttons.put(19, FoliaMenuButton.described(refund,
                    text(labels.format(PREFIX + "input.take", Map.of("amount", stock.available())), GOLD),
                    stored(stock), display.hint("withdraw"))
                    .withAction(click -> submit(page, click, RETURN, null)));
        }
        Component blockedHint = null;
        if (stock.remaining() > 0 || stock.blocked()) {
            buttons.put(13, display.progress(stock, now));
            if (stock.blocked()) {
                blockedHint = clearance(stock, feed);
                buttons.put(15, display.icon("read_blocked", Material.BARRIER, "blocked", blockedHint));
            } else {
                refreshAfter(view, (stock.nextAt() - now - 1) % 1000 + 1);
            }
        } else if (stock.legacyInput()) {
            buttons.put(13, display.icon("paused", Material.CLOCK, "legacy.idle", display.recipe(feed.recipe(), 0)));
        } else {
            var time = text(labels.format(PREFIX + "time", Map.of("seconds", SECONDS)), WHITE);
            buttons.put(13, display.icon(machine + "_0", Material.CLOCK, "idle",
                    selected ? display.recipe(deposit.feed.recipe(), 0) : display.hint("select"), time));
        }
        if (stock.product() == null) {
            buttons.put(16, display.icon("stock", Material.CHEST, "output.empty"));
        } else {
            var take = display.hint("output.take");
            var withdraw = display.hint("withdraw");
            var hints = blockedHint == null
                    ? new Component[]{take, withdraw} : new Component[]{take, withdraw, blockedHint};
            buttons.put(16, FoliaMenuButton.described(stock.product().item(stock.productCount()), hints)
                    .withAction(click -> submit(page, click, TAKE, null)));
        }
        return buttons;
    }

    /** 进度秒边界与回拨后的库存生效点共用本窗口的一次性预约。 */
    private void refreshAfter(MainView view, long delayMillis) {
        var refresh = view.refresh;
        if (refresh == null) {
            return;
        }
        view.timer = view.timers.track(execution.runForPlayerLater(view.player, Math.ceilDiv(delayMillis, 50L),
                ignored -> refresh.run()));
        view.timer.whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.error("猫猫工坊", "预约加工机面板刷新失败。", TaskFuture.unwrapException(failure));
            }
        });
    }

    /** 机内实存包含锁料，退料键的数量只计此刻能取走的部分。 */
    private Component stored(ProcessingStock stock) {
        return text(labels.format(PREFIX + "input.stock",
                Map.of("stored", stock.inputCount(), "locked", stock.remaining())), WHITE);
    }

    /** 提示须取走的真实件数。出口品样不同时必须先取空。 */
    private Component clearance(ProcessingStock stock, Feed feed) {
        if (!feed.result().equals(stock.product())) {
            var product = stock.product().item(1).getType();
            return text(labels.format(PREFIX + "output.mismatch", Map.of("product", "{product}")), RED)
                    .replaceText(rule -> rule.matchLiteral("{product}").replacement(Component.translatable(product)));
        }
        return text(labels.format(PREFIX + "output.short", Map.of("missing", stock.clearance(feed))), RED);
    }

    /** 追加时保留机内实存角标，投前按全部排队量估算第一次堵塞位置。 */
    private FoliaMenuButton preview(MainView view, ProcessingDisplay display, Deposit deposit) {
        var page = deposit.page;
        var stock = page.stock;
        var feed = deposit.feed;
        var hints = new ArrayList<Component>();
        hints.add(text(labels.format(PREFIX + "confirm", Map.of("amount", deposit.amount)), GOLD));
        hints.add(text(labels.format(PREFIX + "input.after", Map.of("after", deposit.count - deposit.amount)), WHITE));
        hints.add(display.hint("not_deposited"));
        hints.add(display.recipe(feed.recipe(), deposit.amount));
        if (stock.inputCount() > 0) {
            hints.add(stored(stock));
        }
        int canFinish = (feed.result().maxStackSize() - stock.productCount()) / feed.recipe().amount;
        int waiting = stock.inputCount() + deposit.amount - canFinish;
        if (waiting > 0) {
            hints.add(text(labels.format(PREFIX + "output.wait", Map.of("ready", canFinish, "waiting", waiting)), YELLOW));
        }
        hints.add(display.hint("input.locked"));
        var icon = feed.sample().item(stock.inputCount() > 0 ? stock.inputCount() : deposit.amount);
        return FoliaMenuButton.described(icon, hints.toArray(Component[]::new)).withPlayerStage((click, owner) -> {
            authorize(owner, page.ref);
            var source = owner.getInventory().getItem(deposit.slot);
            if (!page.current(view.notifications.get(), workshop) || source == null
                    || source.getAmount() != deposit.count || !feed.matches(identify(page.ref, source), source)) {
                owner.sendMessage(text(labels.text(PREFIX + "changed"), RED));
                return completedFuture(null);
            }
            return submit(page, click, PUT_AUTO, deposit);
        });
    }

    /**
     * 点击绑定的已提交快照。加载通知可能晚于玩家确认，重载后即使修订相同也必须重新选择。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.9.0
     * @version MC-1.11.0
     */
    private record Page(MachineRef ref, long revision, long loadEpoch, ProcessingStock stock, long notifications) {
        /** 选料和确认都必须基于仍有效的机内快照。 */
        private boolean current(long currentNotifications, IWorkshop workshop) {
            return notifications == currentNotifications && revision == workshop.revision(ref)
                    && loadEpoch == workshop.loadEpoch(ref) && stock.editableAt(System.currentTimeMillis());
        }
    }

    /**
     * 保存选料时的实际背包槽、按键和原整叠量。可存量已经按当时机内余量封顶。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Deposit(Page page, Feed feed, int slot, ClickType click, int count, int amount) {
    }

    /** 只按已展示的机内存量报价，不扫描其他背包格，也不占用实物。 */
    private @Nullable Deposit select(MainView view, Player viewer, FoliaDepositMenu.Selection source) {
        authorize(viewer, view.ref);
        var page = view.page;
        if (page == null || !page.current(view.notifications.get(), workshop)) {
            return null;
        }
        var stack = source.stack();
        if (page.stock.legacyInput()) {
            viewer.sendMessage(text(labels.text(PREFIX + "legacy.blocked"), RED));
            return null;
        }
        var existing = page.stock.feed();
        var recipe = identify(view.ref, stack);
        if (recipe == null || existing != null && !existing.matches(recipe, stack)) {
            viewer.sendMessage(text(labels.text(PREFIX + "none"), RED));
            return null;
        }
        var feed = existing == null ? Feed.of(recipe, stack, page.stock.product()) : existing;
        int amount = page.stock.depositAmount(feed, source.count(), source.click() == ClickType.RIGHT);
        if (amount == 0) {
            viewer.sendMessage(page.stock.clearance(feed) > 0 ? clearance(page.stock, feed)
                    : text(labels.text(PREFIX + "input.full"), RED));
            return null;
        }
        viewer.sendActionBar(text(labels.format(PREFIX + "confirm", Map.of("amount", amount)), GOLD)
                .appendSpace().append(text(labels.text(PREFIX + "not_deposited"), WHITE)));
        return new Deposit(page, feed, source.slot(), source.click(), source.count(), amount);
    }

    /** 选料和确认都在实体域鉴定原料，损坏的登记身份不能参与加工。 */
    private @Nullable ProcessingRecipe identify(MachineRef ref, ItemStack stack) {
        try {
            return ProcessingRecipe.identify(ref.type(), stack, items);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    /** 投料沿用选料时的按键和原槽，确认只提供操作号。取料和取货仍按实际试装数量成交。 */
    private CompletionStage<Void> submit(Page page, FoliaMenuClick click, String action, @Nullable Deposit deposit) {
        var ref = page.ref;
        var player = click.player();
        var stock = page.stock;
        var sample = deposit != null ? deposit.feed.sample() : switch (action) {
            case RETURN -> stock.feed().sample();
            case TAKE -> stock.product();
            default -> throw new IllegalArgumentException("未知的加工机操作。");
        };
        var revision = Long.toString(page.revision);
        var request = deposit != null
                ? transfer(click.clickId(), PUT_AUTO, revision, deposit.click.name(), deposit.slot,
                        deposit.count, sample, deposit.feed)
                : transfer(click.clickId(), action, revision, click.click().name(), -1, 0, sample, null);
        var noSpace = new AtomicBoolean();
        return workshop.submit(ref, player, request, edit -> {
            if (!edit.require(ref, page.revision, true) || workshop.loadEpoch(ref) != page.loadEpoch) {
                return completedFuture(0);
            }
            var current = edit.read(ref, FIELD, ProcessingStock.class, EMPTY);
            long now = System.currentTimeMillis();
            if (!stock.equals(current) || !current.editableAt(now)
                    || ref.type().equals(ProcessingRecipe.Machines.EXTRACTOR)
                    && edit.read(ref, IndustryRecords.FIELD, IndustryStock.class,
                    IndustryStock.initial(ref.type())).line() != IndustryStock.Line.DRY) {
                return completedFuture(0);
            }
            int max;
            if (deposit != null) {
                max = current.depositAmount(deposit.feed, deposit.count, deposit.click == ClickType.RIGHT);
                if (max != deposit.amount) {
                    return completedFuture(0);
                }
            } else {
                max = withdrawalLimit(current, action, click.click() == ClickType.RIGHT);
            }
            var planned = deposit == null ? edit.withdraw(sample, max)
                    : edit.deposit(deposit.slot, sample, deposit.count, max);
            return planned.thenApply(amount -> {
                long at = System.currentTimeMillis();
                if (amount <= 0 || amount > max || deposit != null && amount != max || !current.editableAt(at)) {
                    noSpace.set(amount == 0 && deposit == null);
                    return 0;
                }
                var next = deposit != null ? current.accept(deposit.feed, amount, at)
                        : RETURN.equals(action) ? current.changeInput(current.feed(), -amount, at)
                        : current.withdraw(amount, at);
                edit.write(ref, FIELD, next);
                return amount;
            });
        }).thenCompose(receipt -> {
            String reason = switch (receipt.status()) {
                case COMMITTED -> null;
                case UNCERTAIN -> "pending";
                case REJECTED -> noSpace.get() ? "no_space" : "changed";
            };
            return reason == null ? CompletableFuture.<Void>completedFuture(null)
                    : execution.runForPlayer(player, owner -> owner.sendMessage(text(labels.text(PREFIX + reason), RED)));
        }).exceptionallyCompose(error -> {
            if (TaskFuture.unwrapException(error) instanceof RejectedExecutionException) {
                return execution.runForPlayer(player, owner -> owner.sendMessage(text(labels.text(PREFIX + "pending"), RED)));
            }
            return CompletableFuture.failedFuture(error);
        });
    }
}
