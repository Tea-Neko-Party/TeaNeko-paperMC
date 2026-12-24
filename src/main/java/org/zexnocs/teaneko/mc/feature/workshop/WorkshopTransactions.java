package org.zexnocs.teaneko.mc.feature.workshop;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver.Change;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle;
import org.zexnocs.teaneko.mc.feature.workshop.transfer.PlayerSlots;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static java.util.concurrent.CompletableFuture.completedFuture;

/**
 * 同主机器的提交仲裁。纯内部移动只有一笔事务，外部交付先保存前后像再且只再执行一次。
 * 结果未明时保留操作号、端点和来源，避免重复交货。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Service
final class WorkshopTransactions {
    private final WorkshopStore store;
    private final WorkshopPresence presence;
    private final WorkshopEvents events;
    private final FoliaExecutionService execution;
    private final PlanterCycle growth;
    private final PlayerSlots players;
    private final ILogger logger;

    WorkshopTransactions(WorkshopStore store, WorkshopPresence presence, WorkshopEvents events,
                         FoliaExecutionService execution, PlanterCycle growth, PlayerSlots players, ILogger logger) {
        this.store = store;
        this.presence = presence;
        this.events = events;
        this.execution = execution;
        this.growth = growth;
        this.players = players;
        this.logger = logger;
    }

    WorkshopEdit edit(UUID operation, MachineRecord entry, @Nullable FoliaOnlinePlayerRef actor) {
        return new WorkshopEdit(operation, entry, actor, presence, store, execution, players, growth);
    }

    /** 在队列内先结算到时轮次，再让旧预览按新修订重验，失败的背包操作不能冲销已到期产物。 */
    CompletionStage<Void> advance(MachineRecord entry, long epoch) {
        var ref = entry.ref();
        if (!(entry.fields().get("growth") instanceof PlanterCycle.State current)) {
            return completedFuture(null);
        }
        var next = growth.advanceTo(current, System.currentTimeMillis());
        if (next == current) {
            return completedFuture(null);
        }
        var edit = edit(UUID.randomUUID(), entry, null);
        if (presence.epoch(ref) != epoch || !edit.require(ref, entry.revision(), true)) {
            return completedFuture(null);
        }
        edit.write(ref, "growth", next);
        var batch = edit.seal(false);
        return presence.inspect(edit.epochs()).thenCompose(ok -> {
            if (!ok || !edit.admit()) {
                return completedFuture(null);
            }
            return execution.supplyAsync(() -> settle(batch, null, new Transfer(batch.operation(), 1, Status.COMMITTED)))
                    .thenCompose(stage -> stage)
                    .whenComplete((result, failure) -> presence.done(edit.involved()))
                    .thenApply(result -> null);
        });
    }

    /** 最后一次现场验权也绑定发起时的连接，离线或换连接按未交付处理。 */
    private CompletionStage<Boolean> validate(WorkshopEdit edit, MachineRef entry,
                                              @Nullable FoliaOnlinePlayerRef actor) {
        if (!edit.current()) {
            return completedFuture(false);
        }
        var blocks = presence.inspect(edit.epochs());
        if (actor == null) {
            return blocks;
        }
        var player = execution.supplyForPlayer(actor, active -> presence.authorized(active, entry))
                .exceptionally(error -> {
                    if (error instanceof CancellationException || error.getCause() instanceof CancellationException) {
                        return false;
                    }
                    throw new IllegalStateException("工坊操作的玩家权限校验失败。", error);
                });
        return blocks.thenCombine(player, (valid, allowed) -> valid && allowed);
    }

    /** 在异步域封存写集。即使原始确认失效，同一操作号也不能在下一轮突然生效。 */
    CompletionStage<Transfer> commit(WorkshopEdit edit, MachineRef entry, @Nullable FoliaOnlinePlayerRef actor,
                                     int amount) {
        if (amount <= 0 || !edit.current()) {
            return reject(entry, edit.opId());
        }
        var batch = edit.seal(false);
        var plan = edit.plan();
        if (plan != null && (plan.amount() != amount || batch.after().isEmpty())) {
            throw new IllegalStateException("工坊交付数量或实际库存变更与改槽计划不一致。");
        }
        return validate(edit, entry, actor).thenCompose(valid -> execution.supplyAsync(() -> {
            if (!valid || !edit.current() || !edit.admit()) {
                return reject(entry, edit.opId());
            }
            try {
                var stage = plan == null
                        ? settle(batch, null, new Transfer(edit.opId(), amount, Status.COMMITTED))
                        : deliver(batch, edit, plan, entry, actor);
                return stage.whenComplete((ignored, failure) -> presence.done(edit.involved()));
            } catch (RuntimeException failure) {
                presence.done(edit.involved());
                throw failure;
            }
        })).thenCompose(stage -> stage);
    }

    CompletionStage<Transfer> reject(MachineRef ref, UUID opId) {
        var batch = new WorkshopStore.Batch(ref.ownerId(), opId, Map.of(), Map.of(), null);
        return store.finish(batch, null, new Transfer(opId, 0, Status.REJECTED));
    }

    /** 预留期间允许区块卸载，真正执行前再验加载代次。执行器在目标域另验前像与端点身份。 */
    private CompletionStage<Transfer> deliver(WorkshopStore.Batch batch, WorkshopEdit edit, Transfer.Plan plan,
                                              MachineRef entry, @Nullable FoliaOnlinePlayerRef actor) {
        var intent = store.intent(batch, plan);
        if (!store.reserveEndpoint(plan.endpoint())) {
            return reject(entry, edit.opId());
        }
        CompletionStage<Transfer> delivery;
        try {
            delivery = store.prepare(batch, intent)
                    .thenCompose(ignored -> validate(edit, entry, actor))
                    .thenCompose(valid -> valid && edit.current() ? edit.execute() : completedFuture(Status.REJECTED))
                    .thenCompose(status -> execution.supplyAsync(() -> {
                        if (status == Status.UNCERTAIN) {
                            return completedFuture(isolate(batch, new IllegalStateException("外部改槽结果待核。")));
                        }
                        int count = status == Status.COMMITTED ? plan.amount() : 0;
                        return settle(batch, intent, new Transfer(edit.opId(), count, status));
                    })).thenCompose(stage -> stage);
        } catch (RuntimeException failure) {
            delivery = CompletableFuture.failedStage(failure);
        }
        return delivery.handle((result, failure) -> {
            if (failure != null) {
                return isolate(batch, failure);
            }
            if (result.status() != Status.UNCERTAIN) {
                store.releaseEndpoint(plan.endpoint());
            }
            return result;
        });
    }

    /** 只有数据库确认后才发布库存和关系变更。 */
    CompletionStage<Transfer> settle(WorkshopStore.Batch batch, @Nullable String intent, Transfer transfer) {
        return store.finish(batch, intent, transfer).handle((result, failure) -> {
            if (failure != null) {
                return isolate(batch, failure);
            }
            if (result.status() == Status.COMMITTED) {
                batch.after().values().forEach(row -> events.changed(row.ref(), Change.UPDATED));
            }
            return result;
        });
    }

    private Transfer isolate(WorkshopStore.Batch batch, Throwable failure) {
        var refs = batch.before().values().stream().map(MachineRecord::ref).toList();
        store.isolate(refs);
        logger.error("猫猫工坊", "暂停结果未明的交付，请按操作号核查：" + batch.operation()
                + "，涉及机器 " + batch.before().keySet(), failure);
        refs.forEach(ref -> events.changed(ref, Change.UPDATED));
        return new Transfer(batch.operation(), 0, Status.UNCERTAIN);
    }
}
