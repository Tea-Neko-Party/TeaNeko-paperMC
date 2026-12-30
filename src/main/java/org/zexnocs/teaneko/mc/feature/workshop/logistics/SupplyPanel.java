package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.LocalCollection.Action;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.LocalSupply.Preview;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.LocalSupply.ReservePreview;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.SupplyPermit;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.SupplyRoute;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.IntFunction;

import static net.kyori.adventure.text.format.NamedTextColor.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LocalCollection.Action.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.SILO;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.TRANSPORTER;

/**
 * 机主在实体域选择相邻线路、真实工艺和补料上限。只有转运器能新建线路，
 * 两端可按原许可管理，仓的共用留量只在仓前另行确认。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.11.0
 * @version MC-1.14.0
 */
final class SupplyPanel extends LogisticsDisplay {
    private final LogisticsPage page;
    private final MachineRef entry;
    private final LocalSupply supply;

    SupplyPanel(LogisticsPage page) {
        super(page.panel, page.routes, page.textured);
        this.page = page;
        entry = page.entry;
        supply = panel.service.supply();
    }

    /**
     * 转运器的同窗设置。只有方向页展示四个方向，调量页只显示当前一组控件。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private enum View {
        LINE, SETTINGS, DIRECTION, FILL, RESERVE
    }

    /**
     * 仅在当前窗口保留的线路选择。调量不改变授权，试送收据仅属于原方向和品样。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private record Draft(@Nullable SupplyRoute route, boolean selected, View view, long trialUntil) {
    }

    /**
     * 转运器直接查看唯一线路，其余入口按本端实例反查。暂停和离线仍占用线路。
     *
     * @param index 从零开始的列表页号
     */
    void list(int index) {
        if (entry.type().equals(TRANSPORTER)) {
            line(new Draft(null, false, View.LINE, 0));
            return;
        }
        var permits = routes.supplies(entry);
        page.backHome();
        page.overview(tr(SUPPLY + "title"), device(entry), tr(SUPPLY + "manual"));
        if (permits.isEmpty()) {
            page.buttons.put(22, icon("idle", Material.HOPPER, tr(SUPPLY + "none"), tr(SUPPLY + "setup")));
        }
        page.list(permits, index, 27, next -> p -> new SupplyPanel(p).list(next), permit -> {
            var row = summary(permit, supply.status(permit), true);
            return page.act(row, click -> page.show(click, p -> new SupplyPanel(p).manage(permit, index)));
        });
    }

