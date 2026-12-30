package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.bukkit.block.Block;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IBowPorts;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.CollectionPermits;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.SupplySetting;

import java.util.concurrent.CompletionStage;

import static org.zexnocs.teaneko.mc.feature.workshop.logistics.ContainerEvents.targets;

/**
 * 暂停原工艺前核对同主物流许可，分弓按固定的上斗、西桶和东桶交接。
 * 仅在三个位置均归当前区域持有时预览和开斗。进出逐件走原有单容器持久交付。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
@Component
final class BowPorts implements IBowPorts {
    private final IWorkshop workshop;
    private final ContainerTarget containers;

    BowPorts(IWorkshop workshop, ContainerTarget containers) {
        this.workshop = workshop;
        this.containers = containers;
    }

    /** {@inheritDoc} 离线控制器的已启用许可仍然有效，不能只看在线路线。 */
    @Override
    public boolean stopped(IWorkshopEdit edit, MachineRef machine) {
        var routes = new NetworkRoutes(workshop, machine);
        for (var controller : routes.transporters(machine)) {
            if (!edit.require(controller, workshop.revision(controller), false)) {
                return false;
            }
            var setting = edit.read(controller, SupplySetting.KEY, SupplySetting.class, SupplySetting.EMPTY);
            var line = setting.line();
            if (line != null && setting.version() == 2 && line.enabled()) {
                return false;
            }
        }
        for (var controller : routes.controllers(machine)) {
            if (!edit.require(controller, workshop.revision(controller), false)) {
                return false;
            }
            var permits = edit.read(controller, CollectionPermits.KEY, CollectionPermits.class, CollectionPermits.EMPTY);
            var destination = permits.entries().get(machine.instanceId());
            if (destination != null && destination.enabled()) {
                return false;
            }
        }
        return true;
    }

    /** {@inheritDoc} */
    @Override
    public @Nullable Seals preview(MachineRef machine, Block body) {
        var handler = containers.current();
        if (handler == null || !machine.position().equals(FoliaBlockPosition.capture(body)) || !workshop.online(machine)) {
            return null;
        }
        return handler.inspect(machine, body.getWorld(), true, 0, 0);
    }

    /** {@inheritDoc} */
    @Override
    public boolean ready(MachineRef machine, Block body, Seals seals, int west, int east) {
        var handler = containers.current();
        long total = (long) west + east;
        return handler != null && machine.position().equals(FoliaBlockPosition.capture(body)) && workshop.online(machine)
                && west >= 0 && east >= 0 && (total == 0 || total == 1 || total == 5)
                && seals.equals(handler.inspect(machine, body.getWorld(), false, west, east));
    }

    /** {@inheritDoc} */
    @Override
    public void update(MachineRef machine, @Nullable Seals seals, Runnable wake) {
        var handler = containers.current();
        if (handler != null) {
            handler.update(machine, seals, wake);
        }
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<@Nullable StackSample> input(IWorkshopEdit edit, MachineRef machine, Seals seals) {
        return containers.planBow(machine, seals, targets(machine, seals).getFirst(), null, edit.opId())
                .thenApply(quote -> {
                    if (quote == null) {
                        return null;
                    }
                    edit.external(quote.plan(), quote.endpoint());
                    return quote.plan().slots().getFirst().before();
                });
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<Boolean> output(IWorkshopEdit edit, MachineRef machine, Seals seals,
                                           boolean west, StackSample bow) {
        return containers.planBow(machine, seals, targets(machine, seals).get(west ? 1 : 2), bow, edit.opId())
                .thenApply(quote -> {
                    if (quote == null) {
                        return false;
                    }
                    edit.external(quote.plan(), quote.endpoint());
                    return true;
                });
    }
}
