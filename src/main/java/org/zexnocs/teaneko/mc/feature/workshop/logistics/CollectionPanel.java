package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.DeliveryRound.Line;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsSettings.Action;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsSettings.Request;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterProduct;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IntSummaryStatistics;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static net.kyori.adventure.text.format.NamedTextColor.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.COLLECTOR;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.BY_POSITION;

/**
 * 中枢和在线收集器看到的是同一份待收清单。历史汇收回执只展示实际结果，不再次执行交付。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
final class CollectionPanel extends LogisticsDisplay {
    private final LogisticsPage page;

    CollectionPanel(LogisticsPage page) {
        super(page.panel, page.routes, page.textured);
        this.page = page;
    }

    /**
     * 本帧的逐盆报价与总量。未核清的交付只计笔数，不参与按产品汇总。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Pending(List<MachineRef> planters, Map<MachineRef, Transfer.Offer> offers, List<Component> summary) {
    }

    /** 同一盆只统计一次。首页和明细标题均不随产品种类逐行增长。 */
    private Pending snapshot(MachineRef hub) {
        var planters = routes.members(hub, COLLECTOR).stream().flatMap(collector -> routes.sources(collector).stream())
                .distinct().sorted(BY_POSITION).toList();
        var offers = new HashMap<MachineRef, Transfer.Offer>();
        int pending = 0;
        int total = 0;
        for (var planter : planters) {
            if (panel.workshop.pending(planter)) {
                pending++;
                continue;
            }
            var offer = panel.workshop.offer(planter);
            if (offer != null) {
                offers.put(planter, offer);
                total += offer.available();
            }
        }
        var lines = new ArrayList<Component>();
        lines.add(tr(ALL + "total_pending", "amount", total));
        lines.add(tr(ALL + "inspect", "count", offers.size()));
        if (pending != 0) {
            lines.add(tr(ALL + "waiting", "count", pending).color(RED));
        }
        lines.add(tr(ALL + "hint"));
        return new Pending(planters, offers, lines);
    }

    /** 中枢首页只提供停收，不需要先展开一台在线收集器。 */
    void stop() {
        if (routes.hub(page.entry).automatic()) {
            toggle(4, page.entry, true, null);
        }
    }

    /** 只读合计与逐盆账目分开。当前无实物时不提供手动汇收入口。 */
    void controls(MachineRef hub, @Nullable Consumer<LogisticsPage> parent) {
        if (!hub.equals(routes.network(page.entry)) || !page.available(hub)) {
            page.overview(reason("offline"));
            page.backHome();
            return;
        }
        var current = snapshot(hub);
        int total = current.offers().values().stream().mapToInt(Transfer.Offer::available).sum();
        var amount = WorkshopIcons.icon("pending", Material.FLOWER_POT, textured);
        if (total > 1 && total <= amount.getMaxStackSize()) {
            amount.setAmount(total);
        }
        page.buttons.put(40, button(amount, tr(ALL + "pending"), current.summary()));
        if (total > 0) {
            var collect = icon("collect_all", Material.HOPPER, tr(ALL + "collect_all"), tr(ALL + "once"));
            page.buttons.put(36, page.left(collect, click -> page.confirm(click, tr(ALL + "confirm_once"),
                    p -> new CollectionPanel(p).once(hub, current.offers(), parent))));
        }
        toggle(44, hub, routes.hub(hub).automatic(), p -> new CollectionPanel(p).controls(hub, parent));
        if (parent != null) {
            page.back(parent);
        } else {
            page.link(22, icon("inspect", Material.SPYGLASS, tr(ALL + "pending")),
                    next -> new CollectionPanel(next).pending(hub, 0, p -> new CollectionPanel(p).controls(hub, null)));
            page.backHome();
        }
    }

    private void toggle(int slot, MachineRef hub, boolean automatic, @Nullable Consumer<LogisticsPage> parent) {
        var toggle = icon(automatic ? "paused" : "repeat", Material.LEVER,
                tr(ALL + (automatic ? "disable" : "enable")), tr(ALL + (automatic ? "enabled" : "disabled")),
                tr(ALL + (automatic ? "disable_hint" : "enable_hint")));
        var request = new Request(Action.AUTOMATIC, hub, null, null, Set.of(), null, !automatic);
        new RoutingPanel(page).review(slot, toggle, request, parent);
    }

    /** 保留本次可见的实物报价，切换去向或撤销成员后不得把原动作转给新网络。 */
    private void once(MachineRef hub, Map<MachineRef, Transfer.Offer> offers, @Nullable Consumer<LogisticsPage> parent) {
        page.buttons.put(48, page.left(icon("button_cancel", Material.RED_DYE, tr(L + "cancel")), click ->
                page.show(click, p -> new CollectionPanel(p).controls(hub, parent))));
        if (!hub.equals(routes.network(page.entry)) || !page.available(hub) || !offers.equals(snapshot(hub).offers())) {
            page.overview(tr(L + "preview.changed").color(RED));
            return;
        }
        page.buttons.put(50, page.left(icon("collect_all", Material.HOPPER, tr(ALL + "collect_all"),
                tr(ALL + "once")), click -> panel.service.collect(page.entry, click.player(), click.clickId(), hub)
                .thenCompose(result -> page.show(click, p -> new CollectionPanel(p).report(result, 0)))));
    }

    void pending(MachineRef hub, int index, Consumer<LogisticsPage> parent) {
        page.back(parent);
        if (!hub.equals(routes.network(page.entry)) || !page.available(hub)) {
            page.overview(reason("offline"), tr(L + "help.offline"));
            return;
        }
        var pending = snapshot(hub);
        page.overview(tr(ALL + "pending"), pending.summary().toArray(Component[]::new));
        var quotes = new HashMap<MachineRef, NetworkRoutes.Quote>();
        var totals = new EnumMap<PlanterProduct, IntSummaryStatistics>(PlanterProduct.class);
        for (var planter : pending.planters()) {
            var offer = pending.offers().get(planter);
            var quote = routes.quote(panel.workshop, panel.items, planter, offer, null);
            quotes.put(planter, quote);
            if (offer != null) {
                totals.computeIfAbsent(quote.product(), ignored -> new IntSummaryStatistics()).accept(offer.available());
            }
        }
        if (pending.planters().isEmpty()) {
            page.buttons.put(22, icon("idle", Material.PAPER, tr(ALL + "none_pending")));
        }
        page.list(pending.planters(), index, 36, next -> p -> new CollectionPanel(p).pending(hub, next, parent), planter -> {
            var quote = quotes.get(planter);
            var product = quote.product();
            var path = quote.path();
            var title = path.collector() == null ? device(planter)
                    : tr(ALL + "source", "collector", device(path.collector()), "planter", device(planter));
            var status = page.available(planter) ? productLine(quote.offer()) : page.online(planter);
            var info = new ArrayList<>(List.of(status, destination(path)));
            if (product != null) {
                var sum = totals.get(product);
                info.add(tr(ALL + "same_kind", "planters", sum.getCount(), "amount", sum.getSum()));
            }
            var problem = problem(quote);
            if (problem != null) {
                info.add(reason(problem).color(YELLOW));
                info.add(tr(L + "help." + problem));
            }
            return button(WorkshopIcons.icon(symbol(problem), Material.FLOWER_POT, textured), title, info);
        });
    }

    /** 手动结果保持本次操作的实交明细，标题区不混入后续自动补货数。 */
    private void report(List<Line> result, int index) {
        int sent = result.stream().mapToInt(Line::sent).sum();
        int remaining = result.stream().mapToInt(Line::remaining).sum();
        long unknown = result.stream().filter(line -> "unsettled".equals(line.reason())).count();
        var hints = new ArrayList<Component>();
        hints.add(tr(ALL + "total", "sent", sent, "remaining", remaining));
        if (unknown != 0) {
            hints.add(tr(ALL + "waiting", "count", unknown).color(RED));
        }
        page.overview(tr(ALL + "report"), hints.toArray(Component[]::new));
        if (result.isEmpty()) {
            page.buttons.put(22, icon("idle", Material.PAPER, tr(ALL + "none_pending")));
        }
        page.list(result, index, 36, next -> p -> new CollectionPanel(p).report(result, next), this::receipt);
        page.backHome();
    }

    private FoliaMenuButton receipt(Line line) {
        var hints = new ArrayList<Component>();
        if (line.offer() != null && !"unsettled".equals(line.reason())) {
            hints.add(tr(ALL + "result", "product", name(line.offer().sample()), "amount", line.sent(),
                    "remaining", line.remaining()));
        } else if (line.reason() == null) {
            hints.add(tr(ALL + "no_stock"));
        }
        if (line.reason() != null) {
            var problem = reason(line.reason());
            hints.add((line.sent() > 0 ? problem : tr(ALL + "skipped", "reason", problem)).color(YELLOW));
            if (!"empty".equals(line.reason())) {
                hints.add(tr(L + "help." + line.reason()));
            }
        }
        return button(WorkshopIcons.icon(symbol(line.reason()), Material.PAPER, textured), device(line.planter()), hints);
    }
}
