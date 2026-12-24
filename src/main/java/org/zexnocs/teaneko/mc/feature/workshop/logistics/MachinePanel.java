package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsSettings.Request;

import java.util.ArrayList;
import java.util.List;

import static net.kyori.adventure.text.format.NamedTextColor.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsSettings.Action.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.*;

/**
 * 三种物流设备的首页、接线选择和成员列表。页面只保留绘图时的快照，具体操作由各功能页复核。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class MachinePanel extends LogisticsDisplay {
    private final LogisticsPage page;
    private final MachineRef entry;
    private final RoutingPanel routing;

    MachinePanel(LogisticsPage page) {
        super(page.panel, page.routes, page.textured);
        this.page = page;
        this.entry = page.entry;
        this.routing = new RoutingPanel(page);
    }

    /** 每次显示主面板时重新解析当前实物，待核状态不展示上次实存。 */
    void main() {
        if (panel.workshop.pending(entry)) {
            page.overview(reason("unsettled"), tr(L + "help.unsettled"));
            return;
        }
        if (entry.type().equals(PLANTER)) {
            routing.shipment(0);
        } else if (entry.type().equals(COLLECTOR)) {
            collector();
        } else if (entry.type().equals(SILO)) {
            new SiloPanel(page).draw(new SiloAccess.Access(entry, entry, routes.membership(entry)));
            localNetwork(40);
            dismantle();
        } else {
            hub();
        }
    }

    private void collector() {
        var config = routes.collector(entry);
        var hub = routes.network(entry);
        var sources = routes.sources(entry);
        var hint = new ArrayList<Component>();
        hint.add(location(entry, page.world));
        hint.add(tr(L + "range.bounds", "horizontal", GATHER, "vertical", HEIGHT));
        hint.add(tr(C + "range.hint"));
        hint.add(tr(C + "sources.only_product"));
        if (hub != null) {
            hint.add(tr(C + "face.network"));
            if (!panel.workshop.online(hub)) {
                hint.add(reason("offline").color(RED));
            }
        } else if (config.container() != null) {
            var problem = panel.containers.problem(config.container());
            if (problem != null) {
                hint.add(reason(problem).color(RED));
                hint.add(tr(L + "help." + problem));
            }
        } else if (config.detached()) {
            hint.add(reason("detached"));
            hint.add(tr(C + "face.restore"));
        }
        page.buttons.put(4, button(panel.items.create(COLLECTOR, 1), device(entry), hint));
        if (config.hub() != null) {
            page.buttons.put(10, icon("network", Material.COMPASS, tr(C + "network"), tr(C + "face.network")));
        } else {
            var silo = routes.find(config.silo());
            var selected = config.container() != null ? external(config.container())
                    : silo != null ? device(silo) : config.silo() == null ? tr(C + "face.none") : reason("no_silo");
            page.link(10, icon("local", Material.COMPASS, tr(C + "face"),
                    tr(C + "face.target", "destination", selected), tr(C + "face.hint")),
                    next -> new RoutingPanel(next).directions());
        }
        var info = new ArrayList<Component>();
        if (sources.isEmpty()) {
            info.add(tr(C + "sources.none"));
        }
        for (var planter : sources) {
            info.add(device(planter));
            info.add(page.sourceStatus(planter));
        }
        info.add(tr(C + "sources.select").color(AQUA));
        page.link(12, button(WorkshopIcons.icon("range", Material.FLOWER_POT, textured), tr(C + "sources"), info),
                next -> new RoutingPanel(next).choose(new Request(SOURCES, entry, null), null));
        localNetwork(14);
        if (hub != null && panel.workshop.online(hub) && !panel.workshop.pending(hub)) {
            new CollectionPanel(page).controls(hub);
        }
        dismantle();
    }

    /** 断开时保留原盆和原库存，离线设备的接入名额只能由本人明确释放。 */
    private void localNetwork(int slot) {
        var current = routes.network(entry);
        if (current == null) {
            page.link(slot, icon("network", Material.COMPASS, tr(NET + "choose"),
                    tr(L + "range.bounds", "horizontal", NETWORK, "vertical", RISE),
                    tr(NET + (entry.type().equals(SILO) ? "join_silo" : "join_collector"))),
                    next -> new MachinePanel(next).hubs(0));
            return;
        }
        var title = tr(NET + "current", "hub", device(current));
        var button = icon("disconnect", Material.IRON_CHAIN, title, location(current, page.world),
                page.online(current), tr(NET + "leave").color(AQUA));
        routing.review(slot, button, new Request(LEAVE, entry, current));
    }

    /** 有接线时先说明拆机影响再交由原版破坏，仓内有实物时不提供确认。 */
    private void dismantle() {
        var overview = page.buttons.get(4);
        boolean hasStock = entry.type().equals(SILO) && panel.settings.stock(entry).amount() != 0;
        String warning = hasStock ? S + "remove" : entry.type().equals(HUB) ? H + "remove"
                : entry.type().equals(SILO) ? S + "leave" : C + "sources.remove";
        var control = overview.withIcon(item -> {
            item.editMeta(meta -> {
                var lines = meta.lore();
                var updated = new ArrayList<>(lines == null ? List.<Component>of() : lines);
                updated.add(tr(warning).color(GRAY));
                if (!hasStock) {
                    updated.add(tr(L + "preview.remove").color(AQUA));
                }
                meta.lore(updated);
            });
            return item;
        });
        if (hasStock) {
            page.buttons.put(4, control);
        } else {
            routing.review(4, control, new Request(DISMANTLE, entry, null));
        }
    }

    private void hubs(int index) {
        var candidates = routes.nearby(entry, HUB);
        page.overview(tr(NET + "choose"), tr(L + "range.corners"));
        if (candidates.isEmpty()) {
            page.buttons.put(22, icon("out_of_range", Material.COMPASS, tr(NET + "none")));
        }
        page.list(candidates, index, 36, next -> p -> new MachinePanel(p).hubs(next), hub -> {
            var button = button(panel.items.create(HUB, 1), device(hub), List.of(location(hub, page.world),
                    page.online(hub), memberCount(hub, COLLECTOR), memberCount(hub, SILO), tr(NET + "join")));
            if (!page.available(hub)) {
                return button;
            }
            var request = new Request(ATTACH, entry, hub);
            if (entry.type().equals(SILO)) {
                return routing.reviewed(button, request);
            }
            return page.act(button, click -> page.show(click, p -> new RoutingPanel(p).choose(request, null)));
        });
        page.backHome();
    }

    private void hub() {
        page.buttons.put(4, button(panel.items.create(HUB, 1), device(entry), List.of(location(entry, page.world),
                tr(L + "range.bounds", "horizontal", NETWORK, "vertical", RISE), tr(H + "members.hint"))));
        for (var type : List.of(COLLECTOR, SILO)) {
            var title = memberCount(entry, type);
            page.link(type.equals(COLLECTOR) ? 10 : 12, button(panel.items.create(type, 1), title,
                    List.of(tr(H + "members.offline"), tr(L + "details"))), p -> new MachinePanel(p).members(type));
        }
        var lines = new SiloPanel(page).stockSummary();
        lines.add(tr(H + "stock.hint").color(AQUA));
        page.link(14, button(WorkshopIcons.icon("stock", Material.CHEST, textured), tr(H + "stock"), lines),
                p -> new SiloPanel(p).stocks(0));
        page.link(16, button(WorkshopIcons.icon("flow", Material.HOPPER, textured), tr(H + "routes"),
                routing.rules()), p -> new RoutingPanel(p).products());
        new CollectionPanel(page).controls(entry);
        dismantle();
    }

    private Component memberCount(MachineRef hub, NamespacedKey type) {
        var members = routes.members(hub, type);
        return tr(H + (type.equals(SILO) ? "members.silos" : "members.collectors"),
                "amount", members.size(), "limit", LIMIT, "online", members.stream().filter(page::available).count());
    }

    private void members(NamespacedKey type) {
        var members = routes.members(entry, type);
        page.overview(tr(H + "members"), memberCount(entry, type), tr(H + "members.offline"));
        if (members.isEmpty()) {
            page.buttons.put(22, icon("unassigned", Material.PAPER, tr(H + "members.empty")));
        }
        for (int i = 0; i < members.size(); i++) {
            var member = members.get(i);
            var lines = new ArrayList<>(List.of(location(member, page.world), page.online(member)));
            if (member.type().equals(SILO) && page.available(member)) {
                lines.addAll(stockLines(panel.settings.stock(member)));
            }
            lines.add(tr(NET + "disconnect").color(YELLOW));
            routing.review(9 + i, button(panel.items.create(type, 1), device(member), lines),
                    new Request(LEAVE, member, entry));
        }
        page.backHome();
    }

}
