package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange;
import org.zexnocs.teaneko.mc.feature.workshop.api.Delivery;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEndpoint;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver.Change;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.transfer.PlayerSlots;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static java.util.concurrent.CompletableFuture.completedFuture;

/**
 * 同主机器及玩家整笔交付的提交仲裁。外部交付依次预留、保存前像、授权、保存后像并结案。
 * 结果未明时保留操作号、端点和来源，避免重复交货。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
@Service
final class WorkshopTransactions implements IFoliaPlayerExchange {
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

    @Override
    public CompletionStage<Void> restored() {
        return presence.restored();
    }

    @Override
    public boolean ready() {
        return presence.active() && store.writers().accepting();
    }

    @Override
    public boolean pending(UUID key) {
        return store.pendingExchange(key);
    }

    @Override
    public Optional<String> committed(UUID key) {
        return Optional.ofNullable(store.committedExchange(key));
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<Outcome> debit(Player player, FoliaOnlinePlayerRef actor, UUID key, String payload,
                                          int inputSlot, ItemStack expected, Predicate<Player> authorized) {
        if (!admissible(player, actor, payload, authorized) || expected.isEmpty()) {
            return completedFuture(Outcome.REJECTED);
        }
        var plan = players.debit(player, inputSlot, StackSample.of(expected), expected.getAmount());
        return plan == null ? completedFuture(Outcome.REJECTED)
                : submit(player, actor, key, payload, plan, authorized);
    }

    /** {@inheritDoc} 双手只有一个尝试号和一次改槽许可。 */
    @Override
    public CompletionStage<Outcome> debit(Player player, FoliaOnlinePlayerRef actor, UUID key, String payload,
                                          int inputSlot, ItemStack expected, int toolSlot, ItemStack tool,
                                          Predicate<Player> authorized) {
        if (!admissible(player, actor, payload, authorized) || expected.isEmpty() || tool.isEmpty()) {
            return completedFuture(Outcome.REJECTED);
        }
        var plan = players.debit(player, inputSlot, StackSample.of(expected), expected.getAmount(),
                toolSlot, StackSample.of(tool), tool.getAmount());
        return plan == null ? completedFuture(Outcome.REJECTED)
                : submit(player, actor, key, payload, plan, authorized);
    }

    /** 原连接必须仍有权使用这笔来源，不能先读背包再决定是否允许操作。 */
    private boolean admissible(Player player, FoliaOnlinePlayerRef actor, String payload, Predicate<Player> authorized) {
        return ready() && actor.connectionId() != null && actor.uuid().equals(player.getUniqueId())
                && player.isOnline() && !payload.isBlank() && authorized.test(player);
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<Outcome> exchange(Player player, FoliaOnlinePlayerRef actor, UUID key, String payload,
                                             int inputSlot, @Nullable ItemStack input, List<ItemStack> outputs,
                                             Predicate<Player> authorized) {
        if (!admissible(player, actor, payload, authorized)) {
            return completedFuture(Outcome.REJECTED);
        }
        var plan = players.exchange(player, inputSlot, input == null ? null : StackSample.of(input), outputs);
        return plan == null ? completedFuture(Outcome.FULL)
                : submit(player, actor, key, payload, plan, authorized);
    }

    /** {@inheritDoc} 主手原位替换无需另找空槽，试装失效时整笔拒绝。 */
    @Override
    public CompletionStage<Outcome> exchange(Player player, FoliaOnlinePlayerRef actor, UUID key, String payload,
                                             int handSlot, ItemStack hand, int costSlot, ItemStack cost,
                                             ItemStack output, Predicate<Player> authorized) {
        if (!admissible(player, actor, payload, authorized)) {
            return completedFuture(Outcome.REJECTED);
        }
        var plan = players.exchange(player, handSlot, hand, costSlot, cost, output);
        return plan == null ? completedFuture(Outcome.REJECTED)
                : submit(player, actor, key, payload, plan, authorized);
    }

    /** {@inheritDoc} 交付只认报价实际涉及的槽，其他同品物品不参与补扣。 */
    @Override
    public CompletionStage<Outcome> exchange(Player player, FoliaOnlinePlayerRef actor, UUID key, String payload,
                                             Map<Integer, ItemStack> expected, int count, ItemStack output,
                                             Predicate<Player> authorized) {
        if (!admissible(player, actor, payload, authorized) || count < 1 || count > 3
                || expected.isEmpty() || expected.size() > count || output.isEmpty() || output.getAmount() != 1) {
            return completedFuture(Outcome.REJECTED);
        }
        var costs = new TreeMap<>(expected);
        var sample = costs.firstEntry().getValue();
        if (costs.size() != expected.size() || sample.isEmpty() || sample.isSimilar(output)) {
            return completedFuture(Outcome.REJECTED);
        }
        int remaining = count;
        var inventory = player.getInventory();
        for (var entry : costs.entrySet()) {
            int index = entry.getKey();
            var stack = entry.getValue();
            if (index < 0 || index >= 36 || remaining <= 0 || stack.isEmpty() || !sample.isSimilar(stack)
                    || stack.getMaxStackSize() != sample.getMaxStackSize()
                    || stack.getAmount() > Math.min(99, sample.getMaxStackSize())) {
                return completedFuture(Outcome.REJECTED);
            }
            var actual = inventory.getItem(index);
            if (actual == null || actual.getAmount() != stack.getAmount() || !actual.isSimilar(stack)
                    || actual.getMaxStackSize() != stack.getMaxStackSize()) {
                return completedFuture(Outcome.REJECTED);
            }
            remaining -= stack.getAmount();
        }
        if (remaining > 0) {
            return completedFuture(Outcome.REJECTED);
        }
        var plan = players.exchange(player, costs, count, output);
        return plan == null ? completedFuture(Outcome.FULL)
                : submit(player, actor, key, payload, plan, authorized);
    }

    /** 在实体域固定端点，再以业务号跨玩家互斥，以玩家号串行共用存档水位。 */
    private CompletionStage<Outcome> submit(Player player, FoliaOnlinePlayerRef actor, UUID key, String payload,
                                             Transfer.Plan plan, Predicate<Player> authorized) {
        var operation = UUID.randomUUID();
        var rejected = new Transfer(operation, 0, Status.REJECTED);
        var endpoint = players.endpoint(player, actor, operation, plan, authorized);
        var action = plan.debitSlot() == null ? WorkshopJournal.EXCHANGE : WorkshopJournal.DEBIT;
        var request = WorkshopRequest.of(operation, action, payload);
        var identity = new WorkshopJournal.Identity(actor.uuid(), actor.uuid(), key, false, request);
        var batch = new WorkshopStore.Batch(identity, Map.of(), Map.of(), null);
        var admitted = store.writers().admit(() -> {
            var writer = store.writers().enter("玩家整笔交付", operation);
            if (writer == null) {
                return completedFuture(Outcome.REJECTED);
            }
            if (!store.reserveExchange(key, operation)) {
                writer.close();
                return completedFuture(Outcome.REJECTED);
            }
            CompletionStage<Transfer> delivery;
            try {
                delivery = store.serial(actor.uuid(), () -> {
                    if (!ready()) {
                        return completedFuture(rejected);
                    }
                    var stage = deliver(batch, endpoint, plan, () -> completedFuture(presence.active()),
                            () -> store.holdsExchange(key, operation));
                    return stage == null ? completedFuture(rejected) : stage;
                });
            } catch (RuntimeException failure) {
                delivery = CompletableFuture.failedStage(failure);
            } catch (Error failure) {
                writer.fail(failure);
                throw failure;
            }
            return delivery.handle((result, failure) -> {
                if (failure != null) {
                    writer.fail(failure);
                    logger.error("猫猫工坊", "玩家整笔交付未能完成，操作号 " + operation, failure);
                    return Outcome.UNCERTAIN;
                }
                if (result.status() == Status.REJECTED) {
                    store.cancelExchange(key, operation);
                }
                writer.close();
                return switch (result.status()) {
                    case COMMITTED -> Outcome.COMMITTED;
                    case REJECTED -> Outcome.REJECTED;
                    case UNCERTAIN -> Outcome.UNCERTAIN;
                };
            });
        });
        return admitted == null ? completedFuture(Outcome.REJECTED) : admitted;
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
        var inspection = new WorkshopPresence.Inspection(ref, edit.epochs(), edit.site());
        return presence.inspect(inspection).thenCompose(ok -> {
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
    private CompletionStage<Boolean> validate(WorkshopEdit edit, WorkshopPresence.Inspection inspection,
                                              @Nullable FoliaOnlinePlayerRef actor) {
        if (!edit.current()) {
            return completedFuture(false);
        }
        var permissions = edit.permissions();
        if (actor == null) {
            return permissions.isEmpty() ? presence.inspect(inspection) : completedFuture(false);
        }
        var entry = inspection.entry();
        var blocks = presence.inspect(inspection);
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
        var inspection = new WorkshopPresence.Inspection(entry, edit.epochs(), edit.site());
        for (var row : batch.after().values()) {
            if (inspection.epochs().containsKey(row.ref())) {
                continue;
            }
            var before = batch.before().get(row.ref().instanceId());
            if (plan != null || store.codec().changesInventory(before, row.fields())) {
                return reject(edit.identity());
            }
        }
        return validate(edit, inspection, actor).thenComposeAsync(valid -> {
            if (!valid || !edit.current() || !store.writers().accepting() || !edit.admit()) {
                return reject(edit.identity());
            }
            try {
                var stage = plan == null
                        ? settle(batch, new Transfer(edit.opId(), amount, Status.COMMITTED))
                        : deliver(batch, edit.endpoint(), plan, () -> validate(edit, inspection, actor), edit::current);
                if (stage == null) {
                    stage = reject(edit.identity());
                }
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

    /**
     * 在原同主队列内完成一次外部交付。普通机器复验现场和权限，拆机返还复验原返还权，
     * 玩家连接、回执和逐槽试装均由原端点在实体域复核。
     *
     * @param batch 已封存的操作及写集
     * @param endpoint 唯一获准改槽的端点
     * @param plan 端点的原始试装计划
     * @param validate 取证和改槽前分别执行的业务复验
     * @param current 最后认领时同步核对来源仍有效
     * @return 结案结果，未获预留时为空，由来源决定如何处理未受理的尝试
     */
    @Nullable CompletionStage<Transfer> deliver(WorkshopStore.Batch batch, IWorkshopEndpoint endpoint,
                                                Transfer.Plan plan, Supplier<CompletionStage<Boolean>> validate,
                                                BooleanSupplier current) {
        var target = endpoint.target();
        BooleanSupplier authorized = () -> current.getAsBoolean() && store.writers().accepting();
        var confirmed = new AtomicReference<Transfer>();
        CompletionStage<Transfer> delivery;
        try {
            var prepared = store.prepare(batch, target, plan);
            if (prepared == null) {
                return null;
            }
            delivery = prepared.thenComposeAsync(pending -> {
                var ticket = pending.intent().ticket();
                return validate.get()
                        .thenCompose(valid -> valid && authorized.getAsBoolean()
                                ? endpoint.capture(ticket, authorized)
                                : completedFuture(Optional.<Delivery.Proof>empty()))
                        .thenComposeAsync(before -> before.isEmpty() ? store.journal().finish(pending, null)
                                : store.journal().arm(pending, before.get()).thenComposeAsync(armed ->
                                        apply(endpoint, armed, before.get(), validate, authorized), store.workers()),
                                store.workers())
                        .thenCompose(result -> {
                            // 只有原结案写集已同步并复读，才可在后续释放故障时保留其实际结论。
                            confirmed.set(result);
                            store.publish(batch, result);
                            return endpoint.release(ticket, result.status()).thenApply(ignored -> result);
                        });
            }, store.workers());
        } catch (RuntimeException failure) {
            delivery = CompletableFuture.failedStage(failure);
        }
        return delivery.thenApplyAsync(result -> {
            store.release(target, result.status());
            notifyChanged(batch, result);
            return result;
        }, store.workers()).exceptionally(failure -> isolate(batch, failure, confirmed.get()));
    }

    /** 一旦真实写者交回持久后像，只剩原号结案。末次认领前取消则确定拒绝。 */
    private CompletionStage<Transfer> apply(IWorkshopEndpoint endpoint, WorkshopJournal.Pending armed,
                                           Delivery.Proof before, Supplier<CompletionStage<Boolean>> validate,
                                           BooleanSupplier authorized) {
        var permit = new Delivery.Permit(before, authorized);
        return validate.get().thenCompose(valid ->
                        valid && authorized.getAsBoolean()
                                ? endpoint.apply(permit) : completedFuture(Optional.<Delivery.Proof>empty()))
                .whenComplete((ignored, failure) -> permit.revoke())
                .thenComposeAsync(after -> {
                    if (after.isPresent() && (!permit.claimed() || after.get().phase() != Delivery.Phase.AFTER)) {
                        throw new IllegalStateException("工坊端点未认领或提交了错误相位的证明：" + permit.ticket().opId());
                    }
                    return store.journal().finish(armed, after.orElse(null));
                }, store.workers());
    }

    /** 内部事务的提交和发布在同主串行期间完成，界面刷新不参与提交结果。 */
    CompletionStage<Transfer> settle(WorkshopStore.Batch batch, Transfer transfer) {
        return store.finish(batch, transfer).handle((result, failure) -> {
            if (failure != null) {
                return isolate(batch, failure, null);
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
     * 当次屏障失败时，运行库中可见的回执不能充当持久化证据。
     */
    private Transfer isolate(WorkshopStore.Batch batch, Throwable failure, @Nullable Transfer confirmed) {
        var refs = batch.before().values().stream().map(MachineRecord::ref).toList();
        store.writers().fault(batch.operation(), failure);
        store.isolate(refs);
        logger.error("猫猫工坊", "交付收尾失败，保留保护并停止新写入，请按操作号核查：" + batch.operation()
                + "，涉及机器 " + batch.before().keySet(), failure);
        refs.forEach(ref -> events.changed(ref, Change.UPDATED));
        // 原手扣件完成后，调用方会激活实物并推进下一格。保护未释放时必须停止续放，
        // 已提交的原号仍留在账本，冷启复核后只能完成这一格，绝不再扣一次。
        if (confirmed != null && !WorkshopJournal.DEBIT.equals(batch.identity().request().action())) {
            return confirmed;
        }
        return new Transfer(batch.operation(), 0, Status.UNCERTAIN);
    }
}
