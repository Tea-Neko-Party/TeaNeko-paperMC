package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.LocalCollection.Action;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.LocalCollection.Preview;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Permit;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Route;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LocalCollection.Action.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.COLLECTOR;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.SILO;

/**
 * 本地成品线路的三端管理页。只有收集器可以提出试送和新授权，原机与仓前只管理已有许可。
 * 原品样可以留到试送后的下一次选择，提交始终使用本人刚核对过的那一张预览。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
final class OutputPanel extends LogisticsDisplay {
    private final LogisticsPage page;

    OutputPanel(LogisticsPage page) {
        super(page.panel, page.routes, page.textured);
        this.page = page;
    }

    /**
     * 先列含暂停和卸载的已有许可，再列当前有货且尚未授权的出口。只还原本页图标。
     *
     * @param index 从零开始的页号
     */
    void list(int index) {
        var entry = page.entry;
        var permits = routes.collections(entry);
        boolean controller = entry.type().equals(COLLECTOR);
        if (controller) {
            controller(index, false, null, null, false, 0);
            return;
        }
        var hints = new ArrayList<Component>();
        hints.add(tr(OUTPUT + "manual"));
        page.overview(tr(OUTPUT + "title"), hints.toArray(Component[]::new));
        int size = permits.size();
        if (size == 0) {
            page.buttons.put(22, icon("idle", Material.HOPPER, tr(OUTPUT + "none"),
                    tr(OUTPUT + "setup")));
        }
        int start = page.pageStart(size, index, 27, null, next -> p -> new OutputPanel(p).list(next));
        for (int i = start; i < Math.min(start + 27, size); i++) {
            var permit = permits.get(i);
            var route = permit.route();
            var lines = description(route, permit);
            lines.add(tr(OUTPUT + "inspect").color(AQUA));
            var item = outputSample(route);
            var row = item == null ? button(ItemStack.of(Material.BARRIER), reason("mismatch").color(RED), lines)
                    : button(item, item.effectiveName().hoverEvent(null), lines);
            page.link(9 + i - start, row, p -> new OutputPanel(p).detail(permit, index));
        }
        var manage = tr(SUPPLY + "manage", "count", routes.supplies(entry).size());
        page.link(40, icon("button_flow", Material.HOPPER, tr(SUPPLY + "title"), manage, tr(SUPPLY + "manual")),
                p -> new SupplyPanel(p).list(0));
        if (entry.type().equals(SILO)) {
            var stock = panel.settings.stock(entry);
            if (stock.sample() == null) {
                page.buttons.put(42, icon("untyped", Material.BARRIER, tr(SUPPLY + "edit"), tr(SUPPLY + "untyped")));
            } else {
                var supply = panel.service.supply();
                var reserve = routes.reserve(entry);
                var button = icon("reserve", Material.CHEST, tr(SUPPLY + "edit"),
                        tr(SUPPLY + "shared", "amount", reserve), tr(SUPPLY + "reserve_hint"));
                page.buttons.put(42, page.act(button, click -> {
                    var initial = supply.previewReserve(entry, reserve);
                    return page.show(click, p -> new SupplyPanel(p).reserve(initial, stock.limit(), reserve));
                }));
            }
        }
        var back = page.window.back;
        if (back == null) {
            page.backHome();
        } else {
            page.buttons.put(45, page.act(FoliaMenuButton.named(Material.ARROW, tr(L + "back")), click -> {
                back.run();
                return completedFuture(null);
            }));
        }
    }

    /** 五行机身保留当前出口的完整凭据。重绘时不能按排序位置换成另一台机器或另一张授权。 */
    private void controller(int index, boolean assigned, @Nullable Route selected, @Nullable Permit previous,
                            boolean settings, int received) {
        new MachinePanel(page).collector(4);
        var permits = routes.collections(page.entry);
        var choices = assigned ? List.<Route>of() : panel.service.collection().choices(page.entry);
        var filter = icon("filter", Material.HOPPER, tr(OUTPUT + (assigned ? "all" : "filter")));
        page.buttons.put(17, page.act(filter, click -> page.live(click,
                p -> new OutputPanel(p).controller(0, !assigned, null, null, false, 0))));
        int count = permits.size() + choices.size();
        int start = Math.clamp(index, 0, Math.max(0, (count - 1) / 8)) * 8;
        if (start > 0) {
            page.buttons.put(38, page.act(icon("button_back", Material.ARROW, tr(L + "previous")), click ->
                    page.live(click, p -> new OutputPanel(p).controller(start / 8 - 1, assigned, null, null, false, 0))));
        }
        if (start + 8 < count) {
            page.buttons.put(42, page.act(icon("view", Material.ARROW, tr(L + "next")), click ->
                    page.live(click, p -> new OutputPanel(p).controller(start / 8 + 1, assigned, null, null, false, 0))));
        }
        for (int i = start; i < Math.min(start + 8, count); i++) {
            var permit = i < permits.size() ? permits.get(i) : null;
            var route = permit == null ? choices.get(i - permits.size()) : permit.route();
            var item = outputSample(route);
            var hints = description(route, permit);
            hints.add(location(route.source(), page.world));
            hints.add(tr(OUTPUT + (permit == null ? "choose" : "inspect")).color(AQUA));
            var choice = item == null ? button(ItemStack.of(Material.BARRIER), reason("mismatch").color(RED), hints)
                    : button(item, item.effectiveName().hoverEvent(null), hints);
            page.buttons.put(9 + i - start, page.act(choice, click -> page.live(click, p ->
                    new OutputPanel(p).controller(index, assigned, route, permit, false, 0))));
        }
        if (selected == null) {
            if (count == 0 && !page.buttons.containsKey(31)) {
                page.buttons.put(31, icon("read_blocked", Material.HOPPER, tr(OUTPUT + (assigned ? "none" : "empty")),
                        tr(OUTPUT + "setup")));
            }
            return;
        }
        if (previous != null && !permits.contains(previous) || previous == null && !routes.connected(selected)) {
            page.buttons.put(31, icon("read_blocked", Material.BARRIER, reason("revoked")));
            return;
        }
        var item = outputSample(selected);
        var info = description(selected, previous);
        page.buttons.put(20, button(item == null ? ItemStack.of(Material.BARRIER) : item,
                device(selected.source()), info));
        if (previous != null) {
            var status = panel.service.collection().status(previous);
            if (status.problem() != null) {
                page.buttons.put(31, icon("read_blocked", Material.BARRIER, problemLine(status.problem())));
            } else if (status.sent() > 0) {
                page.buttons.put(31, icon("read_receipt", Material.PAPER, tr(OUTPUT + "sent", "amount", status.sent())));
            }
            page.buttons.put(44, page.act(icon("gear", Material.COMPARATOR, tr(L + "settings")), click ->
                    page.live(click, p -> new OutputPanel(p).controller(index, assigned, selected, previous, !settings, 0))));
            if (settings) {
                option(37, selected, previous, REVOKE, index);
            }
            if (previous.enabled() || item != null) {
                option(43, selected, previous, previous.enabled() ? PAUSE : RESUME, index);
            }
        } else if (item != null) {
            if (received > 0) {
                page.buttons.put(31, icon("read_receipt", Material.PAPER, tr(OUTPUT + "received", "amount", received)));
            } else {
                option(37, selected, null, TRY_ONE, index);
            }
            option(43, selected, null, ENABLE, index);
        }
    }

    /** 最近实送只展示该许可的已知记录，空口提示使用加工机文案，不能误报盆产。 */
    private ArrayList<Component> description(Route route, @Nullable Permit permit) {
        var lines = new ArrayList<Component>();
        lines.add(tr(OUTPUT + "source", "machine", device(route.source())));
        lines.add(tr(OUTPUT + "via", "collector", device(route.collector())));
        lines.add(tr(OUTPUT + "target", "silo", device(route.silo())));
        if (permit != null) {
            var status = panel.service.collection().status(permit);
            lines.add(permit.enabled() ? tr(OUTPUT + "active").color(GREEN) : tr(OUTPUT + "paused").color(YELLOW));
            lines.add(status.sent() > 0 ? tr(OUTPUT + "sent", "amount", status.sent()) : tr(OUTPUT + "no_record"));
            if (status.problem() != null) {
                lines.add(problemLine(status.problem()));
                if ("untyped".equals(status.problem())) {
                    lines.add(tr(L + "help.untyped"));
                }
            }
        }
        return lines;
    }

    private Component problemLine(String problem) {
        return ("empty".equals(problem) ? tr("processing.teaneko.output.empty") : reason(problem)).color(RED);
    }

    /** 只对本帧选中的许可提供管理，撤销再授权的同品同向线路也必须重新选择。 */
    private void detail(Permit permit, int index) {
        var route = permit.route();
        page.back(p -> new OutputPanel(p).list(index));
        if (!routes.collections(page.entry).contains(permit)) {
            page.overview(reason("revoked").color(RED));
            return;
        }
        var item = outputSample(route);
        var lines = description(route, permit);
        page.buttons.put(4, item == null ? button(ItemStack.of(Material.BARRIER), reason("mismatch").color(RED), lines)
                : button(item, tr(OUTPUT + "product", "product", item.effectiveName().hoverEvent(null)), lines));
        if (permit.enabled() || item != null) {
            option(20, route, permit, permit.enabled() ? PAUSE : RESUME, index);
        }
        option(24, route, permit, REVOKE, index);
    }

    /** 选择动作时只报价一次。确认页重绘不能把旧许可或旧试送替换成新报价。 */
    private void option(int slot, Route route, @Nullable Permit permit, Action action, int index) {
        String key = OUTPUT + switch (action) {
            case TRY_ONE -> "try";
            case ENABLE -> "enable";
            case PAUSE -> "pause";
            case RESUME -> "resume";
            case REVOKE -> "revoke";
        };
        var button = switch (action) {
            case TRY_ONE -> icon("button_trial_store", Material.HOPPER, tr(key), tr(OUTPUT + "try_silo"), tr(OUTPUT + "forward"));
            case ENABLE, RESUME -> icon("repeat", Material.LIME_DYE, tr(key), tr(OUTPUT + "enable_hint"), tr(OUTPUT + "forward"));
            case PAUSE -> icon("paused", Material.YELLOW_DYE, tr(key), tr(key + "_hint"));
            case REVOKE -> icon("button_unlock", Material.SHEARS, tr(key), tr(key + "_hint"));
        };
        page.buttons.put(slot, page.left(button, click -> {
            var expected = panel.service.collection().preview(page.entry, route, action);
            var title = tr(OUTPUT + "confirm_" + switch (action) {
                case TRY_ONE -> "try";
                case ENABLE, RESUME -> "enable";
                case PAUSE -> "pause";
                case REVOKE -> "revoke";
            });
            return page.confirm(click, title, p -> new OutputPanel(p).confirm(expected, permit, key, index));
        }));
    }

    /** 增权与实送固定全部前像。减权只复核原许可与现场入口，远端卸载或余量变化仍可停收。 */
    private void confirm(Preview expected, @Nullable Permit permit, String key, int index) {
        boolean controller = page.entry.type().equals(COLLECTOR);
        Consumer<LogisticsPage> cancel = p -> {
            var panel = new OutputPanel(p);
            if (controller) {
                panel.controller(index, false, expected.route(), permit, expected.action() == REVOKE, 0);
            } else {
                panel.list(index);
            }
        };
        page.buttons.put(controller ? 39 : 48, page.left(icon("button_cancel", Material.RED_DYE, tr(L + "cancel")),
                click -> controller ? page.live(click, cancel) : page.show(click, cancel)));
        if (permit != null && (!permit.id().equals(expected.permit())
                || !routes.collections(page.entry).contains(permit))) {
            page.overview(reason("revoked").color(RED));
            return;
        }
        var route = expected.route();
        var item = outputSample(route);
        var product = item == null ? reason("mismatch").color(RED)
                : tr(OUTPUT + "product", "product", item.effectiveName().hoverEvent(null));
        if (expected.problem() != null) {
            if ("untyped".equals(expected.problem())) {
                page.overview(problemLine(expected.problem()), product, tr(L + "help.untyped"));
            } else {
                page.overview(problemLine(expected.problem()), product);
            }
            return;
        }
        boolean reduction = expected.action() == PAUSE || expected.action() == REVOKE;
        if (item == null && !reduction) {
            page.overview(product);
            return;
        }
        if (reduction ? panel.workshop.loadEpoch(page.entry) != expected.stamps().get(page.entry).epoch()
                : !expected.stamps().equals(DeliveryRound.stamps(panel.workshop, route))) {
            page.overview(tr(L + "preview.changed").color(RED));
            return;
        }
        var lines = description(route, permit);
        lines.add(product);
        if (!reduction) {
            lines.add(tr(OUTPUT + "stock", "source", expected.sourceCount(), "target", expected.targetCount()));
        }
        if (expected.action() == TRY_ONE) {
            lines.add(tr(OUTPUT + "after", "source", expected.sourceCount() - expected.amount(),
                    "target", expected.targetCount() + expected.amount()));
        } else {
            lines.add(tr(OUTPUT + "saved"));
        }
        lines.add(tr(key + "_hint").color(YELLOW));
        if (!reduction) {
            lines.add(tr(OUTPUT + "forward").color(YELLOW));
        }
        page.buttons.put(4, button(item == null ? ItemStack.of(Material.BARRIER) : item, tr(key), lines));
        var accept = icon("accept", Material.LIME_DYE, tr(L + "confirm", "action", tr(key)),
                lines.toArray(Component[]::new));
        page.buttons.put(controller ? 41 : 50, page.left(accept, click -> submit(click, expected, index)));
    }

    /**
     * 只有一次实送的已提交回执才允许沿用原样品继续选择。设置回执不计件，未决只回原号。
     *
     * @param click 原会话的确认点击
     * @param expected 本页的唯一预览
     * @param index 返回线路列表时保留的页号
     * @return 原连接收到反馈且原会话更新的完成阶段
     */
    private CompletionStage<Void> submit(FoliaMenuClick click, Preview expected, int index) {
        var transfer = panel.service.collection().confirm(expected, page.window.player);
        return page.lineResult(click, expected.opId(), transfer, amount -> switch (expected.action()) {
            case TRY_ONE -> tr(OUTPUT + "tried", "amount", amount);
            case ENABLE -> tr(OUTPUT + "enabled");
            case PAUSE -> tr(OUTPUT + "stopped");
            case RESUME -> tr(OUTPUT + "resumed");
            case REVOKE -> tr(OUTPUT + "revoked");
        }, (p, committed) -> {
            var next = new OutputPanel(p);
            if (committed && expected.action() == TRY_ONE) {
                next.controller(index, false, expected.route(), null, false, expected.amount());
            } else {
                next.list(index);
            }
        });
    }
}
