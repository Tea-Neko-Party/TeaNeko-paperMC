package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.CollectionPermits;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Permit;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Route;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Stamp;
import org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingProduct;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static java.util.concurrent.CompletableFuture.failedStage;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.COLLECTOR;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.SILO;

/**
 * 本地加工收货的现场选择和授权。只在收集器登记许可，实物试送与持续收货共用目标仓队列。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
final class LocalCollection {
    private final IWorkshop workshop;
    private final FoliaExecutionService execution;
    private final DeliveryRound delivery;
    private final UUID session = UUID.randomUUID();
    private volatile boolean closed;

    LocalCollection(IWorkshop workshop, FoliaExecutionService execution, DeliveryRound delivery) {
        this.workshop = workshop;
        this.execution = execution;
        this.delivery = delivery;
    }

    /**
     * 试送与持续授权分开确认，暂停只停用原许可，恢复重新发号。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    enum Action {
        TRY_ONE, ENABLE, PAUSE, RESUME, REVOKE
    }

    /**
     * 一次确认的现场前像。加载代次只约束本次执行，不写入请求身份。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Preview(UUID opId, MachineRef entry, Route route, Action action, @Nullable UUID permit,
                   Map<MachineRef, Stamp> stamps, int sourceCount, int targetCount, int amount,
                   @Nullable String problem, UUID session) {
        Preview {
            stamps = Map.copyOf(stamps);
        }
    }

    /**
     * 本轮许可最近的实际入仓件数和当前等待原因。重启后不从库存反推历史。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Status(int sent, @Nullable String problem) {
    }

    /** 玩家实体域仅列本地贴仓箭头下，仍未占用且确有合法成品的加工出口。 */
    List<Route> choices(MachineRef collector) {
        var routes = new NetworkRoutes(workshop, collector);
        if (closed || !COLLECTOR.equals(collector.type()) || !collector.equals(routes.find(collector.instanceId()))
                || !workshop.online(collector) || workshop.pending(collector)) {
            return List.of();
        }
        var silo = routes.find(routes.collector(collector).silo());
        if (silo == null || !SILO.equals(silo.type()) || !workshop.online(silo) || workshop.pending(silo)) {
            return List.of();
        }
        return ProcessingProduct.MACHINES.stream().flatMap(type -> routes.nearby(collector, type).stream())
                .filter(source -> !routes.occupied(source)).sorted(NetworkRoutes.BY_POSITION)
                .map(workshop::offer).filter(Objects::nonNull)
                .filter(offer -> ProcessingProduct.matches(offer.ref().type(), offer.sample()))
                .map(offer -> new Route(offer.ref(), collector, silo, offer.sample()))
                .filter(routes::connected).toList();
    }

    /** 玩家实体域重读三端。减权只依赖原许可与现场入口，不锁定远端数量或在线状态。 */
    Preview preview(MachineRef entry, Route route, Action action) {
        var stamps = DeliveryRound.stamps(workshop, route);
        var routes = new NetworkRoutes(workshop, entry);
        var current = routes.collections(route.collector()).stream()
                .filter(line -> line.route().equals(route)).findFirst().orElse(null);
        boolean management = action != Action.TRY_ONE && action != Action.ENABLE;
        var permit = management && current != null ? current.id() : null;
        String problem = problem(routes, entry, route, action, permit);
        var offer = route.source().equals(routes.find(route.source().instanceId()))
                ? workshop.offer(route.source()) : null;
        var stock = route.silo().equals(routes.find(route.silo().instanceId()))
                ? workshop.read(route.silo(), SiloStock.KEY, SiloStock.class, SiloStock.EMPTY) : SiloStock.EMPTY;
        if (problem == null && action != Action.PAUSE && action != Action.REVOKE) {
            problem = delivery.problem(routes, route, offer, stock, action == Action.TRY_ONE);
            if (problem == null && !stamps.equals(DeliveryRound.stamps(workshop, route))) {
                problem = "recheck";
            }
        }
        int amount = action == Action.TRY_ONE && problem == null ? 1 : 0;
        return new Preview(UUID.randomUUID(), entry, route, action, permit, stamps,
                offer == null ? 0 : offer.available(), stock.amount(), amount, problem, session);
    }

    /** 调用方已核验当前页的现场权限；失效的旧许可不展示新线路的收货证据。 */
    Status status(Permit permit) {
        var route = permit.route();
        var routes = new NetworkRoutes(workshop, route.collector());
        if (closed || !routes.unique(permit)) {
            return new Status(0, "revoked");
        }
        int sent = delivery.lastSent(permit);
        if (!permit.enabled()) {
            return new Status(sent, null);
        }
        String reason = DeliveryRound.offline(workshop, route);
        if (reason == null) {
            reason = routes.connected(route) ? delivery.problem(routes, route, workshop.offer(route.source()),
                    workshop.read(route.silo(), SiloStock.KEY, SiloStock.class, SiloStock.EMPTY), true) : "revoked";
        }
        return new Status(sent, reason);
    }

    /** 只比登记与权限。减权不要求失效的旧线路重新满足启动条件。 */
    private @Nullable String problem(NetworkRoutes routes, MachineRef entry, Route route, Action action,
                                     @Nullable UUID permit) {
        if (closed || !entry.equals(routes.find(entry.instanceId()))
                || !route.collector().equals(routes.find(route.collector().instanceId()))
                || !route.source().equals(routes.find(route.source().instanceId()))
                || !route.silo().equals(routes.find(route.silo().instanceId()))) {
            return "revoked";
        }
        if (!entry.equals(route.collector()) && (!entry.equals(route.silo()) && !entry.equals(route.source())
                || action == Action.TRY_ONE || action == Action.ENABLE)) {
            return "denied";
        }
        if (workshop.pending(entry) || workshop.pending(route.collector())) {
            return "unsettled";
        }
        if (!workshop.online(entry)) {
            return "unloaded";
        }
        if (action == Action.PAUSE || action == Action.REVOKE) {
            return routes.collections(route.collector()).stream().anyMatch(line -> line.id().equals(permit)
                    && line.route().equals(route) && (line.enabled() || action == Action.REVOKE)) ? null : "revoked";
        }
        if (!routes.connected(route)) {
            return "revoked";
        }
        if (action == Action.RESUME) {
            if (permit == null || !routes.unique(new Permit(permit, route, false))) {
                return "revoked";
            }
        } else if (permit != null || routes.occupied(route.source())) {
            return "assigned";
        }
        return DeliveryRound.offline(workshop, route);
    }

    /**
     * 先以原号进账本再判断报价是否过期，已成交的同号重按不会受后来库存变化影响。
     *
     * @param expected 原窗口的不可变报价
     * @param actor 本人原连接
     * @return 试送的实收回执或仅表示许可已变更的设置回执
     */
    CompletionStage<Transfer> confirm(Preview expected, FoliaOnlinePlayerRef actor) {
        if (closed || !session.equals(expected.session())) {
            return failedStage(new RejectedExecutionException("物流页面已停用，须按原号核实结果。"));
        }
        var entry = expected.entry();
        var route = expected.route();
        var action = expected.action();
        var stamps = expected.stamps();
        var sample = route.sample();
        var request = WorkshopRequest.of(expected.opId(), "logistics.collection", action.name(),
                route.source().instanceId().toString(), route.collector().instanceId().toString(),
                route.silo().instanceId().toString(), String.valueOf(expected.permit()),
                Integer.toString(sample.format()), sample.encoded(), Integer.toString(sample.maxStackSize()),
                Long.toString(stamps.get(route.source()).revision()),
                Long.toString(stamps.get(route.collector()).revision()),
                Long.toString(stamps.get(route.silo()).revision()), Integer.toString(expected.sourceCount()),
                Integer.toString(expected.targetCount()), Integer.toString(expected.amount()));
        if (expected.problem() != null || !actor.uuid().equals(entry.ownerId())) {
            return completedFuture(new Transfer(expected.opId(), 0, Transfer.Status.REJECTED));
        }
        if (action == Action.TRY_ONE) {
            if (!entry.equals(route.collector()) || expected.permit() != null || expected.amount() != 1) {
                return completedFuture(new Transfer(expected.opId(), 0, Transfer.Status.REJECTED));
            }
            return delivery.tryOne(route, stamps, actor, request);
        }
        return workshop.submit(entry, actor, request, edit -> {
            var routes = new NetworkRoutes(workshop, entry);
            if (problem(routes, entry, route, action, expected.permit()) != null) {
                return completedFuture(0);
            }
            var collector = route.collector();
            var current = routes.permits(collector);
            if (action == Action.REVOKE || action == Action.PAUSE) {
                if (!edit.require(entry, workshop.revision(entry), true)
                        || workshop.loadEpoch(entry) != stamps.get(entry).epoch()
                        || !edit.require(collector, workshop.revision(collector), false)) {
                    return completedFuture(0);
                }
                var next = action == Action.REVOKE ? current.without(route.source().instanceId())
                        : current.with(new Permit(expected.permit(), route, false));
                edit.write(collector, CollectionPermits.KEY, next);
                return completedFuture(1);
            }
            if (!DeliveryRound.bind(workshop, edit, stamps, true)) {
                return completedFuture(0);
            }
            var offer = edit.offer(route.source());
            var stock = edit.read(route.silo(), SiloStock.KEY, SiloStock.class, SiloStock.EMPTY);
            var accepted = new AtomicBoolean();
            return execution.runAtBlock(route.silo().position(), block ->
                    accepted.set(delivery.problem(routes, route, offer, stock, false) == null)).thenApply(ignored -> {
                if (!accepted.get() || closed) {
                    return 0;
                }
                edit.write(collector, CollectionPermits.KEY, current.with(new Permit(expected.opId(), route, true)));
                return 1;
            });
        });
    }

    /** 使旧窗口脱离本次运行。 */
    void close() {
        closed = true;
    }
}
