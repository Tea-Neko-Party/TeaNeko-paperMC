package org.zexnocs.teaneko.mc.feature.workshop.planter;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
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
import org.zexnocs.teaneko.mc.core.menu.api.FoliaMenuSkin;
import org.zexnocs.teaneko.mc.feature.itembrowser.FoliaItemBrowser;
import org.zexnocs.teaneko.mc.feature.workshop.api.IShipment;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Action;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Module;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.State;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Status;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Action.*;
import static org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.GROWTH;

/**
 * 基础盆的五行操作窗口。界面只读取已提交库存，确认、实际扣交和重验在同一笔工坊操作内完成。
 * 页面订阅随会话释放，计时只驱动观察中的倒计时，不推进或保存生产状态。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.9.0
 */
@TeaNekoInitializer(dependsOn = {FoliaMenuService.class, IFoliaItemRegistry.class})
public final class PlanterPanel implements IWorkshopObserver, ITeaNekoInitializer, Listener {
    private static final FoliaMenuSkin SKIN = new FoliaMenuSkin(PlanterContent.PLANTER, 5);
    private static final FoliaMenuSkin OPTIONS = new FoliaMenuSkin(new NamespacedKey("teaneko", "planter_options"), 5);
    private final RegistrationSlot<Listener> listener = new RegistrationSlot<>("栽培盆选物页", HandlerList::unregisterAll);
    private final FoliaChangeListeners<UUID> changes = new FoliaChangeListeners<>();
    private final FoliaChangeListeners<UUID> selectors = new FoliaChangeListeners<>();
    private final IWorkshop workshop;
    private final IShipment shipment;
    private final PlanterCycle cycle;
    private final IFoliaItemRegistry items;
    private final FoliaItemBrowser browser;
    private final FoliaMenuService menus;
    private final FoliaExecutionService execution;
    private final FoliaMessages labels;
    private final ILogger logger;

    PlanterPanel(IWorkshop workshop, IShipment shipment, PlanterCycle cycle, IFoliaItemRegistry items,
                 FoliaItemBrowser browser, FoliaMenuService menus, FoliaExecutionService execution,
                 PlanterContent content, ILogger logger) {
        this.workshop = workshop;
        this.shipment = shipment;
        this.cycle = cycle;
        this.items = items;
        this.browser = browser;
        this.menus = menus;
        this.execution = execution;
        this.labels = content.messages;
        this.logger = logger;
    }

