package org.zexnocs.teaneko.mc.feature.workshop;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle;
import org.zexnocs.teaneko.mc.feature.workshop.transfer.PlayerSlots;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * 一次所属人队列内的读写集。预览与结算复核同一批原记录，只有回调结束后的提交者能落库。
 * 玩家或容器的实际改槽程序最多登记一次，报价阶段不触碰库存。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class WorkshopEdit implements IWorkshopEdit {
    private final UUID operation;
    private final MachineRef entry;
    private final @Nullable FoliaOnlinePlayerRef actor;
    private final WorkshopPresence presence;
    private final WorkshopStore store;
    private final FoliaExecutionService execution;
    private final PlayerSlots players;
    private final PlanterCycle growth;
    private final Map<UUID, MachineRecord> before = new HashMap<>();
    private final Map<UUID, Map<String, Object>> writes = new HashMap<>();
    private final Map<MachineRef, Long> epochs = new HashMap<>();
    private boolean valid = true;
    private boolean sealed;
    private long deadline = Long.MAX_VALUE;
    private @Nullable Long loadedSet;
    private Transfer.@Nullable Plan plan;
    private @Nullable Supplier<CompletionStage<Transfer.Status>> endpoint;

    WorkshopEdit(UUID operation, MachineRecord initial, @Nullable FoliaOnlinePlayerRef actor,
                 WorkshopPresence presence, WorkshopStore store, FoliaExecutionService execution,
                 PlayerSlots players, PlanterCycle growth) {
        this.operation = operation;
        this.entry = initial.ref();
        this.actor = actor;
        this.presence = presence;
        this.store = store;
        this.execution = execution;
        this.players = players;
        this.growth = growth;
        before.put(entry.instanceId(), initial);
    }

    @Override
    public UUID opId() {
        return operation;
    }

    /** 即便调用方误用其他主人的标识，也不能把此人数据带进当前写集。 */
    private @Nullable MachineRecord original(MachineRef ref) {
        if (sealed) {
            throw new IllegalStateException("工坊操作回调已经结束。");
        }
        if (!ref.ownerId().equals(entry.ownerId())) {
            valid = false;
            return null;
        }
        var row = store.current(ref);
        if (row == null || !ref.equals(entry) && presence.pending(ref)) {
            valid = false;
            return null;
        }
        var previous = before.putIfAbsent(ref.instanceId(), row);
        if (previous != null && previous != row) {
            valid = false;
            return null;
        }
        return row;
    }

    @Override
    public boolean requireLoadedSet() {
        if (sealed) {
            throw new IllegalStateException("工坊操作回调已经结束。");
        }
        long generation = presence.loadedSet(entry.ownerId());
        if (generation < 0 || loadedSet != null && generation != loadedSet) {
            valid = false;
        }
        loadedSet = generation;
        return valid;
    }

    @Override
    public boolean require(MachineRef ref, long revision, boolean online) {
        var row = original(ref);
        if (row == null || row.revision() != revision) {
            valid = false;
        } else if (online) {
            long epoch = presence.epoch(ref);
            var previous = epochs.putIfAbsent(ref, epoch);
            if (epoch < 0 || previous != null && previous != epoch) {
                valid = false;
            }
        }
        return valid;
    }

    @Override
    public <T> T read(MachineRef ref, String key, Class<T> type, T initial) {
        var row = original(ref);
        if (row == null) {
            throw new IllegalStateException("工坊读取的机器已失效或不属于当前放置者。");
        }
        return type.cast(writes.getOrDefault(ref.instanceId(), row.fields()).getOrDefault(key, initial));
    }

    @Override
    public void write(MachineRef ref, String key, Object value) {
        var row = original(ref);
        if (row == null) {
            return;
        }
        if (key.equals("growth")) {
            var state = (PlanterCycle.State) row.fields().get(key);
            deadline = Math.min(deadline, state.nextAt());
        }
        writes.computeIfAbsent(ref.instanceId(), ignored -> new HashMap<>(row.fields()))
                .put(key, Objects.requireNonNull(value));
    }

    /** 报价只含产品。品样与修订一起使用，不能拿报价修改母种、料槽或插件。 */
    static Transfer.@Nullable Offer product(MachineRecord row) {
        if (row.fields().get("growth") instanceof PlanterCycle.State state && state.product() != null) {
            return new Transfer.Offer(row.ref(), row.revision(), state.product(), state.productCount());
        }
        return null;
    }

    @Override
    public Transfer.@Nullable Offer offer(MachineRef ref) {
        var row = original(ref);
        if (row == null || !require(ref, row.revision(), true)) {
            return null;
        }
        // 首件定品也依赖尚无产品的候选盆。结算时刻一到，旧的空报价便不能再用于定品。
        if (row.fields().get("growth") instanceof PlanterCycle.State state) {
            deadline = Math.min(deadline, state.nextAt());
        }
        return product(row);
    }

    @Override
    public boolean take(Transfer.Offer offer, int amount) {
        var ref = offer.ref();
        if (amount <= 0 || amount > offer.available() || !offer.equals(offer(ref))
                || writes.getOrDefault(ref.instanceId(), Map.of()).containsKey("growth")) {
            return false;
        }
        var state = (PlanterCycle.State) before.get(ref.instanceId()).fields().get("growth");
        long now = System.currentTimeMillis();
        if (now >= state.nextAt()) {
            return false;
        }
        write(ref, "growth", growth.takeProduct(state, amount, now));
        return true;
    }

    @Override
    public CompletionStage<Integer> deposit(int slot, StackSample sample, int expectedCount, int max) {
        return prepare(slot, sample, expectedCount, max);
    }

    @Override
    public CompletionStage<Integer> withdraw(StackSample sample, int max) {
        return prepare(null, sample, 0, max);
    }

    /** 只在玩家拥有域试算完整改槽前后像，实际执行仍用同一连接二次校验。 */
    private CompletionStage<Integer> prepare(@Nullable Integer slot, StackSample sample, int expectedCount, int max) {
        if (actor == null || max <= 0 || !valid) {
            return CompletableFuture.completedFuture(0);
        }
        return execution.supplyForPlayer(actor, player -> {
            if (!presence.authorized(player, entry)) {
                return 0;
            }
            var candidate = slot == null ? players.withdraw(player, sample, max)
                    : players.deposit(player, slot, sample, expectedCount, max);
            if (candidate == null) {
                return 0;
            }
            external(candidate, () -> deliver(actor, candidate));
            return candidate.amount();
        });
    }

    /** 断线取消与玩家域回调竞争执行权。未改槽可撤销，已开始却未拿到结果时保留现场核账。 */
    private CompletionStage<Transfer.Status> deliver(FoliaOnlinePlayerRef player, Transfer.Plan candidate) {
        var result = new AtomicReference<Transfer.Status>();
        return execution.supplyForPlayer(player, viewer -> {
            if (!presence.authorized(viewer, entry) || !current()) {
                result.compareAndSet(null, Transfer.Status.REJECTED);
            } else if (result.compareAndSet(null, Transfer.Status.UNCERTAIN)) {
                result.set(players.execute(viewer, operation, candidate));
            }
            return result.get();
        }).handle((status, failure) -> {
            if (failure == null) {
                return status;
            }
            if (TaskFuture.unwrapException(failure) instanceof CancellationException) {
                result.compareAndSet(null, Transfer.Status.REJECTED);
                return result.get();
            }
            throw new CompletionException(failure);
        });
    }

    @Override
    public void external(Transfer.Plan plan, Supplier<CompletionStage<Transfer.Status>> execute) {
        if (sealed || this.plan != null) {
            throw new IllegalStateException("每笔工坊操作只能登记一个待交付端点。");
        }
        this.plan = Objects.requireNonNull(plan);
        this.endpoint = Objects.requireNonNull(execute);
    }

    Transfer.@Nullable Plan plan() {
        return plan;
    }

    CompletionStage<Transfer.Status> execute() {
        var action = Objects.requireNonNull(endpoint, "工坊交付许可已使用或不存在。");
        endpoint = null;
        return action.get();
    }

    List<MachineRef> involved() {
        return before.values().stream().map(MachineRecord::ref).toList();
    }

    Map<MachineRef, Long> epochs() {
        return Map.copyOf(epochs);
    }

    boolean current() {
        return valid && System.currentTimeMillis() < deadline && presence.valid(epochs, entry.ownerId(), loadedSet);
    }

    /** 只核对加载集合和占用情况。到期结算本身须能接管已过期的原轮次。 */
    boolean admit() {
        return valid && presence.admit(involved(), epochs, entry.ownerId(), loadedSet);
    }

    /** 编码统一回到异步域。已失效的写集绝不生成可提交记录。 */
    WorkshopStore.Batch seal(boolean remove) {
        if (!valid || sealed) {
            throw new IllegalStateException("无法结算失效或重复使用的工坊操作。");
        }
        sealed = true;
        var after = new HashMap<UUID, MachineRecord>();
        writes.forEach((id, fields) -> {
            var row = before.get(id);
            if (!fields.equals(row.fields())) {
                after.put(id, store.encode(row.ref(), Math.incrementExact(row.revision()), fields));
            }
        });
        return new WorkshopStore.Batch(entry.ownerId(), operation, before, after, remove ? entry.instanceId() : null);
    }
}
