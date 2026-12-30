package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.block.Block;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEndpoint;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.transfer.PlayerSlots;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Predicate;

/**
 * 一次所属人队列内的读写集。预览与结算复核同一批原记录，只有回调结束后的提交者能落库。
 * 玩家或容器的实际改槽程序最多登记一次，报价阶段不触碰库存。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
final class WorkshopEdit implements IWorkshopEdit {
    private final WorkshopJournal.Identity identity;
    private final MachineRef entry;
    private final @Nullable FoliaOnlinePlayerRef actor;
    private final WorkshopPresence presence;
    private final WorkshopStore store;
    private final FoliaExecutionService execution;
    private final PlayerSlots players;
    private final WorkshopProduction production;
    private final Map<UUID, MachineRecord> before = new HashMap<>();
    private final Map<UUID, Map<String, Object>> writes = new HashMap<>();
    // writes 在第一次修改时复制整行，只有实际写入生产字段的实例才参与扣取冲突检查。
    private final Map<UUID, ProductionChange> productionChanges = new HashMap<>();
    private final Map<MachineRef, Long> epochs = new HashMap<>();
    private Set<String> permissions = Set.of();
    private @Nullable Predicate<Block> site;
    private boolean valid = true;
    private boolean sealed;
    private boolean playerTransfer;
    private long deadline = Long.MAX_VALUE;
    private @Nullable Long loadedSet;
    private Transfer.@Nullable Plan plan;
    private @Nullable IWorkshopEndpoint endpoint;

    /**
     * 每台机器至多声明一个生产字段。本笔可反复直接更新该字段，或按报价扣取一次。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private enum ProductionChange {
        WRITTEN, TAKEN
    }

    WorkshopEdit(WorkshopJournal.Identity identity, MachineRecord initial, @Nullable FoliaOnlinePlayerRef actor,
                 WorkshopPresence presence, WorkshopStore store, FoliaExecutionService execution,
                 PlayerSlots players, WorkshopProduction production) {
        this.identity = identity;
        this.entry = initial.ref();
        this.actor = actor;
        this.presence = presence;
        this.store = store;
        this.execution = execution;
        this.players = players;
        this.production = production;
        before.put(entry.instanceId(), initial);
    }

    @Override
    public UUID opId() {
        return identity.request().opId();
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
        var previous = before.get(ref.instanceId());
        boolean blocked = !ref.equals(entry) && presence.pending(ref)
                && !(identity.system() && "remove".equals(identity.request().action())
                && presence.confirmedRemoval(ref));
        if (row == null || blocked || previous != null && previous != row
                || !ref.equals(entry) && store.codec().legacyShell(row)) {
            // 试算期间另一 Region 可以先取得拆机许可。已读取的快照仍能完成纯计算，但不能再结案。
            valid = false;
            return previous != null && previous.ref().equals(ref) ? previous : null;
        }
        before.putIfAbsent(ref.instanceId(), row);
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

    /** {@inheritDoc} */
    @Override
    public void requireSite(Predicate<Block> check) {
        if (sealed) {
            throw new IllegalStateException("工坊操作回调已经结束。");
        }
        site = site == null ? Objects.requireNonNull(check) : site.and(check);
    }

    @Nullable Predicate<Block> site() {
        return site;
    }

    /** {@inheritDoc} */
    @Override
    public void requirePermission(String node) {
        if (sealed) {
            throw new IllegalStateException("工坊操作回调已经结束。");
        }
        if (node.isBlank()) {
            throw new IllegalArgumentException("工坊操作的权限节点不能为空。");
        }
        if (permissions.isEmpty()) {
            permissions = new HashSet<>();
        }
        permissions.add(node);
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
        var source = production.snapshot(row);
        if (source != null && key.equals(source.field())) {
            var previous = productionChanges.putIfAbsent(ref.instanceId(), ProductionChange.WRITTEN);
            if (previous == ProductionChange.TAKEN) {
                valid = false;
                return;
            }
            deadline = Math.min(deadline, source.state().nextAt());
        }
        writes.computeIfAbsent(ref.instanceId(), ignored -> new HashMap<>(row.fields()))
                .put(key, Objects.requireNonNull(value));
    }

    /** 首件定品也依赖尚无产品的候选机器。结算时刻一到，旧的空报价便不能再用于定品。 */
    private WorkshopProduction.@Nullable Snapshot<?> source(MachineRef ref) {
        var row = original(ref);
        if (row == null || !require(ref, row.revision(), true)) {
            return null;
        }
        var source = production.snapshot(row);
        if (source != null) {
            deadline = Math.min(deadline, source.state().nextAt());
        }
        return source;
    }

    @Override
    public Transfer.@Nullable Offer offer(MachineRef ref) {
        var source = source(ref);
        return source == null ? null : source.offer(before.get(ref.instanceId()));
    }

    /** 扣取失败后，即使扩展忽略返回值或捕获生产规则异常，也不能单独提交接收端的增量。 */
    @Override
    public boolean take(Transfer.Offer offer, int amount) {
        if (sealed) {
            throw new IllegalStateException("工坊操作回调已经结束。");
        }
        boolean taken = false;
        try {
            if (!valid || amount <= 0 || amount > offer.available()) {
                return false;
            }
            var ref = offer.ref();
            var source = source(ref);
            long now = System.currentTimeMillis();
            if (source == null || now >= deadline || productionChanges.containsKey(ref.instanceId())
                    || !offer.equals(source.offer(before.get(ref.instanceId())))) {
                return false;
            }
            write(ref, source.field(), source.take(amount, now));
            if (!valid) {
                return false;
            }
            productionChanges.put(ref.instanceId(), ProductionChange.TAKEN);
            taken = true;
            return true;
        } finally {
            if (!taken) {
                valid = false;
            }
        }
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
        if (sealed || playerTransfer || plan != null) {
            throw new IllegalStateException("每笔工坊操作只能试算一次玩家交付。");
        }
        playerTransfer = true;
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
            external(candidate, players.endpoint(player, actor, opId(), candidate,
                    viewer -> presence.authorized(viewer, entry)));
            return candidate.amount();
        });
    }

    @Override
    public void external(Transfer.Plan plan, IWorkshopEndpoint endpoint) {
        if (sealed || this.plan != null) {
            throw new IllegalStateException("每笔工坊操作只能登记一个待交付端点。");
        }
        this.plan = Objects.requireNonNull(plan);
        this.endpoint = Objects.requireNonNull(endpoint);
    }

    Transfer.@Nullable Plan plan() {
        return plan;
    }

    IWorkshopEndpoint endpoint() {
        return Objects.requireNonNull(endpoint, "工坊交付端点尚未登记。");
    }

    WorkshopJournal.Identity identity() {
        return identity;
    }

    List<MachineRef> involved() {
        return before.values().stream().map(MachineRecord::ref).toList();
    }

    Map<MachineRef, Long> epochs() {
        return Map.copyOf(epochs);
    }

    Set<String> permissions() {
        return Set.copyOf(permissions);
    }

    boolean current() {
        // 未能生成外部计划的试算不能降为机内写入，即使扩展误报了成功数量。
        return valid && (!playerTransfer || plan != null) && System.currentTimeMillis() < deadline
                && presence.valid(epochs, entry.ownerId(), loadedSet);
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
            // 两台关联机都已拆除时，仍核对对方原文，但保留其原修订给它自己的退役事务。
            if (remove && !entry.equals(row.ref()) && presence.confirmedRemoval(row.ref())) {
                return;
            }
            if (remove && store.codec().changesInventory(row, fields)) {
                throw new IllegalStateException("拆机仅允许清理关系，不能同时修改库存：" + row.ref());
            }
            if (!fields.equals(row.fields())) {
                after.put(id, store.codec().encode(row.ref(), Math.incrementExact(row.revision()), fields));
            }
        });
        return new WorkshopStore.Batch(identity, before, after, remove ? entry.instanceId() : null);
    }
}