    /**
     * @param ref 实物入口核对过的放置实例
     * @param player 带本次登录代次的主人
     */
    public void open(MachineRef ref, FoliaOnlinePlayerRef player) {
        menus.openSession(player, "", viewer -> main(ref, viewer))
                .thenCompose(session -> watch(ref, player, session.id()))
                .whenComplete((ignored, failure) -> {
                    if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                        logger.error("栽培盆", "打开栽培盆面板失败。", TaskFuture.unwrapException(failure));
                    }
                });
    }

    /** 开窗前复核授权。订阅首刷完成前菜单不接收点击，此时只显示标题和底图。 */
    private FoliaMenu main(MachineRef ref, Player viewer) {
        if (!workshop.authorized(viewer, ref)) {
            viewer.sendMessage(text(labels.text("planter.teaneko.denied"), RED));
            throw new CancellationException("栽培盆已离线或失去操作权限。");
        }
        var title = text(labels.text("item.teaneko.planter.name"));
        return new FoliaMenu(SKIN.title(title, 5, menus.hasMenuResources(viewer)), 5, Map.of());
    }

    /** {@inheritDoc} */
    @Override
    public void initialize(JavaPlugin plugin) {
        listener.register(() -> this, events -> plugin.getServer().getPluginManager().registerEvents(events, plugin));
    }

    /** @param event 只通知当前正在选物的连接，装备和副手不属于可选范围 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onSlotChange(PlayerInventorySlotChangeEvent event) {
        int slot = event.getSlot();
        if (slot >= 0 && slot < 36) {
            selectors.changed(event.getPlayer().getUniqueId());
        }
    }

    /** 同一主人名下的收集器、仓和网络变化也会使出货摘要失效。 */
    @Override
    public void changed(MachineRef ref, Change change) {
        changes.changed(ref.ownerId());
        selectors.changed(ref.ownerId());
    }

    /** 窗口关闭时由菜单服务释放本页计时和物流订阅，这里撤销剩余的机器通知。 */
    @Override
    public void close() {
        listener.close();
        selectors.close();
        changes.close();
    }

    /** 在玩家域读取同一份显示快照，绘制和操作均须复核读取前取得的修订。 */
    private Page snapshot(MachineRef ref, FoliaOnlinePlayerRef player, Player viewer) {
        long revision = workshop.revision(ref);
        var state = workshop.read(ref, GROWTH, State.class, State.empty());
        var display = new PlanterDisplay(cycle, items, labels, state, menus.hasMenuResources(viewer));
        return new Page(ref, player, revision, display);
    }

    /** 每次返回主页面均重新订阅并读取提交值，旧窗口迟到的结果不会重新打开面板。 */
    private CompletionStage<Void> watch(MachineRef ref, FoliaOnlinePlayerRef player, UUID session) {
        var observation = new Observation();
        return menus.watchForViewer(player, session, null,
                signal -> observation.subscribe(ref, shipment, changes, signal),
                viewer -> {
                    if (!workshop.authorized(viewer, ref)) {
                        viewer.closeInventory();
                        throw new CancellationException("栽培盆离线、已拆除或玩家不再具有权限。");
                    }
                    boolean changed = observation.beginRefresh();
                    var page = snapshot(ref, player, viewer);
                    long now = System.currentTimeMillis();
                    var state = page.display.state();
                    boolean running = state.status() == Status.RUNNING && now < state.nextAt()
                            && !workshop.pending(ref);
                    boolean reuse = running && !changed && workshop.revision(ref) == page.revision;
                    var frame = observation.frame(page, now, reuse, () -> buttons(page, now));
                    if (running && frame.containsKey(12)) {
                        observation.schedule(player, execution, logger, state, now);
                    }
                    return frame;
                });
    }

    /** 物流页只保留回到原实例和原连接的入口，不延长旧页面与库存快照的寿命。 */
    private FoliaMenuButton shipmentButton(MachineRef ref, FoliaOnlinePlayerRef player, boolean textured) {
        return shipment.button(ref, player, textured, () -> open(ref, player));
    }

    /**
     * 一次主页面观察。外部通知只标记刷新，倒计时最多保留一个玩家实体域预约。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private static final class Observation {
        private final StageScope timers = new StageScope();
        private final AtomicBoolean invalidated = new AtomicBoolean(true);
        private Map<Integer, FoliaMenuButton> previous = Map.of();
        private long revision = -1;
        private boolean textured;
        private @Nullable CompletableFuture<Void> timer;
        private Runnable refresh;

        /** 主页面失效时即使某项释放失败，也要注销其余订阅。 */
        private AutoCloseable subscribe(MachineRef ref, IShipment shipment, FoliaChangeListeners<UUID> changes,
                                        Runnable signal) {
            refresh = signal;
            Runnable changed = () -> {
                invalidated.set(true);
                signal.run();
            };
            var machines = changes.watch(ref.ownerId(), changed);
            try {
                var shipping = shipment.watch(ref, changed);
                return () -> {
                    try (machines; shipping) {
                        timers.close();
                    }
                };
            } catch (RuntimeException failure) {
                try {
                    machines.close();
                } catch (Exception cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        }

        /** 先清掉上一秒的预约，再读取已提交库存，读取过程中的新通知会触发下一次重画。 */
        private boolean beginRefresh() {
            if (timer != null) {
                timer.cancel(false);
                timer = null;
            }
            return invalidated.getAndSet(false);
        }

        /** 同修订、同皮肤的秒边界刷新只需复制按钮并改写进度，外部变更还要重新读取出货路线。 */
        private Map<Integer, FoliaMenuButton> frame(Page page, long now, boolean reuse,
                                                     Supplier<Map<Integer, FoliaMenuButton>> draw) {
            if (reuse && revision == page.revision && textured == page.display.textured() && previous.containsKey(12)) {
                previous = new HashMap<>(previous);
                page.display.progress(previous, now);
            } else {
                previous = draw.get();
                revision = page.revision;
                textured = page.display.textured();
            }
            return previous;
        }

        /** 等药、满组和停机没有定时任务。跨过结算点后等生产侧发布新快照。 */
        private void schedule(FoliaOnlinePlayerRef player, FoliaExecutionService execution, ILogger logger,
                              State state, long now) {
            long second = state.round().start() + state.round().duration() - (state.secondsLeft(now) - 1) * 1000;
            long next = Math.min(second, state.nextAt());
            long ticks = Math.max(1, Math.ceilDiv(next - System.currentTimeMillis(), 50));
            timer = timers.track(execution.runForPlayerLater(player, ticks, ignored -> refresh.run()));
            timer.whenComplete((ignored, failure) -> {
                if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                    logger.error("栽培盆", "预约栽培盆倒计时刷新失败。", TaskFuture.unwrapException(failure));
                }
            });
        }
    }

    /**
     * 本次按钮绑定的实物、连接和部件快照。窗口、背包及其物品只在实体域回调中临时借用。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Page(MachineRef ref, FoliaOnlinePlayerRef player, long revision, PlanterDisplay display) {
        /** 定量未完时保留余轮，整批完成后按原目标重开。 */
        private String startTitle() {
            var state = display.state();
            if (!state.batch()) {
                return display.label("start");
            }
            if (state.remaining() > 0) {
                return display.format("batch.resume", Map.of("remaining", state.remaining()));
            }
            return display.format(state.status() == Status.COMPLETED ? "batch.restart" : "batch.start",
                    Map.of("target", state.target()));
        }

        /** 选物入口和背包选择页使用相同的允许物品说明。 */
        private String selectHint(Action action) {
            return switch (action) {
                case PUT_SEED -> display.label("mother.select_packet");
                case PUT_PLUGIN -> display.format("plugin.select", Map.of(
                        "fertilizer", display.item("planter_fertilizer"),
                        "gleaner", display.item("planter_gleaner"), "weeder", display.item("planter_weeder"),
                        "counter", display.item("planter_counter")));
                case PUT_SUPPLY -> display.format("supply.invalid", Map.of("material", display.supply()));
                default -> throw new IllegalArgumentException("未知的栽培盆选物入口。");
            };
        }
    }

    /** 主视图只按当前已安装插件展示设置和耗材。 */
    private Map<Integer, FoliaMenuButton> buttons(Page page, long now) {
        var display = page.display;
        var state = display.state();
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        buttons.put(43, FoliaMenuButton.named(Material.BARRIER, text(display.label("close"), RED))
                .withPlayerAction((click, viewer) -> viewer.closeInventory()));
        if (workshop.pending(page.ref) || workshop.revision(page.ref) != page.revision || now >= state.nextAt()) {
            buttons.put(4, display.icon("pending", Material.CLOCK, display.label("busy"), display.label("refresh"))
                    .withAction(click -> watch(page.ref, page.player, click.sessionId())));
            return buttons;
        }
        buttons.put(1, new FoliaMenuButton(items.create(PlanterContent.PLANTER, 1)));
        buttons.put(4, display.status());
        buttons.put(7, shipmentButton(page.ref, page.player, display.textured()));
        if (state.mother() == null) {
            buttons.put(10, display.icon("load_seed", Material.WHEAT_SEEDS, display.label("mother.empty"),
                    page.selectHint(PUT_SEED)).withAction(click -> options(page, click, PUT_SEED)));
        } else {
            buttons.put(10, display.mother());
            if (state.status() == Status.WAIT_HERBICIDE) {
                buttons.put(19, display.icon("untreated", Material.DEAD_BUSH, display.label("weed.resolve")));
            } else if (state.status() == Status.RUNNING) {
                buttons.put(19, display.icon("end_take", Material.SHEARS, display.label("confirm.seed"),
                        display.label("mother.take_now")).withAction(click -> options(page, click, ABORT_SEED)));
            } else {
                buttons.put(19, direct(page, display.icon("return_seed", Material.WHEAT_SEEDS,
                        display.label("mother.take")), TAKE_SEED));
            }
        }
        display.progress(buttons, now);
        var product = display.product();
        buttons.put(16, state.product() == null ? product : direct(page, product, TAKE_PRODUCT));
        modules(page, buttons);
        if (state.status() == Status.WAIT_HERBICIDE) {
            buttons.put(40, display.icon("give_up", Material.DEAD_BUSH, display.label("weed.give_up"),
                    display.label("weed.warn")).withAction(click -> options(page, click, ABANDON)));
        } else if (state.stopped()) {
            var start = display.icon("start", Material.LIME_DYE, page.startTitle(),
                    display.label(state.mother() == null ? "start.need" : "start.confirm"));
            buttons.put(40, state.mother() == null ? start : start.withAction(click -> options(page, click, START)));
        } else if (state.stopAfterRound()) {
            buttons.put(40, display.icon("stop_later", Material.CLOCK, display.label("stopping")));
        } else {
            boolean active = state.status() == Status.RUNNING;
            buttons.put(40, direct(page, display.icon(active ? "stop_later" : "stop", Material.RED_DYE,
                    display.label(active ? "stop_after" : "stop")), STOP));
        }
        return buttons;
    }

    /** 只有已停机并取清余料才可卸件。计数只允许在定量模式停机调整。 */
    private void modules(Page page, Map<Integer, FoliaMenuButton> buttons) {
        var display = page.display;
        var state = display.state();
        if (state.module() == Module.NONE) {
            var empty = display.icon("socket", Material.IRON_NUGGET,
                    display.format("plugin.empty", Map.of("tier", 1)), page.selectHint(PUT_PLUGIN),
                    display.label(state.stopped() ? "plugin.recipes" : "plugin.stop"));
            buttons.put(22, state.stopped() ? empty.withAction(click -> options(page, click, PUT_PLUGIN)) : empty);
            return;
        }
        boolean remove = state.stopped() && state.supply() == null;
        String hint = remove ? display.format("plugin.retrieve", Map.of("plugin", display.module()))
                : state.stopped() ? display.format("supply.clear", Map.of("material", display.supply()))
                : display.label("plugin.stop");
        String effect = switch (state.module()) {
            case FERTILIZER -> display.format("plugin.fertilize", Map.of("fertilizer", display.supply(),
                    "amount", 1, "percent", 20));
            case GLEANER -> display.format("plugin.glean", Map.of("chance", 10));
            case WEEDER -> display.format("plugin.weed", Map.of("low", 1, "high", 3));
            case COUNTER -> display.format("batch.bound", Map.of("low", 1, "high", 64));
            case NONE -> throw new IllegalStateException("尚未安装栽培盆插件。");
        };
        var plugin = FoliaMenuButton.described(state.plugin().item(1), text(effect, WHITE), text(hint, YELLOW));
        buttons.put(22, remove ? direct(page, plugin, TAKE_PLUGIN) : plugin);
        if (state.module() == Module.FERTILIZER || state.module() == Module.WEEDER) {
            var supply = display.supply();
            String title = display.format("supply.stock", Map.of("material", supply, "amount", state.supplyCount(),
                    "limit", state.supply() == null ? 64 : state.supply().maxStackSize()));
            var line = display.format("supply.add", Map.of("material", supply));
            var stock = state.supply() == null ? display.icon("feed", Material.FLOWER_POT, title, line)
                    : FoliaMenuButton.described(state.supply().item(state.supplyCount()), text(title, WHITE),
                    text(line, YELLOW));
            buttons.put(25, stock.withAction(click -> options(page, click, PUT_SUPPLY)));
        }
        if (state.module() == Module.FERTILIZER) {
            var toggle = display.icon("gear", Material.BONE_MEAL,
                    display.label(state.waitFertilizer() ? "supply.wait" : "supply.fallback"),
                    display.label(state.stopped() ? "supply.toggle" : "plugin.setting"),
                    state.status() == Status.RUNNING ? display.label("supply.next") : effect);
            buttons.put(31, state.stopped() ? direct(page, toggle, TOGGLE_FERTILIZER) : toggle);
        } else if (state.module() == Module.COUNTER) {
            String title = display.label("batch.continuous");
            if (state.batch()) {
                title = state.remaining() == 0
                        ? display.format("batch.set", Map.of("target", state.target()))
                        : display.format("batch.target", Map.of("target", state.target(),
                                "remaining", state.remaining()));
            }
            var toggle = display.icon("gear", Material.CLOCK, title,
                    display.label(state.stopped() ? "batch.toggle" : "plugin.setting"));
            buttons.put(31, state.stopped() ? direct(page, toggle, TOGGLE_BATCH) : toggle);
            if (state.stopped() && state.batch()) {
                buttons.put(29, adjustment(page, -8, MINUS_EIGHT));
                buttons.put(30, adjustment(page, -1, MINUS_ONE));
                buttons.put(32, adjustment(page, 1, PLUS_ONE));
                buttons.put(33, adjustment(page, 8, PLUS_EIGHT));
            }
        }
    }

    private FoliaMenuButton adjustment(Page page, int change, Action action) {
        var display = page.display;
        String value = "%+d".formatted(change);
        var button = display.icon(change > 0 ? "plus" : "minus", change > 0 ? Material.LIME_DYE : Material.RED_DYE,
                display.format("batch.shift", Map.of("change", value)),
                display.format("batch.bound", Map.of("low", 1, "high", 64)))
                .withIcon(icon -> icon.asQuantity(Math.abs(change)));
        return display.state().target() == (change > 0 ? 64 : 1) ? button : direct(page, button, action);
    }

    /** 只在进出净底子页时换窗。背包和盆内变化重画新会话中的按钮，不沿用旧窗口权限。 */
    private CompletionStage<Void> options(Page page, FoliaMenuClick click, Action action) {
        var display = page.display;
        boolean selecting = action == PUT_SEED || action == PUT_PLUGIN || action == PUT_SUPPLY;
        var notifications = selecting ? selectors : changes;
        return menus.replaceForViewer(click, "", viewer -> {
            requireOptionAccess(page, viewer);
            var title = text(display.label(selecting ? "options.select" : "options.confirm"));
            var skin = OPTIONS.title(title, 5, menus.hasMenuResources(viewer));
            return new FoliaMenu(skin, 5, Map.of());
        }).thenCompose(session -> menus.watchForViewer(page.player, session.id(), null,
                signal -> notifications.watch(page.player.uuid(), signal),
                viewer -> child(page, viewer, action, selecting)));
    }

    /** 开窗与订阅刷新分别核对授权，避免换窗期间失权后仍能看到选物或确认内容。 */
    private void requireOptionAccess(Page page, Player viewer) {
        if (!workshop.authorized(viewer, page.ref)) {
            viewer.closeInventory();
            throw new CancellationException("栽培盆操作页已失效。");
        }
    }

    /** 损失确认只能用于原轮次。失效时立即撤下确认与背包映像，保留安全的返回入口。 */
    private Map<Integer, FoliaMenuButton> child(Page page, Player viewer, Action action, boolean selecting) {
        requireOptionAccess(page, viewer);
        var display = page.display;
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        buttons.put(43, FoliaMenuButton.named(Material.ARROW, text(display.label("back"), GOLD))
                .withAction(click -> back(page, click)));
        if (workshop.pending(page.ref) || workshop.revision(page.ref) != page.revision
                || System.currentTimeMillis() >= display.state().nextAt()) {
            buttons.put(40, display.icon("pending", Material.CLOCK, display.label("changed"), display.label("back"))
                    .withAction(click -> back(page, click)));
        } else if (selecting) {
            select(page, viewer, action, buttons);
        } else {
            confirm(page, action, buttons);
        }
        return buttons;
    }

    /** 选择页仅投影背包储物槽。序号、数量及单件组件均要在点击时复核。 */
    private void select(Page page, Player viewer, Action action, Map<Integer, FoliaMenuButton> buttons) {
        var display = page.display;
        var state = display.state();
        var storage = viewer.getInventory().getStorageContents();
        int count = 0;
        for (int slot = 0; slot < storage.length; slot++) {
            var stack = storage[slot];
            if (stack == null || stack.isEmpty() || !items.hasIdentity(stack)) {
                continue;
            }
            var sample = StackSample.of(stack);
            int amount = stack.getAmount();
            int accepted = cycle.apply(state, action, sample, amount, state.at()).amount();
            if (accepted == 0) {
                continue;
            }
            int index = slot;
            var title = display.format("select.slot", Map.of("slot", slot + 1, "amount", accepted));
            buttons.put(slot, FoliaMenuButton.described(stack, text(title, AQUA),
                    text(display.label("select.deposit"), GREEN)).withPlayerStage((press, owner) -> {
                var current = owner.getInventory().getItem(index);
                if (current == null || current.isEmpty() || current.getAmount() != amount
                        || !current.isSimilar(sample.item(1))) {
                    owner.sendMessage(text(display.label("changed.slot"), RED));
                    return back(page, press);
                }
                return submit(page, press, owner, action, index, sample, amount, accepted);
            }));
            count++;
        }
        String title = switch (action) {
            case PUT_SEED -> display.label("mother.empty");
            case PUT_PLUGIN -> display.label("plugin.choose");
            case PUT_SUPPLY -> display.format("supply.add", Map.of("material", display.supply()));
            default -> throw new IllegalArgumentException("未知的栽培盆装入操作。");
        };
        String hint = count == 0 && action == PUT_SEED && state.product() == null
                ? display.label("mother.invalid") : page.selectHint(action);
        buttons.put(40, display.icon("deposit", Material.HOPPER, title, hint,
                display.label(count == 0 ? "select.empty" : "select.deposit")));
        if (action == PUT_PLUGIN) {
            buttons.put(38, FoliaMenuButton.named(Material.BOOK, text(display.label("plugin.recipes"), GOLD))
                    .withAction(ignored -> browser.openRecipes(page.player)));
        } else if (action == PUT_SUPPLY && state.supply() != null) {
            buttons.put(38, direct(page, display.icon("withdraw", Material.CHEST, display.label("supply.take"),
                    display.label("select.take")), TAKE_SUPPLY));
        }
    }

    /** 二次确认仍绑定看到损失提示时的修订，不把过期同意沿用到下一轮。 */
    private void confirm(Page page, Action action, Map<Integer, FoliaMenuButton> buttons) {
        var display = page.display;
        var title = switch (action) {
            case START -> page.startTitle();
            case ABORT_SEED -> display.label("confirm.seed");
            case ABANDON -> display.label("weed.give_up");
            default -> throw new IllegalArgumentException("未知的栽培盆确认操作。");
        };
        var hint = switch (action) {
            case ABORT_SEED -> display.label("mother.take_now");
            case ABANDON -> display.label("weed.warn");
            default -> display.label("start.confirm");
        };
        buttons.put(13, display.mother());
        buttons.put(21, direct(page, display.icon("accept", Material.LIME_DYE,
                display.format("confirm", Map.of("action", title)), hint), action));
        buttons.put(23, FoliaMenuButton.named(Material.BARRIER, text(display.label("cancel"), RED))
                .withAction(click -> back(page, click)));
    }

    /** 只有实际仍在查看这张子页时，才允许重新打开五行主盆。 */
    private CompletionStage<Void> back(Page page, FoliaMenuClick click) {
        return menus.replaceForViewer(click, "", viewer -> main(page.ref, viewer))
                .thenCompose(session -> watch(page.ref, page.player, session.id()));
    }

    /** 主盆上的直接动作只重读当前窗口，选物或确认完成后才切换主题。 */
    private CompletionStage<Void> finish(Page page, FoliaMenuClick click, Action action) {
        return switch (action) {
            case PUT_SEED, PUT_PLUGIN, PUT_SUPPLY, TAKE_SUPPLY, START, ABORT_SEED, ABANDON -> back(page, click);
            default -> watch(page.ref, page.player, click.sessionId());
        };
    }

    /** 取货样品只在玩家域提取，异步队列拿不到玩家或物品堆。 */
    private FoliaMenuButton direct(Page page, FoliaMenuButton button, Action action) {
        var state = page.display.state();
        return button.withPlayerStage((click, viewer) -> {
            var sample = switch (action) {
                case TAKE_SEED, ABORT_SEED -> cycle.seed(state);
                case TAKE_PLUGIN -> state.plugin();
                case TAKE_PRODUCT -> state.product();
                case TAKE_SUPPLY -> state.supply();
                default -> null;
            };
            int amount = switch (action) {
                case TAKE_SUPPLY -> state.supplyCount();
                case TAKE_PRODUCT -> state.productCount();
                default -> 1;
            };
            return submit(page, click, viewer, action, -1, sample, 0, amount);
        });
    }

    /** 所有按钮走同主事务。背包可收量和当前可取量不同时，只提交实际交付数。 */
    private CompletionStage<Void> submit(Page page, FoliaMenuClick click, Player viewer, Action action, int slot,
                                         @Nullable StackSample sample, int expectedCount, int limit) {
        var display = page.display;
        if (!workshop.authorized(viewer, page.ref)) {
            viewer.sendMessage(text(display.label("denied"), RED));
            viewer.closeInventory();
            return completedFuture(null);
        }
        var request = PlanterRecords.request(click.clickId(), action, page.revision, display.state().rounds(),
                click.click().name(), slot, expectedCount, sample);
        int max = click.click() == ClickType.RIGHT ? 1 : limit;
        var noSpace = new AtomicBoolean();
        return workshop.submit(page.ref, page.player, request, edit -> {
            if (!edit.require(page.ref, page.revision, true)) {
                return completedFuture(0);
            }
            var current = edit.read(page.ref, GROWTH, State.class, State.empty());
            if (System.currentTimeMillis() >= current.nextAt() || current.rounds() != display.state().rounds()) {
                return completedFuture(0);
            }
            CompletionStage<Integer> planned;
            if (sample == null) {
                planned = completedFuture(1);
            } else if (slot >= 0) {
                // 原槽已按点击样品核对，补料试装再按盆中同品验真，使计划和机内余料使用同一编码。
                var material = action == PUT_SUPPLY && current.supply() != null ? current.supply() : sample;
                planned = edit.deposit(slot, material, expectedCount, max);
            } else {
                planned = edit.withdraw(sample, max);
            }
            return planned.thenCompose(amount -> {
                if (amount <= 0) {
                    noSpace.set(slot < 0 && sample != null);
                    return completedFuture(0);
                }
                CompletionStage<PlanterCycle.Result> adjusted = slot >= 0
                        ? execution.supplyForPlayer(page.player, ignored ->
                                cycle.apply(current, action, sample, amount, System.currentTimeMillis()))
                        : completedFuture(cycle.apply(current, action, null, amount, System.currentTimeMillis()));
                return adjusted.thenApply(result -> {
                    if (amount != result.amount() || System.currentTimeMillis() >= current.nextAt()) {
                        return 0;
                    }
                    edit.write(page.ref, GROWTH, result.state());
                    return amount;
                });
            });
        }).thenCompose(receipt -> {
            if (receipt.status() == Transfer.Status.COMMITTED) {
                return finish(page, click, action);
            }
            String reason = receipt.status() == Transfer.Status.UNCERTAIN ? "pending"
                    : noSpace.get() ? "no_space" : "changed";
            return execution.runForPlayer(page.player, owner -> owner.sendMessage(text(display.label(reason), RED)))
                    .thenCompose(ignored -> finish(page, click, action));
        });
    }
}
