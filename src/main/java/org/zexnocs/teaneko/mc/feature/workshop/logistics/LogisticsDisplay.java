package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Quote;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Route;
import org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingProduct;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;

/**
 * 仅在玩家实体域构造按钮。装包时使用工坊图标，未装包时保留同样的物品名、状态和操作说明。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
class LogisticsDisplay {
    static final String L = "logistics.teaneko.";
    static final String C = "collector.teaneko.";
    static final String S = "silo.teaneko.";
    static final String H = "hub.teaneko.";
    static final String P = "planter.teaneko.ship.";
    static final String NET = L + "network.";
    static final String ALL = L + "collection.";
    static final String OUTPUT = C + "output.";
    static final String SUPPLY = "transporter.teaneko.";
    /**
     * 同一组平台和业务服务供面板各页使用。只持有服务，不留存玩家、物品堆或某次菜单的页面状态。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.8.0
     * @version MC-1.11.0
     */
    @Service
    static final class Services {
        final IWorkshop workshop;
        final LogisticsSettings settings;
        final LogisticsService service;
        final LogisticsText labels;
        final IFoliaItemRegistry items;
        final SiloAccess storage;
        final ContainerTarget containers;
        final FoliaExecutionService execution;
        final FoliaMenuService menus;
        final HubCraft craft;

        Services(IWorkshop workshop, LogisticsSettings settings, LogisticsService service, LogisticsText labels,
                 IFoliaItemRegistry items, SiloAccess storage, ContainerTarget containers,
                 FoliaExecutionService execution, FoliaMenuService menus, HubCraft craft) {
            this.workshop = workshop;
            this.settings = settings;
            this.service = service;
            this.labels = labels;
            this.items = items;
            this.storage = storage;
            this.containers = containers;
            this.execution = execution;
            this.menus = menus;
            this.craft = craft;
        }
    }

    final Services panel;
    final NetworkRoutes routes;
    final boolean textured;

    LogisticsDisplay(Services panel, NetworkRoutes routes, boolean textured) {
        this.panel = panel;
        this.routes = routes;
        this.textured = textured;
    }

    /** 具名替换保留物品组件，避免对翻译键、用户改名和数字进行固定文案拼接。 */
    Component tr(String key, Object... pairs) {
        if (pairs.length == 0) {
            return text(panel.labels.messages.text(key));
        }
        var parameters = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) {
            parameters.put((String) pairs[i], pairs[i + 1]);
        }
        return panel.labels.render(key, parameters);
    }

    Component device(MachineRef ref) {
        var p = ref.position();
        return tr(L + "device", "machine", tr("item.teaneko." + ref.type().value() + ".name"),
                "x", p.x(), "y", p.y(), "z", p.z());
    }

    Component location(MachineRef ref, String world) {
        var p = ref.position();
        return tr(L + "location", "world", world, "x", p.x(), "y", p.y(), "z", p.z());
    }

    Component external(ContainerSeal.Ref target) {
        var p = target.position();
        return tr(L + "device", "machine", Component.translatable(target.type()),
                "x", p.x(), "y", p.y(), "z", p.z());
    }

    Component destination(NetworkRoutes.Path path) {
        if (path.external() != null) {
            return external(path.external());
        }
        if (path.silo() != null) {
            return device(path.silo());
        }
        return path.hub() == null || "no_silo".equals(path.reason()) || "unassigned".equals(path.reason())
                ? reason(path.reason() == null ? "unassigned" : path.reason())
                : device(path.hub());
    }

    Component name(StackSample sample) {
        return sample.item(1).effectiveName().hoverEvent(null);
    }

    /** 说明中的数量始终用完整十进制，菜单视觉数字上限不参与库存计算。 */
    List<Component> stockLines(SiloStock stock) {
        var sample = stock.sample();
        if (sample == null) {
            return List.of(tr(S + "state.untyped"), tr(S + "kind.first"), tr(S + "kind.single"));
        }
        return typedStockLines(stock, name(sample));
    }

    /**
     * 逐仓列表和仓详情共用定品仓的库存说明。列表直接使用分组时还原的品名。
     *
     * @param stock 当前仓的库存快照
     * @param product 可合堆品样的显示名
     * @return 实存、容量和余量或留品状态
     */
    List<Component> typedStockLines(SiloStock stock, Component product) {
        return List.of(tr(S + "stock", "product", product, "amount", stock.amount(), "limit", stock.limit()),
                stock.amount() == 0 ? tr(S + "kind.empty", "product", product)
                        : tr(S + "free_room", "amount", stock.limit() - stock.amount()));
    }

    FoliaMenuButton icon(String model, Material fallback, Component name, Component... hints) {
        return button(WorkshopIcons.icon(model, fallback, textured), name, List.of(hints));
    }

    FoliaMenuButton button(ItemStack icon, Component name, List<Component> hints) {
        if (!icon.editMeta(meta -> {
            meta.customName(null);
            meta.itemName(name.colorIfAbsent(GOLD).decoration(ITALIC, false));
            meta.lore(hints.stream().map(line -> line.colorIfAbsent(WHITE).decoration(ITALIC, false)).toList());
        })) {
            throw new IllegalStateException("无法创建工坊物流菜单图标。");
        }
        return new FoliaMenuButton(icon);
    }

    /** 故障和恢复操作逐行显示。玩家失权时不附带敏感上下文。 */
    Component reason(String code) {
        return switch (code) {
            case "empty" -> tr(ALL + "no_stock");
            case "slots_full" -> tr(L + "error.changed");
            case "other" -> tr(NET + "other");
            case "not_empty" -> tr(S + "remove");
            default -> tr(L + "reason." + code);
        };
    }

    static String symbol(@Nullable String reason) {
        if (reason == null) {
            return "deliver";
        }
        return switch (reason) {
            case "untyped", "unloaded", "offline", "detached", "no_silo", "denied", "unassigned", "revoked",
                    "mismatch", "sink_full", "space_low", "out_of_range", "no_container", "slots_full" -> reason;
            case "unsettled" -> "pending";
            case "manual" -> "disabled";
            case "empty" -> "idle";
            default -> "paused";
        };
    }

    /**
     * 旧品样可能已不能按原堆叠上限还原。只将加工口明确拒绝的品样画为占位，仍可按原许可减权。
     *
     * @param route 原许可或新候选绑定的实物路线
     * @return 可供本格绘制的单件，失效时为空
     */
    @Nullable ItemStack outputSample(Route route) {
        try {
            return ProcessingProduct.matches(route.source().type(), route.sample()) ? route.sample().item(1) : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    /** 三端均只从本机实际登记的许可进入，空口、暂停和卸载不隐藏管理入口。 */
    FoliaMenuButton output(MachineRef entry) {
        if (NetworkRoutes.processing(entry.type()) || entry.type().equals(LogisticsContent.SILO)) {
            return icon("button_flow", Material.HOPPER, tr(SUPPLY + "logistics"), tr(SUPPLY + "controls").color(AQUA),
                    tr(SUPPLY + "manage", "count", routes.supplies(entry).size()), tr(SUPPLY + "manual"));
        }
        int count = routes.collections(entry).size();
        var hint = count == 0 ? tr(OUTPUT + "setup") : tr(OUTPUT + "manage", "count", count);
        return icon("button_flow", Material.HOPPER, tr(OUTPUT + "title"), hint.color(AQUA), tr(OUTPUT + "manual"));
    }

    /** 与实际汇收使用相同去向。当前实存优先，历史箱桶报价只用于提示，不参与本轮扣货。 */
    FoliaMenuButton shipment(Quote quote) {
        var path = quote.path();
        var hints = new ArrayList<Component>();
        String problem = problem(quote);
        if (path.collector() == null) {
            hints.add(tr(P + "manual"));
        } else {
            hints.add(tr(P + "route", "collector", device(path.collector()), "destination", destination(path)));
            if (problem != null) {
                hints.add(tr(P + "blocked", "reason", reason(problem)).color(RED));
                hints.add(tr(L + "help." + problem));
            }
        }
        hints.add(productLine(quote.offer()));
        hints.add(tr(P + "choose").color(AQUA));
        return button(WorkshopIcons.icon(symbol(problem), Material.HOPPER, textured), tr(P + "title"), hints);
    }

    /** 出货按钮和中枢清单先核对当前线路、容器及定品，再读取本路线最近的实际结果。 */
    @Nullable String problem(Quote quote) {
        var path = quote.path();
        if (path.reason() != null) {
            return path.reason();
        }
        if (path.external() != null) {
            var issue = panel.containers.problem(path.external());
            if (issue != null) {
                return issue;
            }
        }
        if (quote.offer() == null) {
            return null;
        }
        if (path.silo() != null) {
            var stock = panel.settings.stock(path.silo());
            if (stock.sample() != null) {
                var blocked = stock.intake(quote.offer()).reason();
                if (blocked != null) {
                    return blocked;
                }
                // 仓已定品，旧的混品、补扫和满仓提示失效，仍须提示这份报价的到期重核。
                return "recheck".equals(panel.service.problem(quote)) ? "recheck" : null;
            }
        }
        return panel.service.problem(quote);
    }

    Component productLine(Transfer.@Nullable Offer offer) {
        return offer == null ? tr(ALL + "no_stock")
                : tr(C + "sources.product", "product", name(offer.sample()), "amount", offer.available());
    }
}