    /** 真实许可优先于未提交的选择。只有唯一候选时才预显工艺，不能代替玩家选定。 */
    private void line(Draft draft) {
        var permit = routes.supplies(entry).stream().findFirst().orElse(null);
        boolean occupied = routes.occupied(entry);
        var choices = !occupied && (draft.route() == null || draft.view() == View.DIRECTION)
                ? supply.choices(entry) : List.<SupplyRoute>of();
        var route = draft.route();
        if (occupied) {
            route = permit == null ? null : permit.route();
        } else if (route == null && choices.size() == 1) {
            route = choices.getFirst();
        }
        var view = occupied && draft.view() != View.LINE ? View.SETTINGS : draft.view();
        var current = new Draft(route, !occupied && draft.selected(), view, occupied ? 0 : draft.trialUntil());
        boolean home = view == View.LINE;
        var gear = icon("gear", Material.COMPARATOR, tr(SUPPLY + "settings"),
                tr(occupied ? SUPPLY + "inspect" : SUPPLY + "choose"), tr(SUPPLY + "setup"));
        var toggle = new Draft(route, current.selected(), home ? View.SETTINGS : View.LINE, current.trialUntil());
        page.link(44, gear, p -> new SupplyPanel(p).line(toggle));
        if (occupied && !home) {
            var remove = icon("inspect", Material.SPYGLASS, device(entry),
                    tr(SUPPLY + "dismantle", "count", 1).color(YELLOW), tr(L + "preview.remove").color(AQUA));
            new RoutingPanel(page).review(36, remove,
                    new LogisticsSettings.Request(LogisticsSettings.Action.DISMANTLE, entry, null));
        }
        if (!occupied && view == View.DIRECTION) {
            var targets = routes.adjacentProcessors(entry);
            direction(1, "north", 0, -1, targets, choices);
            direction(3, "west", -1, 0, targets, choices);
            direction(5, "east", 1, 0, targets, choices);
            direction(7, "south", 0, 1, targets, choices);
        } else if (!occupied && view == View.SETTINGS) {
            var directions = new Draft(route, current.selected(), View.DIRECTION, current.trialUntil());
            page.link(4, icon("flow", Material.COMPASS, tr(SUPPLY + "choose"), tr(SUPPLY + "setup")),
                    p -> new SupplyPanel(p).line(directions));
        }
        if (route == null) {
            var reason = occupied ? reason("revoked") : tr(SUPPLY + "choose");
            page.buttons.put(11, icon("stock", Material.CHEST, tr(SUPPLY + "back"), reason));
            page.buttons.put(13, icon("idle", Material.HOPPER, reason, tr(SUPPLY + "setup")));
            page.buttons.put(15, icon("flow", Material.FURNACE, tr(SUPPLY + "front"), reason));
            return;
        }
        var status = permit == null ? supply.candidate(routes, route) : supply.status(permit);
        int sent = permit != null ? status.sent() : current.trialUntil() > 0 ? 1 : 0;
        endpoints(route, permit, status, sent);
        if (status.result() != null) {
            var recipe = recipe(route.sample(), status.result(), status.resultAmount());
            if (permit == null && home) {
                var next = new Draft(route, !current.selected(), view, current.trialUntil());
                var sample = button(status.result().item(1), recipe.color(current.selected() ? GREEN : GOLD),
                        List.of(tr(SUPPLY + (current.selected() ? "deselect" : "select_recipe")), tr(SUPPLY + "manual")));
                page.link(13, sample, p -> new SupplyPanel(p).line(next));
            } else {
                page.buttons.put(13, button(status.result().item(1), recipe, List.of(tr(SUPPLY + "manual"))));
            }
        } else {
            page.buttons.put(13, icon("mismatch", Material.BARRIER, problem(status.problem()), tr(SUPPLY + "setup")));
        }
        if (permit != null) {
            if (permit.enabled() || status.canEnable()) {
                option(43, route, permit, permit.enabled() ? PAUSE : RESUME, 0, current);
            } else if (routes.legacySupply(entry)) {
                page.buttons.put(43, icon("paused", Material.YELLOW_DYE, permission(permit),
                        problem(status.problem()), tr(SUPPLY + "legacy_hint")));
            }
            if (!home) {
                option(37, route, permit, REVOKE, 0, current);
            }
        } else if (home && current.selected()) {
            if (status.problem() == null) {
                option(37, route, null, TRY_ONE, 0, current);
            }
            if (status.canEnable()) {
                option(43, route, null, ENABLE, 0, current);
            }
        } else if (view == View.SETTINGS || view == View.RESERVE || view == View.FILL) {
            if (view != View.RESERVE) {
                adjustLine(current, route, true);
            }
            if (view != View.FILL && !SILO.equals(route.source().type())) {
                adjustLine(current, route, false);
            }
        }
        long until = permit == null ? current.trialUntil() : supply.receiptUntil(permit);
        if (home && sent > 0 && until > System.currentTimeMillis()) {
            var receipt = WorkshopIcons.icon("read_receipt", Material.PAPER, textured);
            receipt.setAmount(sent);
            page.buttons.put(31, button(receipt, tr(SUPPLY + "receipt", "amount", sent), List.of()));
            supply.expireReceipt(page.window.player, until);
        }
    }

