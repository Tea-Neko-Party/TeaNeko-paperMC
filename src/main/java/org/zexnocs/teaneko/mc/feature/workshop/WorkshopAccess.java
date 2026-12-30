package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopSites;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import java.io.Serial;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static java.util.concurrent.CompletableFuture.failedStage;

/**
 * 菜单与物流共用的已提交实存视图。按放置者串行推进和交付，入口代次在排队之前截取。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
@Service
final class WorkshopAccess implements IWorkshop {
    private final WorkshopPresence presence;
    private final WorkshopStore store;
    private final WorkshopTransactions transactions;
    private final WorkshopProduction production;
    private final IWorkshopSites sites;
    private final FoliaExecutionService execution;
    private final ILogger logger;
    private final ConcurrentHashMap<UUID, Running> requests = new ConcurrentHashMap<>();

    WorkshopAccess(WorkshopPresence presence, WorkshopStore store, WorkshopTransactions transactions,
                   WorkshopProduction production, IWorkshopSites sites, FoliaExecutionService execution,
                   ILogger logger) {
        this.presence = presence;
        this.store = store;
        this.transactions = transactions;
        this.production = production;
        this.sites = sites;
        this.execution = execution;
        this.logger = logger;
    }

    @Override
    public IWorkshopSites sites() {
        return sites;
    }

    @Override
    public List<MachineRef> machines(UUID owner) {
        return store.snapshot(owner).values().stream().filter(row -> !store.codec().legacyShell(row))
                .map(MachineRecord::ref).toList();
    }

    @Override
    public @Nullable MachineRef at(FoliaBlockPosition position) {
        return presence.at(position);
    }

    @Override
    public @Nullable MachineRef find(UUID instanceId) {
        return presence.find(instanceId);
    }

    @Override
    public boolean online(MachineRef ref) {
        return presence.epoch(ref) >= 0;
    }

    /** {@inheritDoc} */
    @Override
    public long loadEpoch(MachineRef ref) {
        return presence.epoch(ref);
    }

    @Override
    public boolean ready() {
        return presence.ready() && store.writers().accepting();
    }

    @Override
    public boolean pending(MachineRef ref) {
        if (!presence.active() || !store.writers().accepting() || presence.pending(ref)) {
            return true;
        }
        // 现场保留拆机代次，业务提交与首载物流都必须等旧壳启用成功。
        var row = store.current(ref);
        return row == null || store.codec().legacyShell(row);
    }

    @Override
    public long revision(MachineRef ref) {
        var current = store.current(ref);
        return current == null ? -1 : current.revision();
    }

    @Override
    public <T> T read(MachineRef ref, String key, Class<T> type, T initial) {
        var row = store.current(ref);
        if (row == null) {
            throw new IllegalStateException("工坊机器尚未完成登记或已经移除：" + ref);
        }
        return row.read(key, type, initial);
    }

    @Override
    public Transfer.@Nullable Offer offer(MachineRef ref) {
        var row = store.current(ref);
        if (row == null || !online(ref) || pending(ref)) {
            return null;
        }
        var source = production.snapshot(row);
        return source == null ? null : source.offer(row);
    }

    @Override
    public boolean authorized(Player player, MachineRef entry) {
        return !pending(entry) && presence.authorized(player, entry);
    }

    /** 只处理本次载入的通知。迟到或重复的通知按快照判断，不额外落库。 */
    @Override
    public void advance(MachineRef ref) {
        long epoch = presence.epoch(ref);
        if (epoch < 0 || pending(ref)) {
            return;
        }
        var writer = store.writers().enter("到期结算", ref.instanceId());
        if (writer == null) {
            return;
        }
        try {
            store.serial(ref.ownerId(), () -> {
                var current = store.current(ref);
                return current == null || presence.epoch(ref) != epoch || pending(ref)
                        ? completedFuture(null) : transactions.advance(current, epoch);
            }).whenComplete((ignored, failure) -> {
                if (failure == null) {
                    writer.close();
                } else {
                    writer.fail(failure);
                    logger.error("猫猫工坊", "结算到期轮次失败：" + ref, failure);
                }
            });
        } catch (RuntimeException failure) {
            writer.fail(failure);
            throw failure;
        }
    }

    /** {@inheritDoc} 只读查询也登记排空票，防止原号查到一半关闭主库。 */
    @Override
    public CompletionStage<Optional<Transfer>> receipt(UUID owner, UUID machineId, WorkshopRequest request) {
        if (!WorkshopJournal.INDUSTRY_START.equals(request.action())) {
            return failedStage(new NotAdmitted());
        }
        var identity = new WorkshopJournal.Identity(owner, null, machineId, false, request);
        return presence.restored().thenCompose(ignored -> {
            var stage = store.writers().<Optional<Transfer>>admit(() -> {
                var lease = store.writers().enter("复核开批原号", request.opId());
                if (lease == null) {
                    return failedStage(new NotAdmitted());
                }
                try {
                    return store.serial(owner, () -> {
                        if (!presence.active() || !store.writers().accepting()) {
                            throw new NotAdmitted();
                        }
                        var result = store.previous(identity);
                        // 同号申请可能刚占位还没排进队列。不能在本队列内等待后继，也不能误判为无账。
                        var active = requests.get(request.opId());
                        if (active != null) {
                            if (!active.identity().equals(identity)) {
                                throw new WorkshopJournal.Conflict(request.opId());
                            }
                            if (result == null) {
                                result = new Transfer(request.opId(), 0, Transfer.Status.UNCERTAIN);
                            }
                        }
                        return completedFuture(Optional.ofNullable(result));
                    }).whenComplete((result, failure) -> lease.close());
                } catch (RuntimeException | Error failure) {
                    lease.close();
                    throw failure;
                }
            });
            return stage == null ? failedStage(new NotAdmitted()) : stage;
        });
    }

    @Override
    public CompletionStage<Transfer> submit(MachineRef entry, WorkshopRequest request,
                                            Function<IWorkshopEdit, CompletionStage<Integer>> work) {
        return enqueue(entry, null, request, work);
    }

    @Override
    public CompletionStage<Transfer> submit(MachineRef entry, FoliaOnlinePlayerRef actor, WorkshopRequest request,
                                            Function<IWorkshopEdit, CompletionStage<Integer>> work) {
        if (actor.connectionId() == null || !entry.ownerId().equals(actor.uuid())) {
            return failedStage(new NotAdmitted());
        }
        return enqueue(entry, actor, request, work);
    }

    /** 尚未取得名额的请求不创建账本记录，也不能把繁忙误报为该操作号的拒绝终态。 */
    private CompletionStage<Transfer> enqueue(MachineRef entry, @Nullable FoliaOnlinePlayerRef actor,
                                              WorkshopRequest request,
                                              Function<IWorkshopEdit, CompletionStage<Integer>> work) {
        // 拆机返还和玩家整笔交付各有独立来源，机器扩展不能通过动作名冒认。
        if (WorkshopReturn.ACTION.equals(request.action()) || WorkshopJournal.EXCHANGE.equals(request.action())
                || WorkshopJournal.DEBIT.equals(request.action())
                || actor != null && WorkshopJournal.INDUSTRY_START.equals(request.action())) {
            return failedStage(new NotAdmitted());
        }
        var stage = store.writers().admit(() -> admit(entry, actor, request, work));
        return stage != null ? stage : failedStage(new NotAdmitted("工坊在途请求已满，本次尚未受理。"));
    }

    /**
     * 在异步验权和排队之前占用写者名额。先验证查询资格，失去现场资格的观察者不能得知原号是否存在。
     * 关闸后及机器暂时不可写时，仅允许有资格的观察者读取同一请求的结果。
     */
    private CompletionStage<Transfer> admit(MachineRef entry, @Nullable FoliaOnlinePlayerRef actor,
                                            WorkshopRequest request,
                                            Function<IWorkshopEdit, CompletionStage<Integer>> work) {
        if (!presence.active()) {
            return failedStage(new NotAdmitted());
        }
        var current = store.current(entry);
        if (current != null && store.codec().legacyShell(current)) {
            return failedStage(new NotAdmitted());
        }
        var opId = request.opId();
        var identity = new WorkshopJournal.Identity(entry.ownerId(), actor == null ? null : actor.uuid(),
                entry.instanceId(), false, request);
        var writer = store.writers().enter("提交", opId);
        long epoch = presence.epoch(entry);
        CompletionStage<Transfer> actual;
        try {
            var allowed = actor == null ? completedFuture(true) : execution.supplyForPlayer(actor,
                    player -> presence.mayQuery(player, entry)).exceptionally(error -> {
                        if (error instanceof CancellationException || error.getCause() instanceof CancellationException) {
                            return false;
                        }
                        throw new IllegalStateException("工坊请求的玩家权限核验失败。", error);
                    });
            actual = allowed.thenCompose(valid -> {
                if (!valid) {
                    return failedStage(new NotAdmitted());
                }
                if (writer == null || presence.pending(entry)) {
                    return observe(identity);
                }
                return once(identity, entry, epoch, actor, work);
            });
        } catch (RuntimeException | Error failure) {
            if (writer != null) {
                writer.close();
            }
            throw failure;
        }
        if (writer == null) {
            return actual;
        }
        return actual.whenComplete((result, failure) -> {
            var cause = failure instanceof CompletionException ? failure.getCause() : failure;
            if (cause != null && !(cause instanceof WorkshopJournal.Conflict) && !(cause instanceof NotAdmitted)) {
                writer.fail(cause);
            } else if (result != null && result.status() == Transfer.Status.UNCERTAIN) {
                writer.fail(new IllegalStateException("交付尚未安全结案：" + opId));
            } else {
                writer.close();
            }
        });
    }

    /** 只读观察不创建操作。首笔可能尚在验权，内存与主库均查无记录也不能替它给出终态。 */
    private CompletionStage<Transfer> observe(WorkshopJournal.Identity identity) {
        var opId = identity.request().opId();
        var active = requests.get(opId);
        if (active != null) {
            return active.observe(identity);
        }
        var lookup = CompletableFuture.supplyAsync(() -> store.previous(identity), store.workers());
        return lookup.<CompletionStage<Transfer>>handle((result, error) -> {
            // 验权结束与异步查库之间，原号可能刚入队。等待真实写者通过持久屏障再回答。
            var started = requests.get(opId);
            if (started != null) {
                return started.observe(identity);
            }
            if (error != null) {
                return failedStage(error);
            }
            return result == null ? failedStage(new NotAdmitted()) : completedFuture(result);
        }).thenCompose(Function.identity());
    }

    /** 先按号合流再进主人队列。并发重提和重连重提都不重跑已登记操作的业务回调。 */
    private CompletionStage<Transfer> once(WorkshopJournal.Identity identity, MachineRef entry, long epoch,
                                           @Nullable FoliaOnlinePlayerRef actor,
                                           Function<IWorkshopEdit, CompletionStage<Integer>> work) {
        var opId = identity.request().opId();
        var running = new Running(identity, new CompletableFuture<>());
        var active = requests.putIfAbsent(opId, running);
        if (active != null) {
            return active.observe(identity);
        }
        try {
            store.serial(entry.ownerId(), () -> {
                var replay = store.previous(identity);
                if (replay != null) {
                    return completedFuture(replay);
                }
                var current = store.current(entry);
                if (current == null || epoch < 0 || presence.epoch(entry) != epoch || pending(entry)) {
                    return transactions.reject(identity);
                }
                return transactions.advance(current, epoch).thenComposeAsync(ignored -> {
                    var row = store.current(entry);
                    if (row == null || presence.epoch(entry) != epoch || pending(entry)) {
                        return transactions.reject(identity);
                    }
                    var edit = transactions.edit(identity, row, actor);
                    if (!edit.require(entry, row.revision(), true)) {
                        return transactions.reject(identity);
                    }
                    CompletionStage<Integer> calculation;
                    try {
                        calculation = work.apply(edit);
                    } catch (CancellationException cancelled) {
                        return transactions.reject(identity);
                    }
                    return calculation.exceptionally(error -> {
                        // 试装期间玩家离线或目标卸载尚未授予改槽权，按原号明确拒绝。
                        if (error instanceof CancellationException || error.getCause() instanceof CancellationException) {
                            return 0;
                        }
                        throw new IllegalStateException("工坊试算失败：" + opId, error);
                    }).thenComposeAsync(amount -> transactions.commit(edit, entry, actor, amount), store.workers());
                }, store.workers());
            }).whenComplete((result, failure) -> {
                if (failure == null) {
                    running.result().complete(result);
                } else {
                    running.result().completeExceptionally(failure);
                }
                // 结果未明已使准入关闭，本轮只保留这些号供观察，不缓存日常已结案历史。
                var cause = failure instanceof CompletionException ? failure.getCause() : failure;
                if (cause instanceof WorkshopJournal.Conflict
                        || result != null && result.status() != Transfer.Status.UNCERTAIN) {
                    requests.remove(opId, running);
                }
            });
        } catch (RuntimeException failure) {
            requests.remove(opId, running);
            running.result().completeExceptionally(failure);
        }
        return running.result();
    }

    /** 关准入与获取排空信号不可分开，停服续行和超时仲裁由引导统一处理。 */
    @Override
    public CompletionStage<Void> drain() {
        return store.writers().drain();
    }

    /**
     * 仅表示本次提交或查询未获准入。业务接管后发生的执行器拒绝仍须按写者故障处理。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.8.0
     * @version MC-1.14.0
     */
    private static final class NotAdmitted extends NotAccepted {
        @Serial
        private static final long serialVersionUID = 1L;

        private NotAdmitted() {
            this("工坊本次请求未受理，无法据此判断原操作的结果。");
        }

        private NotAdmitted(String reason) {
            super(reason);
        }
    }

    /**
     * 同号观察者共享的真实收尾结果，取消观察不能夺取执行权或跳过队尾。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.8.0
     * @version MC-1.12.0
     */
    private record Running(WorkshopJournal.Identity identity, CompletableFuture<Transfer> result) {
        /** 查询和重提同样要匹配完整请求，不允许观察者取消持票任务。 */
        CompletionStage<Transfer> observe(WorkshopJournal.Identity requested) {
            return identity.equals(requested) ? result.minimalCompletionStage()
                    : failedStage(new WorkshopJournal.Conflict(requested.request().opId()));
        }
    }
}
