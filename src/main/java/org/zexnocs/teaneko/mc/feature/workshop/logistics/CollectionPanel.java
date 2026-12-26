package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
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

import static net.kyori.adventure.text.format.NamedTextColor.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.COLLECTOR;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.BY_POSITION;

/**
 * 中枢和在线收集器看到的是同一份待收清单。历史汇收回执只展示实际结果，不再次执行交付。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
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

    /** 一次手动汇收不改自动设置，按钮观察到完整回执后再显示按盆明细。 */
    void controls(MachineRef hub) {
        page.link(28, button(WorkshopIcons.icon("pending", Material.FLOWER_POT, textured), tr(ALL + "pending"),
                snapshot(hub).summary()), p -> new CollectionPanel(p).pending(hub, 0));
        var collect = icon("collect_all", Material.HOPPER, tr(ALL + "collect_all"), tr(ALL + "once"));
        page.buttons.put(30, page.act(collect, click ->
                panel.service.collect(page.entry, click.player(), click.clickId(), hub)
                        .thenCompose(result -> page.show(click, p -> new CollectionPanel(p).report(result, 0)))));
        boolean automatic = routes.hub(hub).automatic();
        var toggle = icon(automatic ? "enabled" : "disabled", Material.LEVER,
                tr(ALL + (automatic ? "enabled" : "disabled")), tr(ALL + (automatic ? "disable" : "enable")),
                tr(ALL + (automatic ? "disable_hint" : "enable_hint")));
        var request = new Request(Action.AUTOMATIC, hub, null, null, Set.of(), null, !automatic);
        var preview = panel.settings.preview(routes, request);
        page.buttons.put(32, page.act(toggle, click ->
                panel.settings.confirm(page.entry, click.player(), click.clickId(), preview)
                        .thenCompose(receipt -> page.window.tell(switch (receipt.status()) {
                            case COMMITTED -> tr(ALL + (automatic ? "disabled" : "enabled")).color(GREEN);
                            case REJECTED -> tr(L + "error.changed").color(RED);
                            case UNCERTAIN -> reason("unsettled").color(RED);
                        }))));
    }

    private void pending(MachineRef hub, int index) {
        page.backHome();
        if (!hub.equals(routes.network(page.entry)) || !page.available(hub)) {
            page.overview(reason("offline"), tr(L + "help.offline"));
            return;
        }
        var pending = snapshot(hub);
        page.overview(tr(ALL + "pending"), pending.summary().toArray(Component[]::new));
        var products = new HashMap<MachineRef, PlanterProduct>();
        var totals = new EnumMap<PlanterProduct, IntSummaryStatistics>(PlanterProduct.class);
        pending.offers().forEach((planter, offer) -> {
            var product = PlanterProduct.identify(panel.items, offer.sample());
            products.put(planter, product);
            totals.computeIfAbsent(product, ignored -> new IntSummaryStatistics()).accept(offer.available());
        });
        if (pending.planters().isEmpty()) {
            page.buttons.put(22, icon("idle", Material.PAPER, tr(ALL + "none_pending")));
        }
        page.list(pending.planters(), index, 36, next -> p -> new CollectionPanel(p).pending(hub, next), planter -> {
            var offer = pending.offers().get(planter);
            var product = products.get(planter);
            var path = routes.path(panel.workshop, planter, product, null);
            var title = path.collector() == null ? device(planter)
                    : tr(ALL + "source", "collector", device(path.collector()), "planter", device(planter));
            var status = page.available(planter) ? productLine(offer) : page.online(planter);
            var info = new ArrayList<>(List.of(status, destination(path)));
            if (product != null) {
                var sum = totals.get(product);
                info.add(tr(ALL + "same_kind", "planters", sum.getCount(), "amount", sum.getSum()));
            }
            var problem = path.reason() == null && offer != null ? panel.service.problem(planter) : path.reason();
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
        if (line.sample() != null && !"unsettled".equals(line.reason())) {
            hints.add(tr(ALL + "result", "product", name(line.sample()), "amount", line.sent(),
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
