package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Binding;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.KEY;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.PLANTER;

/**
 * 用已提交的机器变化驱动物流和菜单。工坊恢复前先安装本轮监听，关闭后不再接受旧回调。
 * 每个实际目标至多有一轮自动任务在途和一次待复查；手动请求单独入同一目标队列。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@TeaNekoInitializer(dependsOn = {ContainerTarget.class, FoliaBlockService.class, IFoliaItemRegistry.class})
public final class LogisticsService implements ITeaNekoInitializer, IWorkshopObserver, Listener {
    private final IWorkshop workshop;
    private final FoliaExecutionService execution;
    private final IFoliaItemRegistry items;
    private final ContainerTarget containers;
    private final LogisticsSettings settings;
    private final FoliaBlockPersistence persistence;
    private final ILogger logger;
    private final RegistrationSlot<Run> lifecycle = new RegistrationSlot<>("工坊物流", run -> {
        HandlerList.unregisterAll(this);
        run.close();
    });

    LogisticsService(IWorkshop workshop, FoliaExecutionService execution, IFoliaItemRegistry items,
                     ContainerTarget containers, LogisticsSettings settings, FoliaBlockPersistence persistence,
                     ILogger logger) {
        this.workshop = workshop;
        this.execution = execution;
        this.items = items;
        this.containers = containers;
        this.settings = settings;
        this.persistence = persistence;
        this.logger = logger;
    }

    /** {@inheritDoc} */
    @Override
    public void initialize(JavaPlugin plugin) {
        lifecycle.register(() -> new Run(lifecycle, workshop, execution, containers, items, persistence, logger),
                run -> plugin.getServer().getPluginManager().registerEvents(this, plugin));
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        lifecycle.close();
        settings.clear();
    }

    /** {@inheritDoc} */
    @Override
    public void removing(MachineRef ref, IWorkshopEdit edit) {
        settings.removing(ref, edit);
    }

    /** 启动补扫完成后只唤醒曾经报价的仓，自动开关仍按当前状态判定。 */
    @Override
    public void ready() {
        var run = lifecycle.current();
        if (run != null && workshop.ready()) {
            for (var owner : Set.copyOf(run.initial.keySet())) {
                run.retryFirst(owner);
            }
        }
    }

    /** 收到通知时重新读目录，迟到的卸载或修改不能覆盖后续加载的状态。 */
    @Override
    public void changed(MachineRef ref, Change change) {
        var run = lifecycle.current();
        if (run == null) {
            return;
        }
        if (workshop.ready()) {
            run.retryFirst(ref.ownerId());
        }
        run.signal(ref, false);
        boolean online = workshop.online(ref) && ref.equals(workshop.find(ref.instanceId()));
        if (ref.type().equals(COLLECTOR)) {
            run.target(ref);
        }
        if (!online) {
            run.problems.remove(ref.instanceId());
            return;
        }
        if (workshop.pending(ref)) {
            return;
        }
        var routes = new NetworkRoutes(workshop, ref);
        if (!ref.equals(routes.find(ref.instanceId()))) {
            return;
        }
        if (ref.type().equals(PLANTER)) {
            if (routes.binding(ref).firstLoad()) {
                run.firstLoad(ref);
                return;
            }
            var collector = routes.find(routes.binding(ref).collector());
            if (collector != null && workshop.offer(ref) != null) {
                run.kick(routes, collector);
            } else {
                run.problems.remove(ref.instanceId());
            }
        } else if (ref.type().equals(COLLECTOR)) {
            run.kick(routes, ref);
        } else if (ref.type().equals(SILO)) {
            run.mark(ref.instanceId(), () -> run.delivery.deliver(ref));
        } else if (ref.type().equals(HUB)) {
            run.network(routes, ref);
        }
    }

    /** 玩家已通过原窗口的实时授权，仍由每笔事务复核其登录和入口。 */
    CompletionStage<List<DeliveryRound.Line>> collect(MachineRef entry, FoliaOnlinePlayerRef player, UUID clickId,
                                                       MachineRef hub) {
        return lifecycle.requireReady().delivery.collect(entry, player, clickId, hub);
    }

    /**
     * 背包页还依赖玩家槽位。盆首页自行处理机器变化，只订阅额外的物流受阻信息。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    enum View {
        MACHINES, BACKPACK, SHIPMENT
    }

    /** @param event 只在玩家正在选物或确认改品时通知重读真实储物槽 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onSlotChange(PlayerInventorySlotChangeEvent event) {
        int slot = event.getSlot();
        if (slot >= 0 && slot < 36) {
            invalidate(event.getPlayer().getUniqueId(), true);
        }
    }

    /** @param event 传送后由菜单在实体域重新检查操作距离和所在世界 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        invalidate(event.getPlayer().getUniqueId(), false);
    }

    /** @param event 切换旁观模式后不保留可操作的旧页面 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onModeChange(PlayerGameModeChangeEvent event) {
        invalidate(event.getPlayer().getUniqueId(), false);
    }

    private void invalidate(UUID owner, boolean inventoryOnly) {
        var run = lifecycle.current();
        if (run != null) {
            for (var observer : run.observers.getOrDefault(owner, Set.of())) {
                if (!inventoryOnly || observer.view() == View.BACKPACK) {
                    observer.refresh().run();
                }
            }
        }
    }

    /** 订阅只持有实例和不可变的页面身份。 */
    AutoCloseable watch(MachineRef entry, View view, Runnable refresh) {
        var run = lifecycle.requireReady();
        var observer = new Observation(entry, view, refresh);
        run.observers.compute(entry.ownerId(), (owner, current) -> {
            var next = current == null ? new HashSet<Observation>() : new HashSet<>(current);
            next.add(observer);
            return Set.copyOf(next);
        });
        return () -> run.observers.computeIfPresent(entry.ownerId(), (owner, current) -> {
            var next = new HashSet<>(current);
            next.remove(observer);
            return next.isEmpty() ? null : Set.copyOf(next);
        });
    }

    @Nullable String problem(MachineRef planter) {
        var run = lifecycle.current();
        return run == null ? "unsettled" : run.problems.get(planter.instanceId());
    }

    /**
     * 回调只通知对应观察页重画，不捕获玩家或方块。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Observation(MachineRef entry, View view, Runnable refresh) {
    }

    /**
     * 队列、订阅与上次受阻原因均按本轮启用隔离。实例目录是唯一可恢复的关系依据。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private static final class Run {
        private final RegistrationSlot<Run> lifecycle;
        private final IWorkshop workshop;
        private final FoliaExecutionService execution;
        private final ContainerTarget containers;
        private final ILogger logger;
        private final Map<UUID, Set<Observation>> observers = new ConcurrentHashMap<>();
        private final Map<UUID, String> problems = new ConcurrentHashMap<>();
        private final Map<UUID, Set<MachineRef>> initial = new ConcurrentHashMap<>();
        private final Map<MachineRef, ContainerSeal.Ref> endpoints = new HashMap<>();
        private final Map<ContainerSeal.Ref, Set<MachineRef>> recipients = new HashMap<>();
        private final Map<UUID, Boolean> active = new HashMap<>();
        private final DeliveryRound delivery;

        private Run(RegistrationSlot<Run> lifecycle, IWorkshop workshop, FoliaExecutionService execution,
                    ContainerTarget containers, IFoliaItemRegistry items, FoliaBlockPersistence persistence,
                    ILogger logger) {
            this.lifecycle = lifecycle;
            this.workshop = workshop;
            this.execution = execution;
            this.containers = containers;
            this.logger = logger;
            delivery = new DeliveryRound(workshop, execution, containers, items, persistence,
                    this::feedback, this::observeFirst);
        }

        /** 只记录本轮的受阻原因。已实交或已取空时撤销旧提示。 */
        private void feedback(DeliveryRound.Line line) {
            if (lifecycle.current() == this) {
                var id = line.planter().instanceId();
                if (line.reason() == null || "empty".equals(line.reason())) {
                    problems.remove(id);
                } else {
                    problems.put(id, line.reason());
                }
                signal(line.planter(), true);
            }
        }

        /** 报价前登记。补扫、混品、到期空盆及同主加载集合变化均可使本次首件判断失效。 */
        private void observeFirst(MachineRef silo) {
            if (lifecycle.current() == this) {
                initial.compute(silo.ownerId(), (owner, previous) -> {
                    var next = previous == null ? new HashSet<MachineRef>() : new HashSet<>(previous);
                    next.add(silo);
                    return Set.copyOf(next);
                });
            }
        }

        /** 一次唤醒取走该主人的待定仓，仍未定品的仓会在下一次有效报价时重新登记。 */
        private void retryFirst(UUID owner) {
            var targets = initial.remove(owner);
            if (targets != null) {
                for (var silo : targets) {
                    if (workshop.online(silo)) {
                        mark(silo.instanceId(), () -> delivery.deliver(silo));
                    }
                }
            }
        }

        /** 授权只在初次放置时自动选择。不同去向必须等待玩家在盆前指定。 */
        private void firstLoad(MachineRef planter) {
            var request = WorkshopRequest.of(UUID.randomUUID(), "logistics.first_load");
            workshop.submit(planter, request, edit -> {
                if (lifecycle.current() != this || !edit.read(planter, KEY, Binding.class, Binding.NEW).firstLoad()) {
                    return completedFuture(0);
                }
                var routes = new NetworkRoutes(workshop, planter);
                var candidate = routes.successor(planter, null, null, containers::problem);
                if (candidate != null && !edit.require(candidate, workshop.revision(candidate), false)) {
                    return completedFuture(0);
                }
                edit.write(planter, KEY, candidate == null ? Binding.AVAILABLE : new Binding(candidate));
                return completedFuture(1);
            }).whenComplete((ignored, failure) -> report(planter.instanceId(), failure));
        }

        private void signal(MachineRef ref, boolean extra) {
            for (var observer : observers.getOrDefault(ref.ownerId(), Set.of())) {
                if (observer.entry().position().worldId().equals(ref.position().worldId())
                        && (observer.view() != View.SHIPMENT || extra && observer.entry().equals(ref))) {
                    observer.refresh().run();
                }
            }
        }

        /** 订阅先于首次交付，重放及改向不会让旧箭头继续收到回调。 */
        private synchronized void target(MachineRef collector) {
            if (lifecycle.current() != this) {
                return;
            }
            var next = workshop.online(collector) && collector.equals(workshop.find(collector.instanceId()))
                    ? workshop.read(collector, KEY, NetworkRoutes.Collector.class,
                    NetworkRoutes.Collector.EMPTY).container() : null;
            var previous = endpoints.get(collector);
            if (previous != null && !previous.equals(next)) {
                containers.unwatch(collector);
                endpoints.remove(collector);
                var consumers = recipients.get(previous);
                consumers.remove(collector);
                if (consumers.isEmpty()) {
                    recipients.remove(previous);
                }
            }
            if (next != null && !next.equals(previous)) {
                endpoints.put(collector, next);
                recipients.computeIfAbsent(next, ignored -> new HashSet<>()).add(collector);
                containers.watch(collector, next, this::wake);
            }
        }

        private void wake(ContainerSeal.Ref ref) {
            mark(ref.instanceId(), () -> {
                List<MachineRef> current;
                synchronized (this) {
                    current = List.copyOf(recipients.getOrDefault(ref, Set.of()));
                }
                return delivery.deliver(ref, current).thenRun(() -> {
                    if (lifecycle.current() != this) {
                        return;
                    }
                    // 同箱可能有多名放置人。未打开菜单时无需重建线路，有观察者时每页只发一次通知。
                    for (var owner : current.stream().map(MachineRef::ownerId).distinct().toList()) {
                        for (var observer : observers.getOrDefault(owner, Set.of())) {
                            var entry = observer.entry();
                            if (!entry.position().worldId().equals(ref.position().worldId())) {
                                continue;
                            }
                            observer.refresh().run();
                        }
                    }
                });
            });
        }

        /** 不因中枢离线而启用旧箭头，单机贴仓始终独立于网络开关。 */
        private void kick(NetworkRoutes routes, MachineRef collector) {
            if (!workshop.online(collector) || workshop.pending(collector)) {
                return;
            }
            var local = routes.collector(collector);
            var hub = routes.find(local.hub());
            var silo = routes.find(local.silo());
            if (hub != null) {
                network(routes, hub);
            } else if (silo != null) {
                mark(silo.instanceId(), () -> delivery.deliver(silo));
            } else if (local.container() != null) {
                target(collector);
                wake(local.container());
            }
        }

        private void network(NetworkRoutes routes, MachineRef hub) {
            if (!workshop.online(hub) || !routes.hub(hub).automatic()) {
                return;
            }
            var rules = routes.hub(hub);
            var choices = new HashSet<>(rules.products().values());
            if (rules.fallback() != null) {
                choices.add(rules.fallback());
            }
            for (var choice : choices) {
                var silo = routes.selected(hub, choice);
                if (silo != null) {
                    mark(silo.instanceId(), () -> delivery.deliver(silo));
                }
            }
        }

        /** 临界段内仅维护合并标记。异步任务不借用发出通知的主人队列。 */
        private void mark(UUID id, Supplier<CompletionStage<Void>> action) {
            synchronized (this) {
                if (lifecycle.current() != this) {
                    return;
                }
                if (active.put(id, active.containsKey(id)) != null) {
                    return;
                }
            }
            start(id, action);
        }

        private void start(UUID id, Supplier<CompletionStage<Void>> action) {
            execution.supplyAsync(() -> lifecycle.current() == this ? action.get() : completedFuture((Void) null))
                    .thenCompose(work -> work)
                    .whenComplete((ignored, failure) -> {
                        report(id, failure);
                        synchronized (this) {
                            if (lifecycle.current() != this || !Boolean.TRUE.equals(active.remove(id))) {
                                return;
                            }
                            active.put(id, false);
                        }
                        start(id, action);
                    });
        }

        private void report(UUID id, @Nullable Throwable failure) {
            if (failure instanceof CompletionException && failure.getCause() != null) {
                failure = failure.getCause();
            }
            if (lifecycle.current() == this && failure != null && !(failure instanceof CancellationException)) {
                logger.error("工坊物流", "处理目标 " + id + " 时失败，保留已确认的实交结果。", failure);
            }
        }

        private synchronized void close() {
            delivery.close();
            endpoints.keySet().forEach(containers::unwatch);
            endpoints.clear();
            recipients.clear();
            active.clear();
            observers.clear();
            problems.clear();
            initial.clear();
        }
    }
}
