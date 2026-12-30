package org.zexnocs.teaneko.mc.feature.workshop.transfer;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageRequest;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageBridge;
import org.zexnocs.teaneko.mc.feature.workshop.api.Delivery;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEndpoint;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 单笔原版库存交付。在拥有域内借用现场，调度取消只能撤销尚未进入的回调；
 * 一旦进入，必须拿到真实写者的结果才能推进业务。观察者不能取消写者。
 *
 * @param <T> 仅在本次拥有域回调中可用的现场对象
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
public abstract class NativeEndpoint<T> implements IWorkshopEndpoint {
    private final IFoliaStorageBridge bridge;
    private final UUID operation;
    private final Transfer.Plan plan;
    private final Delivery.Target target;
    private final AtomicReference<Delivery.Ticket> reservation = new AtomicReference<>();
    private final AtomicReference<Phase> phase = new AtomicReference<>(Phase.CAPTURING);
    private final CompletableFuture<Void> released = new CompletableFuture<>();
    private volatile @Nullable FoliaStorageFact captured;

    /**
     * 写者实际回报前不产生可释放的结果，异常时保持在途相位等候故障恢复。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private enum Phase {
        CAPTURING, READY, APPLYING, REJECTED, APPLIED, RELEASING
    }

    /** 原封签、原位置和逐槽报价在预留前一次性固定。 */
    protected NativeEndpoint(IFoliaStorageBridge bridge, UUID operation, Transfer.Plan plan,
                             FoliaStorageRequest.Target location, String beforeReceipt, String afterReceipt) {
        this.bridge = bridge;
        this.operation = operation;
        this.plan = plan;
        target = new Delivery.Target(location.unit(), plan.endpoint(), location.identity(), beforeReceipt, afterReceipt);
    }

    @Override
    public final Delivery.Target target() {
        return target;
    }

    /** 原连接或目标区块已不可用时，由执行域明确取消尚未进入的回调。 */
    protected abstract CompletionStage<Void> visit(Consumer<T> callback);

    /** 重新验证当前加载代、真实位置、权限、回执和完整试装。 */
    protected abstract boolean eligible(T owner);

    /** 仅在同步保护窗口内调用，第一槽之前认领，返回假时必须已经完整恢复或没有写入。 */
    protected abstract boolean mutate(T owner, Delivery.Permit permit);

    /** SQL 终态后继续必要的原生动作，玩家可由引导在断线后释放，箱桶须回到原位置。 */
    protected abstract CompletionStage<Void> releaseHeld(IFoliaStorageBridge storage, Delivery.Ticket ticket,
                                                         Transfer.Status status);

    /** {@inheritDoc} */
    @Override
    public final CompletionStage<Optional<Delivery.Proof>> capture(Delivery.Ticket ticket, BooleanSupplier valid) {
        if (!operation.equals(ticket.opId()) || !target.equals(ticket.target()) || !plan.equals(ticket.plan())
                || !reservation.compareAndSet(null, ticket)) {
            return CompletableFuture.failedFuture(new IllegalStateException("前像票与原始报价不符或已经使用。"));
        }
        boolean separate = plan.exchangeSlot() != null || plan.debitSlot() != null && plan.slots().size() == 2;
        var first = plan.slots().getFirst();
        String sample = separate ? "" : Objects.requireNonNull(first.after() == null ? first.before() : first.after())
                .encoded();
        var request = new FoliaStorageRequest(ticket.archive(), ticket.run(), operation, ticket.token(),
                ticket.sequence(), ticket.previous(), new FoliaStorageRequest.Target(target.unit(), target.identity()),
                target.endpoint(), target.beforeReceipt(), target.afterReceipt(), sample, plan.storageSlots(),
                plan.costCount() == null ? 0 : plan.costCount());
        return owned(Optional.empty(), owner -> {
            if (!valid.getAsBoolean() || !eligible(owner)) {
                return CompletableFuture.completedFuture(Optional.empty());
            }
            return bridge.capture(request).thenApply(result -> result.map(fact -> {
                var proof = proof(ticket, fact, Delivery.Phase.BEFORE);
                captured = fact;
                phase.set(Phase.READY);
                return proof;
            }));
        });
    }

