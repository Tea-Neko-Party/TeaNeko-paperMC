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
import org.zexnocs.teaneko.mc.core.menu.FoliaDepositMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaDepositMenu.Selection;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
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
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
@TeaNekoInitializer(dependsOn = {FoliaMenuService.class, IFoliaItemRegistry.class})
public final class PlanterPanel implements IWorkshopObserver, ITeaNekoInitializer, Listener {
    private static final int PLUGIN = 10;
    private static final int SEED = 19;
    private static final int SUPPLY = 28;
    private static final Set<Integer> TARGETS = Set.of(SEED, PLUGIN, SUPPLY);
    private static final FoliaMenuSkin SKIN = new FoliaMenuSkin(new NamespacedKey("teaneko", "planter_live"), 5);
    private final RegistrationSlot<Listener> listener = new RegistrationSlot<>("栽培盆背包选料", HandlerList::unregisterAll);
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

    /** 同盆失效时撤销选料。其他同主机器只刷新出货摘要，不中断本盆的选择。 */
    @Override
    public void changed(MachineRef ref, Change change) {
        changes.changed(ref.instanceId());
        selectors.changed(ref.ownerId());
    }

    /** 窗口关闭时由菜单服务释放本页计时和物流订阅，这里撤销剩余的机器通知。 */
    @Override
    public void close() {
        listener.close();
        selectors.close();
        changes.close();
    }

    /** 首次开窗与从危险确认页返回时各自订阅，主窗选料和提交不替换窗口。 */
    private CompletionStage<Void> watch(MachineRef ref, FoliaOnlinePlayerRef player, UUID session) {
        var observation = new Observation();
        var menu = new FoliaDepositMenu<Deposit>(TARGETS,
                (viewer, source) -> select(ref, observation, viewer, source),
                (viewer, deposit) -> draw(ref, player, observation, viewer, deposit));
        return menus.watchDepositForViewer(player, session, null,
                signal -> observation.subscribe(ref, player, shipment, changes, selectors, signal), menu);
    }

    /** 只读已提交的快照。倒计时缓存不含确认按钮，取消、换栈和失效后不能重现旧报价。 */
    private Map<Integer, FoliaMenuButton> draw(MachineRef ref, FoliaOnlinePlayerRef player, Observation observation,
                                               Player viewer, @Nullable Deposit deposit) {
        authorize(ref, viewer);
        boolean changed = observation.beginRefresh();
        long generation = observation.generation.get();
        long loadEpoch = workshop.loadEpoch(ref);
        long revision = workshop.revision(ref);
        var state = workshop.read(ref, GROWTH, State.class, State.empty());
        var display = new PlanterDisplay(cycle, items, labels, state, menus.hasMenuResources(viewer));
        var page = new Page(ref, player, revision, loadEpoch, observation.generation, generation, display);
        long now = System.currentTimeMillis();
        boolean current = page.current(workshop, now);
        observation.page = current ? page : null;
        boolean running = current && state.status() == Status.RUNNING;
        var frame = observation.frame(page, now, running && !changed, () -> buttons(page, now, current));
        if (running) {
            observation.schedule(player, execution, logger, state, now);
        }
        if (!current || deposit == null || !deposit.page.current(workshop, now)) {
            return frame;
        }
        var selected = new HashMap<>(frame);
        selected.keySet().removeIf(slot -> slot >= 36 || slot == 7);
        selected.put(25, display.product(false));
        selected.put(deposit.target, deposit.offer.withPlayerStage((click, owner) -> {
            authorize(ref, owner);
            if (!deposit.page.current(workshop, System.currentTimeMillis())) {
                owner.sendMessage(text(display.label("changed"), RED));
                return completedFuture(null);
            }
            return submit(deposit.page, click, owner, deposit.action, deposit.source, deposit.sample, deposit.amount);
        }));
        selected.put(44, display.icon("button_cancel", Material.BARRIER, display.label("deposit.cancel"))
                .withPlayerAction((click, owner) -> authorize(ref, owner)));
        return selected;
    }