    /** 空口只画端点，数量超出单堆可显示范围时在悬停显示整仓实数。 */
    private void endpoints(SupplyRoute route, @Nullable SupplyPermit permit, LocalSupply.Status status, int sent) {
        var from = path(route);
        var to = new ArrayList<Component>();
        var sample = route.sample();
        var source = route.source();
        var target = route.target();
        boolean verified = status.result() != null;
        var left = verified && status.sourceCount() > 0
                ? sample.item(status.sourceCount() <= sample.maxStackSize() ? status.sourceCount() : 1)
                : panel.items.create(source.type(), 1);
        // 旧闲料可能与当前线路不同品，不能借拟送样品冒充机内实物。
        var right = verified && status.targetCount() > 0 && !"legacy_input".equals(status.problem())
                ? sample.item(status.targetCount()) : panel.items.create(target.type(), 1);
        if (verified) {
            from.add(tr(SUPPLY + "source_count", "amount", status.sourceCount()));
            from.add(tr(SUPPLY + (SILO.equals(source.type()) ? "shared" : "reserve"), "amount", status.reserve()));
            if (SILO.equals(source.type())) {
                from.add(tr(SUPPLY + "at_silo"));
            }
            to.add(tr(SUPPLY + "target_count", "amount", status.targetCount()));
            to.add(tr(SUPPLY + "fill", "amount", route.fillTo()));
            to.add(tr(SUPPLY + "gap", "amount", Math.max(0, route.fillTo() - status.targetCount())));
        }
        if (sent > 0) {
            to.add(tr(OUTPUT + "sent", "amount", sent));
        }
        if (status.problem() != null) {
            var problem = status.problem();
            var detail = lineProblem(route, permit, status);
            if (problem.equals("reserved") || problem.equals("empty") || !verified && !page.available(source)) {
                from.add(detail);
            } else {
                to.add(detail);
                if (problem.equals("blocked") || problem.equals("sink_full")) {
                    right = WorkshopIcons.icon("read_blocked", Material.BARRIER, textured);
                }
            }
        }
        page.buttons.put(11, button(left, tr(SUPPLY + "source", "machine", device(source)), from));
        page.buttons.put(15, button(right, tr(SUPPLY + "target", "machine", device(target)), to));
    }

    /** 直送留量不超过原出口单堆容量，仓留量只允许在仓前修改。 */
    private void adjustLine(Draft draft, SupplyRoute route, boolean fill) {
        int center = fill ? 22 : 20;
        int amount = fill ? route.fillTo() : route.reserve();
        var mode = fill ? View.FILL : View.RESERVE;
        var current = WorkshopIcons.icon(fill ? "quota" : "reserve", Material.PAPER, textured);
        if (amount > 0) {
            current.setAmount(amount);
        }
        var title = tr(SUPPLY + (fill ? "fill" : "reserve"), "amount", amount);
        var next = new Draft(route, draft.selected(), draft.view() == mode ? View.SETTINGS : mode, draft.trialUntil());
        page.link(center, button(current, title, List.of(tr(SUPPLY + "limit_hint"))),
                p -> new SupplyPanel(p).line(next));
        if (draft.view() != mode) {
            return;
        }
        for (int step : List.of(-1, 1)) {
            int value = amount + step;
            if (value < (fill ? 1 : 0) || value > (fill ? 8 : route.sample().maxStackSize())) {
                continue;
            }
            var changed = new SupplyRoute(route.source(), entry, route.target(), route.sample(), route.recipe(),
                    fill ? value : route.fillTo(), fill ? route.reserve() : value);
            var adjusted = new Draft(changed, draft.selected(), mode, draft.trialUntil());
            var delta = tr(SUPPLY + (fill ? "adjust_fill" : "adjust"), "delta", step < 0 ? "-1" : "+1");
            var action = icon(step < 0 ? "button_minus_1" : "button_plus_1",
                    step < 0 ? Material.RED_DYE : Material.LIME_DYE, delta, title);
            page.link(center + step, action, p -> new SupplyPanel(p).line(adjusted));
        }
    }

    /** 仅按同主快照解释摆法，异主实物与空位的反馈相同。最终候选只认后端实际工艺。 */
    private void direction(int slot, String facing, int dx, int dz, List<MachineRef> targets,
                           List<SupplyRoute> choices) {
        var origin = entry.position();
        var target = targets.stream().filter(ref -> ref.position().x() == origin.x() + dx
                && ref.position().z() == origin.z() + dz).findFirst().orElse(null);
        var source = target == null ? null : routes.behind(entry, target);
        var title = tr(C + "face." + facing);
        var choice = choices.stream().filter(route -> route.target().equals(target)).findFirst().orElse(null);
        if (choice != null) {
            page.link(slot, icon(facing, Material.ARROW, title, tr(SUPPLY + "source", "machine", device(choice.source())),
                    tr(SUPPLY + "target", "machine", device(choice.target())), name(choice.sample())),
                    p -> new SupplyPanel(p).line(new Draft(choice, false, View.LINE, 0)));
            return;
        }
        Component problem;
        if (target == null) {
            problem = tr(SUPPLY + "front");
        } else if (source == null) {
            problem = tr(SUPPLY + "back");
        } else if (!page.available(target) || !page.available(source)) {
            problem = page.online(!page.available(target) ? target : source);
        } else if (!source.type().equals(SILO) && routes.occupied(source)
                || routes.supplies(target).stream().anyMatch(line -> line.route().target().equals(target))) {
            problem = tr(SUPPLY + "assigned");
        } else if (source.type().equals(SILO) && panel.settings.stock(source).sample() == null) {
            problem = tr(SUPPLY + "untyped");
        } else if (!source.type().equals(SILO) && panel.workshop.offer(source) == null) {
            problem = tr(OUTPUT + "outlet_empty").color(WHITE);
        } else {
            problem = tr(SUPPLY + "incompatible");
        }
        page.buttons.put(slot, icon("denied", Material.BARRIER, title, problem.colorIfAbsent(RED)));
    }


