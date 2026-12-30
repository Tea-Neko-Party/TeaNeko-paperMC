package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterProduct;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsSettings.Request;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static net.kyori.adventure.text.format.NamedTextColor.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsSettings.Action.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.*;

/**
 * 物流设备的首页、接线选择和成员列表。加工机出货只进入本机线路，具体操作由各功能页复核。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
final class MachinePanel extends LogisticsDisplay {
    private static final List<Integer> PRODUCT_SLOTS = List.of(19, 21, 23, 25, 28, 30, 32, 34);
    private static final List<PlanterProduct> PRODUCTS = List.of(PlanterProduct.values());
    private final LogisticsPage page;
    private final MachineRef entry;
    private final RoutingPanel routing;

    MachinePanel(LogisticsPage page) {
        super(page.panel, page.routes, page.textured);
        this.page = page;
        this.entry = page.entry;
        this.routing = new RoutingPanel(page);
    }

    /** 盆产、成品、联网三种来源互不授权。切组只切换本机订阅。 */
    void collector(int group) {
        collector(group, 0, null);
    }

    /** 翻页时撤选。来源增减或同址重放后，只对本页仍在原绑定下的同一盆重新报价。 */
    private void collector(int group, int requested, @Nullable MachineRef selected) {
        var config = routes.collector(entry);
        var hub = routes.network(entry);
        var pots = routes.sources(entry);
        var pot = icon("range", Material.FLOWER_POT, tr(C + "sources"),
                tr(C + "sources.bound", "count", pots.size()), tr(C + "sources.only_product"));
        var output = icon("button_flow", Material.HOPPER, tr(OUTPUT + "title"), tr(OUTPUT + "setup"));
        var network = icon("network", Material.COMPASS, tr(C + "network"), tr(C + "face.network"));
        page.buttons.put(2, page.act(pot, click -> page.live(click, p -> new MachinePanel(p).collector(2))));
        page.buttons.put(4, page.act(output, page::returnHome));
        page.buttons.put(6, page.act(network, click -> page.live(click, p -> new MachinePanel(p).collector(6))));
        page.buttons.put(22, button(panel.items.create(COLLECTOR, 1), device(entry),
                List.of(location(entry, page.world), tr(L + "range.bounds", "horizontal", GATHER, "vertical", HEIGHT))));
        page.link(44, icon("gear", Material.COMPARATOR, tr(L + "settings")), p -> new MachinePanel(p).collectorSettings());
        if (config.hub() == null) {
            page.link(36, icon("local", Material.COMPASS, tr(C + "face"), tr(C + "face.hint")),
                    p -> new RoutingPanel(p).directions());
        }
        var silo = routes.find(config.silo());
        if (hub != null) {
            page.buttons.put(24, icon("network", Material.COMPASS, device(hub), page.online(hub)));
        } else if (config.container() != null) {
            var problem = panel.containers.problem(config.container());
            page.buttons.put(24, icon("local", Material.CHEST, external(config.container()), tr(C + "face.hint")));
            if (problem != null) {
                page.buttons.put(31, icon("read_blocked", Material.BARRIER, reason(problem), tr(L + "help." + problem)));
            }
        } else if (silo != null) {
            page.buttons.put(24, button(panel.items.create(SILO, 1), device(silo),
                    List.of(location(silo, page.world), page.online(silo))));
        } else {
            page.buttons.put(24, icon("no_silo", Material.BARREL, config.detached() ? reason("detached")
                    : tr(C + "face.none"), tr(C + "face.restore")));
        }
        if (group == 2) {
            int pages = Math.max(1, Math.ceilDiv(pots.size(), 8));
            int index = Math.clamp(requested, 0, pages - 1);
            int start = index * 8;
            for (int i = start; i < Math.min(start + 8, pots.size()); i++) {
                var planter = pots.get(i);
                var offer = panel.workshop.offer(planter);
                var status = page.available(planter) ? productLine(offer) : page.online(planter);
                var item = offer == null ? panel.items.create(planter.type(), 1)
                        : offer.sample().item(Math.min(offer.available(), offer.sample().maxStackSize()));
                boolean focused = planter.equals(selected);
                item.editMeta(meta -> meta.setEnchantmentGlintOverride(focused));
                var source = button(item, device(planter), List.of(location(planter, page.world), status));
                page.buttons.put(9 + i - start, page.left(source, click -> page.live(click,
                        next -> new MachinePanel(next).collector(2, index, focused ? null : planter))));
                if (!focused) {
                    continue;
                }
                var quote = routes.quote(panel.workshop, panel.items, planter, offer, null);
                var path = quote.path();
                var problem = problem(quote);
                page.buttons.put(20, button(panel.items.create(planter.type(), 1), device(planter),
                        List.of(location(planter, page.world), status)));
                if (path.silo() != null) {
                    var target = path.silo();
                    page.buttons.put(24, button(panel.items.create(SILO, 1), device(target),
                            List.of(location(target, page.world), page.online(target))));
                } else if (path.external() != null) {
                    page.buttons.put(24, icon("local", Material.CHEST, external(path.external()), tr(C + "face.hint")));
                } else if (path.hub() != null && offer == null && path.reason() == null) {
                    page.buttons.put(24, icon("network", Material.COMPASS, device(path.hub()), tr(H + "routes.no_offer")));
                } else {
                    page.buttons.put(24, icon("no_silo", Material.BARREL, destination(path)));
                }
                page.buttons.put(31, problem == null
                        ? icon("pending", Material.FLOWER_POT, tr(ALL + "pending"), status)
                        : icon("read_blocked", Material.BARRIER, reason(problem), tr(L + "help." + problem)));
            }
            var number = tr(L + "page", "page", index + 1, "pages", pages);
            if (index > 0) {
                var previous = FoliaMenuButton.named(Material.ARROW, tr(L + "previous"), List.of(number));
                page.buttons.put(38, page.left(previous, click -> page.live(click,
                        next -> new MachinePanel(next).collector(2, index - 1, null))));
            }
            if (index + 1 < pages) {
                var more = FoliaMenuButton.named(Material.ARROW, tr(L + "next"), List.of(number));
                page.buttons.put(42, page.left(more, click -> page.live(click,
                        next -> new MachinePanel(next).collector(2, index + 1, null))));
            }
            page.link(17, icon("filter", Material.HOPPER, tr(C + "sources.select"), tr(C + "sources.inspect")),
                    next -> new RoutingPanel(next).choose(new Request(SOURCES, entry, null), null, 0));
        } else if (group == 6) {
            localNetwork(20);
            if (hub != null && page.available(hub)) {
                page.link(40, icon("pending", Material.FLOWER_POT, tr(ALL + "pending")),
                        next -> new CollectionPanel(next).controls(hub, null));
            }
        }
    }

    /** 六行管理页保留原来的成员、方向、线路及拆机许可。 */
    private void collectorSettings() {
        page.overview(device(entry), location(entry, page.world), tr(C + "range.hint"));
        if (routes.collector(entry).hub() == null) {
            page.link(10, icon("local", Material.COMPASS, tr(C + "face"), tr(C + "face.hint")),
                    next -> new RoutingPanel(next).directions());
        }
        page.link(12, icon("range", Material.FLOWER_POT, tr(C + "sources"), tr(C + "sources.inspect")),
                next -> new RoutingPanel(next).choose(new Request(SOURCES, entry, null), null, 0));
        localNetwork(14);
        page.buttons.put(16, page.act(output(entry), page::returnHome));
        dismantle();
        page.backHome();
    }

    void siloSettings() {
        page.overview(device(entry), location(entry, page.world));
        localNetwork(40);
        dismantle();
        page.backHome();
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
                int count = routes.collections(entry).size();
                if (count > 0) {
                    updated.add(tr(OUTPUT + "dismantle", "count", count).color(YELLOW));
                }
                int supplies = routes.supplies(entry).size();
                if (supplies > 0) {
                    updated.add(tr(SUPPLY + "dismantle", "count", supplies).color(YELLOW));
                }
                if (entry.type().equals(HUB) && !panel.workshop.read(entry, LogisticsRecords.PATTERNS,
                        HubPatterns.class, HubPatterns.EMPTY).entries().isEmpty()) {
                    updated.add(tr(H + "pattern.dismantle").color(YELLOW));
                }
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
            return page.act(button, click -> page.show(click, p -> new RoutingPanel(p).choose(request, null, 0)));
        });
        page.backHome();
    }

    void hubSettings() {
        hubSettings(null, 0, null);
    }

    void hubSettings(@Nullable PlanterProduct product, int index, @Nullable Selection chosen) {
        page.buttons.put(4, button(panel.items.create(HUB, 1), device(entry), List.of(location(entry, page.world),
                tr(L + "range.bounds", "horizontal", NETWORK, "vertical", RISE), tr(H + "members.hint"))));
        for (var type : List.of(COLLECTOR, SILO)) {
            var title = memberCount(entry, type);
            page.link(type.equals(COLLECTOR) ? 0 : 8, button(panel.items.create(type, 1), title,
                    List.of(tr(H + "members.offline"), tr(L + "details"))), p -> new MachinePanel(p).members(type));
        }
        page.link(2, icon("inspect", Material.SPYGLASS, tr(ALL + "pending")),
                p -> new CollectionPanel(p).pending(entry, 0, next -> new MachinePanel(next).hubSettings()));
        warehouses(product, index, chosen);
        dismantle();
        if (product != null || index > 0) {
            page.back(p -> new MachinePanel(p).products(index));
        } else {
            page.backHome();
        }
    }

    /** 首页与分仓页只汇总指定数。每件产品的实际去向由对应格显示。 */
    private List<Component> rules() {
        var hub = routes.hub(entry);
        return List.of(tr(H + "routes.entry", "product", tr(H + "routes.default"),
                        "destination", routing.selected(entry, hub.fallback())),
                tr(H + "routes.assigned", "count", hub.products().size()), tr(H + "routes.keep"),
                tr(H + "routes.inspect").color(AQUA));
    }

    /** 产品按可用槽位翻页，返回时保留分仓页。 */
    private void products(int index) {
        page.overview(tr(H + "routes"), rules().toArray(Component[]::new));
        int start = page.pageStart(PRODUCTS.size(), index, PRODUCT_SLOTS.size(), null,
                next -> p -> new MachinePanel(p).products(next));
        page.link(13, icon("button_default", Material.HOPPER, tr(H + "routes.default"),
                        routing.selected(entry, routes.hub(entry).fallback()), tr(H + "routes.fallback")),
                p -> new MachinePanel(p).hubSettings(null, index, null));
        for (int i = start; i < Math.min(PRODUCTS.size(), start + PRODUCT_SLOTS.size()); i++) {
            var product = PRODUCTS.get(i);
            var item = product.create(panel.items);
            var choice = button(item, item.effectiveName(), List.of(routing.routeLine(entry, product), tr(H + "routes.choose")));
            page.link(PRODUCT_SLOTS.get(i - start), choice, p -> new MachinePanel(p).hubSettings(product, index, null));
        }
        page.back(p -> new MachinePanel(p).hubSettings());
    }

    /** 选仓时显示当前去向，返回原来的产品页。 */
    private void warehouses(@Nullable PlanterProduct product, int productPage, @Nullable Selection chosen) {
        var sample = product == null ? null : StackSample.of(product.create(panel.items));
        var current = product == null ? routing.selected(entry, routes.hub(entry).fallback()) : routing.routeLine(entry, product);
        page.link(20, icon("button_default", Material.BARREL, tr(H + "routes.default"),
                        routing.selected(entry, routes.hub(entry).fallback()), tr(H + "routes.fallback")),
                next -> new MachinePanel(next).hubSettings());
        page.link(24, sample == null
                        ? icon("button_assign", Material.ITEM_FRAME, tr(H + "routes.specific"), rules().toArray(Component[]::new))
                        : button(sample.item(1), name(sample), List.of(current, tr(H + "routes.product"))),
                next -> new MachinePanel(next).products(productPage));
        var hub = routes.hub(entry);
        var rule = product == null ? hub.fallback() : hub.products().get(product);
        var selected = routes.selected(entry, chosen);
        var assigned = routes.selected(entry, rule);
        if (assigned != null || selected != null) {
            var shown = selected != null ? selected : assigned;
            page.buttons.put(31, button(panel.items.create(SILO, 1), device(shown),
                    List.of(location(shown, page.world), current)));
        } else if (rule != null || chosen != null) {
            page.buttons.put(31, icon("read_blocked", Material.BARRIER, tr(H + "routes.missing")));
        }
        if (hub.automatic() || !routes.members(entry, COLLECTOR).isEmpty()) {
            page.link(40, icon("pending", Material.FLOWER_POT, tr(ALL + "title")),
                    next -> new CollectionPanel(next).controls(entry, p -> new MachinePanel(p).hubSettings()));
        }
        var silos = routes.members(entry, SILO);
        if (silos.isEmpty()) {
            page.buttons.put(22, icon("no_silo", Material.BARREL, reason("no_silo"), tr(H + "members.hint")));
        }
        for (int index = 0; index < silos.size(); index++) {
            var silo = silos.get(index);
            var hints = new ArrayList<Component>();
            hints.add(page.location(silo, page.world));
            boolean selectable = page.available(silo);
            if (selectable) {
                var stock = panel.settings.stock(silo);
                hints.addAll(stockLines(stock));
                if (sample != null && stock.sample() != null && !stock.sample().similar(sample)) {
                    hints.add(tr(H + "routes.mismatch", "current", name(stock.sample()), "product", name(sample))
                            .color(RED));
                    selectable = false;
                }
            } else {
                hints.add(page.online(silo));
            }
            var choice = button(panel.items.create(SILO, 1), device(silo), hints);
            if (selectable) {
                var ticket = new Selection(silo.instanceId(), Objects.requireNonNull(routes.membership(silo).ticket()));
                page.link(9 + index, choice, p -> new MachinePanel(p).hubSettings(product, productPage, ticket));
                if (silo.equals(selected) && !ticket.equals(rule)) {
                    routing.review(43, icon("button_assign", Material.LIME_DYE, tr(H + "routes.assign"),
                            device(silo), current), new Request(ROUTE, entry, silo, null, Set.of(), product, false),
                            p -> new MachinePanel(p).hubSettings(product, productPage, chosen));
                }
            } else {
                page.buttons.put(9 + index, choice);
            }
        }
        if (rule != null) {
            routing.review(37, icon("button_unassign", Material.SHEARS, tr(L + "action.clear"),
                            product == null ? tr(H + "routes.clear_default")
                                    : tr(H + "routes.after_clear", "destination", routing.selected(entry, hub.fallback()))),
                    new Request(ROUTE, entry, null, null, Set.of(), product, false),
                            p -> new MachinePanel(p).hubSettings(product, productPage, chosen));
        }

    }

    private Component memberCount(MachineRef hub, NamespacedKey type) {
        var members = routes.members(hub, type);
        return tr(H + (type.equals(SILO) ? "members.silos" : "members.collectors"),
                "amount", members.size(), "limit", memberLimit(type),
                "online", members.stream().filter(page::available).count());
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
        page.back(p -> new MachinePanel(p).hubSettings());
    }

}
