package org.zexnocs.teaneko.mc.feature.workshop.processing;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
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
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingStock.Feed;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingDisplay.PREFIX;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecords.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingStock.*;

/**
 * 加工面板只投影实存，在玩家域选择背包中的原件。改变预览份数不写机器，开工和存取均按看到的修订提交。
 * 主面板和选料页先核验权限并打开空窗口，首次订阅刷新时再显示可点击的按钮。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@TeaNekoInitializer(dependsOn = {FoliaMenuService.class, IFoliaItemRegistry.class})
final class ProcessingPanel implements IWorkshopObserver, ITeaNekoInitializer, Listener {
    private static final String START = "processing.start";
    private final RegistrationSlot<Listener> listener = new RegistrationSlot<>("加工机选料页", HandlerList::unregisterAll);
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

    /** @param event 只刷新观察背包储物格的选料页 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onSlotChange(PlayerInventorySlotChangeEvent event) {
        if (event.getSlot() >= 0 && event.getSlot() < 36) {
            selectors.changed(event.getPlayer().getUniqueId());
        }
    }

    /** 主界面按实物实例订阅，选料页还要响应同一位玩家的储物格变化。 */
    @Override
    public void changed(MachineRef ref, Change change) {
        if (ref.type().equals(ProcessingRecipe.Machines.GRINDER) || ref.type().equals(ProcessingRecipe.Machines.EXTRACTOR)) {
            changes.changed(ref.instanceId());
            selectors.changed(ref.ownerId());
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
        main(ref, player, null).whenComplete((ignored, error) -> {
            if (error != null && !(TaskFuture.unwrapException(error) instanceof CancellationException)) {
                logger.error("猫猫工坊", "打开加工机面板失败：" + ref, TaskFuture.unwrapException(error));
            }
        });
    }

    /** 选料返回必须持有旧窗口句柄，迟到的交付回执不能重开已经关闭的面板。 */
    private CompletionStage<Void> main(MachineRef ref, FoliaOnlinePlayerRef player, @Nullable FoliaMenuClick from) {
        var view = new MainView(ref, player);
        var title = text(labels.text("item.teaneko." + ref.type().getKey() + ".name"));
        Function<Player, FoliaMenu> factory = viewer -> {
            authorize(viewer, ref);
            return new FoliaMenu(title, 3, Map.of());
        };
        var opened = from == null ? menus.openSession(player, "", factory) : menus.replaceForViewer(from, "", factory);
        return opened.thenCompose(session -> menus.watchForViewer(player, session.id(), null, signal -> {
            view.refresh = signal;
            var subscription = changes.watch(ref.instanceId(), signal);
            return () -> {
                try (subscription) {
                    view.timers.close();
                }
            };
        }, viewer -> draw(view, viewer)));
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
        private @Nullable CompletableFuture<Void> timer;
        private @Nullable Runnable refresh;
        private int selected;
        private long revision = -1;

        private MainView(MachineRef ref, FoliaOnlinePlayerRef player) {
            this.ref = ref;
            this.player = player;
        }
    }

    /** 预览份数只对同一修订有效。结算截止后等提交通知，不轮询未提交写集。 */
    private Map<Integer, FoliaMenuButton> draw(MainView view, Player viewer) {
        var ref = view.ref;
        var player = view.player;
        authorize(viewer, ref);
        if (view.timer != null) {
            view.timer.cancel(false);
            view.timer = null;
        }
        long current = workshop.revision(ref);
        var stock = workshop.read(ref, FIELD, ProcessingStock.class, EMPTY);
        long now = System.currentTimeMillis();
        if (current != workshop.revision(ref) || now >= stock.nextAt()) {
            return Map.of(13, FoliaMenuButton.named(Material.CLOCK,
                    text(labels.text("workshop.teaneko.error.busy"), YELLOW)));
        }
        int limit = Math.min(stock.inputCount(), LIMIT);
        if (current != view.revision) {
            view.selected = limit;
            view.revision = current;
        }
        var display = new ProcessingDisplay(labels, menus.hasMenuResources(viewer));
        var page = new Page(ref, current, stock);
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        var add = display.icon("deposit", Material.HOPPER, "input.add")
                .withAction(click -> select(page, click));
        buttons.put(19, add);
        if (stock.feed() == null) {
            buttons.put(10, display.icon("feed", Material.HOPPER, "input.empty")
                    .withAction(click -> select(page, click)));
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
     * 点击绑定的已提交快照，选料页不能沿用新修订自动确认旧选择。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Page(MachineRef ref, long revision, ProcessingStock stock) {
    }

    /** 五行子页前三十六格与本人储物槽对应，背包和机内库存任一变化都会使页面刷新。 */
    private CompletionStage<Void> select(Page page, FoliaMenuClick click) {
        var opened = menus.replaceForViewer(click, "", viewer -> {
            authorize(viewer, page.ref);
            return new FoliaMenu(text(labels.text(PREFIX + "select")), 5, Map.of());
        });
        return opened.thenCompose(session -> menus.watchForViewer(click.player(), session.id(), null,
                signal -> selectors.watch(click.player().uuid(), signal), viewer -> choices(page, viewer)));
    }

    /** 只投影原料。原格件数与完整组件交给工坊玩家端点在试算和实际扣减时复核。 */
    private Map<Integer, FoliaMenuButton> choices(Page page, Player viewer) {
        authorize(viewer, page.ref);
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        buttons.put(44, FoliaMenuButton.named(Material.ARROW, text(labels.text(PREFIX + "back"), GOLD))
                .withAction(click -> main(page.ref, click.player(), click)));
        var display = new ProcessingDisplay(labels, menus.hasMenuResources(viewer));
        if (workshop.revision(page.ref) != page.revision || System.currentTimeMillis() >= page.stock.nextAt()) {
            buttons.put(40, display.icon("pending", Material.CLOCK, "changed"));
            return buttons;
        }
        var existing = page.stock.feed();
        var storage = viewer.getInventory().getStorageContents();
        for (int index = 0; index < storage.length; index++) {
            var stack = storage[index];
            if (stack == null || stack.isEmpty() || stack.getAmount() > stack.getMaxStackSize()
                    || page.stock.inputCount() >= stack.getMaxStackSize()) {
                continue;
            }
            ProcessingRecipe recipe;
            try {
                recipe = ProcessingRecipe.identify(page.ref.type(), stack, items);
            } catch (IllegalArgumentException invalid) {
                // 背包中损坏的登记物不参与选料，也不妨碍其余槽位。
                continue;
            }
            if (recipe == null || existing != null && (recipe != existing.recipe()
                    || !stack.isSimilar(existing.sample().item(1)))) {
                continue;
            }
            var feed = existing == null ? Feed.of(recipe, stack, page.stock.product()) : existing;
            int count = stack.getAmount();
            buttons.put(index, FoliaMenuButton.described(stack, display.recipe(recipe, 0), display.hint("deposit"))
                    .withAction(click -> submit(page, click, PUT, feed, count)));
        }
        buttons.put(40, display.icon("deposit", Material.HOPPER, buttons.size() == 1 ? "none" : "select",
                display.hint("deposit")));
        return buttons;
    }

    /** 固定原始点击参数，只在同主队列内按实际试装数量改库存。开批不改外部槽位。 */
    private CompletionStage<Void> submit(Page page, FoliaMenuClick click, String action, @Nullable Feed selected,
                                         int count) {
        var ref = page.ref;
        var player = click.player();
        var stock = page.stock;
        var sample = switch (action) {
            case PUT -> selected.sample();
            case RETURN -> stock.feed().sample();
            case TAKE -> stock.product();
            case START -> null;
            default -> throw new IllegalArgumentException("未知的加工机操作。");
        };
        var request = sample == null
                ? WorkshopRequest.of(click.clickId(), START, Long.toString(page.revision), Integer.toString(count))
                : transfer(click.clickId(), action, Long.toString(page.revision), click.click().name(),
                        selected == null ? -1 : click.slot(), count, sample, selected);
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
                edit.write(ref, FIELD, current.start(count, now));
                return completedFuture(1);
            }
            int limit = selected != null ? sample.maxStackSize() - current.inputCount()
                    : RETURN.equals(action) ? current.available() : current.productCount();
            int max = click.click() == ClickType.RIGHT ? Math.min(limit, 1) : limit;
            var planned = selected == null ? edit.withdraw(sample, max)
                    : edit.deposit(click.slot(), sample, count, max);
            return planned.thenApply(amount -> {
                long at = System.currentTimeMillis();
                if (amount <= 0 || amount > max || at < current.at() || at >= current.nextAt()) {
                    noSpace.set(amount == 0 && selected == null);
                    return 0;
                }
                var next = selected != null ? current.changeInput(selected, amount, at)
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
            CompletionStage<Void> feedback = reason == null ? completedFuture(null)
                    : execution.runForPlayer(player, owner -> owner.sendMessage(text(labels.text(PREFIX + reason), RED)));
            if (selected != null && receipt.status() != Transfer.Status.UNCERTAIN) {
                return feedback.thenCompose(ignored -> main(ref, player, click));
            }
            return feedback;
        }).exceptionallyCompose(error -> {
            if (TaskFuture.unwrapException(error) instanceof RejectedExecutionException) {
                return execution.runForPlayer(player, owner -> owner.sendMessage(text(labels.text(PREFIX + "pending"), RED)));
            }
            return CompletableFuture.failedFuture(error);
        });
    }
}