    /** 三端都列出实际进出位置，箭头按转运器与受料机的相对坐标解释。 */
    private ArrayList<Component> path(SupplyRoute route) {
        var center = route.transporter().position();
        var target = route.target().position();
        String facing = target.x() < center.x() ? "west" : target.x() > center.x() ? "east"
                : target.z() < center.z() ? "north" : "south";
        var lines = new ArrayList<Component>();
        lines.add(tr(C + "face." + facing));
        appendStations(lines, route);
        return lines;
    }

    /** 概览和执行键都保留三端的设备名及完整坐标。 */
    private void appendStations(List<Component> lines, SupplyRoute route) {
        lines.add(tr(SUPPLY + "source", "machine", device(route.source())));
        lines.add(tr(SUPPLY + "via", "machine", device(route.transporter())));
        lines.add(tr(SUPPLY + "target", "machine", device(route.target())));
    }

    /**
     * 同一报价的工艺与实数。工艺图和执行键按各自的阅读顺序使用，不按行号裁剪说明。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private record Quantities(Component recipe, Component stock, Component reserve, Component fill) {
        List<Component> details() {
            return List.of(recipe, stock, reserve, fill);
        }
    }

    /** 工艺格和确认说明都按加工一件主料的产量显示，试送件数和补到数量另计。 */
    private Component recipe(StackSample input, StackSample output, int amount) {
        return tr("processing.teaneko.recipe", "input", name(input), "output", name(output), "amount", amount);
    }

    /** 无法核对工艺时不解码旧样品，也不把未知库存写成零。 */
    private @Nullable Quantities quantities(SupplyRoute route, LocalSupply.Status status) {
        var result = status.result();
        return result == null ? null : new Quantities(
                recipe(route.sample(), result, status.resultAmount()),
                tr(SUPPLY + "stock", "source", status.sourceCount(), "target", status.targetCount()),
                tr(SUPPLY + (SILO.equals(route.source().type()) ? "shared" : "reserve"), "amount", status.reserve()),
                tr(SUPPLY + "fill", "amount", route.fillTo()));
    }

    /** 未授权的候选只说明眼前的空仓或空口，不推算获准后的首件缺口。 */
    private Component lineProblem(SupplyRoute route, @Nullable SupplyPermit permit, LocalSupply.Status status) {
        if (permit != null) {
            var wait = supplyWait(permit, status, false);
            if (wait != null) {
                return wait;
            }
        } else if (status.result() != null && "empty".equals(status.problem())) {
            if (!SILO.equals(route.source().type())) {
                return tr(OUTPUT + "outlet_empty");
            }
            if (status.reserve() == 0) {
                return tr(SUPPLY + "silo_empty");
            }
        }
        return problem(status.problem());
    }

    /** 补料的空货和占用不借用收集器的盆产用语。 */
    private Component problem(@Nullable String code) {
        if (code == null) {
            return tr(SUPPLY + "invalid").color(RED);
        }
        return switch (code) {
            case "empty", "assigned", "untyped" -> tr(SUPPLY + code).color(RED);
            default -> reason(code).color(RED);
        };
    }

    /** 原号、启停状态和两端实例构成这一次管理对象，不能按方向替换成后来建立的线。 */
    private void manage(SupplyPermit permit, int index) {
        page.back(p -> new SupplyPanel(p).list(index));
        if (!routes.supplies(entry).contains(permit)) {
            page.overview(reason("revoked").color(RED));
            return;
        }
        var status = supply.status(permit);
        page.buttons.put(4, summary(permit, status, false));
        if (permit.enabled() || status.canEnable()) {
            option(20, permit.route(), permit, permit.enabled() ? PAUSE : RESUME, index, null);
        }
        option(24, permit.route(), permit, REVOKE, index, null);
    }

