package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsSettings.Preview;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsSettings.Request;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Selection;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterProduct;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static net.kyori.adventure.text.format.NamedTextColor.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsSettings.Action.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.*;

/**
 * 出货方向、接管、分仓和断开的交互流程。只在确认页提交一次变更，翻页、取消不影响当前线路。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class RoutingPanel extends LogisticsDisplay {
    private static final List<Integer> PRODUCT_SLOTS = List.of(19, 21, 23, 25, 28, 30, 32, 34);
    private static final List<PlanterProduct> PRODUCTS = List.of(PlanterProduct.values());
    private final LogisticsPage page;
    private final LogisticsPage.Window window;
    private final MachineRef entry;

    RoutingPanel(LogisticsPage page) {
        super(page.panel, page.routes, page.textured);
        this.page = page;
        this.window = page.window;
        this.entry = page.entry;
    }

    /** 盆详情单独使用六行，返回时由栽培盆重新验证原登录和原实例。 */
    void shipment(int index) {
        page.buttons.put(4, shipment(entry));
        var current = routes.binding(entry).collector();
        var options = routes.nearby(entry, COLLECTOR);
        var offer = panel.workshop.offer(entry);
        var product = offer == null ? null : PlanterProduct.identify(panel.items, offer.sample());
        page.list(options, index, 27, next -> p -> new RoutingPanel(p).shipment(next), collector -> {
            var hints = new ArrayList<Component>();
            hints.add(page.location(collector, page.world));
            hints.add(page.online(collector));
            hints.add(proposed(collector, product));
            var box = routes.collector(collector).container();
            var issue = box == null ? null : panel.containers.problem(box);
            if (issue != null) {
                hints.add(reason(issue).color(RED));
            }
            boolean selected = collector.instanceId().equals(current);
            hints.add(selected ? tr(C + "sources.assigned", "collector", device(collector))
                    : tr(C + "sources.change").color(AQUA));
            var choice = button(panel.items.create(COLLECTOR, 1), device(collector), hints);
            return selected || !routes.assignable(collector, panel.containers::problem) || !page.available(collector) ? choice
                    : reviewed(choice, new Request(BIND, entry, collector));
        });
        if (options.isEmpty()) {
            page.buttons.put(22, icon("unassigned", Material.HOPPER, tr(P + "manual"), tr(L + "help.unassigned")));
        }
        if (current != null) {
            review(40, icon("disconnect", Material.SHEARS, tr(P + "unlink"), tr(C + "sources.release")),
                    new Request(BIND, entry, null));
        }
        var back = window.back;
        if (back != null) {
            page.buttons.put(45, page.act(FoliaMenuButton.named(Material.ARROW, tr(L + "back")), click -> {
                back.run();
                return java.util.concurrent.CompletableFuture.completedFuture(null);
            }));
        }
    }

    /** 四向都从实际出货格重新检查，只有选中那一面时才请求箱桶现场封签。 */
    void directions() {
        page.overview(tr(C + "face"), tr(C + "face.hint"), tr(C + "range.hint"));
        direction(13, "north", 0, -1);
        direction(21, "west", -1, 0);
        direction(23, "east", 1, 0);
        direction(31, "south", 0, 1);
        page.backHome();
    }

    private void direction(int slot, String model, int dx, int dz) {
        var origin = entry.position();
        var position = new FoliaBlockPosition(origin.worldId(), origin.x() + dx, origin.y(), origin.z() + dz);
        var silo = panel.workshop.at(position);
        var label = tr(C + "face." + model);
        if (silo != null && (!silo.type().equals(SILO) || !entry.ownerId().equals(silo.ownerId()))) {
            page.buttons.put(slot, icon("denied", Material.BARRIER, label, reason("no_container")));
            return;
        }
        if (silo != null) {
            page.link(slot, icon(model, Material.ARROW, label, device(silo), page.online(silo)),
                    p -> new RoutingPanel(p).choose(new Request(LOCAL, entry, silo), null));
            return;
        }
        var button = icon(model, Material.ARROW, label, tr(L + "location", "world", page.world,
                "x", position.x(), "y", position.y(), "z", position.z()), tr(C + "face.hint"));
        page.buttons.put(slot, page.act(button, click ->
                panel.containers.preview(entry, position).thenCompose(check -> {
                    if (check.value() == null) {
                        return window.tell(reason(check.reason()).color(RED)
                                .appendNewline().append(tr(L + "help." + check.reason())));
                    }
                    var request = new Request(LOCAL, entry, null, check.value(), Set.of(), null, false);
                    return page.show(click, request.external(), p -> new RoutingPanel(p).choose(request, null));
                })));
    }

    /** 最多八个合规盆全部列出。已由别人接管或明确要求手取的盆不会因转向被默认勾选。 */
    void choose(Request request, @Nullable Set<MachineRef> marked) {
        var candidates = routes.nearby(entry, PLANTER);
        var choices = new HashSet<MachineRef>();
        var eligible = new HashSet<MachineRef>();
        for (var planter : candidates) {
            var binding = routes.binding(planter);
            if (binding.collector() == null && page.available(planter)) {
                eligible.add(planter);
                if (marked == null ? !binding.manual() : marked.contains(planter)) {
                    choices.add(planter);
                }
            }
        }
        var selected = Set.copyOf(choices);
        var title = request.action() == ATTACH ? tr(NET + "join_collector") : tr(C + "sources.select");
        page.overview(title, destinationChange(request, null), tr(C + "sources.summary",
                "available", eligible.size(), "selected", selected.size()), tr(C + "sources.only_product"));
        for (int i = 0; i < candidates.size(); i++) {
            var planter = candidates.get(i);
            var assigned = routes.find(routes.binding(planter).collector());
            var hints = new ArrayList<>(List.of(page.location(planter, page.world), page.sourceStatus(planter)));
            if (assigned != null) {
                hints.add(tr(C + "sources.assigned", "collector", device(assigned)));
                if (!entry.equals(assigned)) {
                    hints.add(tr(C + "sources.other"));
                }
            } else if (eligible.contains(planter)) {
                hints.add(tr(L + (selected.contains(planter) ? "action.selected" : "action.select")).color(AQUA));
            }
            String model = assigned != null ? "assigned" : selected.contains(planter) ? "accept" : "unassigned";
            var choice = button(WorkshopIcons.icon(model, Material.FLOWER_POT, textured), device(planter), hints);
            if (eligible.contains(planter)) {
                page.buttons.put(9 + i, page.act(choice, click -> {
                    var next = new HashSet<>(selected);
                    if (!next.add(planter)) {
                        next.remove(planter);
                    }
                    return page.show(click, request.external(), p -> new RoutingPanel(p).choose(request, next));
                }));
            } else {
                page.buttons.put(9 + i, choice);
            }
        }
        if (candidates.isEmpty()) {
            page.buttons.put(22, icon("unassigned", Material.FLOWER_POT, tr(C + "sources.empty")));
        }
        if (request.action() != SOURCES || !selected.isEmpty()) {
            review(40, icon("view", Material.SPYGLASS, tr(L + "action.review"), tr(L + "preview.keep")),
                    request.choose(selected));
        }
        page.backHome();
    }

    /** 首页与分仓页只汇总指定数。每件产品的实际去向由对应格显示。 */
    List<Component> rules() {
        var hub = routes.hub(entry);
        return List.of(tr(H + "routes.entry", "product", tr(H + "routes.default"),
                        "destination", selected(entry, hub.fallback())),
                tr(H + "routes.assigned", "count", hub.products().size()), tr(H + "routes.keep"),
                tr(H + "routes.inspect").color(AQUA));
    }

    /** 保留原有指定的失效状态，不能把失效指定显示成走默认仓。 */
    private Component routeLine(MachineRef hub, PlanterProduct product) {
        var rules = routes.hub(hub);
        var destination = selected(hub, rules.route(product));
        return tr(H + (rules.products().containsKey(product) ? "routes.direct" : "routes.via_default"),
                "destination", destination);
    }

    /** 默认仓每页均可选，产品按可用槽位翻页，底栏只留给导航。 */
    void products(int index) {
        page.overview(tr(H + "routes"), rules().toArray(Component[]::new));
        int start = page.pageStart(PRODUCTS.size(), index, PRODUCT_SLOTS.size(),
                next -> p -> new RoutingPanel(p).products(next));
        page.link(13, icon("flow", Material.HOPPER, tr(H + "routes.default"),
                        selected(entry, routes.hub(entry).fallback()), tr(H + "routes.fallback")),
                p -> new RoutingPanel(p).warehouses(null, index));
        for (int i = start; i < Math.min(PRODUCTS.size(), start + PRODUCT_SLOTS.size()); i++) {
            var product = PRODUCTS.get(i);
            var item = product.create(panel.items);
            var choice = button(item, item.effectiveName(), List.of(routeLine(entry, product), tr(H + "routes.choose")));
            page.link(PRODUCT_SLOTS.get(i - start), choice, p -> new RoutingPanel(p).warehouses(product, index));
        }
        page.backHome();
    }

    /** 选仓时显示当前去向，返回原来的产品页。 */
    private void warehouses(@Nullable PlanterProduct product, int productPage) {
        var sample = product == null ? null : StackSample.of(product.create(panel.items));
        var current = product == null ? selected(entry, routes.hub(entry).fallback()) : routeLine(entry, product);
        page.overview(sample == null ? tr(H + "routes.default") : name(sample), current, tr(H + "routes.choose"));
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
                review(9 + index, choice, new Request(ROUTE, entry, silo, null, Set.of(), product, false));
            } else {
                page.buttons.put(9 + index, choice);
            }
        }
        var hub = routes.hub(entry);
        if (product == null ? hub.fallback() != null : hub.products().containsKey(product)) {
            review(40, icon("disconnect", Material.SHEARS, tr(L + "action.clear"),
                            product == null ? tr(H + "routes.clear_default")
                                    : tr(H + "routes.after_clear", "destination", selected(entry, hub.fallback()))),
                    new Request(ROUTE, entry, null, null, Set.of(), product, false));
        }
        page.back(p -> new RoutingPanel(p).products(productPage));
    }

    private Component selected(MachineRef hub, @Nullable Selection selection) {
        if (selection == null) {
            return tr(H + "routes.none");
        }
        var silo = routes.selected(hub, selection);
        return silo == null ? tr(H + "routes.missing").color(RED) : device(silo);
    }

    private Component proposed(MachineRef collector, @Nullable PlanterProduct product) {
        var route = routes.collector(collector);
        var hub = routes.find(route.hub());
        if (hub != null) {
            return selected(hub, routes.hub(hub).route(product));
        }
        if (route.container() != null) {
            return external(route.container());
        }
        var silo = routes.find(route.silo());
        return silo == null ? reason(route.silo() == null ? "unassigned" : "no_silo") : device(silo);
    }

    /** 只推演本次指定影响的货品。不同品种原有的单独指定优先于新默认仓。 */
    private Component destinationChange(Request request, @Nullable PlanterProduct product) {
        var target = request.target();
        return switch (request.action()) {
            case LOCAL -> {
                var position = target == null ? Objects.requireNonNull(request.external()).position() : target.position();
                var origin = request.machine().position();
                var face = position.x() < origin.x() ? "west" : position.x() > origin.x() ? "east"
                        : position.z() < origin.z() ? "north" : "south";
                yield tr(L + "preview.face", "face", tr(C + "face." + face), "destination",
                        target == null ? external(Objects.requireNonNull(request.external())) : device(target));
            }
            case ATTACH -> product == null || entry.type().equals(SILO) ? device(Objects.requireNonNull(target))
                    : selected(Objects.requireNonNull(target), routes.hub(target).route(product));
            case BIND -> target == null ? tr(P + "manual") : proposed(target, product);
            case LEAVE -> reason("detached");
            case DISMANTLE -> request.machine().type().equals(HUB) ? reason("detached") : tr(L + "preview.keep");
            case AUTOMATIC -> tr(ALL + (request.enabled() ? "enabled" : "disabled"));
            case SOURCES -> proposed(request.machine(), product);
            case ROUTE -> {
                var choice = target == null ? null : new Selection(target.instanceId(),
                        Objects.requireNonNull(routes.membership(target).ticket()));
                var after = routes.hub(entry).assign(request.product(), choice);
                yield selected(entry, after.route(product == null ? request.product() : product));
            }
        };
    }

    /** 确认重新核对原对象。库存或关联发生变化时撤下原确认按钮，防止翻页、旧窗口和连点改到别处。 */
    private void confirm(Preview original, int index, @Nullable Integer productPage) {
        var request = original.request();
        var current = panel.settings.preview(routes, request);
        page.backHome();
        page.buttons.put(41, page.act(icon("stop", Material.RED_DYE, tr(L + "cancel")), page::returnHome));
        if (!current.equals(original) || original.problem() != null) {
            String problem = !current.equals(original) ? null : original.problem();
            var message = problem == null ? tr(L + "preview.changed") : reason(problem);
            if ("slots_full".equals(problem)) {
                message = tr(NET + "slots_full", "machine", tr("item.teaneko."
                        + request.machine().type().value() + ".name"), "amount", LIMIT, "limit", LIMIT);
            }
            page.overview(message.color(RED), tr(L + "error.changed"));
            return;
        }
        var planters = original.planters();
        var action = action(request);
        var hints = new ArrayList<Component>();
        hints.add(device(request.machine()));
        if (request.target() != null) {
            hints.add(device(request.target()));
        }
        if (request.product() != null) {
            hints.add(request.product().create(panel.items).effectiveName());
        }
        if (request.machine().type().equals(SILO) && (request.action() == LEAVE || request.action() == DISMANTLE)) {
            var hub = routes.network(request.machine());
            if (hub != null) {
                var rules = routes.hub(hub);
                var lost = PRODUCTS.stream().filter(product ->
                        request.machine().equals(routes.selected(hub, rules.route(product)))).toList();
                var summary = tr(H + "routes.affected", "count", lost.size());
                if (productPage != null) {
                    page.overview(summary, device(request.machine()), tr(H + "routes.left_in_pot"));
                    page.list(lost, productPage, PRODUCT_SLOTS.size(),
                            next -> p -> new RoutingPanel(p).confirm(original, index, next), product -> {
                                var item = product.create(panel.items);
                                return button(item, item.effectiveName(), List.of(routeLine(hub, product),
                                        tr(L + "preview.next", "destination", reason("no_silo").color(RED))));
                            });
                    page.back(p -> new RoutingPanel(p).confirm(original, index, null));
                    return;
                }
                if (request.machine().equals(routes.selected(hub, rules.fallback()))) {
                    hints.add(tr(H + "routes.default_lost").color(YELLOW));
                }
                hints.add(summary);
                if (!lost.isEmpty()) {
                    hints.add(tr(H + "routes.check_loss").color(AQUA));
                    page.link(40, icon("flow", Material.HOPPER, tr(H + "routes.loss_details"), summary),
                            p -> new RoutingPanel(p).confirm(original, index, 0));
                }
            }
        } else if (request.action() != DISMANTLE || request.machine().type().equals(HUB)) {
            if (request.action() == ROUTE) {
                hints.add(request.product() == null ? tr(H + "routes.default") : routeLine(entry, request.product()));
            }
            hints.add(tr(L + "preview.next", "destination", destinationChange(request, null)));
        }
        hints.add(tr(L + "preview.affected", "machines", original.affected().size() - planters.size(),
                "planters", planters.size()));
        hints.add(tr(L + "preview.keep"));
        if (request.action() == DISMANTLE) {
            hints.add(tr(L + "preview.allow_remove"));
        }
        page.overview(tr(L + "preview"), hints.toArray(Component[]::new));
        var members = original.affected().keySet().stream().sorted(BY_POSITION).toList();
        page.list(members, index, 27, next -> p -> new RoutingPanel(p).confirm(original, next, null),
                member -> impact(member, original));
        var success = committed(request).color(GREEN);
        page.buttons.put(39, page.act(icon("accept", Material.LIME_DYE,
                tr(L + "confirm", "action", action), tr(L + "preview.keep")), click ->
                panel.settings.confirm(entry, window.player, click.clickId(), original)
                        .thenCompose(receipt -> window.tell(switch (receipt.status()) {
                            case COMMITTED -> success;
                            case REJECTED -> tr(L + "error.changed").color(RED);
                            case UNCERTAIN -> reason("unsettled").color(RED);
                        }))
                        .thenCompose(ignored -> page.returnHome(click))));
    }

    private FoliaMenuButton impact(MachineRef member, Preview preview) {
        var request = preview.request();
        var hints = new ArrayList<>(List.of(page.location(member, page.world), page.online(member)));
        if (member.type().equals(PLANTER)) {
            var offer = panel.workshop.offer(member);
            var product = offer == null ? null : PlanterProduct.identify(panel.items, offer.sample());
            var old = routes.path(panel.workshop, member, product, null);
            if (offer != null) {
                hints.add(productLine(offer));
            }
            hints.add(tr(L + "preview.current", "destination", destination(old)));
            var machine = request.machine();
            if (machine.type().equals(SILO) && (request.action() == LEAVE || request.action() == DISMANTLE)) {
                if (product == null && old.hub() != null) {
                    hints.add(tr(H + "routes.no_offer"));
                } else if (machine.equals(old.silo())) {
                    hints.add(tr(L + "preview.next", "destination", reason("no_silo").color(RED)));
                } else {
                    hints.add(tr(L + "preview.unchanged", "destination", destination(old)));
                }
            } else if (request.action() == DISMANTLE && machine.type().equals(COLLECTOR)) {
                var next = preview.affected().get(member).successor();
                hints.add(next == null ? tr(P + "manual") : tr(L + "preview.takeover", "collector", device(next)));
            } else {
                hints.add(tr(L + "preview.next", "destination", destinationChange(request, product)));
            }
        } else if (member.type().equals(SILO) && page.available(member)) {
            hints.addAll(stockLines(panel.settings.stock(member)));
        }
        return button(panel.items.create(member.type(), 1), device(member), hints);
    }

    private Component action(Request request) {
        return switch (request.action()) {
            case ATTACH -> tr(NET + "join");
            case BIND -> tr(request.target() == null ? P + "unlink" : C + "sources.change");
            case LOCAL, ROUTE -> tr(L + "action.change");
            case LEAVE -> tr(NET + "leave");
            case DISMANTLE -> tr(L + "action.remove");
            case SOURCES -> tr(C + "sources.add");
            case AUTOMATIC -> tr(ALL + (request.enabled() ? "enable" : "disable"));
        };
    }

    /** 在玩家执行域取得本地化物品名，异步回执只消费已构造的不可变消息。 */
    private Component committed(Request request) {
        var target = request.target();
        return switch (request.action()) {
            case ATTACH -> tr(NET + "joined", "hub", device(Objects.requireNonNull(target)));
            case LEAVE -> tr(NET + "disconnected", "machine", device(request.machine()));
            case LOCAL -> tr(C + "local.changed", "destination", destinationChange(request, null));
            case ROUTE -> target == null ? tr(L + "preview.keep") : request.product() == null
                    ? tr(H + "routes.set_default", "destination", device(target))
                    : tr(H + "routes.set_product", "product", request.product().create(panel.items).effectiveName(),
                            "destination", device(target));
            case SOURCES -> tr(C + "sources.added", "amount", request.chosen().size(), "skipped", 0);
            case BIND -> target == null ? tr(C + "sources.released") : tr(C + "sources.assigned",
                    "collector", device(target));
            case DISMANTLE -> tr(L + "preview.removable");
            case AUTOMATIC -> tr(ALL + (request.enabled() ? "enabled" : "disabled"));
        };
    }

    void review(int slot, FoliaMenuButton button, Request request) {
        page.buttons.put(slot, reviewed(button, request));
    }

    /** 固定本次的去向、成员及实存。之后的动态重画只会撤销过期确认，不会悄悄更新授权。 */
    FoliaMenuButton reviewed(FoliaMenuButton button, Request request) {
        return page.act(button, click -> {
            var preview = panel.settings.preview(routes, request);
            return page.show(click, request.external(), next -> new RoutingPanel(next).confirm(preview, 0, null));
        });
    }
}
