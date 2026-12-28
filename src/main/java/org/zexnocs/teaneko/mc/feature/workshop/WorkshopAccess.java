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
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.function.Function;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static java.util.concurrent.CompletableFuture.failedStage;

/**
 * 菜单与物流共用的已提交实存视图。按放置者串行推进和交付，入口代次在排队之前截取。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.11.0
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
    // 连同验权、同号观察和主人队尾一起限流，给已认领写者的后像、结案及区块任务保留执行队列空间。
    private final Semaphore admissions = new Semaphore(1024);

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
        return store.snapshot(owner).values().stream().map(MachineRecord::ref).toList();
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
        return !presence.active() || !store.writers().accepting() || presence.pending(ref);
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
        return store.writers().accepting() && presence.authorized(player, entry);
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
        if (!admissions.tryAcquire()) {
            return failedStage(new RejectedExecutionException("工坊在途请求已满，本次尚未受理。"));
        }
        try {
            return admit(entry, actor, request, work).whenComplete((ignored, failure) -> admissions.release())
                    .toCompletableFuture().minimalCompletionStage();
        } catch (RuntimeException | Error failure) {
            admissions.release();
            throw failure;
        }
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
            return active.identity().equals(identity) ? active.result().minimalCompletionStage()
                    : failedStage(new WorkshopJournal.Conflict(opId));
        }
        return CompletableFuture.supplyAsync(() -> {
            var result = store.previous(identity);
            if (result == null) {
                throw new NotAdmitted();
            }
            return result;
        }, store.workers());
    }

    /** 先按号合流再进主人队列。并发重提和重连重提都不重跑已登记操作的业务回调。 */
    private CompletionStage<Transfer> once(WorkshopJournal.Identity identity, MachineRef entry, long epoch,
                                           @Nullable FoliaOnlinePlayerRef actor,
                                           Function<IWorkshopEdit, CompletionStage<Integer>> work) {
        var opId = identity.request().opId();
        var running = new Running(identity, new CompletableFuture<>());
        var active = requests.putIfAbsent(opId, running);
        if (active != null) {
            return active.identity().equals(identity) ? active.result()
                    : failedStage(new WorkshopJournal.Conflict(opId));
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
                if (result == null || result.status() != Transfer.Status.UNCERTAIN) {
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
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private static final class NotAdmitted extends RejectedExecutionException {
        @Serial
        private static final long serialVersionUID = 1L;

        private NotAdmitted() {
            super("工坊本次请求未受理，无法据此判断原操作的结果。");
        }
    }

    /**
     * 同号观察者共享的真实收尾结果，取消观察不能夺取执行权或跳过队尾。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Running(WorkshopJournal.Identity identity, CompletableFuture<Transfer> result) {
    }
}