    /** 失效许可只显示占位和原路线，实送记录不能由两端数量或设置回执推算。 */
    private FoliaMenuButton summary(SupplyPermit permit, LocalSupply.Status status, boolean selectable) {
        var route = permit.route();
        var lines = path(route);
        int afterTarget = lines.size();
        var amounts = quantities(route, status);
        if (amounts != null) {
            lines.addAll(amounts.details());
        }
        lines.add(permission(permit));
        lines.add(status.sent() > 0 ? tr(OUTPUT + "sent", "amount", status.sent()) : tr(OUTPUT + "no_record"));
        if (status.problem() != null) {
            lines.add(status.clearance() > 0 ? afterTarget : lines.size(), lineProblem(route, permit, status));
        }
        if (selectable) {
            lines.add(tr(SUPPLY + "inspect").color(AQUA));
        }
        if (status.result() == null) {
            var title = "mismatch".equals(status.problem()) ? tr(SUPPLY + "invalid").color(RED) : tr(SUPPLY + "title");
            return button(ItemStack.of(Material.BARRIER), title, lines);
        }
        var item = route.sample().item(1);
        return button(item, item.effectiveName().hoverEvent(null), lines);
    }

    /** v1 即使原来处于启用状态，也须明确告知本次属于重新授权。 */
    private Component permission(SupplyPermit permit) {
        if (routes.legacySupply(permit.route().transporter())) {
            return tr(SUPPLY + "legacy").color(YELLOW);
        }
        return tr(SUPPLY + (permit.enabled() ? "active" : "paused")).color(permit.enabled() ? GREEN : YELLOW);
    }

    /** 点击动作才固定报价与操作号。失效的许可不能在新页面被同方向的新许可替换。 */
    private void option(int slot, SupplyRoute route, @Nullable SupplyPermit permit, Action action, int index,
                        @Nullable Draft draft) {
        boolean legacy = routes.legacySupply(route.transporter());
        var title = switch (action) {
            case TRY_ONE -> tr(OUTPUT + "try");
            case ENABLE -> tr(SUPPLY + "enable");
            case PAUSE -> tr(SUPPLY + "pause");
            case RESUME -> tr(SUPPLY + (legacy ? "reauthorize" : "resume"));
            case REVOKE -> tr(OUTPUT + "revoke");
        };
        var hints = new ArrayList<Component>();
        if (permit != null) {
            hints.add(permission(permit));
        }
        switch (action) {
            case TRY_ONE -> hints.add(tr(SUPPLY + "try_cost"));
            case ENABLE, RESUME -> {
                hints.add(tr(SUPPLY + "enable_hint"));
                hints.add(tr(SUPPLY + "limit_hint"));
                hints.add(tr(SUPPLY + (legacy ? "legacy_hint" : "manual")));
            }
            case PAUSE, REVOKE -> {
                hints.add(tr(OUTPUT + (action == PAUSE ? "pause_hint" : "revoke_hint")));
                hints.add(tr(SUPPLY + "stop_hint"));
                hints.add(tr(SUPPLY + "return_hint"));
            }
        }
        var details = hints.toArray(Component[]::new);
        var button = switch (action) {
            case TRY_ONE -> icon("button_trial", Material.HOPPER, title, details);
            case ENABLE, RESUME -> icon("repeat", Material.LIME_DYE, title, details);
            case PAUSE -> icon("paused", Material.YELLOW_DYE, title, details);
            case REVOKE -> icon("button_unlock", Material.SHEARS, title, details);
        };
        page.buttons.put(slot, page.left(button, click -> {
            var expected = supply.preview(entry, route, action);
            Consumer<LogisticsPage> draw = p -> new SupplyPanel(p).confirm(expected, permit, title, hints, index, draft);
            String consequence = switch (action) {
                case TRY_ONE -> "try";
                case ENABLE, RESUME -> "enable";
                case PAUSE -> "pause";
                case REVOKE -> "revoke";
            };
            return page.confirm(click, tr(SUPPLY + "confirm." + consequence), draw);
        }));
    }