    /** 在原槽选料时按实物身份和本盆状态试装，只有原生产规则认可的数量才允许确认。 */
    private @Nullable Deposit select(MachineRef ref, Observation observation, Player viewer,
                                     Selection source) {
        authorize(ref, viewer);
        var page = observation.page;
        if (page == null || !page.current(workshop, System.currentTimeMillis())) {
            viewer.sendMessage(text(labels.text("planter.teaneko.changed"), RED));
            return null;
        }
        var stack = source.stack();
        var state = page.display.state();
        NamespacedKey key;
        try {
            key = items.keyOf(stack).orElse(null);
        } catch (IllegalArgumentException damaged) {
            key = null;
        }
        var display = page.display;
        if (key == null) {
            viewer.sendMessage(text(display.label("mother.invalid"), RED));
            return null;
        }
        // 装种只验粒、看品系。预览不运行生产时钟，实际成交才按当前委托开轮。
        var action = PlanterProduct.SEEDS.containsKey(key) ? PUT_SEED
                : Module.PLUGINS.containsKey(key) ? PUT_PLUGIN : PUT_SUPPLY;
        var sample = StackSample.of(stack);
        var quote = cycle.apply(state, action, sample, source.amount(), state.at());
        int accepted = quote.amount();
        if (accepted == 0) {
            String reason;
            if (action == PUT_SEED && state.mother() != null) {
                reason = display.label(state.status() == Status.WAIT_HERBICIDE ? "weed.resolve" : "mother.occupied");
            } else if (action == PUT_SEED && state.product() != null) {
                reason = display.label("product.incompatible");
            } else if (action == PUT_PLUGIN) {
                reason = display.label(state.stopped() ? "plugin.occupied" : "plugin.stop");
            } else if (PlanterContent.HERBICIDE.equals(key) && state.module() != Module.WEEDER
                    || "teaneko:nitrophosphate".equals(key.asString()) && state.module() != Module.FERTILIZER) {
                reason = display.format("plugin.need", Map.of("plugin", display.item(PlanterContent.HERBICIDE.equals(key)
                        ? "planter_weeder" : "planter_fertilizer")));
            } else if (state.supply() != null && state.supplyCount() == state.supply().maxStackSize()) {
                reason = display.label("supply.full");
            } else {
                reason = display.label("deposit.invalid");
            }
            viewer.sendMessage(text(reason, RED));
            return null;
        }
        var origin = text(display.format("deposit.slot", Map.of("slot", source.slot() + 1, "amount", accepted,
                "left", source.count() - accepted)), AQUA);
        var confirm = text(display.format("deposit.confirm", Map.of("amount", accepted)), GREEN);
        var pending = text(display.label("deposit.pending"), YELLOW);
        if (action == PUT_SEED) {
            var preview = new PlanterDisplay(cycle, items, labels, quote.state(), display.textured());
            var terms = text(preview.opening(), GOLD);
            viewer.sendActionBar(terms);
            var offer = preview.mother(confirm, origin, pending, text(display.label("mother.auto"), WHITE), terms);
            return new Deposit(page, PUT_SEED_AUTO, SEED, source, sample, accepted, offer);
        }
        if (action == PUT_PLUGIN) {
            var offer = FoliaMenuButton.described(sample.item(1), origin, pending, confirm);
            return new Deposit(page, action, PLUGIN, source, sample, accepted, offer);
        }
        int left = quote.state().supplyCount();
        int used = state.supplyCount() + accepted - left;
        var terms = text(display.format("supply.offer", Map.of("stock", state.supplyCount(), "amount", accepted,
                "used", used, "left", left)), used == 0 ? WHITE : GOLD);
        String effect;
        if (quote.state().status() == Status.WAIT_HERBICIDE) {
            effect = display.format("weed.wait", Map.of("herbicide", display.supply(),
                    "missing", state.weedLevel() - left));
        } else if (used > 0) {
            effect = display.label(state.status() == Status.WAIT_HERBICIDE ? "supply.cure" : "supply.begin");
            viewer.sendActionBar(terms);
        } else {
            effect = display.label(state.module() == Module.FERTILIZER ? "supply.next" : "supply.reserve");
        }
        var offer = FoliaMenuButton.described(sample.item(accepted), origin, pending, terms,
                text(effect, YELLOW), confirm);
        return new Deposit(page, action, SUPPLY, source, sample, accepted, offer);
    }

