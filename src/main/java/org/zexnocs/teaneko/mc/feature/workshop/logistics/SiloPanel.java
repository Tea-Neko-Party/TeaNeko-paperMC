package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryPacking;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.SiloAccess.Access;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.SiloAccess.Slot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;

import static net.kyori.adventure.text.format.NamedTextColor.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsDisplay.H;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsDisplay.L;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsDisplay.S;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsSettings.Action.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.*;

/**
 * 单品仓的实体域页面。仓前和中枢选择的实仓共用存取动作，跨页只保留实仓、凭证和已选槽位的快照。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class SiloPanel {
    private final LogisticsPage page;

    SiloPanel(LogisticsPage page) {
        this.page = page;
    }

    /** 只从在线且核账完毕的实仓取数，待收产品不计入库存。 */
    private Map<MachineRef, SiloStock> onlineStocks(List<MachineRef> silos) {
        var stocks = new HashMap<MachineRef, SiloStock>();
        for (var silo : silos) {
            if (page.available(silo)) {
                stocks.put(silo, page.panel.settings.stock(silo));
            }
        }
        return stocks;
    }

    Component stockSummary() {
        var stocks = onlineStocks(page.routes.members(page.entry, SILO));
        int total = stocks.values().stream().mapToInt(SiloStock::amount).sum();
        return total == 0 ? page.tr(H + "stock.empty") : page.tr(H + "routes.total", "amount", total);
    }

    /** 同一格只显示该仓实存和全网可与该样品合堆的总量，未定品仓只显示操作说明。 */
    void stocks(int index) {
        var silos = page.routes.members(page.entry, SILO);
        var stocks = onlineStocks(silos);
        // 只在本次绘制时还原品样，比较同品合计时不反复反序列化各仓的库存。
        var samples = new HashMap<MachineRef, ItemStack>();
        stocks.forEach((ref, stock) -> {
            if (stock.sample() != null) {
                samples.put(ref, stock.sample().item(1));
            }
        });
        int total = stocks.values().stream().mapToInt(SiloStock::amount).sum();
        page.overview(page.tr(H + "stock.choose"), page.tr(H + "routes.total", "amount", total),
                page.tr(H + "stock.inspect"));
        if (silos.isEmpty()) {
            page.buttons.put(22, page.icon("no_silo", Material.BARREL, page.tr(H + "stock.none")));
        }
        page.list(silos, index, 36, next -> p -> new SiloPanel(p).stocks(next), silo -> {
            var info = new ArrayList<>(List.of(page.location(silo, page.world), page.online(silo)));
            var stock = stocks.get(silo);
            if (stock == null) {
                return page.button(page.panel.items.create(SILO, 1), page.device(silo), info);
            }
            info.addAll(page.stockLines(stock));
            var sample = samples.get(silo);
            if (sample != null) {
                int same = samples.entrySet().stream()
                        .filter(other -> sample.getMaxStackSize() == other.getValue().getMaxStackSize()
                                && sample.isSimilar(other.getValue()))
                        .mapToInt(other -> stocks.get(other.getKey()).amount()).sum();
                info.add(page.tr(H + "stock.same_kind", "amount", same));
            }
            var access = new SiloAccess.Access(page.entry, silo, page.routes.membership(silo));
            return page.act(page.button(page.panel.items.create(SILO, 1), page.device(silo), info),
                    click -> page.show(click, p -> new SiloPanel(p).draw(access)));
        });
        page.backHome();
    }

    /**
     * 每次重绘都从选定的实仓读取库存。满仓、未定品和取空留品保留不同的图标及文字。
     *
     * @param access 本机或从中枢选择时取得的仓和接入凭证
     */
    void draw(Access access) {
        boolean local = page.entry.equals(access.silo());
        if (!local) {
            page.back(next -> new SiloPanel(next).stocks(0));
        }
        long revision = page.panel.workshop.revision(access.silo());
        var stock = visible(access);
        if (stock == null) {
            return;
        }
        var sample = stock.sample();
        boolean full = sample != null && stock.amount() == stock.limit();
        String state = sample == null ? "untyped" : stock.amount() == 0 ? "typed_empty" : full ? "full" : "stocked";
        String model = switch (state) {
            case "full" -> "sink_full";
            case "stocked" -> "stock";
            default -> state;
        };
        var hints = new ArrayList<>(page.stockLines(stock));
        hints.addFirst(page.location(access.silo(), page.world));
        if (full) {
            hints.add(page.tr(S + "full_hint"));
        }
        page.buttons.put(4, page.icon(model, Material.BARREL, page.tr(S + "state." + state),
                hints.toArray(Component[]::new)));

        var deposit = page.icon("deposit", Material.HOPPER, page.tr(S + "deposit"),
                page.tr(S + (full ? "deposit.full" : "deposit.hint")));
        page.buttons.put(20, full ? deposit : page.act(deposit, click -> page.inventory(click,
                (next, player) -> new SiloPanel(next).choose(access, player, null))));
        if (stock.amount() > 0 && sample != null) {
            var take = page.button(sample.item(1), page.tr(S + "withdraw"), List.of(
                    page.tr(S + "stock", "product", page.name(sample),
                            "amount", stock.amount(), "limit", stock.limit()),
                    page.tr(S + "withdraw.hint")));
            page.buttons.put(22, page.act(take, click -> {
                boolean one = click.click() == ClickType.RIGHT;
                int requested = one ? 1 : Math.min(stock.amount(), sample.maxStackSize());
                var transfer = page.panel.storage.withdraw(access, click.player(), click.clickId(), sample, one);
                return receipt(click, access, sample, requested, null, false, transfer);
            }));
        } else {
            page.buttons.put(22, page.icon("withdraw", Material.CHEST, page.tr(S + "withdraw"),
                    page.tr(S + "withdraw.empty")));
        }
        if (local) {
            if (sample != null && stock.amount() == 0) {
                var change = page.icon("change_kind", Material.NAME_TAG, page.tr(S + "kind.change"),
                        page.tr(S + "kind.choose"), page.tr(S + "change.one"));
                page.buttons.put(24, page.act(change, click -> page.inventory(click,
                        (next, player) -> new SiloPanel(next).choose(access, player, revision))));
            }
        }
    }

    /**
     * 失效的远程选择不能退回同坐标的新仓，待核记录也不能显示成空仓。
     *
     * @return 可显示的库存，无法核实时改画原因并返回空值
     */
    private @Nullable SiloStock visible(Access access) {
        var workshop = page.panel.workshop;
        if (!page.entry.equals(access.entry()) || !page.entry.ownerId().equals(access.silo().ownerId())) {
            page.overview(page.tr(L + "error.denied").color(RED));
        } else if (workshop.pending(page.entry) || workshop.pending(access.silo())) {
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

    /**
     * 储物槽按原序映射到 9～44，空位不压缩。只有改品需要沿用进入选物页时的仓修订。
     *
     * @param player 当前实体域借用的玩家
     * @param changeRevision 本次改品看到的原仓修订，普通存入时为空
     */
    private void choose(Access access, Player player, @Nullable Long changeRevision) {
        if (access.silo().equals(page.entry)) {
            page.backHome();
        } else {
            page.back(next -> new SiloPanel(next).draw(access));
        }
        var stock = visible(access);
        if (stock == null) {
            return;
        }
        boolean change = changeRevision != null;
        if (change && (stock.sample() == null || stock.amount() != 0
                || page.panel.workshop.revision(access.silo()) != changeRevision)) {
            page.overview(page.tr(L + "error.changed"), page.tr(S + "kind.refill"));
            return;
        }
        if (!change && stock.sample() != null && stock.amount() == stock.limit()) {
            page.overview(page.tr(S + "deposit.full"), page.device(access.silo()));
            return;
        }
        var storage = player.getInventory().getStorageContents();
        int eligible = 0;
        for (int index = 0; index < storage.length; index++) {
            var stack = storage[index];
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            var sample = StackSample.of(stack);
            if (stock.room(sample, change) == 0) {
                if (!change || sample.maxStackSize() < 2) {
                    var reason = page.tr(S + (sample.maxStackSize() < 2 ? "kind.unstackable" : "kind.incompatible"));
                    page.buttons.put(index + 9, FoliaMenuButton.described(stack, reason.color(RED)));
                }
                continue;
            }
            var slot = new Slot(index, sample, stack.getAmount());
            var button = FoliaMenuButton.described(stack, page.tr(S + "deposit.stack", "amount", slot.count()),
                    page.tr(S + (change ? "change.one" : "deposit.hint")).color(AQUA));
            page.buttons.put(index + 9, page.act(button, click -> changeRevision == null
                    ? deposit(click, access, slot, null)
                    : page.inventory(click, (next, viewer) ->
                            new SiloPanel(next).confirm(access, viewer, slot, changeRevision))));
            eligible++;
        }
        page.overview(page.tr(S + (change ? "kind.choose" : "deposit.choose")), page.device(access.silo()),
                page.tr(S + (eligible == 0 ? "deposit.empty" : change ? "change.one" : "deposit.hint")));
    }

    /**
     * 确认页只显示原品与新样品。重绘后原槽必须仍是同一叠，提交层还会再次复核。
     *
     * @param slot 玩家看到的储物槽及整叠数量
     * @param revision 开始改品时看到的原仓修订
     */
    private void confirm(Access access, Player viewer, Slot slot, long revision) {
        var back = FoliaMenuButton.named(Material.ARROW, page.tr(L + "back").color(AQUA));
        page.buttons.put(45, page.act(back, click -> page.inventory(click,
                (next, owner) -> new SiloPanel(next).choose(access, owner, revision))));
        page.buttons.put(41, page.act(page.icon("stop", Material.RED_DYE, page.tr(L + "cancel")),
                page::returnHome));
        var stock = visible(access);
        if (stock == null) {
            return;
        }
        var current = stock.sample();
        if (current == null || stock.room(slot.sample(), true) == 0
                || page.panel.workshop.revision(access.silo()) != revision) {
            page.overview(page.tr(L + "error.changed"), page.tr(S + "kind.refill"));
            return;
        }
        var selected = viewer.getInventory().getItem(slot.index());
        if (selected == null || selected.getAmount() != slot.count() || !selected.isSimilar(slot.sample().item(1))) {
            page.overview(page.tr(L + "error.inventory_changed"));
            return;
        }
        var change = page.tr(S + "kind.change");
        var prompt = page.tr(S + "kind.confirm", "current", page.name(current), "next", page.name(slot.sample()));
        page.overview(change, page.device(access.silo()), prompt);
        page.buttons.put(20, new FoliaMenuButton(current.item(1)));
        page.buttons.put(24, new FoliaMenuButton(slot.sample().item(1)));
        var accept = page.icon("accept", Material.LIME_DYE, page.tr(L + "confirm", "action", change), prompt);
        page.buttons.put(39, page.act(accept, click -> deposit(click, access, slot, revision)));
    }

    /**
     * 改品固定实交一件，普通存入的右键也只请求一件。
     *
     * @param revision 改品需要核对的原仓修订，普通存入时为空
     * @return 延续至回执发送和实仓重绘的阶段
     */
    private CompletionStage<Void> deposit(FoliaMenuClick click, Access access, Slot slot, @Nullable Long revision) {
        boolean change = revision != null;
        boolean one = change || click.click() == ClickType.RIGHT;
        var transfer = page.panel.storage.deposit(access, click.player(), click.clickId(), slot, one, change,
                change ? revision : 0);
        return receipt(click, access, slot.sample(), one ? 1 : slot.count(), slot, change, transfer);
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
        return transfer.thenCompose(result -> page.panel.execution.runForPlayer(click.player(), viewer -> {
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
        })).thenCompose(ignored -> page.entry.equals(access.silo()) ? page.returnHome(click)
                : page.show(click, next -> new SiloPanel(next).draw(access)));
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