    /** 增权与实送须保持三端前像，减权只要求本端仍在线且原号可核。 */
    private void confirm(Preview expected, @Nullable SupplyPermit permit, Component title,
                         List<Component> hints, int index, @Nullable Draft draft) {
        Consumer<LogisticsPage> cancel = p -> {
            var previous = new SupplyPanel(p);
            if (draft != null) {
                previous.line(draft);
            } else if (permit != null && p.routes.supplies(entry).contains(permit)) {
                previous.manage(permit, index);
            } else {
                previous.list(index);
            }
        };
        var stop = icon("button_cancel", Material.RED_DYE, tr(L + "cancel"));
        page.buttons.put(draft == null ? 48 : 39, page.left(stop, click -> page.show(click, cancel)));
        if (permit != null && (!permit.id().equals(expected.permit()) || !routes.supplies(entry).contains(permit))) {
            page.overview(reason("revoked").color(RED));
            return;
        }
        var route = expected.route();
        boolean reduction = expected.action() == PAUSE || expected.action() == REVOKE;
        if (expected.problem() != null || expected.result() == null && !reduction) {
            page.overview(problem(expected.problem()), path(route).toArray(Component[]::new));
            return;
        }
        boolean changed = !expected.stamps().equals(LocalSupply.stamps(panel.workshop, route));
        if (reduction ? panel.workshop.loadEpoch(entry) != expected.stamps().get(entry).epoch()
                : changed || permit == null && !routes.free(route) || permit != null && !routes.unique(permit)) {
            page.overview(tr(L + "preview.changed").color(RED));
            return;
        }
        var lines = path(route);
        int afterTarget = lines.size();
        // 减权时只刷新原许可的现场读数，远端已卸载或失效也能按原号暂停、解除。
        var status = reduction && permit != null ? supply.status(permit)
                : new LocalSupply.Status(0, expected.sourceCount(), expected.targetCount(), expected.reserve(),
                        0, expected.result(), expected.resultAmount(), null);
        var amounts = quantities(route, status);
        if (amounts != null) {
            lines.addAll(amounts.details());
        }
        if (status.problem() != null) {
            lines.add(status.clearance() > 0 ? afterTarget : lines.size(), lineProblem(route, permit, status));
        }
        // 试送和授权先列后果；普通恢复、暂停和解除仍沿用工艺图的完整说明。
        var execution = new ArrayList<Component>();
        if (expected.action() == TRY_ONE && amounts != null) {
            var after = tr(SUPPLY + "after", "source", expected.sourceCount() - expected.amount(),
                    "target", expected.targetCount() + expected.amount());
            lines.add(after);
            execution.addAll(List.of(tr(SUPPLY + "try_cost"), amounts.stock(), after, amounts.recipe(),
                    amounts.reserve(), amounts.fill()));
        } else if (!reduction && amounts != null) {
            var only = tr(SUPPLY + "enable_only");
            lines.add(only);
            if (expected.action() == ENABLE
                    || expected.action() == RESUME && routes.legacySupply(route.transporter())) {
                execution.addAll(List.of(only, tr(SUPPLY + "enable_hint"), tr(SUPPLY + "manual"),
                        amounts.fill(), tr(SUPPLY + "limit_hint"), amounts.stock(),
                        amounts.reserve(), amounts.recipe()));
            }
        }
        lines.addAll(hints);
        if (execution.isEmpty()) {
            execution = lines;
        } else {
            appendStations(execution, route);
        }
        if (draft != null) {
            endpoints(route, permit, status, status.sent());
        }
        var item = status.result() == null ? ItemStack.of(Material.BARRIER) : status.result().item(1);
        page.buttons.put(draft == null ? 4 : 13, button(item, title, lines));
        var accept = icon("accept", Material.LIME_DYE, tr(L + "confirm", "action", title),
                execution.toArray(Component[]::new));
        page.buttons.put(draft == null ? 50 : 41, page.left(accept, click -> submit(click, expected, index)));
    }

    /** 试送成交后保留选定样品与本次回执，另开持续时重新取号。其他结果均只重查原端点。 */
    private CompletionStage<Void> submit(FoliaMenuClick click, Preview expected, int index) {
        var transfer = supply.confirm(expected, page.window.player);
        var trialUntil = new AtomicLong();
        if (expected.action() == TRY_ONE) {
            transfer = transfer.thenApply(result -> {
                trialUntil.set(System.currentTimeMillis() + 2000);
                return result;
            });
        }
        return page.lineResult(click, expected.opId(), transfer, amount -> switch (expected.action()) {
            case TRY_ONE -> tr(SUPPLY + "tried", "amount", amount, "source", expected.sourceCount() - amount,
                    "target", expected.targetCount() + amount);
            case ENABLE -> tr(SUPPLY + "enabled");
            case PAUSE -> tr(SUPPLY + "stopped");
            case RESUME -> tr(SUPPLY + "resumed");
            case REVOKE -> tr(OUTPUT + "revoked");
        }, (p, committed) -> {
            var next = new SupplyPanel(p);
            if (committed && expected.action() == TRY_ONE) {
                next.line(new Draft(expected.route(), true, View.LINE, trialUntil.get()));
            } else {
                next.list(index);
            }
        });
    }