    /**
     * 同一窗口一次选择的投料目标与已核准数量。原槽、原按键和整叠数量不随确认动作变化。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.10.0
     * @version MC-1.11.0
     */
    private record Deposit(Page page, Action action, int target, Selection source,
                           StackSample sample, int amount, FoliaMenuButton offer) {
    }

    /**
     * 一次主页面观察。外部通知只标记刷新，倒计时最多保留一个玩家实体域预约。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.8.0
     * @version MC-1.11.0
     */
    private static final class Observation implements AutoCloseable {
        private final AtomicLong generation = new AtomicLong();
        private @Nullable Page page;
        private @Nullable AutoCloseable machines;
        private @Nullable AutoCloseable inventory;
        private @Nullable AutoCloseable shipping;
        private final StageScope timers = new StageScope();
        private final AtomicBoolean invalidated = new AtomicBoolean(true);
        private Map<Integer, FoliaMenuButton> previous = Map.of();
        private long revision = -1;
        private long loadEpoch = -1;
        private boolean textured;
        private @Nullable CompletableFuture<Void> timer;
        private Runnable refresh;

        /** 主页面失效时即使某项释放失败，也要注销其余订阅。 */
        private AutoCloseable subscribe(MachineRef ref, FoliaOnlinePlayerRef player, IShipment shipment,
                                        FoliaChangeListeners<UUID> changes, FoliaChangeListeners<UUID> selectors,
                                        Runnable signal) {
            refresh = signal;
            Runnable changed = () -> {
                invalidated.set(true);
                signal.run();
            };
            try {
                machines = changes.watch(ref.instanceId(), () -> {
                    // 同修订卸载重载也必须重新选料，即使通知合并成了一次重画。
                    generation.incrementAndGet();
                    changed.run();
                });
                inventory = selectors.watch(player.uuid(), changed);
                shipping = shipment.watch(ref, changed);
                return this;
            } catch (RuntimeException failure) {
                try {
                    close();
                } catch (Exception cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        }

        /** 任一来源订阅失败，或当前主窗已离开，均释放已取得的订阅和原预约。 */
        @Override
        public void close() throws Exception {
            try (var machine = machines; var slots = inventory; var logistics = shipping) {
                timers.close();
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

        /** 仅在同一加载代次内复用按钮，避免秒边界刷新沿用重载前的操作。 */
        private Map<Integer, FoliaMenuButton> frame(Page page, long now, boolean reuse,
                                                     Supplier<Map<Integer, FoliaMenuButton>> draw) {
            if (reuse && revision == page.revision && loadEpoch == page.loadEpoch
                    && textured == page.display.textured() && previous.containsKey(SEED)) {
                previous = new HashMap<>(previous);
                page.display.progress(previous, now);
            } else {
                previous = draw.get();
                revision = page.revision;
                loadEpoch = page.loadEpoch;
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
     * @date 2026/12/28
     * @since MC-1.8.0
     * @version MC-1.11.0
     */
    private record Page(MachineRef ref, FoliaOnlinePlayerRef player, long revision, long loadEpoch,
                        AtomicLong notifications, long generation, PlanterDisplay display) {
        /** 选料、重绘与提交都绑定同一加载代次、已提交修订和结算点。 */
        private boolean current(IWorkshop workshop, long now) {
            return generation == notifications.get() && revision == workshop.revision(ref)
                    && loadEpoch >= 0 && loadEpoch == workshop.loadEpoch(ref)
                    && !workshop.pending(ref) && now < display.state().nextAt();
        }
    }

    /** 主视图只在有对应状态时提供操作。复核与设置页复用只读物品区。 */
    private Map<Integer, FoliaMenuButton> buttons(Page page, long now, boolean current) {
        var display = page.display;
        var state = display.state();
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        if (!current) {
            buttons.put(22, display.icon("pending", Material.CLOCK, display.label("busy"), display.label("refresh"))
                    .withAction(click -> watch(page.ref, page.player, click.sessionId())));
            return buttons;
        }
        contents(display, buttons, now, true);
        buttons.put(7, shipment.button(page.ref, page.player, display.textured(), () -> open(page.ref, page.player)));
        if (state.product() != null) {
            buttons.put(25, direct(page, buttons.get(25), TAKE_PRODUCT));
        }
        if (state.module() == Module.NONE) {
            buttons.put(36, FoliaMenuButton.named(Material.BOOK, text(display.label("plugin.recipes"), GOLD))
                    .withPlayerStage((click, viewer) -> {
                        authorize(page.ref, viewer);
                        return browser.openRecipes(page.player);
                    }));
        } else if (state.stopped() && state.status() != Status.COMPLETED && state.supply() == null) {
            buttons.put(36, direct(page, display.icon("eject", Material.CHEST,
                    display.format("plugin.retrieve", Map.of("plugin", display.module())),
                    display.label("plugin.reset")), TAKE_PLUGIN));
        }
        if (state.supply() != null) {
            buttons.put(37, direct(page, display.icon("withdraw", Material.CHEST, display.label("supply.take"),
                    display.label("select.take")), TAKE_SUPPLY));
        }
        if (state.mother() != null && state.status() != Status.WAIT_HERBICIDE) {
            boolean active = state.status() == Status.RUNNING;
            var take = display.icon(active ? "end_take" : "return_seed", active ? Material.SHEARS : Material.WHEAT_SEEDS,
                    display.label(active ? "confirm.seed" : "mother.take"), loss(display, active ? ABORT_SEED : TAKE_SEED));
            buttons.put(38, active || state.remaining() > 0
                    ? take.withPlayerStage((click, viewer) -> confirm(page, click, viewer, active ? ABORT_SEED : TAKE_SEED))
                    : direct(page, take, TAKE_SEED));
        }
        if (state.stopped() && state.module() == Module.FERTILIZER) {
            buttons.put(40, direct(page, display.icon(state.waitFertilizer() ? "fert_wait" : "fert_skip",
                    Material.BONE_MEAL, display.label(state.waitFertilizer() ? "supply.wait" : "supply.fallback"),
                    display.label("supply.toggle")), TOGGLE_FERTILIZER));
        } else if (state.stopped() && state.status() != Status.COMPLETED && state.module() == Module.COUNTER) {
            buttons.put(40, display.icon("rounds", Material.CLOCK, display.format("plugin.settings",
                    Map.of("plugin", display.module())), display.mode(), display.label("batch.reset"))
                    .withPlayerStage((click, viewer) -> {
                        authorize(page.ref, viewer);
                        return menus.watchForViewer(page.player, click.sessionId(), null,
                                signal -> changes.watch(page.ref.instanceId(), signal), owner -> settings(page, owner));
                    }));
        }
        if (state.status() == Status.WAIT_HERBICIDE) {
            buttons.put(43, display.icon("give_up", Material.DEAD_BUSH, display.label("weed.give_up"),
                    display.label("weed.warn")).withPlayerStage((click, viewer) -> confirm(page, click, viewer, ABANDON)));
        } else if (state.status() == Status.IDLE && state.mother() != null) {
            buttons.put(42, display.icon("repeat", Material.LIME_DYE, display.label("resume"), display.opening())
                    .withPlayerStage((click, viewer) -> confirm(page, click, viewer, RESUME)));
        } else if (state.stopAfterRound()) {
            buttons.put(42, display.icon("stop_later", Material.CLOCK, display.label("stopping")));
        } else if (!state.stopped()) {
            boolean active = state.status() == Status.RUNNING;
            buttons.put(42, direct(page, display.icon(active ? "stop_later" : "stop", Material.RED_DYE,
                    display.label(active ? "stop_after" : "stop")), STOP));
        }
        return buttons;
    }

    /** 实物替换空槽剪影。插件、母种和耗材均不在本格授予取回动作。 */
    private void contents(PlanterDisplay display, Map<Integer, FoliaMenuButton> buttons, long now, boolean main) {
        var state = display.state();
        buttons.put(SEED, state.mother() == null
                ? display.icon("ghost_seed", Material.WHEAT_SEEDS, display.label("mother.empty"),
                        display.label("mother.select_packet"), display.label("mother.setup"),
                        display.label("ready"), display.label("deposit.choose"))
                : display.mother());
        display.progress(buttons, now);
        buttons.put(25, display.product(main));
        if (state.status() == Status.FULL) {
            buttons.put(34, display.icon("product_full", Material.CHEST, display.label("state.full"),
                    display.label("product.full")));
        } else if (state.status() == Status.WAIT_HERBICIDE || state.status() == Status.WAIT_FERTILIZER) {
            boolean cure = state.status() == Status.WAIT_HERBICIDE;
            int missing = cure ? state.weedLevel() - state.supplyCount() : 1;
            buttons.put(29, display.icon("supply_low", cure ? Material.GLASS_BOTTLE : Material.BONE_MEAL,
                    display.format("supply.short", Map.of("material", display.supply(), "missing", missing)),
                    display.label("deposit.choose")));
        }
        if (state.module() == Module.NONE) {
            var hint = display.format("plugin.select", Map.of(
                    "fertilizer", display.item("planter_fertilizer"), "gleaner", display.item("planter_gleaner"),
                    "weeder", display.item("planter_weeder"), "counter", display.item("planter_counter")));
            buttons.put(PLUGIN, display.icon("ghost_module", Material.IRON_NUGGET,
                    display.format("plugin.empty", Map.of("tier", 1)), hint,
                    display.label(state.stopped() ? "deposit.choose" : "plugin.stop")));
            buttons.put(SUPPLY, display.icon("ghost_supply", Material.FLOWER_POT,
                    display.label("supply.empty"), display.label("supply.module")));
            return;
        }
        String effect = switch (state.module()) {
            case FERTILIZER -> display.format("plugin.fertilize", Map.of("fertilizer", display.supply(),
                    "amount", 1, "percent", 20));
            case GLEANER -> display.format("plugin.glean", Map.of("chance", 10));
            case WEEDER -> display.format("plugin.weed", Map.of("low", 1, "high", 3));
            case COUNTER -> display.mode();
            case NONE -> throw new IllegalStateException("尚未安装栽培盆插件。");
        };
        String hint;
        if (!state.stopped()) {
            hint = display.label("plugin.stop");
        } else if (state.status() == Status.COMPLETED) {
            hint = display.label("mother.replant");
        } else if (state.supply() != null) {
            hint = display.format("supply.clear", Map.of("material", display.supply()));
        } else {
            hint = display.format("plugin.retrieve", Map.of("plugin", display.module()));
        }
        buttons.put(PLUGIN, FoliaMenuButton.described(state.plugin().item(1), text(effect, WHITE), text(hint, YELLOW)));
        if (state.module() == Module.FERTILIZER || state.module() == Module.WEEDER) {
            var supply = display.supply();
            String title = display.format("supply.stock", Map.of("material", supply, "amount", state.supplyCount(),
                    "limit", state.supply() == null ? 64 : state.supply().maxStackSize()));
            var line = display.format("supply.add", Map.of("material", supply));
            var choose = display.label("deposit.choose");
            var stock = state.supply() == null ? display.icon("ghost_supply", Material.FLOWER_POT, title, line, choose)
                    : FoliaMenuButton.described(state.supply().item(state.supplyCount()), text(title, WHITE),
                    text(line, YELLOW), text(choose, WHITE));
            buttons.put(SUPPLY, stock);
        }
    }

    /** 独占的定量页按实物通知刷新。调量提交后仍留在本页，读数本身不切换模式。 */
    private Map<Integer, FoliaMenuButton> settings(Page source, Player viewer) {
        authorize(source.ref, viewer);
        long loadEpoch = workshop.loadEpoch(source.ref);
        var revision = workshop.revision(source.ref);
        var state = workshop.read(source.ref, GROWTH, State.class, State.empty());
        var display = new PlanterDisplay(cycle, items, labels, state, menus.hasMenuResources(viewer));
        var page = new Page(source.ref, source.player, revision, loadEpoch,
                source.notifications, source.generation, display);
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        buttons.put(44, display.icon("button_back", Material.ARROW, display.label("back"))
                .withAction(click -> watch(page.ref, page.player, click.sessionId())));
        long now = System.currentTimeMillis();
        if (!page.current(workshop, now) || state.module() != Module.COUNTER || !state.stopped()
                || state.status() == Status.COMPLETED) {
            buttons.put(40, display.icon("pending", Material.CLOCK, display.label("changed")));
            return buttons;
        }
        contents(display, buttons, now, false);
        buttons.put(37, direct(page, display.icon("button_mode", Material.REDSTONE_TORCH, display.label("batch.toggle"),
                display.label("batch.reset")), TOGGLE_BATCH));
        var mode = display.icon(state.batch() ? "quota" : "repeat", Material.CLOCK, display.mode());
        buttons.put(40, state.batch() ? mode.withIcon(icon -> icon.asQuantity(state.target())) : mode);
        if (state.batch()) {
            buttons.put(38, adjustment(page, -8, MINUS_EIGHT));
            buttons.put(39, adjustment(page, -1, MINUS_ONE));
            buttons.put(41, adjustment(page, 1, PLUS_ONE));
            buttons.put(42, adjustment(page, 8, PLUS_EIGHT));
        }
        return buttons;
    }

    /** 达到上下限后只保留提示。 */
    private FoliaMenuButton adjustment(Page page, int change, Action action) {
        var display = page.display;
        String model = (change > 0 ? "button_plus_" : "button_minus_") + Math.abs(change);
        var button = display.icon(model, change > 0 ? Material.LIME_DYE : Material.RED_DYE,
                display.format("batch.shift", Map.of("change", "%+d".formatted(change))),
                display.format("batch.bound", Map.of("low", 1, "high", 64)), display.label("batch.reset"));
        return display.state().target() == (change > 0 ? 64 : 1) ? button : direct(page, button, action);
    }

    /** 开窗、选料与确认均须重新核对当前玩家对实物的访问权限。 */
    private void authorize(MachineRef ref, Player viewer) {
        if (!workshop.authorized(viewer, ref)) {
            viewer.closeInventory();
            throw new CancellationException("栽培盆操作页已失效。");
        }
    }

    /** 取种时仅在确有余轮时说明重投规则。 */
    private String loss(PlanterDisplay display, Action action) {
        if (action == ABANDON) {
            return display.label("weed.warn");
        }
        if (display.state().remaining() > 0) {
            return display.format(action == ABORT_SEED ? "mother.abort_batch" : "mother.return_batch",
                    Map.of("remaining", display.state().remaining(), "target", display.state().target()));
        }
        return display.label(action == ABORT_SEED ? "mother.take_now" : "mother.return");
    }

    /** 同窗切换到独占复核页。实物变动后只留取消，不能沿用上一轮或卸载前的同意。 */
    private CompletionStage<Void> confirm(Page page, FoliaMenuClick click, Player viewer, Action action) {
        authorize(page.ref, viewer);
        if (click.click() != ClickType.LEFT || !page.current(workshop, System.currentTimeMillis())) {
            return completedFuture(null);
        }
        var display = page.display;
        String title = display.label(switch (action) {
            case RESUME -> "resume";
            case TAKE_SEED -> "mother.take";
            case ABORT_SEED -> "confirm.seed";
            case ABANDON -> "weed.give_up";
            default -> throw new IllegalArgumentException("未知的栽培盆确认操作。");
        });
        String hint = action == RESUME ? display.opening() : loss(display, action);
        viewer.sendActionBar(text(hint, action == RESUME ? GOLD : RED));
        return menus.watchForViewer(page.player, click.sessionId(), null,
                signal -> changes.watch(page.ref.instanceId(), () -> {
                    page.notifications.incrementAndGet();
                    signal.run();
                }), owner -> {
                    authorize(page.ref, owner);
                    var buttons = new HashMap<Integer, FoliaMenuButton>();
                    buttons.put(39, display.icon("button_cancel", Material.BARRIER, display.label("cancel"))
                            .withAction(cancel -> cancel.click() == ClickType.LEFT
                                    ? watch(page.ref, page.player, cancel.sessionId()) : completedFuture(null)));
                    long now = System.currentTimeMillis();
                    if (!page.current(workshop, now)) {
                        buttons.put(22, display.icon("pending", Material.CLOCK, display.label("changed")));
                        return buttons;
                    }
                    contents(display, buttons, now, false);
                    String model = switch (action) {
                        case RESUME -> "repeat";
                        case ABANDON -> "give_up";
                        case ABORT_SEED -> "end_take";
                        default -> "return_seed";
                    };
                    buttons.put(40, display.icon(model, action == RESUME ? Material.CLOCK : Material.DEAD_BUSH, hint));
                    var confirm = display.icon("accept", Material.LIME_DYE, display.format("confirm",
                            Map.of("action", title)), hint);
                    buttons.put(41, direct(page, confirm, action));
                    return buttons;
                });
    }

    /** 主窗和设置页依靠原订阅刷新，复核页结案后回到本实例的主窗。 */
    private CompletionStage<Void> finish(Page page, FoliaMenuClick click, Action action) {
        return switch (action) {
            case RESUME, ABORT_SEED, ABANDON -> watch(page.ref, page.player, click.sessionId());
            case TAKE_SEED -> page.display.state().remaining() > 0
                    ? watch(page.ref, page.player, click.sessionId()) : completedFuture(null);
            default -> completedFuture(null);
        };
    }

    /** 取货样品只在玩家域提取，异步队列拿不到玩家或物品堆。 */
    private FoliaMenuButton direct(Page page, FoliaMenuButton button, Action action) {
        var state = page.display.state();
        return button.withPlayerStage((click, viewer) -> {
            if (click.click() != ClickType.LEFT && action != TAKE_PRODUCT && action != TAKE_SUPPLY
                    || !page.current(workshop, System.currentTimeMillis())) {
                return completedFuture(null);
            }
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
            return submit(page, click, viewer, action, null, sample, amount);
        });
    }

    /** 投料只接受核定的完整数量，取回按背包实收量提交。两者均绑定原始按键和本次业务修订。 */
    private CompletionStage<Void> submit(Page page, FoliaMenuClick click, Player viewer, Action action,
                                         @Nullable Selection source, @Nullable StackSample sample,
                                         int limit) {
        var display = page.display;
        if (!workshop.authorized(viewer, page.ref)) {
            viewer.sendMessage(text(display.label("denied"), RED));
            viewer.closeInventory();
            return completedFuture(null);
        }
        var press = source == null ? click.click() : source.click();
        int slot = source == null ? -1 : source.slot();
        int expectedCount = source == null ? 0 : source.count();
        var request = PlanterRecords.request(click.clickId(), action, page.revision, display.state().rounds(),
                press.name(), slot, expectedCount, sample);
        int max = press == ClickType.RIGHT ? 1 : limit;
        var noSpace = new AtomicBoolean();
        return workshop.submit(page.ref, page.player, request, edit -> {
            if (!edit.require(page.ref, page.revision, true) || workshop.loadEpoch(page.ref) != page.loadEpoch) {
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
                if (amount <= 0 || slot >= 0 && amount != max) {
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
