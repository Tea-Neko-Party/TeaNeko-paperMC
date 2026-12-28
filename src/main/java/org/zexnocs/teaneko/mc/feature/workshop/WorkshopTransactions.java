package org.zexnocs.teaneko.mc.feature.workshop;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver.Change;
import org.zexnocs.teaneko.mc.feature.workshop.api.Delivery;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEndpoint;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.transfer.PlayerSlots;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static java.util.concurrent.CompletableFuture.completedFuture;

/**
 * 同主机器的提交仲裁。纯内部移动只有一笔事务，外部交付依次预留、保存前像、授权、保存后像并结案。
 * 结果未明时保留操作号、端点和来源，避免重复交货。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
@Service
final class WorkshopTransactions {
    private final WorkshopStore store;
    private final WorkshopPresence presence;
    private final WorkshopEvents events;
    private final FoliaExecutionService execution;
    private final WorkshopProduction production;
    private final PlayerSlots players;
    private final ILogger logger;

    WorkshopTransactions(WorkshopStore store, WorkshopPresence presence, WorkshopEvents events,
                         FoliaExecutionService execution, WorkshopProduction production, PlayerSlots players,
                         ILogger logger) {
        this.store = store;
        this.presence = presence;
        this.events = events;
        this.execution = execution;
        this.production = production;
        this.players = players;
        this.logger = logger;
    }

    WorkshopEdit edit(WorkshopJournal.Identity identity, MachineRecord entry, @Nullable FoliaOnlinePlayerRef actor) {
        return new WorkshopEdit(identity, entry, actor, presence, store, execution, players, production);
    }

    /** 在队列内先结算到时轮次，再让旧预览按新修订重验，失败的背包操作不能冲销已到期产物。 */
    CompletionStage<Void> advance(MachineRecord entry, long epoch) {
        var ref = entry.ref();
        var next = production.advance(entry, System.currentTimeMillis());
        if (next == null) {
            return completedFuture(null);
        }
        var request = WorkshopRequest.of(UUID.randomUUID(), "advance", Long.toString(entry.revision()));
        var edit = edit(new WorkshopJournal.Identity(ref.ownerId(), null, ref.instanceId(), true, request),
                entry, null);
        if (presence.epoch(ref) != epoch || !edit.require(ref, entry.revision(), true)) {
            return completedFuture(null);
        }
        edit.write(ref, next.field(), next.state());
        var batch = edit.seal(false);
        return presence.inspect(edit.epochs()).thenCompose(ok -> {
            if (!ok || !edit.admit()) {
                return completedFuture(null);
            }
            return completedFuture(batch)
                    .thenComposeAsync(value -> settle(value, new Transfer(value.operation(), 1, Status.COMMITTED)),
                            store.workers())
                    .whenComplete((result, failure) -> presence.done(edit.involved()))
                    .thenApply(result -> {
                        if (result.status() != Status.COMMITTED) {
                            throw new IllegalStateException("生产结算未能确认：" + result.opId());
                        }
                        return null;
                    });
        });
    }

    /** 只能在改槽前验权。已有持久后像时必须结案，不能因离线或期限已过反悔。 */
    private CompletionStage<Boolean> validate(WorkshopEdit edit, MachineRef entry,
                                              @Nullable FoliaOnlinePlayerRef actor) {
        if (!edit.current()) {
            return completedFuture(false);
        }
        var permissions = edit.permissions();
        if (actor == null) {
            return permissions.isEmpty() ? presence.inspect(edit.epochs()) : completedFuture(false);
        }
        var blocks = presence.inspect(edit.epochs());
        if (!permissions.isEmpty()) {
            // 跨区实物复核可能异步等待。以其完成后的原连接实体复验作为业务权限裁决点。
            return blocks.thenCompose(valid -> valid
                    ? validatePlayer(actor, entry, permissions) : completedFuture(false));
        }
        return blocks.thenCombine(validatePlayer(actor, entry, permissions), (valid, allowed) -> valid && allowed);
    }

    /** 在原玩家实体域一次核实现场与全部附加权限。退服或权限已撤销按正常拒绝处理。 */
    private CompletionStage<Boolean> validatePlayer(FoliaOnlinePlayerRef actor, MachineRef entry,
                                                    Set<String> permissions) {
        return execution.supplyForPlayer(actor, active -> presence.authorized(active, entry)
                        && (permissions.isEmpty() || permissions.stream().allMatch(active::hasPermission)))
                .exceptionally(error -> {
                    if (error instanceof CancellationException || error.getCause() instanceof CancellationException) {
                        return false;
                    }
                    throw new IllegalStateException("工坊操作的玩家权限校验失败。", error);
                });
    }

    /** 在异步域封存写集。即使原始确认失效，同一操作号也不能在下一轮突然生效。 */
    CompletionStage<Transfer> commit(WorkshopEdit edit, MachineRef entry, @Nullable FoliaOnlinePlayerRef actor,
                                     int amount) {
        if (amount <= 0 || !edit.current() || !store.writers().accepting()) {
            return reject(edit.identity());
        }
        var batch = edit.seal(false);
        var plan = edit.plan();
        if (plan != null && (plan.amount() != amount || batch.after().isEmpty())) {
            return reject(edit.identity());
        }
        // 入口以外的实存也必须绑定当前在线代次。拆网等离线关系变更不要求加载目标区块。
        var epochs = edit.epochs();
        for (var row : batch.after().values()) {
            if (epochs.containsKey(row.ref())) {
                continue;
            }
            var before = batch.before().get(row.ref().instanceId());
            if (plan != null || store.codec().changesInventory(before, row.fields())) {
                return reject(edit.identity());
            }
        }
        return validate(edit, entry, actor).thenComposeAsync(valid -> {
            if (!valid || !edit.current() || !store.writers().accepting() || !edit.admit()) {
                return reject(edit.identity());
            }
            try {
                var stage = plan == null
                        ? settle(batch, new Transfer(edit.opId(), amount, Status.COMMITTED))
                        : deliver(batch, edit, plan, entry, actor);
                return stage.whenComplete((ignored, failure) -> presence.done(edit.involved()));
            } catch (RuntimeException failure) {
                presence.done(edit.involved());
                throw failure;
            }
        }, store.workers());
    }

    /** 提前拒绝也消费原号。不把未获受理的用户界面观察者变成执行者。 */
    CompletionStage<Transfer> reject(WorkshopJournal.Identity identity) {
        var batch = new WorkshopStore.Batch(identity, Map.of(), Map.of(), null);
        return store.finish(batch, new Transfer(batch.operation(), 0, Status.REJECTED));
    }

    /** SQL 各阶段在受管数据执行器上衔接，不再排回同主队尾或依赖新的 Folia 异步任务。 */
    private CompletionStage<Transfer> deliver(WorkshopStore.Batch batch, WorkshopEdit edit, Transfer.Plan plan,
                                              MachineRef entry, @Nullable FoliaOnlinePlayerRef actor) {
        var endpoint = edit.endpoint();
        var target = endpoint.target();
        CompletionStage<Transfer> delivery;
        try {
            var prepared = store.prepare(batch, target, plan);
            if (prepared == null) {
                return reject(edit.identity());
            }
            delivery = prepared.thenComposeAsync(pending -> {
                var ticket = pending.intent().ticket();
                return validate(edit, entry, actor)
                        .thenCompose(valid -> valid && edit.current() && store.writers().accepting()
                                ? endpoint.capture(ticket, () -> edit.current() && store.writers().accepting())
                                : completedFuture(Optional.<Delivery.Proof>empty()))
                        .thenComposeAsync(before -> before.isEmpty() ? store.journal().finish(pending, null)
                                : store.journal().arm(pending, before.get()).thenComposeAsync(armed ->
                                        apply(edit, entry, actor, endpoint, armed, before.get()), store.workers()),
                                store.workers())
                        .thenCompose(result -> {
                            store.publish(batch, result);
                            return endpoint.release(ticket, result.status()).thenApply(ignored -> result);
                        });
            }, store.workers());
        } catch (RuntimeException failure) {
            delivery = CompletableFuture.failedStage(failure);
        }
        return delivery.handleAsync((result, failure) -> {
            if (failure != null) {
                return isolate(batch, failure);
            }
            store.release(target, result.status());
            notifyChanged(batch, result);
            return result;
        }, store.workers());
    }

    /** 一旦真实写者交回持久后像，只剩原号结案。末次认领前取消则确定拒绝。 */
    private CompletionStage<Transfer> apply(WorkshopEdit edit, MachineRef entry, @Nullable FoliaOnlinePlayerRef actor,
                                           IWorkshopEndpoint endpoint, WorkshopJournal.Pending armed,
                                           Delivery.Proof before) {
        var permit = new Delivery.Permit(before, () -> edit.current() && store.writers().accepting());
        return validate(edit, entry, actor).thenCompose(valid ->
                        valid && edit.current() && store.writers().accepting()
                                ? endpoint.apply(permit) : completedFuture(Optional.<Delivery.Proof>empty()))
                .whenComplete((ignored, failure) -> permit.revoke())
                .thenComposeAsync(after -> {
                    if (after.isPresent() && (!permit.claimed() || after.get().phase() != Delivery.Phase.AFTER)) {
                        throw new IllegalStateException("工坊端点未认领或提交了错误相位的证明：" + edit.opId());
                    }
                    return store.journal().finish(armed, after.orElse(null));
                }, store.workers());
    }

    /** 内部事务的提交和发布在同主串行期间完成，界面刷新不参与提交结果。 */
    CompletionStage<Transfer> settle(WorkshopStore.Batch batch, Transfer transfer) {
        return store.finish(batch, transfer).handle((result, failure) -> {
            if (failure != null) {
                return isolate(batch, failure);
            }
            notifyChanged(batch, result);
            return result;
        });
    }

    private void notifyChanged(WorkshopStore.Batch batch, Transfer result) {
        if (result.status() == Status.COMMITTED) {
            batch.after().values().forEach(row -> events.changed(row.ref(), Change.UPDATED));
        }
    }

    /**
     * 未能完整收尾时保留保护，禁止出具正常排空凭据。数据库结案与端点释放是两个事实，
     * 只读复核已提交的终态，不能因为释放或通知出错而向同号请求回报相反结论。
     */
    private Transfer isolate(WorkshopStore.Batch batch, Throwable failure) {
        var refs = batch.before().values().stream().map(MachineRecord::ref).toList();
        store.writers().fault(batch.operation(), failure);
        store.isolate(refs);
        Transfer confirmed = null;
        try {
            confirmed = store.previous(batch.identity());
        } catch (RuntimeException unavailable) {
            failure.addSuppressed(unavailable);
        }
        logger.error("猫猫工坊", "交付收尾失败，保留保护并停止新写入，请按操作号核查：" + batch.operation()
                + "，涉及机器 " + batch.before().keySet(), failure);
        refs.forEach(ref -> events.changed(ref, Change.UPDATED));
        return confirmed != null ? confirmed : new Transfer(batch.operation(), 0, Status.UNCERTAIN);
    }
}
