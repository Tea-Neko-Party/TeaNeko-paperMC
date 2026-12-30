package org.zexnocs.teaneko.mc.feature.workshop.processing;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.mc.core.execution.FoliaChangeListeners;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaDepositMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.api.FoliaMenuSkin;
import org.zexnocs.teaneko.mc.feature.breeding.ElementSupply;
import org.zexnocs.teaneko.mc.feature.breeding.ElementSupply.Source;
import org.zexnocs.teaneko.mc.feature.workshop.api.IBowPorts;
import org.zexnocs.teaneko.mc.feature.workshop.api.IBowPorts.Seals;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
import static org.zexnocs.teaneko.mc.feature.workshop.processing.IndustryRecords.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.IndustryStock.Line.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingDisplay.PREFIX;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecipe.Machines.*;

/**
 * 三行专线窗。选料、逐口取货和供给确认共用当前提交修订。供株预览不占用田地或库存。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
@Service
final class IndustryPanel {
    private static final String KEY = PREFIX + "industry.";
    private static final NamespacedKey BELL = new NamespacedKey("teaneko", "dusk_bell");
    private final IWorkshop workshop;
    private final IndustryLine line;
    private final ElementSupply supply;
    private final IBowPorts ports;
    private final IFoliaItemRegistry items;
    private final FoliaMenuService menus;
    private final FoliaExecutionService execution;
    private final FoliaMessages labels;

    IndustryPanel(IWorkshop workshop, IndustryLine line, ElementSupply supply, IBowPorts ports,
                  IFoliaItemRegistry items, FoliaMenuService menus, FoliaExecutionService execution,
                  ProcessingContent content) {
        this.workshop = workshop;
        this.line = line;
        this.supply = supply;
        this.ports = ports;
        this.items = items;
        this.menus = menus;
        this.execution = execution;
        labels = content.messages;
    }

    /** 切换在原同主队列内同时验证两份库存和全部物流许可，不把普通线的未完工原料带入湿剥。 */
    FoliaMenuButton mode(MachineRef ref, long revision, long epoch, boolean wet,
                         Function<FoliaMenuClick, CompletionStage<Void>> reopen) {
        return FoliaMenuButton.named(wet ? Material.WATER_BUCKET : Material.BUCKET, title(wet ? "wet" : "dry"),
                List.of(hint("clear"))).withAction(click -> {
            var request = WorkshopRequest.of(click.clickId(), "industry.mode", Long.toString(revision),
                    wet ? "wet" : "dry");
            return workshop.submit(ref, click.player(), request, edit -> {
                if (!line.require(edit, ref, revision, epoch, IndustryStock.empty(wet ? DRY : SPRING))
                        || !edit.read(ref, ProcessingRecords.FIELD, ProcessingStock.class, ProcessingStock.EMPTY).removable()
                        || !ports.stopped(edit, ref)) {
                    return completedFuture(0);
                }
                edit.write(ref, FIELD, IndustryStock.empty(wet ? SPRING : DRY));
                return completedFuture(1);
            }).thenCompose(receipt -> receipt.status() == Transfer.Status.COMMITTED ? reopen.apply(click)
                    : feedback(click, receipt, "industry.clear"));
        });
    }

    /** 进入专线使用独立三行槽位，避免普通提取底图将第二个出口画到装饰上。 */
    CompletionStage<Void> open(MachineRef ref, FoliaOnlinePlayerRef player, @Nullable FoliaMenuClick previous,
                               FoliaChangeListeners<UUID> selectors,
                               Function<FoliaMenuClick, CompletionStage<Void>> reopen) {
        var key = ref.type().equals(SMELTER) ? "industry_furnace"
                : ref.type().equals(EXTRACTOR) ? "industry_spring" : "industry_pivot";
        return show(new Window(ref, player, selectors, reopen, null), previous, key);
    }

    /** 只有换底时替换来源窗口。各窗独占投料预选、刷新订阅和到期提醒。 */
    private CompletionStage<Void> show(Window view, @Nullable FoliaMenuClick previous, String key) {
        var ref = view.ref;
        var player = view.player;
        var skin = new FoliaMenuSkin(new NamespacedKey("teaneko", key), 3);
        var targets = ref.type().equals(SMELTER) ? Set.of(10, 1)
                : ref.type().equals(EXTRACTOR) ? Set.of(10) : Set.of(2, 3, 4, 5, 6);
        var menu = new FoliaDepositMenu<Deposit>(targets, (viewer, selection) -> select(view, viewer, selection),
                (viewer, deposit) -> draw(view, viewer, deposit));
        Function<Player, FoliaMenu> layout = owner -> {
            authorize(view, owner);
            var title = text(labels.text("item.teaneko." + ref.type().getKey() + ".name"));
            return new FoliaMenu(skin.title(title, skin.rows(), menus.hasMenuResources(owner)), skin.rows(), Map.of());
        };
        var opened = previous == null ? menus.openSession(player, "", layout)
                : menus.replaceForViewer(previous, "", layout);
        return opened.thenCompose(session -> menus.watchDepositForViewer(player, session.id(), null, signal -> {
            view.refresh = signal;
            try {
                view.machine = line.changes.watch(ref.instanceId(), signal);
                view.inventory = view.selectors.watch(player.uuid(), signal);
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

    private Component title(String key) {
        return text(labels.text(KEY + key), GOLD);
    }

    private Component hint(String key) {
        return text(labels.text(KEY + key), WHITE);
    }

    private Component number(String key, int count) {
        return text(labels.format(KEY + key, Map.of("count", count)), GOLD);
    }

    private Component position(Source source) {
        var at = source.soil();
        return text(labels.format(KEY + "source", Map.of("x", at.x(), "y", at.y(), "z", at.z())), WHITE);
    }

    /** 未决与明确拒绝分开反馈，不以再次点击代替查账。 */
    private CompletionStage<Void> feedback(FoliaMenuClick click, Transfer receipt, String denied) {
        if (receipt.status() == Transfer.Status.COMMITTED) {
            return completedFuture(null);
        }
        var reason = receipt.status() == Transfer.Status.UNCERTAIN ? "pending" : denied;
        return execution.runForPlayer(click.player(), player -> player.sendMessage(text(labels.text(PREFIX + reason), RED)));
    }

    /**
     * 点击时绑定的同代已提交快照。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private record Page(IndustryStock stock, long revision, long epoch) {
    }

    /**
     * 背包原槽只作报价，实扣仍由工坊重验完整样品。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private record Deposit(Page page, int port, int slot, int count, int amount, StackSample sample) {
    }

    /**
     * 窗口状态只在原玩家实体域操作，变更回调仅发失效信号。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private static final class Window implements AutoCloseable {
        private final MachineRef ref;
        private final FoliaOnlinePlayerRef player;
        private final FoliaChangeListeners<UUID> selectors;
        private final Function<FoliaMenuClick, CompletionStage<Void>> reopen;
        private final @Nullable Page supplyFor;
        private final StageScope timers = new StageScope();
        private @Nullable AutoCloseable machine;
        private @Nullable AutoCloseable inventory;
        private @Nullable CompletableFuture<Void> timer;
        private @Nullable Runnable refresh;
        private @Nullable Page current;
        private @Nullable String bucketHint;
        private int choice;
        private int quota = 1;

        Window(MachineRef ref, FoliaOnlinePlayerRef player, FoliaChangeListeners<UUID> selectors,
               Function<FoliaMenuClick, CompletionStage<Void>> reopen, @Nullable Page supplyFor) {
            this.ref = ref;
            this.player = player;
            this.selectors = selectors;
            this.reopen = reopen;
            this.supplyFor = supplyFor;
        }

        /** {@inheritDoc} */
        @Override
        public void close() throws Exception {
            try (var machines = machine; var slots = inventory) {
                timers.close();
            }
        }
    }

    private void authorize(Window view, Player viewer) {
        if (!workshop.authorized(viewer, view.ref)) {
            viewer.sendMessage(text(labels.text("workshop.teaneko.error.denied"), RED));
            viewer.closeInventory();
            throw new CancellationException("专线入口不可用。");
        }
    }

    /** 炉料按登记身份分格，湿剥沿用原木芯验样。弓的完整组件保留到分流和返还。 */
    private @Nullable Deposit select(Window view, Player viewer, FoliaDepositMenu.Selection selected) {
        authorize(view, viewer);
        var page = view.current;
        if (page == null || view.supplyFor != null || page.revision != workshop.revision(view.ref)
                || page.epoch != workshop.loadEpoch(view.ref)) {
            return null;
        }
        var stock = page.stock;
        var input = selected.stack();
        int port = -1;
        if (stock.line() == PIVOT) {
            if (stock.batch() == null && input.getType() == Material.BOW) {
                for (int i = 0; i < 5; i++) {
                    if (!stock.inputs().containsKey(i)) {
                        port = i;
                        break;
                    }
                }
            }
        } else if (stock.line() == SPRING) {
            if (ProcessingRecipe.SPRUCE_CORE.matches(input, items)) {
                port = 0;
            }
        } else {
            var key = items.keyOf(input).orElse(null);
            if (ProcessingRecipe.FIRE_EAR.ingredient.equals(key)) {
                port = 0;
            } else if (BELL.equals(key)) {
                port = 1;
            }
        }
        var existing = stock.inputs().get(port);
        if (port < 0 || existing != null && !existing.sample().item(1).isSimilar(input)) {
            viewer.sendMessage(text(labels.text(PREFIX + "none"), RED));
            return null;
        }
        var sample = existing == null ? StackSample.of(input) : existing.sample();
        int space = sample.maxStackSize() - (existing == null ? 0 : existing.count());
        int amount = stock.line() == PIVOT ? 1 : Math.min(space, selected.amount());
        if (amount < 1) {
            viewer.sendMessage(text(labels.text(PREFIX + "input.full"), RED));
            return null;
        }
        return new Deposit(page, port, selected.slot(), selected.count(), amount, sample);
    }

    /** 所有投料目标在未选背包原槽时保持只读。供给确认和取货位互不重叠。 */
    private Map<Integer, FoliaMenuButton> draw(Window view, Player viewer, @Nullable Deposit deposit) {
        authorize(view, viewer);
        if (view.timer != null) {
            view.timer.cancel(false);
            view.timer = null;
        }
        long revision = workshop.revision(view.ref);
        long epoch = workshop.loadEpoch(view.ref);
        var stock = read(workshop, view.ref);
        var display = new ProcessingDisplay(labels, menus.hasMenuResources(viewer));
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        var supplyFor = view.supplyFor;
        if (supplyFor != null) {
            buttons.put(25, display.icon("button_back", Material.ARROW, "industry.go_back")
                    .withAction(view.reopen));
        }
        if (stock.line() == DRY || epoch < 0 || revision != workshop.revision(view.ref)
                || epoch != workshop.loadEpoch(view.ref)) {
            view.current = null;
            buttons.put(13, FoliaMenuButton.named(Material.CLOCK, text(labels.text("workshop.teaneko.error.busy"))));
            return buttons;
        }
        var page = new Page(stock, revision, epoch);
        var world = viewer.getWorld();
        var at = view.ref.position();
        if (supplyFor != null) {
            // 供给窗不能随外部授权、重载或待发批次变化，悄悄变成另一次确认或工艺窗。
            if (supplyFor.epoch != epoch || stock.source() != null
                    || stock.line() == PIVOT && !Objects.equals(supplyFor.stock.batch(), stock.batch())
                    || !Bukkit.isOwnedByCurrentRegion(world, at.chunkX(), at.chunkZ())
                    || !execution.visitLoadedBlock(world, at, body -> {
                        var sources = supply.candidates(body, view.ref.ownerId(), stock.line().compound);
                        var seals = stock.line() == PIVOT ? ports.preview(view.ref, body) : null;
                        choices(view, buttons, page, sources, seals, display);
                    })) {
                buttons.put(13, FoliaMenuButton.named(Material.CLOCK, text(labels.text(PREFIX + "changed"))));
            }
            return buttons;
        }
        // 只凭本窗相邻的已提交快照辨认最后一次开批。主动停供、跳帧或换机不能推算实交数。
        var previous = view.current;
        if (stock.line() == PIVOT) {
            if (previous == null || previous.epoch != epoch || stock.remaining() > 0 || !stock.inputs().isEmpty()) {
                view.bucketHint = null;
            } else if (previous.revision != revision) {
                if (previous.stock.remaining() == 1 && previous.stock.batch() == null
                        && previous.revision + 1 == revision && stock.batch() != null) {
                    view.bucketHint = "exhausted";
                } else if (previous.stock.batch() == null || view.bucketHint == null
                        || revision != previous.revision + 1) {
                    view.bucketHint = stock.batch() != null || previous.stock.batch() != null
                            || revision > previous.revision + 1 ? "check_buckets" : null;
                }
            }
        }
        view.current = page;
        if (!Bukkit.isOwnedByCurrentRegion(world, at.chunkX(), at.chunkZ())
                || !execution.visitLoadedBlock(world, at, body -> {
                    boolean available = stock.line() == PIVOT
                            ? stock.seals() != null && ports.ready(view.ref, body, stock.seals(), 0, 0)
                            : IndustryLine.water(body);
                    status(view, buttons, page, available, display);
                    if (available && stock.line() == PIVOT && stock.canStart()) {
                        int west = 0;
                        for (var pile : stock.inputs().values()) {
                            if (IndustryStock.expendable(pile.sample().item(1))) {
                                west++;
                            }
                        }
                        if (!ports.ready(view.ref, body, stock.seals(), west, 5 - west)) {
                            buttons.put(13, FoliaMenuButton.named(Material.BARRIER, title("full"), List.of(
                                    hint("pivot"), text(labels.format(KEY + "space", Map.of("west", west,
                                            "east", 5 - west)), WHITE))));
                        }
                    }
            })) {
            throw new CancellationException("专线现场不在当前区域。");
        }
        boolean pivot = stock.line() == PIVOT;
        boolean selected = deposit != null && deposit.page.equals(page);
        for (int index = 0; index < stock.line().in; index++) {
            int port = index;
            int slot = pivot ? 2 + port : port == 0 ? 10 : 1;
            var pile = stock.inputs().get(port);
            if (selected && deposit.port == port) {
                var icon = deposit.sample.item(deposit.amount);
                buttons.put(slot, FoliaMenuButton.described(icon,
                        text(labels.format(PREFIX + "confirm", Map.of("amount", deposit.amount)), GOLD),
                        hint(stock.line().compound)).withAction(click ->
                        move(view, page, click, PUT, port, deposit.sample, deposit.amount, deposit)));
            } else if (pile == null) {
                String model = pivot ? "ghost_supply" : stock.line() == SPRING ? "ghost_extractor" : "ghost_grinder";
                var icon = WorkshopIcons.icon(model, Material.HOPPER, display.textured());
                var label = title(pivot ? "bow" : stock.line() == SPRING
                        ? "spruce_core" : port == 0 ? "fire_ear" : "dusk_bell");
                icon.editMeta(meta -> {
                    meta.itemName(label);
                    meta.lore(List.of(text(labels.text(PREFIX + "deposit"), WHITE)));
                });
                buttons.put(slot, new FoliaMenuButton(icon));
            } else {
                buttons.put(slot, pivot ? new FoliaMenuButton(pile.sample().item(1))
                        : FoliaMenuButton.described(pile.sample().item(pile.count()),
                        text(labels.text(PREFIX + "input.add"), WHITE)));
            }
            if (pile != null && !selected && (!pivot || stock.remaining() == 0)) {
                int refund = pivot ? (port == 4 ? 23 : 18 + port) : 19 + port;
                var name = pivot ? text(labels.format(KEY + "return_bow", Map.of("index", port + 1)), GOLD)
                        : text(labels.text(PREFIX + "input.return"));
                buttons.put(refund, FoliaMenuButton.named(Material.HOPPER, name,
                        List.of(text(labels.format(PREFIX + "input.take", Map.of("amount", pile.count())), WHITE),
                                text(labels.text(PREFIX + "withdraw"), WHITE))).withAction(click ->
                        move(view, page, click, RETURN, port, pile.sample(), pile.count(), null)));
            }
        }
        for (int index = 0; index < stock.line().out; index++) {
            int port = index;
            var pile = stock.outputs().get(port);
            int slot = port == 0 ? 16 : 7;
            buttons.put(slot, pile == null ? FoliaMenuButton.named(Material.CHEST,
                    title(stock.line() == FURNACE ? "gunpowder" : port == 0 ? "log" : "paper"))
                    : FoliaMenuButton.described(pile.sample().item(pile.count()),
                    text(labels.text(PREFIX + "withdraw"), WHITE)).withAction(click ->
                    move(view, page, click, TAKE, port, pile.sample(), pile.count(), null)));
        }
        if (selected) {
            buttons.put(25, FoliaMenuButton.named(Material.RED_DYE, text(labels.text(PREFIX + "back")))
                    .withPlayerAction((click, owner) -> authorize(view, owner)));
        } else if (stock.line() == SPRING) {
            buttons.put(4, mode(view.ref, revision, epoch, false, view.reopen));
        }
        return buttons;
    }

    /** 分路交付已计费，换桶时只允许明确重认原路，旧的剩余额度作废。 */
    private void status(Window view, Map<Integer, FoliaMenuButton> buttons, Page page, boolean available,
                        ProcessingDisplay display) {
        var stock = page.stock;
        var route = stock.line();
        var detail = new ArrayList<Component>();
        if (route == SPRING) {
            detail.add(hint("wet"));
        }
        detail.add(hint(route.compound));
        detail.add(hint(route == PIVOT ? "ports" : "water"));
        if (route == PIVOT) {
            var rules = List.of(hint("route"), hint("route_east"));
            buttons.put(10, FoliaMenuButton.named(Material.BARREL, title("west"), rules));
            buttons.put(16, FoliaMenuButton.named(Material.BARREL, title("east"), rules));
            if (stock.batch() != null) {
                detail.addFirst(text(labels.format(KEY + "waiting", Map.of("west", stock.west().size(),
                        "east", stock.east().size())), GOLD));
                if (!available) {
                    detail.add(hint("need_ports"));
                }
            }
        }
        long delay = stock.due() - System.currentTimeMillis();
        var next = view.refresh;
        if (delay > 0 && next != null) {
            view.timer = view.timers.track(execution.runForPlayerLater(view.player, Math.ceilDiv((delay - 1) % 1000 + 1, 50L),
                    ignored -> next.run()));
        }
        int shortPort = IndustryStock.shortage(route, stock.outputs());
        if (shortPort >= 0) {
            detail.addFirst(hint("unpaid"));
            var pile = stock.outputs().get(shortPort);
            int missing = pile.count() + route.yieldAt(shortPort) - pile.sample().maxStackSize();
            buttons.put(15, FoliaMenuButton.named(route.product(shortPort),
                    text(labels.format(PREFIX + "output.short", Map.of("missing", missing)), RED)));
        } else if (!available && route != PIVOT) {
            buttons.put(15, FoliaMenuButton.named(Material.BUCKET, title("need_water")));
        }
        boolean take = !stock.outputs().isEmpty();
        if (stock.due() > 0) {
            int seconds = Math.clamp(Math.ceilDiv(delay, 1000L), 0, route.seconds);
            int frames = route == SPRING ? 8 : 4;
            int frame = Math.min(frames, 1 + (route.seconds - seconds) * frames / route.seconds);
            detail.addFirst(text(labels.format(KEY + "working", Map.of("seconds", seconds)), GOLD));
            buttons.put(13, display.icon((route == SPRING ? "extractor_" : "gauge_") + frame,
                    route == SPRING ? Material.WATER_BUCKET : Material.BLAZE_POWDER,
                    take ? "industry.output_ready" : "running", detail.toArray(Component[]::new)));
        } else if (take) {
            buttons.put(13, display.icon("completed", Material.CHEST, "industry.output_ready",
                    detail.toArray(Component[]::new)));
        } else if (stock.batch() != null) {
            buttons.put(13, display.icon("deliver", Material.HOPPER, "industry.paid", detail.toArray(Component[]::new)));
        } else if (route == PIVOT && view.bucketHint != null) {
            buttons.put(13, FoliaMenuButton.named(Material.BARREL, title(view.bucketHint), detail));
        } else {
            String state = stock.remaining() == 0 ? "stopped"
                    : !available ? route == PIVOT ? "need_ports" : "need_water"
                    : stock.inputs().size() < route.in ? "need_input" : "ready";
            var name = title(state);
            if (route == FURNACE && stock.inputs().size() == 1) {
                String missing = stock.inputs().containsKey(0) ? "dusk_bell" : "fire_ear";
                var need = text(labels.format(KEY + "need_material", Map.of("item", labels.text(KEY + missing))), GOLD);
                if (available && stock.remaining() > 0) {
                    name = need;
                } else {
                    detail.addFirst(need);
                }
            }
            buttons.put(13, FoliaMenuButton.named(Material.CLOCK, name, detail));
        }
        if (stock.source() == null) {
            if (stock.batch() == null || route != PIVOT || !available) {
                buttons.put(22, FoliaMenuButton.named(Material.WHEAT_SEEDS,
                        title(stock.batch() == null || route != PIVOT ? "choose" : "reconnect"), detail)
                        .withPlayerStage((click, owner) -> {
                            authorize(view, owner);
                            return show(new Window(view.ref, view.player, view.selectors, view.reopen, page),
                                    click, "industry_supply");
                        }));
            }
        } else {
            var stop = new ArrayList<>(List.of(position(stock.source()), number("remaining", stock.remaining()),
                    hint("cancel")));
            if (route == PIVOT && !stock.inputs().isEmpty()) {
                stop.add(hint("pause_return"));
            }
            buttons.put(22, FoliaMenuButton.named(Material.RED_DYE, title("stop"),
                    stop)
                    .withAction(click -> authorizeLine(view, page, click, null, 0,
                            stock.batch() != null ? stock.seals() : null)));
        }
    }

    /** 每次选择都以同一株、同一现场的报价为准。新授权必须在最终现场验证仍能提供整份。 */
    private void choices(Window view, Map<Integer, FoliaMenuButton> buttons, Page page, List<Source> sources,
                         @Nullable Seals seals, ProcessingDisplay display) {
        var stock = page.stock;
        boolean reconnect = stock.line() == PIVOT && stock.batch() != null;
        if (stock.line() == PIVOT && seals == null) {
            buttons.put(13, FoliaMenuButton.named(Material.HOPPER, title("need_ports"), List.of(hint("ports"))));
            return;
        }
        if (reconnect) {
            if (Objects.equals(seals, stock.seals())) {
                buttons.put(13, FoliaMenuButton.named(Material.CLOCK, text(labels.text(PREFIX + "changed"))));
                return;
            }
            buttons.put(24, FoliaMenuButton.named(Material.BARREL, title("reconnect"),
                    List.of(hint("ports"), hint("route"), hint("route_east"))).withAction(click ->
                    authorizeLine(view, page, click, null, 0, seals)));
            return;
        }
        if (sources.isEmpty()) {
            buttons.put(13, FoliaMenuButton.named(Material.WHEAT_SEEDS, title("missing")));
            return;
        }
        view.choice %= sources.size();
        var source = sources.get(view.choice);
        view.quota = Math.min(view.quota, source.available());
        int count = view.quota;
        var details = new ArrayList<Component>();
        details.add(position(source));
        details.add(text(labels.format(KEY + "balance", Map.of("reserved", source.reserved(),
                "available", source.available())), WHITE));
        buttons.put(9, FoliaMenuButton.named(Material.WHEAT_SEEDS, title("choose"), details)
                .withPlayerAction((click, owner) -> {
                    view.choice = (view.choice + 1) % sources.size();
                    view.quota = 1;
                }));
        if (count > 1) {
            buttons.put(12, display.icon("button_minus_1", Material.RED_DYE, "industry.less")
                    .withPlayerAction((click, owner) -> view.quota--));
        }
        if (count < source.available()) {
            buttons.put(14, display.icon("button_plus_1", Material.LIME_DYE, "industry.more")
                    .withPlayerAction((click, owner) -> view.quota++));
        }
        buttons.put(13, FoliaMenuButton.named(Material.CLOCK, number("limit", count)));
        details.add(hint(stock.line().compound));
        if (stock.line().seconds > 0) {
            details.add(text(labels.format(PREFIX + "time", Map.of("seconds", stock.line().seconds)), WHITE));
        }
        details.add(number("limit", count));
        details.add(hint("cost"));
        if (seals != null) {
            details.add(hint("ports"));
            details.add(hint("route"));
            details.add(hint("route_east"));
            details.add(number("intake", count * 5));
        } else {
            details.add(hint("water"));
        }
        if (count > 0) {
            buttons.put(24, FoliaMenuButton.named(Material.LIME_DYE, title("allow"), details)
                    .withAction(click -> authorizeLine(view, page, click, source, count, seals)));
        }
    }

    /** 只写本机授权，供株冻结到真正开批时才发生。 */
    private CompletionStage<Void> authorizeLine(Window view, Page page, FoliaMenuClick click, @Nullable Source source,
                                                 int count, @Nullable Seals seals) {
        var stock = page.stock;
        var request = WorkshopRequest.of(click.clickId(), "industry.authorize", Long.toString(page.revision),
                stock.line().compound, String.valueOf(source), Integer.toString(count), String.valueOf(seals));
        var submitted = workshop.submit(view.ref, view.player, request, edit -> {
            if (!line.require(edit, view.ref, page.revision, page.epoch, stock)) {
                return completedFuture(0);
            }
            if (source != null || seals != null && stock.source() == null) {
                edit.requireSite(body -> (source == null || supply.candidates(body, view.ref.ownerId(),
                        stock.line().compound).contains(source) && count <= source.available())
                        && (seals == null || ports.ready(view.ref, body, seals, 0, 0)));
            }
            edit.write(view.ref, FIELD, stock.authorize(source, count, seals));
            return completedFuture(1);
        }).thenCompose(receipt -> feedback(click, receipt, "changed"));
        return view.supplyFor == null ? submitted : submitted.thenCompose(ignored -> view.reopen.apply(click));
    }

    /** 原料、退料和分口取货只登记一个外部端点，后像由工坊与正式交付计划再次对账。 */
    private CompletionStage<Void> move(Window view, Page page, FoliaMenuClick click, String action, int port,
                                       StackSample sample, int count, @Nullable Deposit deposit) {
        int limit = deposit == null && click.click() == ClickType.RIGHT ? 1 : count;
        var request = transfer(click.clickId(), action, page.revision, port, deposit == null ? -1 : deposit.slot,
                deposit == null ? 0 : deposit.count, limit, sample);
        var noSpace = new AtomicBoolean();
        return workshop.submit(view.ref, view.player, request, edit -> {
            if (!line.require(edit, view.ref, page.revision, page.epoch, page.stock)
                    || page.stock.line() == PIVOT && RETURN.equals(action) && page.stock.remaining() > 0) {
                return completedFuture(0);
            }
            var planned = deposit == null ? edit.withdraw(sample, limit)
                    : edit.deposit(deposit.slot, sample, deposit.count, limit);
            return planned.thenApply(amount -> {
                if (amount <= 0 || amount > limit || deposit != null && amount != limit) {
                    noSpace.set(amount == 0 && deposit == null);
                    return 0;
                }
                edit.write(view.ref, FIELD, page.stock.move(TAKE.equals(action), port, sample,
                        deposit == null ? -amount : amount));
                return amount;
            });
        }).thenCompose(receipt -> feedback(click, receipt, noSpace.get() ? "no_space" : "changed"))
                .exceptionallyCompose(error -> TaskFuture.unwrapException(error) instanceof RejectedExecutionException
                        ? execution.runForPlayer(view.player, owner -> owner.sendMessage(text(labels.text(PREFIX + "pending"), RED)))
                        : CompletableFuture.failedFuture(error));
    }
}
