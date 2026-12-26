package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.api.FoliaMenuSkin;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsService.View;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionStage;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;

/**
 * 实体域内的一帧物流页面。槽位只保存展示和操作快照，玩家物品变动仍须经过工坊提交。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.9.0
 */
final class LogisticsPage extends LogisticsDisplay {
    private static final FoliaMenuSkin DELIVERY = new FoliaMenuSkin(new NamespacedKey("teaneko", "delivery"), 6);
    private static final FoliaMenuSkin LIST = new FoliaMenuSkin(new NamespacedKey("teaneko", "workshop_list"), 6);
    private final Consumer<LogisticsPage> home;
    final Window window;
    final MachineRef entry;
    final String world;
    final Map<Integer, FoliaMenuButton> buttons = new HashMap<>();

    LogisticsPage(Window window, Consumer<LogisticsPage> home, Player viewer) {
        super(window.services, new NetworkRoutes(window.services.workshop, window.entry),
                window.services.menus.hasMenuResources(viewer));
        this.window = window;
        this.entry = window.entry;
        this.home = home;
        this.world = viewer.getWorld().getName();
        buttons.put(53, FoliaMenuButton.named(Material.BARRIER, tr(L + "close").color(RED))
                .withPlayerAction((click, current) -> current.closeInventory()));
    }

    /** 入口变更、重连或离开操作距离后，旧图标不能再发起动作或翻页。 */
    FoliaMenuButton act(FoliaMenuButton button, Function<FoliaMenuClick, CompletionStage<Void>> action) {
        return button.withPlayerStage((click, viewer) -> {
            if (!window.player.equals(click.player()) || !panel.workshop.authorized(viewer, entry)) {
                viewer.closeInventory();
                return completedFuture(null);
            }
            if (click.click() != ClickType.LEFT && click.click() != ClickType.RIGHT) {
                return completedFuture(null);
            }
            return action.apply(click);
        });
    }

    void link(int slot, FoliaMenuButton button, Consumer<LogisticsPage> next) {
        buttons.put(slot, act(button, click -> show(click, next)));
    }

    void back(Consumer<LogisticsPage> parent) {
        link(45, FoliaMenuButton.named(Material.ARROW, tr(L + "back").color(AQUA)), parent);
    }

    void backHome() {
        var button = FoliaMenuButton.named(Material.ARROW, tr(L + "back").color(AQUA));
        buttons.put(45, act(button, this::returnHome));
    }

    void overview(Component title, Component... hints) {
        buttons.put(4, icon("inspect", Material.SPYGLASS, title, hints));
    }

    /** 可变列表只使用中间四排，翻页后保持原窗口。列表缩短时回到最后一页。 */
    <T> void list(List<T> entries, int requested, int pageSize, IntFunction<Consumer<LogisticsPage>> turn,
                  Function<T, FoliaMenuButton> row) {
        int start = pageStart(entries.size(), requested, pageSize, turn);
        for (int index = start; index < Math.min(entries.size(), start + pageSize); index++) {
            buttons.put(9 + index - start, row.apply(entries.get(index)));
        }
    }

    /** 列表与分仓网格共用底栏，只按本页容量计算首项位置。 */
    int pageStart(int size, int requested, int pageSize, IntFunction<Consumer<LogisticsPage>> turn) {
        int pages = Math.max(1, Math.ceilDiv(size, pageSize));
        int page = Math.clamp(requested, 0, pages - 1);
        if (pages > 1) {
            buttons.put(49, FoliaMenuButton.named(Material.PAPER,
                    tr(L + "page", "page", page + 1, "pages", pages)));
            if (page > 0) {
                link(48, FoliaMenuButton.named(Material.ARROW, tr(L + "previous")), turn.apply(page - 1));
            }
            if (page + 1 < pages) {
                link(50, FoliaMenuButton.named(Material.ARROW, tr(L + "next")), turn.apply(page + 1));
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
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    static final class Window {
        final Services services;
        final MachineRef entry;
        final FoliaOnlinePlayerRef player;
        final @Nullable Runnable back;
        final boolean listing;

        Window(Services services, MachineRef entry, FoliaOnlinePlayerRef player, @Nullable Runnable back, boolean listing) {
            this.services = services;
            this.entry = entry;
            this.player = player;
            this.back = back;
            this.listing = listing;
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
            var key = target.back == null ? "item.teaneko." + target.entry.type().value() + ".name" : P + "title";
            var title = text(panel.labels.messages.text(key));
            var skin = target.back != null ? DELIVERY : target.listing ? LIST : new FoliaMenuSkin(target.entry.type(), 6);
            // 订阅首刷之前只保留异步核验提示，普通页的路线和操作均由首刷生成。
            if (candidate == null) {
                return new FoliaMenu(skin.title(title, 6, panel.menus.hasMenuResources(viewer)), 6, Map.of());
            }
            var page = new LogisticsPage(target, home, viewer);
            page.overview(page.tr(L + "preview.verifying"));
            return new FoliaMenu(skin.title(title, 6, page.textured), 6, page.buttons);
        };
        var opened = source == null ? panel.menus.openSession(target.player, "", layout)
                : panel.menus.replaceForViewer(source, "", layout);
        return opened.thenCompose(session -> watch(target, session.id(), home, view, candidate, draw));
    }

    /** 只为当前页绑定订阅。已关窗的异步回执不能覆盖新页面。 */
    private static CompletionStage<Void> watch(Window target, UUID id, Consumer<LogisticsPage> home,
                                               View view, ContainerSeal.@Nullable Ref candidate,
                                               BiConsumer<LogisticsPage, Player> draw) {
        var panel = target.services;
        Function<Runnable, AutoCloseable> subscribe = changed -> {
            var machines = panel.service.watch(target.entry, view, changed);
            if (candidate == null) {
                return machines;
            }
            try {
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
        if (window.back != null || window.listing == list) {
            return watch(window, click.sessionId(), home, view, candidate, draw);
        }
        var target = new Window(panel, entry, window.player, window.back, list);
        return change(target, click, home, view, candidate, draw);
    }

    /** 选物和确认页还需接收当前玩家的储物槽变化。 */
    CompletionStage<Void> inventory(FoliaMenuClick click, BiConsumer<LogisticsPage, Player> draw) {
        return show(click, true, View.BACKPACK, null, draw);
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
        return show(click, false, View.MACHINES, null, (page, viewer) -> primary.accept(page));
    }
}
