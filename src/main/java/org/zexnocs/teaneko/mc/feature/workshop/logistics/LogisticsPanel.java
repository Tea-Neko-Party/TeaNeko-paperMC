package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.feature.workshop.api.IShipment;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;

import java.util.concurrent.CancellationException;

import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.*;

/**
 * 物流窗口的实体域入口。加工机可查本机的出货与补料，原栽培盆仍按盆产和收集器给出报价。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
@Service
final class LogisticsPanel implements IShipment {
    private final LogisticsDisplay.Services services;
    private final ILogger logger;

    LogisticsPanel(LogisticsDisplay.Services services, ILogger logger) {
        this.services = services;
        this.logger = logger;
    }

    /** 每次显示主面板时重新解析当前实物，待核状态不展示上次实存。 */
    static void main(LogisticsPage page) {
        var entry = page.entry;
        if (page.panel.workshop.pending(entry)) {
            page.overview(page.reason("unsettled"), page.tr(LogisticsDisplay.L + "help.unsettled"));
            return;
        }
        if (PlanterTier.isPlanter(entry.type())) {
            new RoutingPanel(page).shipment(0);
        } else if (NetworkRoutes.processing(entry.type()) || entry.type().equals(COLLECTOR)) {
            new OutputPanel(page).list(0);
        } else if (entry.type().equals(TRANSPORTER)) {
            new SupplyPanel(page).list(0);
        } else if (entry.type().equals(SILO)) {
            new SiloPanel(page).draw(new SiloAccess.Access(entry, entry, page.routes.membership(entry)));
        } else {
            new SiloPanel(page).stocks();
        }
    }

    /** 方块与生产设备入口共用原连接许可，主页面的内容由设备类型决定。 */
    void open(MachineRef entry, FoliaOnlinePlayerRef player, @Nullable Runnable back) {
        var window = new LogisticsPage.Window(services, entry, player, back, false);
        LogisticsPage.open(window, LogisticsPanel::main).whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.error("工坊物流", "无法打开物流面板：" + entry.position(), TaskFuture.unwrapException(failure));
            }
        });
    }

    /** {@inheritDoc} */
    @Override
    public FoliaMenuButton button(MachineRef source, FoliaOnlinePlayerRef player, boolean textured, Runnable back) {
        if (!player.uuid().equals(source.ownerId()) || !services.workshop.online(source)) {
            throw new CancellationException("生产设备已离线或不属于当前连接。");
        }
        var routes = new NetworkRoutes(services.workshop, source);
        var display = new LogisticsDisplay(services, routes, textured);
        var button = NetworkRoutes.processing(source.type()) ? display.output(source)
                : display.shipment(routes.quote(services.workshop, services.items, source,
                        services.workshop.offer(source), null));
        return button.withPlayerAction((click, viewer) -> {
            if (player.equals(click.player()) && services.workshop.authorized(viewer, source)) {
                open(source, player, back);
            }
        });
    }

    /** {@inheritDoc} */
    @Override
    public AutoCloseable watch(MachineRef source, Runnable changed) {
        var view = NetworkRoutes.processing(source.type())
                ? LogisticsService.View.MACHINES : LogisticsService.View.SHIPMENT;
        return services.service.watch(source, view, changed);
    }
}