    /** 共用留量按仓的原品种、修订及加载代次调整；确认前不占货，换仓后不能套用原数字。 */
    void reserve(ReservePreview initial, int limit, int amount) {
        page.backHome();
        if (initial.problem() != null) {
            page.overview(problem(initial.problem()));
            return;
        }
        if (!initial.silo().equals(entry) || initial.current() != routes.reserve(entry)
                || initial.stamp().revision() != panel.workshop.revision(entry)
                || initial.stamp().epoch() != panel.workshop.loadEpoch(entry)) {
            page.overview(tr(SUPPLY + "reserve_changed").color(RED));
            return;
        }
        var change = tr(SUPPLY + "change", "before", initial.current(), "after", amount);
        page.overview(tr(SUPPLY + "edit"), device(entry), change, tr(SUPPLY + "reserve_hint"));
        adjustments(amount, limit, value -> p -> new SupplyPanel(p).reserve(initial, limit, value));
        if (amount != initial.current()) {
            var preview = icon("inspect", Material.SPYGLASS, tr(L + "preview"), change);
            page.buttons.put(39, page.act(preview, click -> {
                var expected = supply.previewReserve(entry, amount);
                return page.show(click, p -> new SupplyPanel(p).confirmReserve(initial, expected));
            }));
        }
    }

    /** 留量设置沿用原仓自己的事务，不能从中枢选择仓后代改。 */
    private void confirmReserve(ReservePreview original, ReservePreview expected) {
        page.buttons.put(48, page.left(icon("button_cancel", Material.RED_DYE, tr(L + "cancel")), page::returnHome));
        if (!original.stamp().equals(expected.stamp()) || original.current() != expected.current()
                || expected.stamp().revision() != panel.workshop.revision(entry)
                || expected.stamp().epoch() != panel.workshop.loadEpoch(entry)) {
            page.overview(tr(SUPPLY + "reserve_changed").color(RED));
            return;
        }
        if (expected.problem() != null) {
            page.overview(problem(expected.problem()));
            return;
        }
        var change = tr(SUPPLY + "change", "before", expected.current(), "after", expected.amount());
        page.overview(tr(SUPPLY + "save"), device(entry), change, tr(SUPPLY + "reserve_hint"));
        var save = icon("button_save", Material.LIME_DYE, tr(SUPPLY + "save"), device(entry), change,
                tr(SUPPLY + "reserve_hint"));
        page.buttons.put(50, page.left(save, click ->
                page.lineResult(click, expected.opId(), supply.confirmReserve(expected, page.window.player),
                    ignored -> tr(SUPPLY + "saved", "amount", expected.amount()),
                    (p, committed) -> new SupplyPanel(p).list(0))));
    }

    /** 仓留量以整仓容量为上限，临近边界时显示本次实际增减量。 */
    private void adjustments(int current, int limit, IntFunction<Consumer<LogisticsPage>> choose) {
        page.buttons.put(31, icon("reserve", Material.CHEST, tr(SUPPLY + "shared", "amount", current)));
        if (current > 0) {
            page.link(20, icon("button_reset", Material.RED_DYE, tr(SUPPLY + "clear")), choose.apply(0));
        }
        for (int step : List.of(1, 8, 64, 512)) {
            int offset = step == 1 ? 1 : step == 8 ? 2 : 3;
            int center = step == 512 ? 22 : 31;
            if (current > 0) {
                int amount = Math.min(step, current);
                var icon = amount == 1 || amount == 8 || amount == 64 ? "button_minus_" + amount : "minus";
                page.link(center - offset, icon(icon, Material.RED_DYE, tr(SUPPLY + "adjust", "delta", -amount)),
                        choose.apply(current - amount));
            }
            if (current < limit) {
                int amount = Math.min(step, limit - current);
                var icon = amount == 1 || amount == 8 || amount == 64 ? "button_plus_" + amount : "plus";
                page.link(center + offset, icon(icon, Material.LIME_DYE, tr(SUPPLY + "adjust", "delta", "+" + amount)),
                        choose.apply(current + amount));
            }
        }
    }
}
