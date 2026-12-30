package org.zexnocs.teaneko.mc.feature.workshop;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.actuator.task.KeyedStageQueue;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.database.easydata.general.GeneralEasyData;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.feature.workshop.api.Delivery;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static java.util.concurrent.CompletableFuture.completedFuture;

/**
 * 同主机器共用一份已提交视图。启动和编码在异步域进行，提交时按键序验原文，
 * 保存完成后才一次替换该主人的快照。外部端点的执行许可与最终回执分开落库。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
@Service
final class WorkshopStore implements AutoCloseable {
    // 游戏线程只投递不可变数据。队列过载明确失败，绝不在调用者线程执行数据库工作。
    private final ExecutorService workers = new ThreadPoolExecutor(8, 8, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8192), Thread.ofVirtual().name("工坊账本-", 0).factory());
    private final WorkshopWriters writers = new WorkshopWriters();
    private final WorkshopJournal journal;
    private final WorkshopCodec codec;
    private final GeneralEasyData data;
    private final FoliaStorageService storage;
    private final WorkshopBinding binding;
    private final KeyedStageQueue<UUID> queues = new KeyedStageQueue<>();
    private final Map<UUID, Map<UUID, MachineRecord>> owners = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> retired = new ConcurrentHashMap<>();
    private final Map<UUID, TreeMap<UUID, WorkshopReturn>> returns = new HashMap<>();
    private final Map<UUID, UUID> pendingExchanges = new HashMap<>();
    private final Map<UUID, String> exchanges = new HashMap<>();
    private final Set<UUID> quarantined = new HashSet<>();
    private final Set<UUID> uncertain = ConcurrentHashMap.newKeySet();
    private final Set<String> heldEndpoints = new HashSet<>();
    private final Map<String, Delivery.Target> receipts = new HashMap<>();
    private final Set<String> heldUnits = new HashSet<>();
    private volatile boolean closed;

    WorkshopStore(IEasyDataService service, List<IWorkshopRecords> formats, FoliaStorageService storage,
                  WorkshopBinding binding, DataSource source) {
        this.data = new GeneralEasyData(service, "teaneko.workshop");
        this.journal = new WorkshopJournal(service, workers, source);
        this.codec = new WorkshopCodec(formats);
        this.storage = storage;
        this.binding = binding;
    }

    WorkshopWriters writers() {
        return writers;
    }

    Executor workers() {
        return workers;
    }

    WorkshopJournal journal() {
        return journal;
    }

    /** 按单一放置者串行。调用者只观察完成结果，取消不能使队尾越过真实写者。 */
    <T> CompletionStage<T> serial(UUID owner, Supplier<CompletionStage<T>> work) {
        return queues.submit(owner, () -> CompletableFuture.supplyAsync(work, workers).thenCompose(stage -> stage));
    }

    /**
     * 只允许已在停写窗口完成核对和结案的目录上线。全新空库可绑定已由引导建立的存档世代。
     * 游戏内不替代离线恢复，以免常加载区块已开始运行后再做第一次业务裁定。
     */
    CompletionStage<Recovery> restore() {
        return CompletableFuture.supplyAsync(() -> {
            if (!storage.available()) {
                throw new IllegalStateException("缺少同版存储保护，无法开放工坊。");
            }
            binding.requireWriteConfiguration();
            journal.openWrites();
            return journal.snapshot();
        }, workers).thenComposeAsync(rows -> {
            var state = binding.inspect(storage.archive(), rows);
            if (state.bound()) {
                return completedFuture(rows);
            }
            if (!state.initializing() || state.ticket() == null || !storage.units().isEmpty()) {
                throw new IllegalStateException("工坊未取得首次登记许可或仍须停写迁移，禁止从区块重建空仓。");
            }
            if (state.schema() != null) {
                return completedFuture(rows);
            }
            var baseline = WorkshopInspection.baseline(storage.archive(), state.ticket().signature(), rows);
            return journal.bind(baseline, rows).thenApplyAsync(ignored -> journal.snapshot(), workers);
        }, workers).thenApplyAsync(rows -> {
            var checked = WorkshopInspection.check(rows, storage, codec);
            if (!checked.decisions().isEmpty()) {
                throw new IllegalStateException("工坊存在未结案交付，须在世界载入前执行离线恢复：" + checked.ids());
            }
            binding.confirm(binding.inspect(storage.archive(), rows), storage);
            var groups = new HashMap<UUID, Map<UUID, MachineRecord>>();
            for (var row : checked.machines().values()) {
                groups.computeIfAbsent(row.ref().ownerId(), ignored -> new HashMap<>())
                        .put(row.ref().instanceId(), row);
            }
            synchronized (this) {
                if (closed) {
                    throw new IllegalStateException("工坊在读取目录时已经关闭。");
                }
                groups.forEach((owner, records) -> owners.put(owner, Map.copyOf(records)));
                retired.putAll(checked.retired());
                exchanges.putAll(checked.exchanges());
                checked.available().values().forEach(value -> returns.computeIfAbsent(value.actor(),
                        ignored -> new TreeMap<>()).put(value.removal(), value));
                receipts.putAll(checked.receipts());
            }
            return new Recovery(checked.machines().values().stream().map(MachineRecord::ref).toList(),
                    checked.grants());
        }, workers);
    }

    Map<UUID, MachineRecord> snapshot(UUID owner) {
        return owners.getOrDefault(owner, Map.of());
    }

    @Nullable MachineRecord current(MachineRef ref) {
        var row = snapshot(ref.ownerId()).get(ref.instanceId());
        return row != null && row.ref().equals(ref) ? row : null;
    }

    /** 实物预留必须与原版存储保护使用同一存档世代。 */
    UUID archive() {
        return storage.archive();
    }

    /** 自动领取只查本次原号，手动领取在本人未兑现的权利中确定一笔。 */
    synchronized @Nullable WorkshopReturn available(UUID actor, @Nullable UUID removal) {
        var entries = returns.get(actor);
        if (entries == null) {
            return null;
        }
        return removal == null ? entries.firstEntry().getValue() : entries.get(removal);
    }

    /** 本轮无法解码的原件只退出可领取索引。保留原始账行，修复物品定义后重新核对。 */
    synchronized void quarantine(WorkshopReturn value) {
        var entries = returns.get(value.actor());
        if (entries != null && entries.remove(value.removal(), value)) {
            quarantined.add(value.actor());
            if (entries.isEmpty()) {
                returns.remove(value.actor());
            }
        }
    }

    synchronized boolean hasQuarantined(UUID actor) {
        return quarantined.contains(actor);
    }

    /** 同一业务号可能同时来自不同玩家，必须在进入任一玩家的队列之前完成仲裁。 */
    synchronized boolean reserveExchange(UUID key, UUID operation) {
        return !closed && !exchanges.containsKey(key) && pendingExchanges.putIfAbsent(key, operation) == null;
    }

    synchronized boolean pendingExchange(UUID key) {
        return pendingExchanges.containsKey(key);
    }

    synchronized boolean holdsExchange(UUID key, UUID operation) {
        return operation.equals(pendingExchanges.get(key));
    }

    synchronized @Nullable String committedExchange(UUID key) {
        return exchanges.get(key);
    }

    /** 只有明确拒绝才释放尝试。结案迟到不能解开后续操作的占用。 */
    synchronized void cancelExchange(UUID key, UUID operation) {
        pendingExchanges.remove(key, operation);
    }

    boolean retired(UUID instance) {
        return retired.containsKey(instance);
    }

    /** 只有原拆除操作已经结案，才可清掉尚未来得及清理的区块标记。 */
    boolean retiredBy(UUID instance, UUID operation) {
        return operation.equals(retired.get(instance));
    }

    boolean uncertain(MachineRef ref) {
        return uncertain.contains(ref.instanceId());
    }

    void isolate(Iterable<MachineRef> refs) {
        refs.forEach(ref -> uncertain.add(ref.instanceId()));
    }


    /** 许可回执和业务结案均不再依赖可能提前失效的 Folia 异步调度器。 */
    CompletionStage<Void> grant(String key, @Nullable String previous, @Nullable String next) {
        return CompletableFuture.supplyAsync(() -> data.get("registry").getTaskConfig("工坊放置许可")
                        .replaceIfEqual(key, previous, next).pushWithFuture().finishStage(), workers)
                .thenCompose(stage -> stage)
                .thenApply(ignored -> null);
    }

    WorkshopCodec codec() {
        return codec;
    }

    @Nullable Transfer previous(WorkshopJournal.Identity identity) {
        return journal.previous(identity, storage.archive());
    }

    /** 同一封签不能换位置并发使用，同一区块的不同箱桶也不能争用一次物理保存。 */
    synchronized boolean reserve(Delivery.Target target) {
        if (closed || heldUnits.contains(target.unit()) || heldEndpoints.contains(target.endpoint())
                || !WorkshopUnitHistory.follows(target, receipts.get(target.endpoint()))) {
            return false;
        }
        heldUnits.add(target.unit());
        heldEndpoints.add(target.endpoint());
        return true;
    }

    /** 仅在原生端点已核实释放后更新热路径中的回执，不让旧报价接在新成交之后。 */
    synchronized void release(Delivery.Target target, Transfer.Status status) {
        if (!closed && status == Transfer.Status.COMMITTED) {
            receipts.put(target.endpoint(), target);
        }
        heldUnits.remove(target.unit());
        heldEndpoints.remove(target.endpoint());
    }

    /**
     * 在占用存储单元之前检查原文。未支持的请求只拒绝原号，持久预留的故障交由恢复协议处理。
     *
     * @param batch 已封存的机器修订
     * @param target 端点本次报价对应的原生存档
     * @param plan 已试算的物品变动
     * @return 取得占用后提交预留的完成阶段，未取得写权时为空
     */
    @Nullable CompletionStage<WorkshopJournal.Pending> prepare(Batch batch, Delivery.Target target, Transfer.Plan plan) {
        var changes = batch.changes();
        if (!target.endpoint().equals(plan.endpoint()) || !codec.supports(changes, plan)) {
            return null;
        }
        if (batch.identity().playerAction()
                && !holdsExchange(batch.identity().entry(), batch.operation())) {
            return null;
        }
        if (WorkshopReturn.ACTION.equals(batch.identity().request().action())) {
            var source = WorkshopReturn.decode(batch.identity().request().arguments().getFirst());
            if (!source.archive().equals(storage.archive()) || !source.equals(available(batch.owner(), source.removal()))
                    || !retiredBy(source.ref().instanceId(), source.removal())) {
                return null;
            }
        }
        if (!reserve(target)) {
            return null;
        }
        return journal.prepare(storage.archive(), storage.run(), changes, target, plan);
    }

    /** 站点登记、拆机和内部搬运直接结案。重复登记只读原回执，不重发已经过期的机器快照。 */
    CompletionStage<Transfer> finish(Batch batch, Transfer result) {
        if (closed) {
            throw new IllegalStateException("工坊已停止受理提交。");
        }
        if (!batch.operation().equals(result.opId()) || result.status() == Transfer.Status.UNCERTAIN) {
            throw new IllegalArgumentException("操作号不匹配或结果未确认时不能结案。");
        }
        if (batch.identity().system()) {
            var replay = previous(batch.identity());
            if (replay != null) {
                return completedFuture(replay);
            }
        }
        if (batch.removed() != null && !batch.identity().request().arguments().isEmpty()) {
            var source = WorkshopReturn.decode(batch.identity().request().arguments().getFirst());
            var old = batch.before().get(batch.removed());
            if (!source.ref().equals(old.ref()) || source.revision() != old.revision() || !codec.removable(old)) {
                throw new IllegalStateException("退役前值与验空的原实例或修订不符。");
            }
        }
        return journal.internal(storage.archive(), batch.changes(), result)
                .thenApply(ignored -> publish(batch, result));
    }

    /** 同主队列仍占有原顺序。数据库确认后一次发布，不依赖通知回调，也不覆盖更晚修订。 */
    synchronized Transfer publish(Batch batch, Transfer result) {
        if (result.status() == Transfer.Status.COMMITTED && !closed) {
            if (batch.identity().playerAction()) {
                var key = batch.identity().entry();
                if (!pendingExchanges.remove(key, batch.operation())
                        || exchanges.putIfAbsent(key, batch.identity().request().arguments().getFirst()) != null) {
                    throw new IllegalStateException("玩家整笔交付的业务号占用与结案不符：" + batch.operation());
                }
                return result;
            }
            if (batch.identity().request().action().equals(WorkshopReturn.ACTION)) {
                var receipt = WorkshopReturn.decode(batch.identity().request().arguments().getFirst());
                var entries = returns.get(receipt.actor());
                if (entries != null && entries.remove(receipt.removal(), receipt) && entries.isEmpty()) {
                    returns.remove(receipt.actor());
                }
                return result;
            }
            var next = new HashMap<>(snapshot(batch.owner()));
            next.putAll(batch.after());
            if (batch.removed() != null) {
                next.remove(batch.removed());
                retired.put(batch.removed(), batch.operation());
                var parameters = batch.identity().request().arguments();
                if (!parameters.isEmpty()) {
                    var receipt = WorkshopReturn.decode(parameters.getFirst());
                    if (receipt.sample() != null) {
                        returns.computeIfAbsent(receipt.actor(), ignored -> new TreeMap<>())
                                .put(batch.operation(), receipt);
                    }
                }
            }
            owners.put(batch.owner(), Map.copyOf(next));
        }
        return result;
    }

    /** 正常停服时先完成排空。意外停用不能使观察者取得成功凭证或抛弃队列中的等待者。 */
    @Override
    public void close() {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            owners.clear();
            retired.clear();
            returns.clear();
            pendingExchanges.clear();
            exchanges.clear();
            quarantined.clear();
            uncertain.clear();
            heldEndpoints.clear();
            receipts.clear();
            heldUnits.clear();
        }
        writers.close();
        queues.close();
        workers.shutdown();
    }

    /**
     * 异步恢复后一次交付的目录与区块标记。遗留未决永远先在停写窗口处理。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Recovery(List<MachineRef> machines, Map<String, String> grants) {
    }

    /**
     * 一笔同主事务，未变更的相关方只在前置条件中出现。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Batch(WorkshopJournal.Identity identity, Map<UUID, MachineRecord> before,
                 Map<UUID, MachineRecord> after, @Nullable UUID removed) {
        Batch {
            before = Map.copyOf(before);
            after = Map.copyOf(after);
            if (removed != null && (!before.containsKey(removed) || after.containsKey(removed))) {
                throw new IllegalArgumentException("待拆机器与交付的变更集冲突。");
            }
        }

        /** 现场登记的操作号由区块锚点保存，补录不能生成新的请求。 */
        Batch(UUID owner, UUID operation, Map<UUID, MachineRecord> before, Map<UUID, MachineRecord> after,
              @Nullable UUID removed) {
            this(new WorkshopJournal.Identity(owner, null,
                            removed == null ? after.keySet().iterator().next() : removed, true,
                            WorkshopRequest.of(operation, removed == null ? "register" : "remove")),
                    before, after, removed);
        }

        UUID operation() {
            return identity.request().opId();
        }

        UUID owner() {
            return identity.owner();
        }

        WorkshopJournal.Changes changes() {
            var original = new TreeMap<String, String>();
            before.forEach((id, row) -> original.put(id.toString(), row.raw()));
            var updated = new TreeMap<String, String>();
            after.forEach((id, row) -> updated.put(id.toString(), row.raw()));
            return new WorkshopJournal.Changes(identity, original, updated, Objects.toString(removed, null));
        }
    }
}
