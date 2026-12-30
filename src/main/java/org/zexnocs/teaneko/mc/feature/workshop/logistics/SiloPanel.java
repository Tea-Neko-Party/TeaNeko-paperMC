package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryPacking;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsPage.Deposit;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Reserve;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.SiloAccess.Access;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.SiloAccess.Slot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.SILO;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsDisplay.H;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsDisplay.L;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsDisplay.S;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsDisplay.SUPPLY;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsPage.REMOTE_STORE;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsPage.STORE;

/**
 * 单品仓的实体域页面。仓前和中枢选择的实仓共用存取动作，跨页只保留实仓、凭证和已选槽位的快照。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
final class SiloPanel {
    private final LogisticsPage page;

    SiloPanel(LogisticsPage page) {
        this.page = page;
    }

    /**
     * 仅在本次窗口的玩家实体域修改筛选条件。排序保留手动重排时的整张仓票，不按变动后的库存重新定位。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private static final class Warehouses {
        private @Nullable Access selected;
        private @Nullable StackSample sample;
        private List<Access> order = List.of();
        private String condition = "all";
        private boolean filtering;

        /** 离线和待核不当作空仓，未定品仓可接收首次存入。 */
        boolean matches(HubStock.@Nullable Row row) {
            if (sample != null && (row == null || row.stock().sample() == null
                    || !sample.similar(row.stock().sample()))) {
                return false;
            }
            return switch (condition) {
                case "stocked" -> row != null && row.stock().amount() > 0;
                case "room" -> row != null && (row.stock().sample() == null || row.stock().amount() < row.stock().limit());
                case "problem" -> row == null;
                default -> true;
            };
        }
    }

    /** 只有选定实仓的常规页才接收玩家背包选择。 */
    private CompletionStage<Void> select(Warehouses view, FoliaMenuClick click) {
        if (view.filtering || view.selected == null) {
            return page.show(click, next -> new SiloPanel(next).stocks(view));
        }
        return page.stock(click, view.selected, next -> new SiloPanel(next).stocks(view));
    }

    /** 中枢主屏从未选仓、原仓序开始，不预先绑定任一实仓的投料权。 */
    void stocks() {
        stocks(new Warehouses());
    }

    /** 筛选只隐藏未命中的格。库存变动、退网或换票均不会让相邻仓继承原选择。 */
    private void stocks(Warehouses view) {
        page.home = next -> new SiloPanel(next).stocks(view);
        page.window.selectedSilo = null;
        if (page.panel.workshop.pending(page.entry)) {
            view.selected = null;
            page.overview(page.reason("unsettled"), page.tr(L + "help.unsettled"));
            return;
        }
        var stocks = HubStock.capture(page.entry, page.routes, page.panel.workshop, page.panel.storage);
        var available = new HashMap<Access, HubStock.Row>();
        for (var row : stocks.available()) {
            available.put(row.access(), row);
        }
        var order = new ArrayList<>(stocks.members());
        if (!view.order.isEmpty()) {
            order.sort(Comparator.comparingInt(access -> {
                int slot = view.order.indexOf(access);
                return slot < 0 ? Integer.MAX_VALUE : slot;
            }));
        }
        var chosen = available.get(view.selected);
        if (chosen == null || !view.matches(chosen)) {
            view.selected = null;
            chosen = null;
        }
        var selected = chosen == null ? null : selection(chosen.access(), chosen.revision());
        Reserve reserve = null;
        if (chosen != null && chosen.stock().sample() != null && selected == null && !view.filtering) {
            for (var group : stocks.groups()) {
                if (group.rows().contains(chosen)) {
                    reserve = summary(group, chosen, available);
                    break;
                }
            }
            if (reserve == null) {
                view.selected = null;
                chosen = null;
            }
        }
        page.window.selectedSilo = view.selected;
        int count = 0;
        for (int i = 0; i < order.size(); i++) {
            var access = order.get(i);
            var row = available.get(access);
            if (!view.matches(row) || selected != null && !access.equals(view.selected)) {
                continue;
            }
            count++;
            var silo = access.silo();
            var location = page.location(silo, page.world);
            if (row == null) {
                var status = page.available(silo) ? page.reason("revoked").color(RED) : page.online(silo);
                page.buttons.put(9 + i, page.button(page.panel.items.create(SILO, 1), page.device(silo),
                        List.of(location, status)));
                continue;
            }
            var stock = row.stock();
            var sample = stock.sample();
            var item = sample == null || stock.amount() == 0 ? page.panel.items.create(SILO, 1)
                    : sample.item(stock.amount() > sample.maxStackSize() ? 1 : stock.amount());
            boolean focused = access.equals(view.selected);
            item.editMeta(meta -> meta.setEnchantmentGlintOverride(focused));
            var title = focused ? page.tr(H + "stock.selected", "location", location) : location;
            var button = page.button(item, title, page.stockLines(stock));
            page.buttons.put(9 + i, selected != null ? button : page.left(button, click -> {
                view.selected = focused ? null : access;
                return select(view, click);
            }));
        }
        if (selected != null) {
            preview(selected);
            return;
        }
        filters(view, stocks, chosen, count);
        if (view.filtering) {
            return;
        }
        new CollectionPanel(page).stop();
        if (page.canBrowseRecipes) {
            page.link(40, FoliaMenuButton.named(Material.KNOWLEDGE_BOOK, page.tr(H + "pattern.open").color(GOLD),
                    List.of(page.tr(H + "pattern.hint").color(AQUA))), next -> new PatternPanel(next).home(0));
        }
        page.link(42, page.icon("gear", Material.COMPARATOR, page.tr(L + "settings"),
                page.tr(H + "routes")), next -> new MachinePanel(next).hubSettings());
        if (chosen != null) {
            transfers(chosen.access(), chosen.stock(), reserve);
        }
    }

    /**
     * 目录早于库存采集，须按库存原修订另读共留。读期失效的仓本帧同时从实仓格和汇总中撤下。
     *
     * @param group 已按完整品样合组的实仓
     * @param chosen 玩家选中的实仓
     * @param available 本帧仍可操作的实仓
     * @return 取货提示复用的本仓共留，选中仓失效时不显示合计
     */
    private @Nullable Reserve summary(HubStock.Group group, HubStock.Row chosen, Map<Access, HubStock.Row> available) {
        var workshop = page.panel.workshop;
        Reserve selected = null;
        int amount = 0;
        int room = 0;
        int excess = 0;
        var sources = new ArrayList<Component>();
        for (var row : group.rows()) {
            var silo = row.access().silo();
            var reserve = workshop.read(silo, Reserve.KEY, Reserve.class, Reserve.EMPTY);
            if (!page.panel.storage.allowed(row.access()) || row.revision() != workshop.revision(silo)
                    || row.epoch() != workshop.loadEpoch(silo)) {
                available.remove(row.access());
                continue;
            }
            if (row.equals(chosen)) {
                selected = reserve;
            }
            var stock = row.stock();
            int free = stock.limit() - stock.amount();
            amount += stock.amount();
            room += free;
            excess += Math.max(0, stock.amount() - reserve.amount());
            sources.add(page.tr(H + "stock.group_source", "location", page.location(silo, page.world),
                    "amount", stock.amount(), "room", free));
        }
        if (selected == null) {
            return null;
        }
        var hints = new ArrayList<Component>();
        hints.add(page.tr(H + "stock.group_balance", "amount", amount, "excess", excess));
        hints.add(page.tr(H + "stock.group_room", "room", room));
        hints.addAll(sources);
        hints.add(page.tr(H + "stock.group_readonly").color(AQUA));
        var sum = WorkshopIcons.icon("sum", Material.PAPER, page.textured);
        if (amount > 1 && amount <= sum.getMaxStackSize()) {
            sum.setAmount(amount);
        }
        page.buttons.put(31, page.button(sum, page.name(group.sample()), hints));
        return selected;
    }

    /** 条件切换与同品可以叠加。只有手点重排时才对全部原仓重新拍下顺序。 */
    private void filters(Warehouses view, HubStock stocks, HubStock.@Nullable Row chosen, int count) {
        boolean active = view.sample != null || !view.condition.equals("all");
        var current = page.tr(H + "stock.filter." + view.condition, "count", count);
        var filter = view.sample == null
                ? page.icon("filter", Material.HOPPER, page.tr(H + "stock.filter"), current)
                : page.icon("filter", Material.HOPPER, page.tr(H + "stock.filter"), page.name(view.sample),
                        page.tr(H + "stock.filter.same", "count", count), current);
        if (active) {
            filter = filter.withIcon(item -> {
                item.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
                return item;
            });
        }
        page.buttons.put(38, page.left(filter, click -> {
            if (view.filtering) {
                view.condition = switch (view.condition) {
                    case "all" -> "stocked";
                    case "stocked" -> "room";
                    case "room" -> "problem";
                    default -> "all";
                };
            }
            view.filtering = true;
            return select(view, click);
        }));
        if (!view.filtering) {
            return;
        }
        if (active) {
            var clear = page.icon("button_cancel", Material.RED_DYE, page.tr(H + "stock.filter.clear"));
            page.buttons.put(40, page.left(clear, click -> {
                view.condition = "all";
                view.sample = null;
                return select(view, click);
            }));
        } else if (chosen != null && chosen.stock().sample() != null) {
            var sample = chosen.stock().sample();
            int matches = (int) stocks.available().stream().filter(row -> row.stock().sample() != null
                    && sample.similar(row.stock().sample())).count();
            var same = page.icon("button_same", Material.ITEM_FRAME, page.tr(H + "stock.filter.same", "count", matches),
                    page.name(sample));
            page.buttons.put(40, page.left(same, click -> {
                view.sample = sample;
                return select(view, click);
            }));
        }
        var sort = view.order.isEmpty() ? page.icon("button_sort_count", Material.CHEST, page.tr(H + "stock.sort_count"))
                : page.icon("button_sort_silo", Material.BARREL, page.tr(H + "stock.sort_silo"));
        page.buttons.put(42, page.left(sort, click -> {
            if (view.order.isEmpty()) {
                var amounts = new HashMap<Access, Integer>();
                for (var row : stocks.available()) {
                    amounts.put(row.access(), row.stock().amount());
                }
                view.order = stocks.members().stream()
                        .sorted(Comparator.comparingInt(access -> -amounts.getOrDefault(access, -1))).toList();
            } else {
                view.order = List.of();
            }
            return select(view, click);
        }));
        var back = page.icon("button_back", Material.ARROW, page.tr(L + "back"));
        page.buttons.put(49, page.left(back, click -> {
            view.filtering = false;
            return select(view, click);
        }));
    }

    /** 仓前保留锁样，存取与读数分开。只有本地操作能调整全仓留量或更换品种。 */
    void draw(Access access) {
        long revision = page.panel.workshop.revision(access.silo());
        var stock = visible(access);
        if (stock == null) {
            return;
        }
        var sample = stock.sample();
        var state = sample == null ? "untyped" : stock.amount() == 0 ? "typed_empty"
                : stock.amount() == stock.limit() ? "full" : "stocked";
        var hints = new ArrayList<>(page.stockLines(stock));
        hints.addFirst(page.location(access.silo(), page.world));
        if (state.equals("full")) {
            hints.add(page.tr(S + "full_hint"));
        }
        if (sample == null) {
            page.buttons.put(4, page.icon("untyped", Material.BARREL, page.tr(S + "state.untyped"),
                    page.tr(S + "kind.first")));
        } else {
            page.buttons.put(4, FoliaMenuButton.described(sample.item(1), page.tr(S + "sample"),
                    page.tr(S + "sample_hint")));
        }
        int level = sample == null ? 0 : Math.ceilDiv(4 * stock.amount(), stock.limit());
        page.buttons.put(13, page.icon("gauge_" + level, Material.BARREL, page.tr(S + "state." + state),
                hints.toArray(Component[]::new)));
        var selected = selection(access, revision);
        if (selected != null) {
            preview(selected);
            return;
        }
        transfers(access, stock, null);
        if (sample == null) {
            page.buttons.put(22, page.icon("untyped", Material.BARRIER, page.tr(SUPPLY + "edit"),
                    page.tr(SUPPLY + "untyped")));
        } else {
            int reserve = page.routes.reserve(page.entry);
            var button = page.icon("reserve", Material.CHEST, page.tr(SUPPLY + "edit"),
                    page.tr(SUPPLY + "shared", "amount", reserve), page.tr(SUPPLY + "reserve_hint"));
            page.buttons.put(22, page.left(button, click -> {
                var initial = page.panel.service.supply().previewReserve(page.entry, reserve);
                return page.show(click, next -> new SupplyPanel(next).reserve(initial, stock.limit(), reserve));
            }));
        }
        page.link(28, page.output(page.entry), next -> new OutputPanel(next).list(0));
        page.link(34, page.icon("gear", Material.COMPARATOR, page.tr(L + "settings")),
                next -> new MachinePanel(next).siloSettings());
    }

    /** 重绘遇到换票或修订变化时撤走目标动作，让同窗投料层一并清除原报价。 */
    private @Nullable Deposit selection(Access access, long revision) {
        var selected = page.deposit;
        if (selected == null || !selected.access().equals(access) || selected.revision() != revision
                || revision != page.panel.workshop.revision(access.silo())
                || !access.current(page.panel.workshop, selected.slot())) {
            return null;
        }
        return selected;
    }

    /** 仓前与中枢只从所选仓提货。中枢提示共留对自动补料的影响，手取仍以一组为上限。 */
    private void transfers(Access access, SiloStock stock, @Nullable Reserve reserve) {
        boolean local = page.entry.equals(access.silo());
        var sample = stock.sample();
        boolean full = sample != null && stock.amount() == stock.limit();
        var hints = new ArrayList<Component>();
        hints.add(page.tr(S + (full ? "deposit.full" : "deposit.hint")));
        if (local && sample != null && stock.amount() == 0) {
            boolean collects = page.routes.occupied(page.entry);
            hints.add(collects || page.routes.supplyBound(page.entry)
                    ? page.reason(collects ? "collection_bound" : "supply_bound") : page.tr(S + "kind.choose"));
        }
        page.buttons.put(local ? STORE : REMOTE_STORE, page.icon("inlet_storage", Material.HOPPER,
                page.tr(S + "deposit"), hints.toArray(Component[]::new)));
        int slot = local ? 15 : 33;
        var lines = new ArrayList<Component>();
        if (sample != null && stock.amount() > 0) {
            lines.add(page.tr(S + "stock", "product", page.name(sample), "amount", stock.amount(),
                    "limit", stock.limit()));
        }
        if (reserve != null) {
            lines.add(page.tr(H + "stock.selected_balance", "reserve", reserve.amount(),
                    "excess", Math.max(0, stock.amount() - reserve.amount())));
        }
        if (sample == null || stock.amount() == 0) {
            lines.add(page.tr(S + "withdraw.empty"));
            page.buttons.put(slot, page.icon("withdraw", Material.CHEST, page.tr(S + "withdraw"),
                    lines.toArray(Component[]::new)));
            return;
        }
        int amount = Math.min(stock.amount(), sample.maxStackSize());
        lines.add(page.tr(S + "withdraw.hint"));
        if (reserve != null) {
            lines.add(page.tr(H + "stock.selected_take").color(AQUA));
        }
        var take = page.button(sample.item(amount), page.tr(S + "withdraw"), lines);
        page.buttons.put(slot, page.act(take, click -> {
            boolean one = click.click() == ClickType.RIGHT;
            var transfer = page.panel.storage.withdraw(access, click.player(), click.clickId(), sample, one);
            return receipt(click, access, sample, one ? 1 : amount, null, false, transfer);
        }));
    }

    /** 改品只送往独立复核，普通存入预览展示可收量、原格余量及已有补料线的后果。 */
    private void preview(Deposit selected) {
        var source = selected.slot();
        var stack = source.sample().item(selected.amount());
        boolean local = page.entry.equals(selected.access().silo());
        var hints = new ArrayList<Component>();
        if (selected.change()) {
            hints.add(page.tr(S + "change.preview").color(GOLD));
            hints.add(page.tr(S + "change.one"));
        } else {
            hints.add(page.tr(S + "deposit.confirm", "amount", selected.amount()).color(GOLD));
            var silo = selected.access().silo();
            if (page.routes.supplies(silo).stream().anyMatch(NetworkRoutes.SupplyPermit::enabled)) {
                hints.add(page.tr(S + "deposit.supply").color(YELLOW));
                hints.add(page.tr(SUPPLY + "shared", "amount", page.routes.reserve(silo)));
            }
        }
        hints.add(page.tr(S + "deposit.remaining", "amount", source.count() - selected.amount()));
        var button = FoliaMenuButton.described(stack, hints.toArray(Component[]::new));
        page.buttons.put(local ? STORE : REMOTE_STORE, page.left(button, click -> selected.change()
                ? page.inventory(click, (next, viewer) -> new SiloPanel(next).confirm(selected, viewer))
                : deposit(click, selected)));
        var cancel = page.icon("button_cancel", Material.RED_DYE, page.tr(S + "deposit.cancel"));
        page.buttons.put(local ? 31 : 49, page.left(cancel, click -> completedFuture(null)));
    }

    /**
     * 本地仓前及改品复核只接受原入口，待核记录不能显示成空仓。
     *
     * @return 可显示的库存，无法核实时改画原因并返回空值
     */
    private @Nullable SiloStock visible(Access access) {
        var workshop = page.panel.workshop;
        if (!page.entry.equals(access.entry()) || !page.entry.equals(access.silo())) {
            page.overview(page.tr(L + "error.denied").color(RED));
        } else if (workshop.pending(page.entry)) {
            page.overview(page.tr(S + "load_pending"), page.reason("unsettled"), page.tr(L + "help.unsettled"));
        } else if (!workshop.online(access.silo())) {
            page.overview(page.reason("unloaded"), page.tr(L + "help.unloaded"));
        } else if (!page.panel.storage.allowed(access)) {
            page.overview(page.tr(L + "error.changed").color(RED));
        } else {
            return page.panel.settings.stock(access.silo());
        }
        return null;
    }

    /** 改品确认页已离开投料订阅，绘制和最终点击都要复核原槽和操作方式。 */
    private static @Nullable String changeProblem(Player viewer, Slot slot) {
        var mode = viewer.getGameMode();
        if (mode != GameMode.SURVIVAL && mode != GameMode.ADVENTURE) {
            return L + "error.denied";
        }
        var actual = viewer.getInventory().getItem(slot.index());
        if (!viewer.getItemOnCursor().isEmpty() || actual == null || actual.getAmount() != slot.count()
                || actual.getMaxStackSize() != slot.sample().maxStackSize()
                || !actual.isSimilar(slot.sample().item(1))) {
            return L + "error.inventory_changed";
        }
        return null;
    }

    /** 改品另看一页新旧样品，失去原修订、空仓或整叠身份后撤下确认。 */
    private void confirm(Deposit selected, Player viewer) {
        var access = selected.access();
        var slot = selected.slot();
        page.buttons.put(30, page.left(page.icon("button_cancel", Material.RED_DYE, page.tr(L + "cancel")),
                page::returnHome));
        var stock = visible(access);
        if (stock == null) {
            return;
        }
        var current = stock.sample();
        boolean collects = page.routes.occupied(access.silo());
        if (collects || page.routes.supplyBound(access.silo())) {
            page.overview(page.reason(collects ? "collection_bound" : "supply_bound").color(RED));
            return;
        }
        if (current == null || stock.room(slot.sample(), true) == 0
                || page.panel.workshop.revision(access.silo()) != selected.revision()
                || !access.current(page.panel.workshop, slot)) {
            page.overview(page.tr(L + "error.changed"), page.tr(S + "kind.refill"));
            return;
        }
        var problem = changeProblem(viewer, slot);
        if (problem != null) {
            page.overview(page.tr(problem));
            return;
        }
        var change = page.tr(S + "kind.change");
        var prompt = page.tr(S + "kind.confirm", "current", page.name(current), "next", page.name(slot.sample()));
        page.overview(change, page.device(access.silo()), prompt);
        page.buttons.put(20, new FoliaMenuButton(current.item(1)));
        page.buttons.put(24, new FoliaMenuButton(slot.sample().item(1)));
        var accept = page.icon("accept", Material.LIME_DYE, page.tr(L + "confirm", "action", change), prompt);
        page.buttons.put(32, accept.withPlayerStage((click, owner) -> {
            if (!page.window.player.equals(click.player()) || !page.panel.workshop.authorized(owner, page.entry)) {
                owner.closeInventory();
                return completedFuture(null);
            }
            if (click.click() != ClickType.LEFT) {
                return completedFuture(null);
            }
            var failure = changeProblem(owner, slot);
            if (failure != null) {
                owner.sendMessage(page.tr(failure).color(RED));
                return page.returnHome(click);
            }
            return deposit(click, selected);
        }));
    }

    /** 背包按键决定请求量，上栏左键只确认这次预览，使用本次点击的操作号。 */
    private CompletionStage<Void> deposit(FoliaMenuClick click, Deposit selected) {
        var access = selected.access();
        var slot = selected.slot();
        if (!page.panel.storage.allowed(access) || page.panel.workshop.pending(page.entry)
                || page.panel.workshop.revision(access.silo()) != selected.revision()
                || !access.current(page.panel.workshop, selected.slot())) {
            return page.window.tell(page.tr(L + "error.changed").color(RED));
        }
        var transfer = page.panel.storage.deposit(access, click.player(), click.clickId(), slot, selected.one(),
                selected.change(), selected.revision());
        return receipt(click, access, slot.sample(), selected.one() ? 1 : slot.count(), slot, selected.change(), transfer);
    }

    /**
     * 最终回执按实际转移数发送给原连接，随后回到同一座仓。不以已被自动汇收补满的仓数推算玩家所得。
     *
     * @param requested 根据本次点击和所见库存请求的件数
     * @param source 存入的来源槽，取出时为空
     * @param transfer 工坊最终交付阶段
     * @return 原连接回执和菜单刷新阶段
     */
    private CompletionStage<Void> receipt(FoliaMenuClick click, Access access, StackSample sample, int requested,
                                          @Nullable Slot source, boolean change, CompletionStage<Transfer> transfer) {
        var feedback = transfer.thenCompose(result -> page.panel.execution.runForPlayer(click.player(), viewer -> {
            if (result.status() == Transfer.Status.UNCERTAIN) {
                viewer.sendMessage(page.reason("unsettled").color(RED));
                viewer.sendMessage(page.tr(L + "help.unsettled"));
                return;
            }
            if (result.status() == Transfer.Status.REJECTED) {
                viewer.sendMessage(rejection(viewer, access, source, sample).color(RED));
                return;
            }
            var product = page.name(sample);
            int moved = result.amount();
            Component message;
            if (change) {
                message = page.tr(S + "kind.changed", "product", product);
            } else if (source == null) {
                boolean limited = moved < requested && backpackFull(viewer, sample);
                message = page.tr(S + (limited ? "withdraw.partial" : "withdraw.done"),
                        "product", product, "amount", moved);
            } else if (moved < requested) {
                message = page.tr(S + "deposit.partial", "product", product, "amount", moved,
                        "remaining", requested - moved);
            } else {
                message = page.tr(S + "deposit.done", "product", product, "amount", moved);
            }
            viewer.sendMessage(message.color(GREEN));
        }));
        return change ? feedback.thenCompose(ignored -> page.returnHome(click)) : feedback;
    }

    /** 仅根据当前能核实的状态提示满仓、满背包或选物失效，其他拒绝不推测原因。 */
    private Component rejection(Player viewer, Access access, @Nullable Slot source, StackSample sample) {
        if (!page.panel.workshop.authorized(viewer, page.entry)) {
            return page.tr(L + "error.denied");
        }
        if (!page.panel.storage.allowed(access)) {
            return page.tr(L + "error.changed");
        }
        var inventory = viewer.getInventory();
        if (source != null) {
            var actual = inventory.getItem(source.index());
            if (actual == null || actual.getAmount() != source.count() || !actual.isSimilar(sample.item(1))) {
                return page.tr(L + "error.inventory_changed");
            }
            var stock = page.panel.settings.stock(access.silo());
            if (stock.amount() > 0 && stock.amount() == stock.limit()) {
                return page.tr(S + "deposit.full");
            }
        } else if (backpackFull(viewer, sample)) {
            return page.tr(S + "withdraw.full");
        }
        return page.tr(L + "error.failed");
    }

    /** 取出数较少也可能源于库存变化，仅在背包确实放不下时提示空间不足。 */
    private static boolean backpackFull(Player viewer, StackSample sample) {
        var inventory = viewer.getInventory();
        return FoliaInventoryPacking.fitBatches(inventory.getStorageContents().clone(), sample.item(1),
                inventory.getMaxStackSize(), 1, 1) == 0;
    }
}
