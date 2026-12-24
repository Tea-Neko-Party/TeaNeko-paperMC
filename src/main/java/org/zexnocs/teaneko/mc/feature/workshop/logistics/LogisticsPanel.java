package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.feature.workshop.api.IShipment;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;

import java.util.concurrent.CancellationException;

/**
 * 物流四个窗口的实体域入口。菜单服务维护会话和页面代次，业务只订阅变化并在本次玩家连接中重绘。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Service
final class LogisticsPanel implements IShipment {
    private final LogisticsDisplay.Services services;
    private final ILogger logger;

    LogisticsPanel(LogisticsDisplay.Services services, ILogger logger) {
        this.services = services;
        this.logger = logger;
    }

    /** 方块和盆出货入口共用原连接许可，主页面的内容由设备类型决定。 */
    void open(MachineRef entry, FoliaOnlinePlayerRef player, @Nullable Runnable back) {
        var window = new LogisticsPage.Window(services, entry, player, back, false);
        LogisticsPage.open(window, page -> new MachinePanel(page).main()).whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.error("工坊物流", "无法打开物流面板：" + entry.position(), TaskFuture.unwrapException(failure));
            }
        });
    }

    /** {@inheritDoc} */
    @Override
    public FoliaMenuButton button(MachineRef planter, FoliaOnlinePlayerRef player, boolean textured, Runnable back) {
        if (!player.uuid().equals(planter.ownerId()) || !services.workshop.online(planter)) {
            throw new CancellationException("栽培盆已离线或不属于当前连接。");
        }
        var display = new LogisticsDisplay(services, new NetworkRoutes(services.workshop, planter), textured);
        return display.shipment(planter).withPlayerAction((click, viewer) -> {
            if (player.equals(click.player()) && services.workshop.authorized(viewer, planter)) {
                open(planter, player, back);
            }
        });
    }

    /** {@inheritDoc} */
    @Override
    public AutoCloseable watch(MachineRef planter, Runnable changed) {
        return services.service.watch(planter, LogisticsService.View.SHIPMENT, changed);
    }
}
