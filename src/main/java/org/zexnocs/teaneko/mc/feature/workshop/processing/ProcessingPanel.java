package org.zexnocs.teaneko.mc.feature.workshop.processing;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import org.bukkit.Material;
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
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingStock.Feed;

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
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingDisplay.PREFIX;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecords.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingStock.*;

/**
 * 加工面板在同一窗口分开显示实存和待投原料。选料只记下原槽和报价，确认后按原修订提交。
 * 先核验权限并打开空窗口，机器和背包订阅都就绪后才显示可点击的按钮。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@TeaNekoInitializer(dependsOn = {FoliaMenuService.class, IFoliaItemRegistry.class})
final class ProcessingPanel implements IWorkshopObserver, ITeaNekoInitializer, Listener {
    private static final String START = "processing.start";
    private static final int DEPOSIT = 19;
    private final RegistrationSlot<Listener> listener = new RegistrationSlot<>("加工机投料", HandlerList::unregisterAll);
    private final FoliaChangeListeners<UUID> changes = new FoliaChangeListeners<>();
    private final FoliaChangeListeners<UUID> selectors = new FoliaChangeListeners<>();
    private final IWorkshop workshop;
    private final IFoliaItemRegistry items;
    private final FoliaMenuService menus;
    private final FoliaExecutionService execution;
    private final FoliaMessages labels;
    private final ILogger logger;

    ProcessingPanel(IWorkshop workshop, IFoliaItemRegistry items, FoliaMenuService menus,
                    FoliaExecutionService execution, ProcessingContent content, ILogger logger) {
        this.workshop = workshop;
        this.items = items;
        this.menus = menus;
        this.execution = execution;
        labels = content.messages;
        this.logger = logger;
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
        var view = new MainView(ref, player);
        var menu = new FoliaDepositMenu<Deposit>(Set.of(DEPOSIT),
                (viewer, source) -> select(view, viewer, source),
                (viewer, deposit) -> draw(view, viewer, deposit));
        var title = text(labels.text("item.teaneko." + ref.type().getKey() + ".name"));
        menus.openSession(player, "", viewer -> {
            authorize(viewer, ref);
            return new FoliaMenu(title, 3, Map.of());
        }).thenCompose(session -> menus.watchDepositForViewer(player, session.id(), null, signal -> {
            view.refresh = signal;
            var machine = changes.watch(ref.instanceId(), () -> {
                // 卸载后再加载可能沿用原修订。即使两次刷新合并，也不能沿用先前的投料确认。
                view.notifications.incrementAndGet();
                signal.run();
            });
            try {
                var inventory = selectors.watch(player.uuid(), signal);
                return () -> {
                    try (machine; inventory) {
                        view.timers.close();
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
                logger.error("猫猫工坊", "打开加工机面板失败：" + ref, TaskFuture.unwrapException(error));
            }
        });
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
     * 一次主窗口的选量和秒边界预约。只在玩家域绘制，离开此页由菜单服务取消预约并退订。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private static final class MainView {
        private final MachineRef ref;
        private final FoliaOnlinePlayerRef player;
        private final StageScope timers = new StageScope();
        private final AtomicLong notifications = new AtomicLong();
        private @Nullable CompletableFuture<Void> timer;
        private @Nullable Runnable refresh;
        private int selected;
        private @Nullable Page page;

        private MainView(MachineRef ref, FoliaOnlinePlayerRef player) {
            this.ref = ref;
            this.player = player;
        }
    }

    /** 预览份数只对同一修订有效。结算截止后等提交通知，不轮询未提交写集。 */
    private Map<Integer, FoliaMenuButton> draw(MainView view, Player viewer, @Nullable Deposit deposit) {
        var ref = view.ref;
        var player = view.player;
        authorize(viewer, ref);
        if (view.timer != null) {
            view.timer.cancel(false);
            view.timer = null;
        }
        long notifications = view.notifications.get();
        long current = workshop.revision(ref);
        var stock = workshop.read(ref, FIELD, ProcessingStock.class, EMPTY);
        long now = System.currentTimeMillis();
        if (current != workshop.revision(ref) || now >= stock.nextAt()) {
            view.page = null;
            return Map.of(13, FoliaMenuButton.named(Material.CLOCK,
                    text(labels.text("workshop.teaneko.error.busy"), YELLOW)));
        }
        int limit = Math.min(stock.inputCount(), LIMIT);
        if (view.page == null || current != view.page.revision) {
            view.selected = limit;
        }
        var display = new ProcessingDisplay(labels, menus.hasMenuResources(viewer));
        var page = new Page(ref, current, stock, notifications);
        view.page = page;
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        if (deposit != null && page.equals(deposit.page)) {
            var sample = deposit.feed.sample();
            var capacity = text(labels.format(PREFIX + "capacity", Map.of("count", deposit.count,
                    "space", sample.maxStackSize() - stock.inputCount())), WHITE);
            var confirm = text(labels.format(PREFIX + "confirm", Map.of("amount", deposit.amount)), GOLD);
            buttons.put(DEPOSIT, FoliaMenuButton.described(sample.item(deposit.amount), confirm,
                    display.hint("not_deposited"), capacity, display.recipe(deposit.feed.recipe(), 0))
                    .withPlayerStage((click, owner) -> {
                        authorize(owner, ref);
                        var source = owner.getInventory().getItem(deposit.slot);
                        if (!page.current(view.notifications.get(), workshop) || source == null
                                || identify(ref, source) != deposit.feed.recipe()) {
                            owner.sendMessage(text(labels.text(PREFIX + "changed"), RED));
                            return completedFuture(null);
                        }
                        return submit(page, click, PUT, deposit, 0);
                    }));
            buttons.put(25, display.icon("stop", Material.RED_DYE, "back")
                    .withPlayerAction((click, owner) -> authorize(owner, ref)));
        } else if (stock.feed() != null && stock.inputCount() == stock.feed().sample().maxStackSize()) {
            buttons.put(DEPOSIT, display.icon("slots_full", Material.BARRIER, "input.full"));
        } else {
            buttons.put(DEPOSIT, display.icon("deposit", Material.HOPPER, stock.feed() == null ? "select" : "input.add",
                    display.hint("deposit"), display.hint("preview_here")));
        }
        if (stock.feed() == null) {
            buttons.put(10, display.icon("feed", Material.HOPPER, "input.empty"));
            buttons.put(13, display.icon("idle", Material.CLOCK, "idle"));
        } else {
            var input = stock.feed().sample().item(stock.inputCount());
            var available = text(labels.format(PREFIX + "input.take", Map.of("amount", stock.available())), WHITE);
            buttons.put(10, stock.available() == 0 ? FoliaMenuButton.described(input, available)
                    : FoliaMenuButton.described(input, available, display.hint("withdraw"))
                            .withAction(click -> submit(page, click, RETURN, null, 0)));
            if (stock.remaining() > 0) {
                buttons.put(13, display.progress(stock, now));
                if (stock.nextAt() != Long.MAX_VALUE && view.refresh != null) {
                    long next = (stock.nextAt() - now - 1) % 1000 + 1;
                    view.timer = view.timers.track(execution.runForPlayerLater(player, Math.ceilDiv(next, 50L),
                            ignored -> view.refresh.run()));
                    view.timer.whenComplete((ignored, failure) -> {
                        if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                            logger.error("猫猫工坊", "预约加工机进度刷新失败。", TaskFuture.unwrapException(failure));
                        }
                    });
                }
            } else {
                int batch = view.selected;
                var preview = display.recipe(stock.feed().recipe(), batch);
                var duration = text(labels.format(PREFIX + "duration", Map.of("seconds", batch * SECONDS)), WHITE);
                var start = text(labels.format(PREFIX + "start", Map.of("batch", batch)), GOLD);
                buttons.put(13, FoliaMenuButton.named(Material.LIME_DYE, start, List.of(preview, duration))
                        .withAction(click -> submit(page, click, START, null, batch)));
                if (batch > 1) {
                    buttons.put(12, display.icon("minus", Material.RED_DYE, "less")
                            .withPlayerAction((click, owner) -> choose(view, owner, batch - 1)));
                }
                if (batch < limit) {
                    buttons.put(14, display.icon("plus", Material.LIME_DYE, "more")
                            .withPlayerAction((click, owner) -> choose(view, owner, batch + 1)));
                }
            }
        }
        buttons.put(16, stock.product() == null ? display.icon("stock", Material.CHEST, "output.empty")
                : FoliaMenuButton.described(stock.product().item(stock.productCount()),
                        display.hint("output.take"), display.hint("withdraw"))
                        .withAction(click -> submit(page, click, TAKE, null, 0)));
        return buttons;
    }

    /** 只发出本页重画信号，不重新打开窗口。 */
    private void choose(MainView view, Player viewer, int batch) {
        authorize(viewer, view.ref);
        view.selected = batch;
        if (view.refresh != null) {
            view.refresh.run();
        }
    }

    /**
     * 点击绑定的已提交快照。机器修订变化后必须重新选择。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Page(MachineRef ref, long revision, ProcessingStock stock, long notifications) {
        /** 选料和确认都必须基于仍有效的机内快照。 */
        private boolean current(long currentNotifications, IWorkshop workshop) {
            return notifications == currentNotifications && revision == workshop.revision(ref)
                    && System.currentTimeMillis() < stock.nextAt();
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
        var existing = page.stock.feed();
        var recipe = identify(view.ref, stack);
        if (recipe == null || existing != null && (recipe != existing.recipe()
                || stack.getMaxStackSize() != existing.sample().maxStackSize()
                || !stack.isSimilar(existing.sample().item(1)))) {
            viewer.sendMessage(text(labels.text(PREFIX + "none"), RED));
            return null;
        }
        int space = stack.getMaxStackSize() - page.stock.inputCount();
        if (space <= 0) {
            viewer.sendMessage(text(labels.text(PREFIX + "input.full"), RED));
            return null;
        }
        var feed = existing == null ? Feed.of(recipe, stack, page.stock.product()) : existing;
        return new Deposit(page, feed, source.slot(), source.click(), source.count(), Math.min(source.amount(), space));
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
    private CompletionStage<Void> submit(Page page, FoliaMenuClick click, String action, @Nullable Deposit deposit,
                                         int batch) {
        var ref = page.ref;
        var player = click.player();
        var stock = page.stock;
        var sample = deposit != null ? deposit.feed.sample() : switch (action) {
            case RETURN -> stock.feed().sample();
            case TAKE -> stock.product();
            case START -> null;
            default -> throw new IllegalArgumentException("未知的加工机操作。");
        };
        var revision = Long.toString(page.revision);
        WorkshopRequest request;
        if (deposit != null) {
            request = transfer(click.clickId(), PUT, revision, deposit.click.name(), deposit.slot,
                    deposit.count, sample, deposit.feed);
        } else if (sample != null) {
            request = transfer(click.clickId(), action, revision, click.click().name(), -1, 0, sample, null);
        } else {
            request = WorkshopRequest.of(click.clickId(), START, revision, Integer.toString(batch));
        }
        var noSpace = new AtomicBoolean();
        return workshop.submit(ref, player, request, edit -> {
            if (!edit.require(ref, page.revision, true)) {
                return completedFuture(0);
            }
            var current = edit.read(ref, FIELD, ProcessingStock.class, EMPTY);
            long now = System.currentTimeMillis();
            if (!stock.equals(current) || now < current.at() || now >= current.nextAt()) {
                return completedFuture(0);
            }
            if (sample == null) {
                edit.write(ref, FIELD, current.start(batch, now));
                return completedFuture(1);
            }
            int limit = deposit != null ? deposit.amount
                    : RETURN.equals(action) ? current.available() : current.productCount();
            int max = deposit == null && click.click() == ClickType.RIGHT ? Math.min(limit, 1) : limit;
            var planned = deposit == null ? edit.withdraw(sample, max)
                    : edit.deposit(deposit.slot, sample, deposit.count, max);
            return planned.thenApply(amount -> {
                long at = System.currentTimeMillis();
                if (amount <= 0 || amount > max || deposit != null && amount != max
                        || at < current.at() || at >= current.nextAt()) {
                    noSpace.set(amount == 0 && deposit == null);
                    return 0;
                }
                var next = deposit != null ? current.changeInput(deposit.feed, amount, at)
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
