package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.KeyedStageQueue;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Path;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Permit;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Quote;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Route;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Stamp;
import org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingProduct;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.COLLECTOR;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.BY_POSITION;

/**
 * 按单品仓实例或箱桶所在的原生区块排队，再进入各自的主人事务。每个出口单独结算，共用仓的轮转与首件裁决。
 * 本对象只存本次生命周期的排队状态，不持有任何物品或游戏对象。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
final class DeliveryRound implements AutoCloseable {
    private final IWorkshop workshop;
    private final FoliaExecutionService execution;
    private final ContainerTarget containers;
    private final IFoliaItemRegistry items;
    private final Consumer<Line> feedback;
    private final Consumer<MachineRef> observeFirst;
    private final Consumer<MachineRef> notifyDelivery;
    private final Map<MachineRef, Map<Permit, Integer>> receipts = new ConcurrentHashMap<>();
    private final KeyedStageQueue<UUID> silos = new KeyedStageQueue<>();
    private final FoliaBlockPersistence persistence;
    private volatile boolean closed;

    DeliveryRound(IWorkshop workshop, FoliaExecutionService execution, ContainerTarget containers,
                  IFoliaItemRegistry items, FoliaBlockPersistence persistence, Consumer<Line> feedback,
                  Consumer<MachineRef> observeFirst, Consumer<MachineRef> notifyDelivery) {
        this.workshop = workshop;
        this.execution = execution;
        this.containers = containers;
        this.items = items;
        this.persistence = persistence;
        this.feedback = feedback;
        this.observeFirst = observeFirst;
        this.notifyDelivery = notifyDelivery;
    }

    /**
     * 保留交付时核实的来源和目标。待核不计件，只有本笔回执决定实收及余量。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.8.0
     * @version MC-1.11.0
     */
    record Line(MachineRef planter, Transfer.@Nullable Offer offer, @Nullable Path path, int sent,
                @Nullable String reason) {
        static Line held(MachineRef planter, Transfer.@Nullable Offer offer, @Nullable String reason) {
            return new Line(planter, offer, null, 0, reason);
        }

        static Line held(Quote quote, @Nullable String reason) {
            return new Line(quote.planter(), quote.offer(), quote.path(), 0, reason);
        }

        int remaining() {
            return offer == null || "unsettled".equals(reason) ? 0 : offer.available() - sent;
        }

        /** 部分成交会生成新的来源修订，旧拒绝则只对原报价有效。 */
        boolean matches(Transfer.@Nullable Offer current) {
            if (current == null || offer == null) {
                return false;
            }
            return sent == 0 ? current.equals(offer)
                    : current.revision() == offer.revision() + 1 && current.available() == remaining()
                    && current.sample().equals(offer.sample());
        }

        /** 计划量不参与扣账，拒绝时保留现场原因，部分成交时仅上报真实差额。 */
        Line settled(Transfer result) {
            return switch (result.status()) {
                case UNCERTAIN -> new Line(planter, offer, path, 0, "unsettled");
                case REJECTED -> new Line(planter, offer, path, 0, reason == null ? "recheck" : reason);
                case COMMITTED -> new Line(planter, offer, path, result.amount(),
                        remaining() > result.amount() ? "sink_full" : null);
            };
        }
    }

    /**
     * 远端手动汇收仅在本次任务中放行这一张网，不能顺带发送独立单机的存货。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Manual(MachineRef entry, FoliaOnlinePlayerRef player, UUID clickId, MachineRef hub) {
    }

    /** 在操作者实体域确定要查看的范围。后续每次交付都按新报价和当前接入复核。 */
    CompletionStage<List<Line>> collect(MachineRef entry, FoliaOnlinePlayerRef player, UUID clickId, MachineRef hub) {
        var routes = new NetworkRoutes(workshop, entry);
        if (!entry.ownerId().equals(player.uuid()) || !entry.equals(routes.find(entry.instanceId()))
                || !hub.equals(routes.network(entry)) || !workshop.online(hub) || workshop.pending(hub)) {
            return completedFuture(List.of());
        }
        var manual = new Manual(entry, player, clickId, hub);
        var summary = new LinkedHashMap<MachineRef, Line>();
        var groups = new LinkedHashMap<MachineRef, List<MachineRef>>();
        for (var collector : routes.members(hub, COLLECTOR)) {
            for (var planter : routes.sources(collector)) {
                var quote = routes.quote(workshop, items, planter, workshop.offer(planter), hub.instanceId());
                var path = quote.path();
                summary.put(planter, Line.held(quote, path.reason()));
                if (path.reason() == null && path.silo() != null && quote.offer() != null) {
                    groups.computeIfAbsent(path.silo(), ignored -> new ArrayList<>()).add(planter);
                }
            }
        }
        CompletionStage<Void> chain = completedFuture(null);
        for (var group : groups.entrySet()) {
            var silo = group.getKey();
            var sources = List.copyOf(group.getValue());
            chain = chain.thenCompose(ignored -> silos.submit(silo.instanceId(),
                    () -> intoSilo(silo, sources, manual, summary, Map.of())));
        }
        return chain.thenApply(ignored -> summary.values().stream()
                .sorted((a, b) -> BY_POSITION.compare(a.planter(), b.planter())).toList());
    }

    /**
     * 持续动作在进入仓队列前固定控制许可与加载代次。试送没有许可，只认确认时的三端前像。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private record Pickup(Route route, @Nullable UUID permit, Map<MachineRef, Stamp> stamps) {
    }

    /** 人工预览和后台排队都在跨域前截取三端，禁止卸载后继续使用旧任务。 */
    static Map<MachineRef, Stamp> stamps(IWorkshop workshop, Route route) {
        var result = new LinkedHashMap<MachineRef, Stamp>();
        for (var ref : List.of(route.source(), route.collector(), route.silo())) {
            result.put(ref, new Stamp(workshop.revision(ref), workshop.loadEpoch(ref)));
        }
        return Map.copyOf(result);
    }

    /** 先登记本笔在线前提，再核对排队前加载代次。自动轮按实存重算，手动确认不能偷换前像。 */
    static boolean bind(IWorkshop workshop, IWorkshopEdit edit, Map<MachineRef, Stamp> stamps, boolean exact) {
        for (var entry : stamps.entrySet()) {
            var ref = entry.getKey();
            var stamp = entry.getValue();
            if (stamp.epoch() < 0 || !edit.require(ref, exact ? stamp.revision() : workshop.revision(ref), true)
                    || workshop.loadEpoch(ref) != stamp.epoch()) {
                return false;
            }
        }
        return true;
    }

    /** 装卸时不把待核、未登记或离线实物当作空口。 */
    static @Nullable String offline(IWorkshop workshop, Route route) {
        for (var ref : List.of(route.source(), route.collector(), route.silo())) {
            if (workshop.pending(ref)) {
                return "unsettled";
            }
            if (!workshop.online(ref)) {
                return "unloaded";
            }
        }
        return null;
    }

    /** 只缓存本轮该许可下已成交的最近数量。暂停仍可查原回执，恢复换号后不再沿用。 */
    int lastSent(Permit permit) {
        var observed = receipts.get(permit.route().collector());
        return observed == null ? 0 : observed.getOrDefault(new Permit(permit.id(), permit.route(), true), 0);
    }

    /** 撤销或更换许可时只移除有关的回执，不清除仍在原许可下的其他线路。 */
    void forgetRevoked(MachineRef collector, NetworkRoutes routes) {
        receipts.computeIfPresent(collector, (key, previous) -> {
            var next = new LinkedHashMap<Permit, Integer>();
            for (var active : routes.collections(key)) {
                var line = new Permit(active.id(), active.route(), true);
                var amount = previous.get(line);
                if (amount != null) {
                    next.put(line, amount);
                }
            }
            return next.isEmpty() ? null : Map.copyOf(next);
        });
    }

    /** 试送仍从本人正在操作的收集器入账，仅实际搬一件，无持续权。 */
    CompletionStage<Transfer> tryOne(Route route, Map<MachineRef, Stamp> stamps, FoliaOnlinePlayerRef actor,
                                     WorkshopRequest request) {
        var pickup = new Pickup(route, null, stamps);
        return silos.submit(route.silo().instanceId(), () -> workshop.submit(route.collector(), actor, request,
                edit -> quoteSilo(edit, route.silo(), route.source(), null, pickup, new AtomicReference<>())))
                .exceptionally(failure -> {
                    var cause = TaskFuture.unwrapException(failure);
                    if (cause instanceof CancellationException) {
                        throw new RejectedExecutionException("试送队列已关闭，须按原号核实结果。", cause);
                    }
                    throw new CompletionException(cause);
                });
    }

    /** 在实体或仓区域验证已选品样。只保存许可时允许空出口和已满的同品仓。 */
    @Nullable String problem(NetworkRoutes routes, Route route, Transfer.@Nullable Offer offer,
                             SiloStock stock, boolean moving) {
        if (!matches(route, offer) || stock.sample() != null && !route.sample().similar(stock.sample())) {
            return "mismatch";
        }
        if (!moving) {
            return null;
        }
        if (offer == null) {
            return "empty";
        }
        if (stock.sample() == null) {
            if (!workshop.ready()) {
                return "recovering";
            }
            return firstProblem(routes, route.silo(), offer, null, null, new LinkedHashMap<>());
        }
        return stock.intake(offer).reason();
    }

    /** 自动送货只处理本次目标。无进展时不再触发自身。 */
    CompletionStage<Void> deliver(MachineRef silo) {
        if (closed || !workshop.online(silo) || workshop.pending(silo)) {
            return completedFuture(null);
        }
        var pickups = new LinkedHashMap<MachineRef, Pickup>();
        var snapshot = new NetworkRoutes(workshop, silo);
        for (var permit : snapshot.collections(silo)) {
            var route = permit.route();
            if (active(snapshot, permit) && workshop.offer(route.source()) != null) {
                pickups.put(route.source(), new Pickup(route, permit.id(), stamps(workshop, route)));
            }
        }
        return silos.submit(silo.instanceId(), () -> {
            if (closed || !workshop.online(silo) || workshop.pending(silo)) {
                return completedFuture(null);
            }
            var routes = new NetworkRoutes(workshop, silo);
            var offers = routes.feeding(silo).stream().filter(c -> {
                var hub = routes.network(c);
                return workshop.online(c) && !workshop.pending(c)
                        && (hub == null || workshop.online(hub) && routes.hub(hub).automatic());
            }).flatMap(c -> routes.sources(c).stream())
                    .map(workshop::offer).filter(Objects::nonNull).toList();
            if (offers.isEmpty() && pickups.isEmpty()) {
                return completedFuture(null);
            }
            var network = routes.network(silo);
            var stock = workshop.read(silo, SiloStock.KEY, SiloStock.class, SiloStock.EMPTY);
            boolean full = stock.sample() != null && stock.amount() == stock.limit();
            if (pickups.isEmpty() && !full && (network == null || routes.hub(network).products().isEmpty())) {
                return intoSilo(silo, offers.stream().map(Transfer.Offer::ref).toList(), null, null, Map.of());
            }
            // 筛掉他仓产品。已满的仓只刷新原因，等腾位通知再实交，避免每次变化都落拒绝回执。
            var sources = new ArrayList<MachineRef>();
            return execution.runAtBlock(silo.position(), block -> {
                if (!full) {
                    for (var pickup : pickups.values()) {
                        var route = pickup.route();
                        var offer = workshop.offer(route.source());
                        if (offer != null && active(routes, new Permit(pickup.permit(), route, true))
                                && matches(route, offer) && stock.intake(offer).amount() > 0) {
                            sources.add(route.source());
                        }
                    }
                }
                for (var offer : offers) {
                    var quote = routes.quote(workshop, items, offer.ref(), offer, null);
                    var path = quote.path();
                    if (path.reason() != null || !silo.equals(path.silo())) {
                        continue;
                    }
                    if (full) {
                        feedback.accept(Line.held(quote, stock.intake(offer).reason()));
                    } else {
                        sources.add(offer.ref());
                    }
                }
            }).thenCompose(ignored -> closed || sources.isEmpty() ? completedFuture(null)
                    : intoSilo(silo, sources, null, null, pickups));
        });
    }

    /** 游标必须在目标队列内读取，避免并发两次汇收都从同一盆起步。 */
    private CompletionStage<Void> intoSilo(MachineRef silo, List<MachineRef> sources, @Nullable Manual manual,
                                            @Nullable Map<MachineRef, Line> summary, Map<MachineRef, Pickup> pickups) {
        if (closed || !workshop.online(silo) || workshop.pending(silo)) {
            if (summary != null) {
                String reason = workshop.pending(silo) ? "unsettled" : "unloaded";
                sources.forEach(p -> summary.put(p, Line.held(p, workshop.offer(p), reason)));
            }
            return completedFuture(null);
        }
        var stock = workshop.read(silo, SiloStock.KEY, SiloStock.class, SiloStock.EMPTY);
        CompletionStage<Void> sequence = completedFuture(null);
        for (var planter : NetworkRoutes.rotate(sources, stock.last())) {
            sequence = sequence.thenCompose(ignored -> {
                if (closed || !workshop.online(planter) || workshop.pending(planter)) {
                    if (summary != null) {
                        summary.put(planter, closed ? Line.held(planter, null, "unloaded") : unavailable(planter));
                    }
                    return completedFuture(null);
                }
                var pickup = pickups.get(planter);
                if (pickup != null) {
                    return dispatch(pickup);
                }
                var initial = Line.held(planter, workshop.offer(planter), "revoked");
                var line = new AtomicReference<>(initial);
                Function<IWorkshopEdit, CompletionStage<Integer>> work = edit ->
                        quoteSilo(edit, silo, planter, manual, null, line);
                // 一次手动点击可覆盖多盆，每盆只认这个点击派生的原号，不随轮转顺序或后续产量变化。
                var source = planter.instanceId().toString();
                var request = manual == null
                        ? WorkshopRequest.of(UUID.randomUUID(), "logistics.automatic", source, silo.instanceId().toString())
                        : WorkshopRequest.of(UUID.nameUUIDFromBytes((manual.clickId() + "/" + source)
                                .getBytes(StandardCharsets.UTF_8)), "logistics.collect", source,
                                manual.hub().instanceId().toString(), silo.instanceId().toString());
                var result = manual == null ? workshop.submit(planter, request, work)
                        : workshop.submit(manual.entry(), manual.player(), request, work);
                return result.thenAccept(receipt -> settle(initial, line.get(), receipt, summary));
            });
        }
        return sequence;
    }

    /** 账本重放旧成交时没有进入本次报价，不能拿新产量计算余量或重复通知。改道也不覆盖新目标的反馈。 */
    private void settle(Line initial, @Nullable Line quoted, Transfer receipt, @Nullable Map<MachineRef, Line> summary) {
        if (quoted == null || quoted == initial && receipt.status() == Transfer.Status.COMMITTED) {
            return;
        }
        var settled = quoted.settled(receipt);
        if (summary != null) {
            summary.put(settled.planter(), settled);
        }
        if (!closed) {
            feedback.accept(settled);
        }
    }

    /** 队列中撤机、卸载和待核均可能使实物报价消失，只有仍可读取的空盆才提示无货。 */
    private Line unavailable(MachineRef planter) {
        if (!planter.equals(workshop.find(planter.instanceId()))) {
            return Line.held(planter, null, "revoked");
        }
        if (workshop.pending(planter)) {
            return Line.held(planter, null, "unsettled");
        }
        return Line.held(planter, null, workshop.online(planter) ? "empty" : "unloaded");
    }

    /** 解析失败的旧许可只停其本线，不授予按载体或按配方猜测的替代品。 */
    private static boolean matches(Route route, Transfer.@Nullable Offer offer) {
        try {
            return ProcessingProduct.matches(route.source().type(), route.sample())
                    && (offer == null || route.sample().similar(offer.sample()));
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    /** 自动交付和首件候选使用相同的控制权与在线条件。 */
    private boolean active(NetworkRoutes routes, Permit permit) {
        return permit.enabled() && routes.unique(permit) && routes.connected(permit.route())
                && offline(workshop, permit.route()) == null;
    }

    /** 实收后才更新本次运行的回执，旧许可的迟到结果不归给新线。 */
    private CompletionStage<Void> dispatch(Pickup pickup) {
        var route = pickup.route();
        var source = route.source();
        var permit = new Permit(Objects.requireNonNull(pickup.permit()), route, true);
        var sample = route.sample();
        var request = WorkshopRequest.of(UUID.randomUUID(), "logistics.product", source.instanceId().toString(),
                route.collector().instanceId().toString(), route.silo().instanceId().toString(), permit.id().toString(),
                Integer.toString(sample.format()), sample.encoded(), Integer.toString(sample.maxStackSize()));
        return workshop.submit(source, request, edit -> quoteSilo(edit, route.silo(), source, null, pickup,
                new AtomicReference<>())).thenAccept(receipt -> {
            if (!closed && receipt.status() == Transfer.Status.COMMITTED) {
                var current = receipts.compute(route.collector(), (key, previous) -> {
                    if (closed || !key.equals(workshop.find(key.instanceId()))) {
                        return null;
                    }
                    var stored = workshop.read(key, NetworkRoutes.CollectionPermits.KEY,
                            NetworkRoutes.CollectionPermits.class, NetworkRoutes.CollectionPermits.EMPTY);
                    var matching = stored.entries().get(source.instanceId());
                    if (matching == null || !matching.id().equals(permit.id())) {
                        return previous;
                    }
                    var next = previous == null ? new LinkedHashMap<Permit, Integer>() : new LinkedHashMap<>(previous);
                    next.put(permit, receipt.amount());
                    return Map.copyOf(next);
                });
                if (!closed && current != null && current.containsKey(permit)) {
                    notifyDelivery.accept(source);
                }
            }
        });
    }

    /**
     * 同一仓的候选只在仓区域或玩家预览域比品。手收只额外放行本人点选的网络，
     * 试送只增加本次来源。空口仍将结算截止点绑定到事务，防止即将产出的异品被跳过。
     */
    private @Nullable String firstProblem(NetworkRoutes routes, MachineRef silo, Transfer.Offer offer,
                                           @Nullable UUID manualHub, @Nullable IWorkshopEdit edit,
                                           Map<MachineRef, Long> related) {
        for (var collector : routes.feeding(silo)) {
            if (!workshop.online(collector) || workshop.pending(collector)) {
                continue;
            }
            var hub = routes.network(collector);
            if (hub != null && (!workshop.online(hub) || workshop.pending(hub)
                    || !routes.hub(hub).automatic() && !hub.instanceId().equals(manualHub))) {
                continue;
            }
            for (var other : routes.sources(collector)) {
                if (other.equals(offer.ref()) || !workshop.online(other) || workshop.pending(other)) {
                    continue;
                }
                var available = workshop.offer(other);
                if (available == null && edit != null) {
                    available = edit.offer(other);
                }
                if (available == null) {
                    continue;
                }
                var path = routes.quote(workshop, items, other, available, manualHub).path();
                if (path.reason() == null && silo.equals(path.silo())) {
                    if (!offer.sample().similar(available.sample())) {
                        return "untyped";
                    }
                    if (edit != null && !available.equals(edit.offer(other))) {
                        return "recheck";
                    }
                    path.include(related);
                }
            }
        }
        for (var permit : routes.collections(silo)) {
            var route = permit.route();
            if (route.source().equals(offer.ref()) || !active(routes, permit)) {
                continue;
            }
            var other = edit == null ? workshop.offer(route.source()) : edit.offer(route.source());
            if (other != null && matches(route, other)) {
                if (!offer.sample().similar(other.sample())) {
                    return "untyped";
                }
                related.put(route.collector(), workshop.revision(route.collector()));
            }
        }
        return null;
    }

    /** 实仓、首件、扣取与入仓只走这一条路径。加工机不会进入栽培盆产品分类或手收反馈。 */
    private CompletionStage<Integer> quoteSilo(IWorkshopEdit edit, MachineRef silo, MachineRef source,
                                               @Nullable Manual manual, @Nullable Pickup pickup,
                                               AtomicReference<Line> line) {
        if (closed || !workshop.online(silo) || workshop.pending(silo)
                || !edit.require(silo, workshop.revision(silo), true)) {
            line.set(Line.held(source, workshop.offer(source), workshop.pending(silo) ? "unsettled" : "unloaded"));
            return completedFuture(0);
        }
        boolean trial = pickup != null && pickup.permit() == null;
        if (pickup != null && !bind(workshop, edit, pickup.stamps(), trial)) {
            return completedFuture(0);
        }
        var offer = edit.offer(source);
        if (offer == null) {
            line.set(unavailable(source));
            return completedFuture(0);
        }
        var stock = edit.read(silo, SiloStock.KEY, SiloStock.class, SiloStock.EMPTY);
        if (stock.sample() == null) {
            observeFirst.accept(silo);
        }
        boolean ready = stock.sample() != null || edit.requireLoadedSet();
        var routes = new NetworkRoutes(workshop, source);
        if (manual != null && (!manual.hub().equals(routes.network(manual.entry()))
                || !manual.hub().equals(routes.network(silo)))) {
            return completedFuture(0);
        }
        if (pickup != null) {
            var route = pickup.route();
            if (!routes.connected(route) || (trial ? routes.occupied(source)
                    : !active(routes, new Permit(pickup.permit(), route, true)))) {
                return completedFuture(0);
            }
        }
        UUID manualHub = manual == null ? null : manual.hub().instanceId();
        var accepted = new AtomicReference<SiloStock.Intake>();
        var related = new LinkedHashMap<MachineRef, Long>();
        return execution.runAtBlock(silo.position(), block -> {
            Quote quote = null;
            if (pickup == null) {
                quote = routes.quote(workshop, items, source, offer, manualHub);
                var path = quote.path();
                if (!silo.equals(path.silo()) || manual != null && !manual.hub().equals(path.hub())) {
                    line.set(manual == null ? null : Line.held(source, offer, "revoked"));
                    return;
                }
                if (path.reason() != null) {
                    line.set(Line.held(quote, path.reason()));
                    return;
                }
                path.include(related);
            } else if (!matches(pickup.route(), offer)) {
                return;
            }
            String problem = null;
            if (!ready) {
                problem = "recovering";
            } else if (stock.sample() == null) {
                problem = firstProblem(routes, silo, offer, manualHub, edit, related);
            }
            var intake = stock.intake(offer);
            if (quote != null) {
                line.set(Line.held(quote, problem == null ? intake.reason() : problem));
            }
            if (problem == null && intake.amount() > 0) {
                accepted.set(intake);
            }
        }).exceptionally(failure -> {
            if (!(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                throw new CompletionException(failure);
            }
            accepted.set(null);
            line.set(Line.held(source, offer, "unloaded"));
            return null;
        }).thenApply(ignored -> {
            var intake = accepted.get();
            if (closed || intake == null) {
                return 0;
            }
            for (var dependency : related.entrySet()) {
                if (!edit.require(dependency.getKey(), dependency.getValue(), true)) {
                    line.set(Line.held(source, offer, "revoked"));
                    return 0;
                }
            }
            int delivered = trial ? 1 : intake.amount();
            if (!edit.take(offer, delivered)) {
                return 0;
            }
            edit.write(silo, SiloStock.KEY, stock.received(offer.sample(), delivered, source));
            return delivered;
        });
    }

    /**
     * 不同放置人的箱桶与实物登记可能共用同一区块快照。队列覆盖试装、原生写入、终态与释放，
     * 避免后到的最后一件因区块占用被拒后再无唤醒。轮转游标仍只属于原封签。
     */
    CompletionStage<Void> deliver(ContainerSeal.Ref target, Collection<MachineRef> collectors) {
        return persistence.serialize(target.position(), () -> {
            if (closed || collectors.isEmpty()) {
                return completedFuture(null);
            }
            var sources = new LinkedHashMap<MachineRef, Line>();
            for (var collector : collectors) {
                if (workshop.online(collector) && !workshop.pending(collector)) {
                    var routes = new NetworkRoutes(workshop, collector);
                    if (collector.equals(routes.find(collector.instanceId()))
                            && target.equals(routes.collector(collector).container())) {
                        for (var planter : routes.sources(collector)) {
                            var offer = workshop.offer(planter);
                            if (offer != null) {
                                // 只确认直连封签，尚未试装。保存原报价和路径，异步失败时不可借用新报价。
                                var path = routes.path(workshop, planter, null, null);
                                sources.put(planter, new Line(planter, offer, path, 0, null));
                            }
                        }
                    }
                }
            }
            // 即使暂时空盆，也要核实换箱和授权变化，不能等有货时才撤下旧目标。
            return containers.cursor(target).thenCompose(result -> {
                if (result.value() == null) {
                    if (!closed) {
                        for (var source : sources.values()) {
                            feedback.accept(new Line(source.planter(), source.offer(), source.path(), 0,
                                    result.reason()));
                        }
                    }
                    return completedFuture(null);
                }
                var cursor = result.value().orElse(null);
                CompletionStage<Void> sequence = completedFuture(null);
                for (var planter : NetworkRoutes.rotate(List.copyOf(sources.keySet()), cursor)) {
                    var path = Objects.requireNonNull(sources.get(planter).path());
                    var collector = Objects.requireNonNull(path.collector());
                    sequence = sequence.thenCompose(ignored -> intoContainer(target, collector, planter));
                }
                return sequence;
            });
        });
    }

    /** 持久保留前只试装，改槽只发生在公共交付日志发放一次执行许可后。 */
    private CompletionStage<Void> intoContainer(ContainerSeal.Ref target, MachineRef collector, MachineRef planter) {
        if (closed || !workshop.online(collector) || !workshop.online(planter)) {
            return completedFuture(null);
        }
        var initial = Line.held(planter, workshop.offer(planter), "revoked");
        var line = new AtomicReference<>(initial);
        var request = WorkshopRequest.of(UUID.randomUUID(), "logistics.container", planter.instanceId().toString(),
                collector.instanceId().toString(), target.instanceId().toString(), target.type().name(),
                target.position().worldId().toString(), Integer.toString(target.position().x()),
                Integer.toString(target.position().y()), Integer.toString(target.position().z()));
        return workshop.submit(planter, request, edit -> {
            var offer = edit.offer(planter);
            if (offer == null) {
                line.set(unavailable(planter));
                return completedFuture(0);
            }
            if (closed || !edit.require(collector, workshop.revision(collector), true)) {
                return completedFuture(0);
            }
            var routes = new NetworkRoutes(workshop, planter);
            return execution.runAtBlock(target.position(), block -> {
                var quote = routes.quote(workshop, items, planter, offer, null);
                var path = quote.path();
                if (collector.equals(path.collector()) && target.equals(path.external())) {
                    line.set(Line.held(quote, path.reason()));
                } else {
                    line.set(null);
                }
            }).exceptionally(failure -> {
                if (!(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                    throw new CompletionException(failure);
                }
                line.set(Line.held(planter, offer, "unloaded"));
                return null;
            }).thenCompose(ignored -> {
                var current = line.get();
                if (closed || current == null || current.reason() != null) {
                    return completedFuture(0);
                }
                return containers.plan(collector, target, offer, edit.opId()).thenApply(check -> {
                    var quote = check.value();
                    line.set(new Line(planter, offer, current.path(), 0, check.reason()));
                    if (closed || quote == null || !edit.take(offer, quote.plan().amount())) {
                        return 0;
                    }
                    edit.external(quote.plan(), quote.endpoint());
                    return quote.plan().amount();
                });
            });
        }).thenAccept(receipt -> settle(initial, line.get(), receipt, null));
    }

    /** 关闭后取消尚未执行的轮次，已持久保留的操作由工坊公共账务收尾。 */
    @Override
    public void close() {
        closed = true;
        silos.close();
        receipts.clear();
    }
}