    /** {@inheritDoc} */
    @Override
    public final CompletionStage<Optional<Delivery.Proof>> apply(Delivery.Permit permit) {
        var before = captured;
        var ticket = permit.ticket();
        if (before == null || !ticket.equals(reservation.get())
                || !permit.before().equals(proof(ticket, before, Delivery.Phase.BEFORE))
                || !phase.compareAndSet(Phase.READY, Phase.APPLYING)) {
            return CompletableFuture.failedFuture(new IllegalStateException("改槽票与原生前像不符或已经使用。"));
        }
        return this.<Optional<Delivery.Proof>>owned(Optional.empty(), owner -> {
            if (!eligible(owner)) {
                return CompletableFuture.completedFuture(Optional.empty());
            }
            return bridge.apply(before, () -> mutate(owner, permit)).thenApply(result -> result.map(fact -> {
                if (!permit.claimed() || fact.generation() <= before.generation()
                        || !fact.before().equals(before.before()) || !fact.after().equals(before.after())) {
                    throw new IllegalStateException("原生后像没有对应的改槽授权或同一份前像。");
                }
                var proof = proof(ticket, fact, Delivery.Phase.AFTER);
                return proof;
            }));
        }).thenApply(result -> {
            phase.set(result.isPresent() ? Phase.APPLIED : Phase.REJECTED);
            return result;
        });
    }

    /** 两次都逐项绑定原票，不接受来自同一位置的旧操作或只凭业务回执签发的结果。 */
    private Delivery.Proof proof(Delivery.Ticket ticket, FoliaStorageFact fact, Delivery.Phase phase) {
        if (!fact.exact() || fact.applied() != (phase == Delivery.Phase.AFTER)
                || !ticket.archive().equals(fact.archive()) || !ticket.run().equals(fact.run())
                || !operation.equals(fact.opId()) || !ticket.token().equals(fact.token())
                || ticket.sequence() != fact.sequence() || ticket.previous() != fact.previous()
                || !target.unit().equals(fact.unit()) || !target.endpoint().equals(fact.endpoint())
                || !target.identity().equals(fact.identity()) || !target.beforeReceipt().equals(fact.beforeReceipt())
                || !target.afterReceipt().equals(fact.afterReceipt())) {
            throw new IllegalStateException("原生存储证明与本次票据或实际库存不一致。");
        }
        return new Delivery.Proof(ticket, phase, fact.generation(), fact.before(), fact.after());
    }

    /** 回调与执行域取消只允许一方取得执行权，取消无法覆盖已经开始的写入。 */
    protected final <R> CompletionStage<R> owned(@Nullable R retired, Function<T, CompletionStage<R>> action) {
        var result = new CompletableFuture<R>();
        var entered = new AtomicBoolean();
        try {
            visit(owner -> {
                if (!entered.compareAndSet(false, true)) {
                    return;
                }
                try {
                    action.apply(owner).whenComplete((proof, failure) -> {
                        if (failure == null) {
                            result.complete(proof);
                        } else {
                            result.completeExceptionally(failure);
                        }
                    });
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                }
            }).whenComplete((ignored, error) -> {
                if (entered.compareAndSet(false, true)) {
                    if (retired != null && (error == null
                            || TaskFuture.unwrapException(error) instanceof CancellationException)) {
                        result.complete(retired);
                    } else {
                        result.completeExceptionally(error == null
                                ? new IllegalStateException("持票端点的实际释放回调没有执行。") : error);
                    }
                }
            });
        } catch (Throwable failure) {
            if (entered.compareAndSet(false, true)) {
                result.completeExceptionally(failure);
            }
        }
        return result.minimalCompletionStage();
    }

    /** {@inheritDoc} */
    @Override
    public final CompletionStage<Void> release(Delivery.Ticket ticket, Transfer.Status status) {
        if (!ticket.equals(reservation.get()) || captured == null) {
            return CompletableFuture.completedFuture(null);
        }
        var state = phase.get();
        if (state == Phase.RELEASING) {
            return released.minimalCompletionStage();
        }
        boolean terminal = switch (status) {
            case REJECTED -> state == Phase.READY || state == Phase.REJECTED;
            case COMMITTED -> state == Phase.APPLIED;
            case UNCERTAIN -> false;
        };
        if (!terminal) {
            return CompletableFuture.failedFuture(new IllegalStateException("不能凭不一致的交付终态解除原生保护。"));
        }
        if (!phase.compareAndSet(state, Phase.RELEASING)) {
            if (phase.get() == Phase.RELEASING) {
                return released.minimalCompletionStage();
            }
            return CompletableFuture.failedFuture(new IllegalStateException("交付已开始执行，不能提前解除原生保护。"));
        }
        try {
            releaseHeld(bridge, ticket, status).whenComplete((ignored, failure) -> {
                if (failure == null) {
                    released.complete(null);
                } else {
                    released.completeExceptionally(failure);
                }
            });
        } catch (Throwable failure) {
            released.completeExceptionally(failure);
        }
        return released.minimalCompletionStage();
    }
}
