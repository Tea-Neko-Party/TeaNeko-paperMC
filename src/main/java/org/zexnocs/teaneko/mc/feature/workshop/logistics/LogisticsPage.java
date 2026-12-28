package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.menu.FoliaDepositMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.api.FoliaMenuSkin;
import org.zexnocs.teaneko.mc.feature.itembrowser.FoliaItemBrowser;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsService.View;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Membership;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.SiloAccess.Access;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.SiloAccess.Slot;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static java.util.concurrent.CompletableFuture.failedFuture;
import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;

/**
 * 实体域内的一帧物流页面。槽位只保存展示和操作快照，玩家物品变动仍须经过工坊提交。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
final class LogisticsPage extends LogisticsDisplay {
    private static final FoliaMenuSkin DELIVERY = new FoliaMenuSkin(new NamespacedKey("teaneko", "delivery"), 6);
    private static final FoliaMenuSkin LIST = new FoliaMenuSkin(new NamespacedKey("teaneko", "workshop_list"), 6);
    static final int STORE = 11;
    static final int REMOTE_STORE = 29;
    // 中枢进入二级页时只携带浏览状态的重画动作，不沿用背包选料或旧确认。
    Consumer<LogisticsPage> home;
    final Window window;
    final MachineRef entry;
    final String world;
    final boolean canBrowseRecipes;
    private boolean browsingRecipes;
    final Map<Integer, FoliaMenuButton> buttons = new HashMap<>();
    // 只有实仓存取页绑定同窗选料。换页后由新订阅重新绘制，不向列表或改品确认页传递这个状态。
    @Nullable Deposit deposit;

    LogisticsPage(Window window, Consumer<LogisticsPage> home, Player viewer) {
        super(window.services, new NetworkRoutes(window.services.workshop, window.entry),
                window.services.menus.hasMenuResources(viewer));
        this.window = window;
        this.entry = window.entry;
        this.home = home;
        this.world = viewer.getWorld().getName();
        this.canBrowseRecipes = entry.type().equals(LogisticsContent.HUB)
                && viewer.hasPermission(FoliaItemBrowser.RECIPE_PERMISSION);
    }

    /** 入口变更、重连或离开操作距离后，旧图标不能再发起动作或翻页。 */
    FoliaMenuButton act(FoliaMenuButton button, Function<FoliaMenuClick, CompletionStage<Void>> action) {
        return button.withPlayerStage((click, viewer) -> {
            if (!window.player.equals(click.player()) || !panel.workshop.authorized(viewer, entry)
                    || browsingRecipes && !viewer.hasPermission(FoliaItemBrowser.RECIPE_PERMISSION)) {
                viewer.closeInventory();
                return completedFuture(null);
            }
            if (click.click() != ClickType.LEFT && click.click() != ClickType.RIGHT) {
                return completedFuture(null);
            }
            return action.apply(click);
        });
    }

    /** 复核操作只接受左键，右键不能认可授权、改品或扣料。 */
    FoliaMenuButton left(FoliaMenuButton button, Function<FoliaMenuClick, CompletionStage<Void>> action) {
        return act(button, click -> click.click() == ClickType.LEFT ? action.apply(click) : completedFuture(null));
    }

    void link(int slot, FoliaMenuButton button, Consumer<LogisticsPage> next) {
        buttons.put(slot, act(button, click -> show(click, next)));
    }

    /** 仅样板页的动作追加图鉴权限。失权重绘时不读取配方，也不阻止返回普通中枢。 */
    HubCraft.@Nullable View patterns() {
        if (!canBrowseRecipes) {
            overview(tr(L + "error.denied").color(RED));
            backHome();
            return null;
        }
        browsingRecipes = true;
        var view = panel.craft.view(entry, routes);
        if (view.revision() < 0) {
            overview(tr(L + "error.changed").color(RED));
            backHome();
            return null;
        }
        return view;
    }

    /**
     * 只让原连接收到操作结果，原会话仍打开时才回到样板列表。跨域不持有这一帧或玩家。
     *
     * @param click 原按钮所属的会话
     * @param opId 提交的原号，未获查询资格时也不换号
     * @param transfer 同主工坊提交的终态
     * @param confirmed 按实交数量构造成功提示
     * @param destination 结案后为原会话重新绘制的页面
     * @return 通知及刷新原会话的完成阶段
     */
    CompletionStage<Void> patternResult(FoliaMenuClick click, UUID opId, CompletionStage<Transfer> transfer,
                                        IntFunction<Component> confirmed, Consumer<LogisticsPage> destination) {
        var target = window;
        var primary = home;
        var services = panel;
        var feedback = transfer.<CompletionStage<Void>>handle((result, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof RejectedExecutionException)) {
                return failedFuture(failure);
            }
            // 结果未明会触发工坊停写，此时现场授权已失效。仅向原连接反馈操作号，不透露材料或仓位。
            if (failure != null || result.status() == Transfer.Status.UNCERTAIN) {
                return target.tell(services.labels.render(H + "pattern.uncertain", Map.of("operation", opId)).color(RED));
            }
            return services.execution.runForPlayer(target.player, viewer -> {
                if (!services.workshop.authorized(viewer, target.entry)
                        || !viewer.hasPermission(FoliaItemBrowser.RECIPE_PERMISSION)) {
                    viewer.sendMessage(text(services.labels.messages.text(L + "error.denied"), RED));
                } else if (result.status() == Transfer.Status.COMMITTED) {
                    viewer.sendMessage(confirmed.apply(result.amount()).color(GREEN));
                } else {
                    viewer.sendMessage(text(services.labels.messages.text(H + "pattern.rejected"), RED));
                }
            });
        }).thenCompose(Function.identity());
        return feedback.thenCompose(ignored -> {
            BiConsumer<LogisticsPage, Player> draw = (next, viewer) -> destination.accept(next);
            if (target.confirmation != null) {
                var restored = new Window(target, target.listing, null);
                return change(restored, click, primary, View.MACHINES, null, draw);
            }
            return watch(target, click.sessionId(), primary, View.MACHINES, null, draw);
        });
    }

    /**
     * 收集、补料和留量共用原连接的回执处理。未明确成交的操作不能进入试送成功后的续选页。
     *
     * @param click 原会话中的确认点击
     * @param operation 预览时取得的唯一操作号
     * @param transfer 同主工坊操作的完成阶段
     * @param success 在原玩家域按实际回执构造成功反馈
     * @param next 原会话仍有效时，按成交与否重新订阅
     * @return 原连接的通知和页面切换
     */
    CompletionStage<Void> lineResult(FoliaMenuClick click, UUID operation, CompletionStage<Transfer> transfer,
                                     IntFunction<Component> success, BiConsumer<LogisticsPage, Boolean> next) {
        var target = window;
        var primary = home;
        var services = panel;
        return transfer.<CompletionStage<Void>>handle((receipt, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof RejectedExecutionException)) {
                return failedFuture(failure);
            }
            boolean committed = failure == null && receipt.status() == Transfer.Status.COMMITTED;
            CompletionStage<Void> feedback;
            if (failure != null || receipt.status() == Transfer.Status.UNCERTAIN) {
                feedback = target.tell(services.labels.render(OUTPUT + "uncertain", Map.of("operation", operation))
                        .color(RED));
            } else {
                feedback = services.execution.runForPlayer(target.player, viewer -> {
                    if (!services.workshop.authorized(viewer, target.entry)) {
                        viewer.sendMessage(text(services.labels.messages.text(L + "error.denied"), RED));
                    } else if (committed) {
                        viewer.sendMessage(success.apply(receipt.amount()).color(GREEN));
                    } else {
                        viewer.sendMessage(text(services.labels.messages.text(OUTPUT + "rejected"), RED));
                    }
                });
            }
            return feedback.thenCompose(ignored -> {
                BiConsumer<LogisticsPage, Player> draw = (page, viewer) -> next.accept(page, committed);
                if (target.confirmation != null) {
                    var restored = new Window(target, target.listing, null);
                    return change(restored, click, primary, View.MACHINES, null, draw);
                }
                return watch(target, click.sessionId(), primary, View.MACHINES, null, draw);
            });
        }).thenCompose(Function.identity());
    }

    void back(Consumer<LogisticsPage> parent) {
        link(window.backSlot(), icon("button_back", Material.ARROW, tr(L + "back").color(AQUA)), parent);
    }

    void backHome() {
        var button = icon("button_back", Material.ARROW, tr(L + "back").color(AQUA));
        buttons.put(window.backSlot(), act(button, this::returnHome));
    }

    void overview(Component title, Component... hints) {
        buttons.put(4, icon("inspect", Material.SPYGLASS, title, hints));
    }

    /** 可变列表只使用中间四排，翻页后保持原窗口。列表缩短时回到最后一页。 */
    <T> void list(List<T> entries, int requested, int pageSize, IntFunction<Consumer<LogisticsPage>> turn,
                  Function<T, FoliaMenuButton> row) {
        int start = pageStart(entries.size(), requested, pageSize, null, turn);
        for (int index = start; index < Math.min(entries.size(), start + pageSize); index++) {
            buttons.put(9 + index - start, row.apply(entries.get(index)));
        }
    }

    /** 列表与分仓网格共用底栏，只按本页容量计算首项位置。 */
    int pageStart(int size, int requested, int pageSize, ContainerSeal.@Nullable Ref candidate,
                  IntFunction<Consumer<LogisticsPage>> turn) {
        int pages = Math.max(1, Math.ceilDiv(size, pageSize));
        int page = Math.clamp(requested, 0, pages - 1);
        if (pages > 1) {
            buttons.put(46, FoliaMenuButton.named(Material.PAPER,
                    tr(L + "page", "page", page + 1, "pages", pages)));
            if (page > 0) {
                buttons.put(48, act(icon("button_back", Material.ARROW, tr(L + "previous")),
                        click -> show(click, candidate, turn.apply(page - 1))));
            }
            if (page + 1 < pages) {
                buttons.put(50, act(FoliaMenuButton.named(Material.ARROW, tr(L + "next")),
                        click -> show(click, candidate, turn.apply(page + 1))));
            }
        }
        return page * pageSize;
    }

    Component sourceStatus(MachineRef planter) {
        if (panel.workshop.pending(planter)) {
            return reason("unsettled");
        }
        return panel.workshop.online(planter) ? productLine(panel.workshop.offer(planter)) : reason("unloaded");
    }

    boolean available(MachineRef ref) {
        return panel.workshop.online(ref) && !panel.workshop.pending(ref);
    }

    Component online(MachineRef ref) {
        if (panel.workshop.pending(ref)) {
            return reason("unsettled").color(RED);
        }
        return available(ref) ? tr(L + "state.online").color(GREEN) : reason("unloaded").color(GRAY);
    }

    /**
     * 原连接与入口的身份快照。版面切换保留操作范围，不保存按钮、背包或玩家。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.8.0
     * @version MC-1.11.0
     */
    static final class Window {
        final Services services;
        final MachineRef entry;
        final FoliaOnlinePlayerRef player;
        final @Nullable Runnable back;
        final boolean listing;
        final @Nullable Component confirmation;
        // 只有仓票和筛选视图可以随菜单返回。下栏选料、确认动作及上一次订阅均属于旧帧。
        @Nullable Access selectedSilo;

        Window(Services services, MachineRef entry, FoliaOnlinePlayerRef player, @Nullable Runnable back, boolean listing) {
            this.services = services;
            this.entry = entry;
            this.player = player;
            this.back = back;
            this.listing = listing;
            this.confirmation = null;
        }

        /** 仅在替换原版容器时沿用此前的仓库浏览条件。 */
        Window(Window previous, boolean listing, @Nullable Component confirmation) {
            this.services = previous.services;
            this.entry = previous.entry;
            this.player = previous.player;
            this.back = previous.back;
            this.listing = listing;
            this.confirmation = confirmation;
            this.selectedSilo = previous.selectedSilo;
        }

        /** 管理清单独立六行，避免在短窗越界绘制。中枢与转运器在本机版面切换。 */
        int rows() {
            if (listing || back != null) {
                return 6;
            }
            if (entry.type().equals(LogisticsContent.SILO)) {
                return 4;
            }
            return entry.type().equals(LogisticsContent.COLLECTOR)
                    || entry.type().equals(LogisticsContent.TRANSPORTER) ? 5 : 6;
        }

        int backSlot() {
            return entry.type().equals(LogisticsContent.HUB) ? 49 : rows() * 9 - 9;
        }

        /** 即使仓已补满，也向发起操作的原连接反馈实际收发量。 */
        CompletionStage<Void> tell(Component message) {
            return services.execution.runForPlayer(player, viewer -> viewer.sendMessage(message));
        }
    }

    /** 首页在原连接上首次打开，此后只有显式换版才新开窗口。 */
    static CompletionStage<Void> open(Window window, Consumer<LogisticsPage> home) {
        return change(window, null, home, View.MACHINES, null, (page, viewer) -> home.accept(page));
    }

    /** 换版面时必须仍持有原窗口。盆的出货详情全程使用同一块净底版面。 */
    private static CompletionStage<Void> change(Window target, @Nullable FoliaMenuClick source,
                                                 Consumer<LogisticsPage> home, View view,
                                                 ContainerSeal.@Nullable Ref candidate,
                                                 BiConsumer<LogisticsPage, Player> draw) {
        var panel = target.services;
        Function<Player, FoliaMenu> layout = viewer -> {
            if (!panel.workshop.authorized(viewer, target.entry)) {
                viewer.sendMessage(text(panel.labels.messages.text(L + "error.denied"), RED));
                viewer.closeInventory();
                throw new CancellationException("已离开物流设备或失去权限。");
            }
            boolean processing = NetworkRoutes.processing(target.entry.type());
            var key = processing ? SUPPLY + "logistics" : target.back == null
                    ? "item.teaneko." + target.entry.type().value() + ".name" : P + "title";
            var title = target.confirmation == null ? text(panel.labels.messages.text(key)) : target.confirmation;
            int rows = target.rows();
            var type = target.entry.type();
            var skin = processing || target.listing ? LIST : target.back != null ? DELIVERY
                    : new FoliaMenuSkin(new NamespacedKey("teaneko",
                            type.equals(LogisticsContent.HUB) ? "hub_live" : type.value() + "_live"), rows);
            // 订阅首刷之前只保留异步核验提示，普通页的路线和操作均由首刷生成。
            if (candidate == null) {
                return new FoliaMenu(skin.title(title, rows, panel.menus.hasMenuResources(viewer)), rows, Map.of());
            }
            var page = new LogisticsPage(target, home, viewer);
            page.overview(page.tr(L + "preview.verifying"));
            return new FoliaMenu(skin.title(title, rows, page.textured), rows, page.buttons);
        };
        var opened = source == null ? panel.menus.openSession(target.player, "", layout)
                : panel.menus.replaceForViewer(source, "", layout);
        return opened.thenCompose(session -> watch(target, session.id(), home, view, candidate, draw));
    }

    /**
     * 确认时沿用原仓入网凭证、实仓修订、整叠样品和下栏按键。改品固定为一件。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    record Deposit(Access access, long revision, Slot slot, boolean one, boolean change, int amount) {
    }

    /**
     * 仓前首页与中枢选定的实仓共用同窗投料。中枢的仓列表和改品确认页不接收背包点击。
     *
     * @param remote 在中枢列表选定的原仓及入网凭证，仓前操作时为空
     * @return 原会话完成首绘的阶段
     */
    private static CompletionStage<Void> watchSilo(Window window, UUID session, Consumer<LogisticsPage> home,
                                                  @Nullable Access remote, BiConsumer<LogisticsPage, Player> draw) {
        var panel = window.services;
        var entry = window.entry;
        var targets = Set.of(remote == null ? STORE : REMOTE_STORE);
        var menu = new FoliaDepositMenu<Deposit>(targets, (viewer, source) -> {
            if (!panel.workshop.authorized(viewer, entry)) {
                viewer.closeInventory();
                return null;
            }
            var access = remote == null ? new Access(entry, entry,
                    panel.workshop.read(entry, NetworkRoutes.KEY, Membership.class, Membership.NONE)) : remote;
            long entryEpoch = panel.workshop.loadEpoch(entry);
            long siloEpoch = panel.workshop.loadEpoch(access.silo());
            long revision = panel.workshop.revision(access.silo());
            if (panel.workshop.pending(entry) || !panel.storage.allowed(access)) {
                viewer.sendMessage(text(panel.labels.messages.text(L + "error.changed"), RED));
                return null;
            }
            var stock = panel.settings.stock(access.silo());
            var sample = StackSample.of(source.stack());
            int room = stock.room(sample, false);
            boolean change = room == 0 && remote == null && stock.room(sample, true) == 1;
            if (change) {
                var routes = new NetworkRoutes(panel.workshop, entry);
                if (routes.occupied(entry) || routes.supplyBound(entry)) {
                    var reason = routes.occupied(entry) ? "collection_bound" : "supply_bound";
                    viewer.sendMessage(text(panel.labels.messages.text(L + "reason." + reason), RED));
                    return null;
                }
            }
            if (room == 0 && !change) {
                String reason = sample.maxStackSize() < 2 ? "kind.unstackable"
                        : stock.amount() > 0 && stock.amount() == stock.limit() ? "deposit.full" : "kind.incompatible";
                viewer.sendMessage(text(panel.labels.messages.text(S + reason), RED));
                return null;
            }
            var slot = new Slot(source.slot(), sample, source.count(), entryEpoch, siloEpoch);
            if (!access.current(panel.workshop, slot) || panel.workshop.revision(access.silo()) != revision) {
                viewer.sendMessage(text(panel.labels.messages.text(L + "error.changed"), RED));
                return null;
            }
            boolean one = change || source.click() == ClickType.RIGHT;
            return new Deposit(access, revision, slot, one, change, change ? 1 : Math.min(source.amount(), room));
        }, (viewer, deposit) -> {
            if (!panel.workshop.authorized(viewer, entry)) {
                viewer.closeInventory();
                return Map.of();
            }
            var page = new LogisticsPage(window, home, viewer);
            page.deposit = deposit;
            draw.accept(page, viewer);
            return page.buttons;
        });
        return panel.menus.watchDepositForViewer(window.player, session, null,
                signal -> panel.service.watch(entry, View.BACKPACK, signal), menu);
    }

    /** 从中枢列表进入实仓时沿用该页的窗口与成员票，避免换窗重新解析目标。 */
    CompletionStage<Void> stock(FoliaMenuClick click, Access access, Consumer<LogisticsPage> draw) {
        return watchSilo(window, click.sessionId(), home, access, (page, viewer) -> draw.accept(page));
    }

    /** 只为当前页绑定订阅。已关窗的异步回执不能覆盖新页面。 */
    private static CompletionStage<Void> watch(Window target, UUID id, Consumer<LogisticsPage> home,
                                               View view, ContainerSeal.@Nullable Ref candidate,
                                               BiConsumer<LogisticsPage, Player> draw) {
        if (view == View.BACKPACK && target.selectedSilo != null && target.entry.type().equals(LogisticsContent.HUB)) {
            return watchSilo(target, id, home, target.selectedSilo, draw);
        }
        if (view != View.BACKPACK && candidate == null && !target.listing && target.back == null
                && target.entry.type().equals(LogisticsContent.SILO)) {
            return watchSilo(target, id, home, null, draw);
        }
        var panel = target.services;
        Function<Runnable, AutoCloseable> subscribe = changed -> {
            var machines = panel.service.watch(target.entry, view, changed);
            try {
                if (target.entry.type().equals(LogisticsContent.TRANSPORTER)) {
                    return panel.service.supply().watchReceipt(target.player, machines, changed);
                }
                if (candidate == null) {
                    return machines;
                }
                var position = panel.containers.observe(candidate.position(), changed);
                return () -> {
                    try {
                        position.close();
                    } finally {
                        machines.close();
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
        };
        BiFunction<Player, @Nullable String, Map<Integer, FoliaMenuButton>> render = (viewer, problem) -> {
            if (!panel.workshop.authorized(viewer, target.entry)) {
                viewer.closeInventory();
                return Map.of();
            }
            var page = new LogisticsPage(target, home, viewer);
            if (problem == null) {
                draw.accept(page, viewer);
            } else {
                page.overview(page.reason(problem).color(RED), page.tr(L + "help." + problem));
                page.backHome();
            }
            return page.buttons;
        };
        if (candidate == null) {
            return panel.menus.watchForViewer(target.player, id, null, subscribe, viewer -> render.apply(viewer, null));
        }
        return panel.menus.watchForViewer(target.player, id, null, subscribe,
                () -> panel.containers.confirm(target.entry, candidate),
                (viewer, check) -> render.apply(viewer, check.reason()));
    }

    /** 同布局直接换页，首页和设备列表之间受控替换。 */
    private CompletionStage<Void> show(FoliaMenuClick click, boolean list, View view,
                                       ContainerSeal.@Nullable Ref candidate, BiConsumer<LogisticsPage, Player> draw) {
        if (window.back != null || entry.type().equals(LogisticsContent.TRANSPORTER)
                || entry.type().equals(LogisticsContent.HUB)) {
            list = window.listing;
        }
        if (window.confirmation == null && window.listing == list) {
            return watch(window, click.sessionId(), home, view, candidate, draw);
        }
        var target = new Window(window, list, null);
        return change(target, click, home, view, candidate, draw);
    }

    /** 原版无法在原容器改标题。独立复核窗只在授权前显示后果，离开后恢复机名。 */
    CompletionStage<Void> confirm(FoliaMenuClick click, Component title, Consumer<LogisticsPage> draw) {
        var target = new Window(window, window.listing, title);
        return change(target, click, home, View.MACHINES, null, (page, viewer) -> draw.accept(page));
    }

    /** 收集器的来源和线路在五行机身内选定，不切换到六行管理清单。 */
    CompletionStage<Void> live(FoliaMenuClick click, Consumer<LogisticsPage> draw) {
        return show(click, false, View.MACHINES, null, (page, viewer) -> draw.accept(page));
    }

    /** 改品确认页继续核对原储物槽，期间不再接收新的选料。 */
    CompletionStage<Void> inventory(FoliaMenuClick click, BiConsumer<LogisticsPage, Player> draw) {
        return show(click, false, View.BACKPACK, null, draw);
    }

    /** 初次指定箱桶时还没有自动交付订阅，必须单独核对选盆和确认页的封签。 */
    CompletionStage<Void> show(FoliaMenuClick click, ContainerSeal.@Nullable Ref candidate, Consumer<LogisticsPage> draw) {
        return show(click, true, View.MACHINES, candidate, (page, viewer) -> draw.accept(page));
    }

    CompletionStage<Void> show(FoliaMenuClick click, Consumer<LogisticsPage> draw) {
        return show(click, null, draw);
    }

    CompletionStage<Void> returnHome(FoliaMenuClick click) {
        var primary = home;
        var view = window.selectedSilo == null ? View.MACHINES : View.BACKPACK;
        return show(click, false, view, null, (page, viewer) -> primary.accept(page));
    }
}
