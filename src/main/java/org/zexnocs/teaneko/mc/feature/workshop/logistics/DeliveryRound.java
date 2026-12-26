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
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterProduct;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.COLLECTOR;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.BY_POSITION;

/**
 * 按单品仓实例或箱桶所在的原生区块排队，再进入各自的主人事务。每盆单独结算一次，先前实交不受后续某盆失败影响。
 * 本对象只存本次生命周期的排队状态，不持有任何物品或游戏对象。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class DeliveryRound implements AutoCloseable {
    private final IWorkshop workshop;
    private final FoliaExecutionService execution;
    private final ContainerTarget containers;
    private final IFoliaItemRegistry items;
    private final Consumer<Line> feedback;
    private final Consumer<MachineRef> observeFirst;
    private final KeyedStageQueue<UUID> silos = new KeyedStageQueue<>();
    private final FoliaBlockPersistence persistence;
    private volatile boolean closed;

    DeliveryRound(IWorkshop workshop, FoliaExecutionService execution, ContainerTarget containers,
                  IFoliaItemRegistry items, FoliaBlockPersistence persistence, Consumer<Line> feedback,
                  Consumer<MachineRef> observeFirst) {
        this.workshop = workshop;
        this.execution = execution;
        this.containers = containers;
        this.items = items;
        this.persistence = persistence;
        this.feedback = feedback;
        this.observeFirst = observeFirst;
    }

    /**
     * 封存的交付标为待核，不把计划件数当作已送或剩余可取。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Line(MachineRef planter, @Nullable StackSample sample, int sent, int remaining, @Nullable String reason) {
        static Line held(MachineRef planter, Transfer.@Nullable Offer offer, @Nullable String reason) {
            return new Line(planter, offer == null ? null : offer.sample(), 0,
                    offer == null || "unsettled".equals(reason) ? 0 : offer.available(), reason);
        }

        Line settled(Transfer result) {
            return switch (result.status()) {
                case UNCERTAIN -> new Line(planter, sample, 0, 0, "unsettled");
                case REJECTED -> new Line(planter, sample, 0, remaining, reason == null ? "revoked" : reason);
                case COMMITTED -> new Line(planter, sample, result.amount(), remaining - result.amount(),
                        remaining > result.amount() ? "sink_full" : null);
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
                var offer = workshop.offer(planter);
                var path = routes.path(workshop, planter, offer == null ? null
                        : PlanterProduct.identify(items, offer.sample()), hub.instanceId());
                summary.put(planter, Line.held(planter, offer, path.reason()));
                if (path.reason() == null && path.silo() != null && offer != null) {
                    groups.computeIfAbsent(path.silo(), ignored -> new ArrayList<>()).add(planter);
                }
            }
        }
        CompletionStage<Void> chain = completedFuture(null);
        for (var group : groups.entrySet()) {
            var silo = group.getKey();
            var sources = List.copyOf(group.getValue());
            chain = chain.thenCompose(ignored -> silos.submit(silo.instanceId(),
                    () -> intoSilo(silo, sources, manual, summary)));
        }
        return chain.thenApply(ignored -> summary.values().stream()
                .sorted((a, b) -> BY_POSITION.compare(a.planter(), b.planter())).toList());
    }

    /** 自动送货只处理本次目标。无进展时不再触发自身。 */
    CompletionStage<Void> deliver(MachineRef silo) {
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
            if (offers.isEmpty()) {
                return completedFuture(null);
            }
            var network = routes.network(silo);
            if (network == null || routes.hub(network).products().isEmpty()) {
                return intoSilo(silo, offers.stream().map(Transfer.Offer::ref).toList(), null, null);
            }
            // 分仓网络的收集器有多个实际目标。先按不可变报价筛掉他仓产品，避免提交空操作和误登记首件等待。
            var sources = new ArrayList<MachineRef>();
            return execution.runAtBlock(silo.position(), block -> {
                for (var offer : offers) {
                    var product = PlanterProduct.identify(items, offer.sample());
                    var path = routes.path(workshop, offer.ref(), product, null);
                    if (path.reason() == null && silo.equals(path.silo())) {
                        sources.add(offer.ref());
                    }
                }
            }).thenCompose(ignored -> closed || sources.isEmpty() ? completedFuture(null)
                    : intoSilo(silo, sources, null, null));
        });
    }

    /** 游标必须在目标队列内读取，避免并发两次汇收都从同一盆起步。 */
    private CompletionStage<Void> intoSilo(MachineRef silo, List<MachineRef> sources, @Nullable Manual manual,
                                            @Nullable Map<MachineRef, Line> summary) {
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
                        summary.put(planter, Line.held(planter, null, workshop.pending(planter)
                                ? "unsettled" : "unloaded"));
                    }
                    return completedFuture(null);
                }
                var initial = Line.held(planter, workshop.offer(planter), "revoked");
                var line = new AtomicReference<>(initial);
                Function<IWorkshopEdit, CompletionStage<Integer>> work = edit ->
                        quoteSilo(edit, silo, planter, manual, line);
                // 一次手动点击可覆盖多盆，每盆只认这个点击派生的原号，不随轮转顺序或后续产量变化。
                var source = planter.instanceId().toString();
                var request = manual == null
                        ? WorkshopRequest.of(UUID.randomUUID(), "logistics.automatic", source, silo.instanceId().toString())
                        : WorkshopRequest.of(UUID.nameUUIDFromBytes((manual.clickId() + "/" + source)
                                .getBytes(StandardCharsets.UTF_8)), "logistics.collect", source,
                                manual.hub().instanceId().toString(), silo.instanceId().toString());
                var result = manual == null ? workshop.submit(planter, request, work)
                        : workshop.submit(manual.entry(), manual.player(), request, work);
                return result.thenAccept(receipt -> {
                    var quoted = line.get();
                    // 同一点击重查时账本直接返回旧成交，没有本次报价，不能从新产量再扣一次或重复通知。
                    if (quoted == initial && receipt.status() == Transfer.Status.COMMITTED) {
                        return;
                    }
                    if (quoted != null) {
                        var settled = quoted.settled(receipt);
                        if (summary != null) {
                            summary.put(planter, settled);
                        }
                        if (!closed) {
                            feedback.accept(settled);
                        }
                    }
                });
            });
        }
        return sequence;
    }

    /** 跨域只携带不可变报价。定品和组件核验回到实仓的区域，不借盆、收集器或中枢方块。 */
    private CompletionStage<Integer> quoteSilo(IWorkshopEdit edit, MachineRef silo, MachineRef planter,
                                               @Nullable Manual manual, AtomicReference<Line> line) {
        if (closed || !workshop.online(silo) || workshop.pending(silo)
                || !edit.require(silo, workshop.revision(silo), true)) {
            line.set(Line.held(planter, workshop.offer(planter), workshop.pending(silo) ? "unsettled" : "unloaded"));
            return completedFuture(0);
        }
        var offer = edit.offer(planter);
        if (offer == null) {
            line.set(Line.held(planter, null, "empty"));
            return completedFuture(0);
        }
        var stock = edit.read(silo, SiloStock.KEY, SiloStock.class, SiloStock.EMPTY);
        if (stock.sample() == null) {
            // 先登记唤醒再读就绪门闩，避免恰好错过补扫完成或空盆结算。手存定品不经过这里。
            observeFirst.accept(silo);
            if (!edit.requireLoadedSet()) {
                line.set(Line.held(planter, offer, "recovering"));
                return completedFuture(0);
            }
        }
        var routes = new NetworkRoutes(workshop, planter);
        if (manual != null && (!manual.hub().equals(routes.network(manual.entry()))
                || !manual.hub().equals(routes.network(silo)))) {
            return completedFuture(0);
        }
        UUID permit = manual == null ? null : manual.hub().instanceId();
        var candidates = new ArrayList<Transfer.Offer>();
        if (stock.sample() == null) {
            for (var collector : routes.feeding(silo)) {
                if (!workshop.online(collector) || workshop.pending(collector)) {
                    continue;
                }
                var hub = routes.network(collector);
                if (hub != null && (!workshop.online(hub) || workshop.pending(hub)
                        || !routes.hub(hub).automatic() && !hub.instanceId().equals(permit))) {
                    continue;
                }
                for (var other : routes.sources(collector)) {
                    if (!other.equals(planter) && workshop.online(other) && !workshop.pending(other)) {
                        // 空盆可能已有待结算的产品，须先绑定截止时间。有货时须先按产品排除其他仓的盆。
                        var available = workshop.offer(other);
                        if (available == null) {
                            available = edit.offer(other);
                        }
                        if (available != null) {
                            candidates.add(available);
                        }
                    }
                }
            }
        }
        var accepted = new AtomicReference<NetworkRoutes.Path>();
        var matching = new ArrayList<Transfer.Offer>();
        var related = new ArrayList<MachineRef>();
        return execution.runAtBlock(silo.position(), block -> {
            var path = routes.path(workshop, planter, PlanterProduct.identify(items, offer.sample()), permit);
            if (!silo.equals(path.silo()) || manual != null && !manual.hub().equals(path.hub())) {
                if (manual == null) {
                    line.set(null);
                }
                return;
            }
            if (path.reason() != null) {
                line.set(Line.held(planter, offer, path.reason()));
                return;
            }
            for (var other : candidates) {
                var route = routes.path(workshop, other.ref(), PlanterProduct.identify(items, other.sample()), permit);
                if (route.reason() == null && silo.equals(route.silo())) {
                    if (!offer.sample().similar(other.sample())) {
                        line.set(Line.held(planter, offer, "untyped"));
                        return;
                    }
                    matching.add(other);
                    related.add(Objects.requireNonNull(route.collector()));
                    if (route.hub() != null) {
                        related.add(route.hub());
                    }
                }
            }
            if (stock.room(offer.sample(), false) == 0) {
                line.set(Line.held(planter, offer, stock.amount() == stock.limit() ? "sink_full" : "mismatch"));
                return;
            }
            accepted.set(path);
        }).exceptionally(failure -> {
            if (!(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                throw new java.util.concurrent.CompletionException(failure);
            }
            // 仍在现场报价阶段，尚未登记扣货；明确未交时可继续处理其余独立的仓。
            accepted.set(null);
            line.set(Line.held(planter, offer, "unloaded"));
            return null;
        }).thenApply(ignored -> {
            var path = accepted.get();
            if (closed || path == null) {
                return 0;
            }
            for (var candidate : matching) {
                if (!candidate.equals(edit.offer(candidate.ref()))) {
                    return 0;
                }
            }
            related.add(Objects.requireNonNull(path.collector()));
            if (path.hub() != null) {
                related.add(path.hub());
            }
            for (var ref : related) {
                if (!edit.require(ref, workshop.revision(ref), true)) {
                    return 0;
                }
            }
            int limit = stock.sample() == null ? LogisticsContent.SILO_STACKS * offer.sample().maxStackSize() : stock.limit();
            int delivered = Math.min(offer.available(), limit - stock.amount());
            line.set(Line.held(planter, offer, stock.sample() == null ? "recheck" : null));
            if (!edit.take(offer, delivered)) {
                return 0;
            }
            edit.write(silo, SiloStock.KEY, stock.received(offer.sample(), delivered, planter));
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
            var sources = new LinkedHashMap<MachineRef, MachineRef>();
            for (var collector : collectors) {
                if (workshop.online(collector) && !workshop.pending(collector)) {
                    var routes = new NetworkRoutes(workshop, collector);
                    if (collector.equals(routes.find(collector.instanceId()))
                            && target.equals(routes.collector(collector).container())) {
                        for (var planter : routes.sources(collector)) {
                            if (workshop.offer(planter) != null) {
                                sources.put(planter, collector);
                            }
                        }
                    }
                }
            }
            // 即使暂时空盆，也要核实换箱和授权变化，不能等有货时才撤下旧目标。
            return containers.cursor(target).thenCompose(result -> {
                if (result.value() == null) {
                    sources.keySet().forEach(ref -> feedback.accept(Line.held(ref, workshop.offer(ref),
                            result.reason())));
                    return completedFuture(null);
                }
                var cursor = result.value().orElse(null);
                CompletionStage<Void> sequence = completedFuture(null);
                for (var planter : NetworkRoutes.rotate(List.copyOf(sources.keySet()), cursor)) {
                    sequence = sequence.thenCompose(ignored -> intoContainer(target, sources.get(planter), planter));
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
        var line = new AtomicReference<>(Line.held(planter, workshop.offer(planter), "revoked"));
        var request = WorkshopRequest.of(UUID.randomUUID(), "logistics.container", planter.instanceId().toString(),
                collector.instanceId().toString(), target.instanceId().toString(), target.type().name(),
                target.position().worldId().toString(), Integer.toString(target.position().x()),
                Integer.toString(target.position().y()), Integer.toString(target.position().z()));
        return workshop.submit(planter, request, edit -> {
            var offer = edit.offer(planter);
            if (closed || offer == null || !edit.require(collector, workshop.revision(collector), true)) {
                return completedFuture(0);
            }
            var routes = new NetworkRoutes(workshop, planter);
            var path = routes.path(workshop, planter, null, null);
            if (!collector.equals(path.collector()) || !target.equals(path.external()) || path.reason() != null) {
                return completedFuture(0);
            }
            return containers.plan(collector, target, offer, edit.opId()).thenApply(check -> {
                var quote = check.value();
                line.set(Line.held(planter, offer, check.reason()));
                if (closed || quote == null || !edit.take(offer, quote.plan().amount())) {
                    return 0;
                }
                edit.external(quote.plan(), quote.endpoint());
                return quote.plan().amount();
            });
        }).thenAccept(receipt -> {
            if (!closed) {
                feedback.accept(line.get().settled(receipt));
            }
        });
    }

    /** 关闭后取消尚未执行的轮次，已持久保留的操作由工坊公共账务收尾。 */
    @Override
    public void close() {
        closed = true;
        silos.close();
    }
}
