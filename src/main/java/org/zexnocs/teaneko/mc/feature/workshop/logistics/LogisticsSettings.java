package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.*;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterProduct;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.*;

/**
 * 物流关系的预览、确认和回收。每次只提交已预览的变更，跨网不能直接覆盖原接入。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
@Service
final class LogisticsSettings {
    private final IWorkshop workshop;
    private final ContainerTarget containers;
    private final FoliaExecutionService execution;
    private final IFoliaItemRegistry items;
    private final Map<UUID, Preview> removals = new HashMap<>();
    private long generation;

    LogisticsSettings(IWorkshop workshop, ContainerTarget containers, FoliaExecutionService execution,
                      IFoliaItemRegistry items) {
        this.workshop = workshop;
        this.containers = containers;
        this.execution = execution;
        this.items = items;
    }

    /**
     * 接入和改向共用选盆步骤。清空指定与选择缺失仓是两种独立意图。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    enum Action {
        ATTACH, LOCAL, SOURCES, BIND, LEAVE, ROUTE, AUTOMATIC, DISMANTLE
    }

    /**
     * 玩家预览的意图。选盆集合只影响本次要求接入的盆，其余已接入的盆保持原归属。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Request(Action action, MachineRef machine, @Nullable MachineRef target, ContainerSeal.@Nullable Ref external,
                   Set<MachineRef> chosen, @Nullable PlanterProduct product, boolean enabled) {
        Request {
            chosen = Set.copyOf(chosen);
        }

        Request(Action action, MachineRef machine, @Nullable MachineRef target) {
            this(action, machine, target, null, Set.of(), null, false);
        }

        Request choose(Set<MachineRef> planters) {
            return new Request(action, machine, target, external, planters, product, enabled);
        }
    }

    /**
     * 离线设备可解除关系，不能取得交付许可。拆机时同时记录每个盆预计由谁接替。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Stamp(long revision, boolean online, boolean pending, @Nullable MachineRef successor) {
    }

    /**
     * 即使目标没有移动，加入名单和产品发生变化也使旧的确认失效。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.8.0
     * @version MC-1.13.0
     */
    record Preview(Request request, Map<MachineRef, Stamp> affected, @Nullable String problem) {
        Preview {
            affected = Map.copyOf(affected);
        }

        List<MachineRef> planters() {
            return affected.keySet().stream().filter(ref -> PlanterTier.isPlanter(ref.type()))
                    .sorted(BY_POSITION).toList();
        }

        /** 按实例固定选盆和已确认的影响范围。重提沿用原预览，不从新目录补入其他设备或接替者。 */
        private WorkshopRequest confirmation(UUID opId) {
            var args = new ArrayList<String>();
            args.add(request.machine().instanceId().toString());
            args.add(request.target() == null ? "" : request.target().instanceId().toString());
            args.add(request.product() == null ? "" : request.product().name());
            args.add(Boolean.toString(request.enabled()));
            var external = request.external();
            args.add(external == null ? "" : external.instanceId().toString());
            if (external != null) {
                var position = external.position();
                args.add(position.worldId().toString());
                args.add(Integer.toString(position.x()));
                args.add(Integer.toString(position.y()));
                args.add(Integer.toString(position.z()));
                args.add(external.type().name());
            }
            args.add(Integer.toString(request.chosen().size()));
            request.chosen().stream().map(MachineRef::instanceId).sorted().map(UUID::toString).forEach(args::add);
            var members = affected.keySet().stream().sorted(Comparator.comparing(MachineRef::instanceId)).toList();
            for (var ref : members) {
                var stamp = affected.get(ref);
                args.add(ref.instanceId().toString());
                args.add(Long.toString(stamp.revision()));
                args.add(Boolean.toString(stamp.online()));
                args.add(stamp.successor() == null ? "" : stamp.successor().instanceId().toString());
            }
            return new WorkshopRequest(opId, "logistics." + request.action().name(), args);
        }
    }

    /** 从同主目录列出改动涉及的实例，未选择且已由他机接管的盆不参与提交。 */
    Preview preview(NetworkRoutes routes, Request request) {
        var machine = request.machine();
        var target = request.target();
        var affected = new HashSet<MachineRef>();
        affected.add(machine);
        if (target != null) {
            affected.add(target);
        }
        affected.addAll(request.chosen());
        var action = request.action();
        boolean dismantlingTransporter = TRANSPORTER.equals(machine.type()) && action == Action.DISMANTLE
                && target == null && request.chosen().isEmpty();
        if (affected.stream().anyMatch(ref -> processing(ref.type()) || !ref.equals(routes.find(ref.instanceId()))
                || TRANSPORTER.equals(ref.type()) && !dismantlingTransporter)) {
            return new Preview(request, Map.of(), "denied");
        }
        boolean redirect = machine.type().equals(COLLECTOR) && (action == Action.ATTACH || action == Action.LEAVE
                || action == Action.LOCAL && (target == null
                || !target.instanceId().equals(routes.collector(machine).silo())));
        if (redirect || action == Action.DISMANTLE) {
            for (var permit : routes.collections(machine)) {
                affected.add(permit.route().source());
                affected.add(permit.route().collector());
                affected.add(permit.route().silo());
            }
        }
        if (action == Action.DISMANTLE) {
            for (var permit : routes.supplies(machine)) {
                affected.add(permit.route().source());
                affected.add(permit.route().transporter());
                affected.add(permit.route().target());
            }
        }
        var successors = new HashMap<MachineRef, MachineRef>();
        if (machine.type().equals(COLLECTOR)) {
            var current = routes.collector(machine);
            for (var planter : routes.sources(machine)) {
                affected.add(planter);
                if (action == Action.DISMANTLE) {
                    var next = routes.successor(planter, machine, current.destination(), containers::problem);
                    if (next != null) {
                        successors.put(planter, next);
                        affected.add(next);
                    }
                }
            }
            var old = routes.find(current.destination());
            if (old != null) {
                affected.add(old);
            }
        }
        if (machine.type().equals(SILO)) {
            var old = routes.network(machine);
            if (old != null) {
                affected.add(old);
            }
        }
        if (PlanterTier.isPlanter(machine.type())) {
            var old = routes.find(routes.binding(machine).collector());
            if (old != null) {
                affected.add(old);
            }
        }
        boolean removingSilo = machine.type().equals(SILO) && (action == Action.LEAVE || action == Action.DISMANTLE);
        if (machine.type().equals(HUB) || removingSilo) {
            var hub = routes.network(machine);
            if (hub != null && (!removingSilo || routes.uses(hub, machine))) {
                affected.addAll(routes.members(hub, COLLECTOR));
            }
            if (machine.type().equals(SILO) && action == Action.DISMANTLE) {
                affected.addAll(routes.adjacent(machine));
                affected.addAll(routes.controllers(machine));
                affected.addAll(routes.transporters(machine));
            }
            for (var ref : List.copyOf(affected)) {
                if (ref.type().equals(COLLECTOR)) {
                    affected.addAll(routes.sources(ref));
                }
            }
        }
        // 从盆前改选时，新旧收集器的网络规则或仓可能独立变化。
        for (var ref : List.copyOf(affected)) {
            if (ref.type().equals(COLLECTOR)) {
                var endpoint = routes.find(routes.collector(ref).destination());
                if (endpoint != null) {
                    affected.add(endpoint);
                }
            }
        }
        for (var ref : List.copyOf(affected)) {
            if (!removingSilo && ref.type().equals(HUB)) {
                affected.addAll(routes.members(ref, SILO));
            }
        }
        var versions = new HashMap<MachineRef, Stamp>();
        for (var ref : affected) {
            versions.put(ref, new Stamp(workshop.revision(ref), workshop.online(ref), workshop.pending(ref),
                    successors.get(ref)));
        }
        String problem = redirect && routes.occupied(machine) ? "collection_bound" : validate(routes, request);
        if (problem == null && versions.values().stream().anyMatch(Stamp::pending)) {
            problem = "unsettled";
        }
        return new Preview(request, versions, problem);
    }

    /** 分别检查权属、名额、直达范围与选盆资格。离线释放不要求重新加载目标区块。 */
    private @Nullable String validate(NetworkRoutes routes, Request request) {
        var machine = request.machine();
        var target = request.target();
        if (request.action() != Action.LEAVE && (!workshop.online(machine)
                || target != null && !workshop.online(target))) {
            return "unloaded";
        }
        for (var planter : request.chosen()) {
            if (!PlanterTier.isPlanter(planter.type()) || !inRange(machine, planter, GATHER, HEIGHT)) {
                return "out_of_range";
            }
            var bound = routes.binding(planter).collector();
            if (bound != null && !bound.equals(machine.instanceId())) {
                return "assigned";
            }
            if (!workshop.online(planter)) {
                return "unloaded";
            }
        }
        switch (request.action()) {
            case ATTACH -> {
                if (target == null || !target.type().equals(HUB) || !inRange(machine, target, NETWORK, RISE)) {
                    return "out_of_range";
                }
                var current = routes.network(machine);
                if (current != null && !target.equals(current)) {
                    return "other";
                }
                if (current == null && routes.members(target, machine.type()).size() >= memberLimit(machine.type())) {
                    return "slots_full";
                }
            }
            case LOCAL -> {
                if (routes.collector(machine).hub() != null) {
                    return "other";
                }
                if (target == null ? request.external() == null || !touches(machine, request.external().position())
                        : !target.type().equals(SILO) || !touches(machine, target.position())) {
                    return "no_container";
                }
            }
            case SOURCES -> {
                if (!routes.assignable(machine, containers::problem)) {
                    return "unassigned";
                }
            }
            case BIND -> {
                if (target != null && (!target.type().equals(COLLECTOR)
                        || !inRange(machine, target, GATHER, HEIGHT))) {
                    return "out_of_range";
                }
                if (target != null && !routes.assignable(target, containers::problem)) {
                    return "unassigned";
                }
            }
            case LEAVE -> {
                if (target == null || !target.equals(routes.network(machine))) {
                    return "detached";
                }
            }
            case ROUTE -> {
                if (target != null && (!target.type().equals(SILO) || !machine.equals(routes.network(target)))) {
                    return "no_silo";
                }
            }
            case DISMANTLE -> {
                if (machine.type().equals(SILO) && stock(machine).amount() > 0) {
                    return "not_empty";
                }
            }
            case AUTOMATIC -> {
                if (!machine.type().equals(HUB)) {
                    return "offline";
                }
            }
        }
        return null;
    }

    /** 只有原入口或该网络的现役成员可发起操作，旧网络和旁观设备不能越过入口距离限制。 */
    CompletionStage<Transfer> confirm(MachineRef entry, FoliaOnlinePlayerRef player, UUID opId, Preview expected) {
        long epoch;
        synchronized (removals) {
            epoch = generation;
        }
        var request = expected.request();
        // 同号重查只返回旧回执，不能因此重新授予已经清除的拆机许可。
        var removalRequested = new AtomicBoolean();
        return workshop.submit(entry, player, expected.confirmation(opId), edit -> {
            if (expected.problem() != null || !player.uuid().equals(entry.ownerId())) {
                return completedFuture(0);
            }
            var routes = new NetworkRoutes(workshop, entry);
            var machine = request.machine();
            if (!entry.equals(machine) && !(request.action() == Action.LEAVE && entry.equals(request.target()))
                    && !(request.action() == Action.AUTOMATIC && entry.type().equals(COLLECTOR)
                    && machine.equals(routes.network(entry)))) {
                return completedFuture(0);
            }
            if (!expected.equals(preview(routes, request))) {
                return completedFuture(0);
            }
            for (var pair : expected.affected().entrySet()) {
                var stamp = pair.getValue();
                if (!edit.require(pair.getKey(), stamp.revision(), stamp.online())) {
                    return completedFuture(0);
                }
            }
            var local = switch (request.action()) {
                case BIND -> request.target() == null ? null : routes.collector(request.target()).container();
                case SOURCES -> routes.collector(machine).container();
                case LOCAL -> request.external();
                default -> null;
            };
            if (local != null) {
                var collector = request.action() == Action.BIND ? request.target() : machine;
                return containers.confirm(Objects.requireNonNull(collector), local).thenApply(check ->
                        check.value() == null ? 0 : apply(edit, routes, expected));
            }
            if (request.action() == Action.ROUTE && request.product() != null && request.target() != null) {
                var sample = stock(request.target()).sample();
                if (sample != null) {
                    return execution.supplyForPlayer(player, viewer -> workshop.authorized(viewer, entry)
                            && sample.similar(StackSample.of(request.product().create(items))))
                            .thenApply(matches -> matches ? apply(edit, routes, expected) : 0);
                }
            }
            removalRequested.set(request.action() == Action.DISMANTLE);
            return completedFuture(apply(edit, routes, expected));
        }).thenApply(result -> {
            if (result.status() == Transfer.Status.COMMITTED && removalRequested.get()) {
                var affected = new HashMap<>(expected.affected());
                var original = affected.get(entry);
                affected.put(entry, new Stamp(original.revision() + 1, original.online(), original.pending(), null));
                synchronized (removals) {
                    if (generation == epoch) {
                        removals.put(entry.instanceId(), new Preview(request, affected, null));
                    }
                }
            }
            return result;
        });
    }

    /** 所有修改由外层统一提交，重复接入不更换原凭证。 */
    private int apply(IWorkshopEdit edit, NetworkRoutes routes, Preview expected) {
        var request = expected.request();
        var machine = request.machine();
        var target = request.target();
        switch (request.action()) {
            case ATTACH -> {
                var hub = Objects.requireNonNull(target);
                if (machine.type().equals(SILO)) {
                    if (routes.membership(machine).hub() == null) {
                        edit.write(machine, KEY, new Membership(hub.instanceId(), edit.opId()));
                    }
                } else {
                    edit.write(machine, KEY, new Collector(hub.instanceId(), null, null, false));
                }
            }
            case LOCAL -> edit.write(machine, KEY, new Collector(null,
                    target == null ? null : target.instanceId(), request.external(), false));
            case BIND -> edit.write(machine, KEY, target == null ? Binding.MANUAL : new Binding(target));
            case LEAVE -> edit.write(machine, KEY, machine.type().equals(SILO)
                    ? Membership.NONE : Collector.DETACHED);
            case ROUTE -> {
                var selected = target == null ? null : new Selection(target.instanceId(),
                        Objects.requireNonNull(routes.membership(target).ticket()));
                edit.write(machine, KEY, routes.hub(machine).assign(request.product(), selected));
            }
            case AUTOMATIC -> {
                var hub = routes.hub(machine);
                edit.write(machine, KEY, new Hub(request.enabled(), hub.fallback(), hub.products()));
            }
            case DISMANTLE -> {
                edit.write(machine, "remove_confirmation", edit.opId());
                if (machine.type().equals(COLLECTOR)) {
                    var approved = new HashMap<UUID, UUID>();
                    expected.affected().forEach((source, stamp) -> {
                        if (stamp.successor() != null) {
                            approved.put(source.instanceId(), stamp.successor().instanceId());
                        }
                    });
                    edit.write(machine, Handover.KEY, new Handover(approved));
                }
            }
            case SOURCES -> {
                if (request.chosen().isEmpty()) {
                    return 0;
                }
            }
        }
        for (var planter : request.chosen()) {
            edit.write(planter, KEY, new Binding(machine));
        }
        return 1;
    }

    SiloStock stock(MachineRef silo) {
        return workshop.read(silo, SiloStock.KEY, SiloStock.class, SiloStock.EMPTY);
    }

    /** 旧一轮的拆除确认不得在下次启用时继续有效。 */
    void clear() {
        synchronized (removals) {
            generation++;
            removals.clear();
        }
    }

    /** 仅无关联的空机可直拆。中枢登记即使已失效也须先确认注销，修订变化使旧许可失效。 */
    boolean removable(MachineRef machine) {
        var routes = new NetworkRoutes(workshop, machine);
        if (machine.type().equals(SILO) && stock(machine).amount() != 0) {
            return false;
        }
        var current = preview(routes, new Request(Action.DISMANTLE, machine, null));
        if (current.problem() != null) {
            return false;
        }
        if (current.affected().size() == 1
                && (!machine.type().equals(COLLECTOR) || routes.collector(machine).container() == null)
                && (!machine.type().equals(TRANSPORTER) || !routes.occupied(machine))
                && (!machine.type().equals(HUB) || workshop.read(machine, LogisticsRecords.PATTERNS,
                        HubPatterns.class, HubPatterns.EMPTY).entries().isEmpty())) {
            return true;
        }
        synchronized (removals) {
            return current.equals(removals.get(machine.instanceId()));
        }
    }

    /** 在原机删除事务内更改关系。未加载成员同样只能继续执行确认过的当前去向。 */
    void removing(MachineRef machine, IWorkshopEdit edit) {
        var routes = new NetworkRoutes(workshop, machine);
        if (machine.type().equals(SILO) || processing(machine.type())) {
            for (var collector : routes.controllers(machine)) {
                edit.write(collector, CollectionPermits.KEY, routes.permits(collector).without(machine.instanceId()));
            }
            for (var transporter : routes.transporters(machine)) {
                edit.write(transporter, SupplySetting.KEY, SupplySetting.EMPTY);
            }
        } else if (machine.type().equals(HUB)) {
            for (var collector : routes.members(machine, COLLECTOR)) {
                edit.write(collector, KEY, Collector.DETACHED);
            }
            for (var silo : routes.members(machine, SILO)) {
                edit.write(silo, KEY, Membership.NONE);
            }
        } else if (machine.type().equals(COLLECTOR)) {
            var old = edit.read(machine, KEY, Collector.class, Collector.EMPTY);
            var approved = edit.read(machine, Handover.KEY, Handover.class, Handover.NONE);
            for (var planter : routes.sources(machine)) {
                var next = routes.find(approved.successors().get(planter.instanceId()));
                // 实物已拆，只能复核原接替者。若它也离开了原去向，货继续留盆等玩家指定。
                boolean valid = next != null && next.type().equals(COLLECTOR) && !next.equals(machine)
                        && inRange(planter, next, GATHER, HEIGHT) && old.destination() != null
                        && old.destination().equals(routes.collector(next).destination())
                        && routes.assignable(next, containers::problem);
                edit.write(planter, KEY, valid ? new Binding(next) : Binding.AVAILABLE);
            }
        }
        synchronized (removals) {
            removals.remove(machine.instanceId());
        }
    }
}
