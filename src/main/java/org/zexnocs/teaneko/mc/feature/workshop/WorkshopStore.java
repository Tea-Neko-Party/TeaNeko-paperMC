package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.actuator.task.KeyedStageQueue;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDtoTaskConfig;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.database.easydata.general.GeneralEasyData;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 同主机器共用一份已提交视图。启动和编码在异步域进行，提交时按键序验原文，
 * 保存完成后才一次替换该主人的快照。外部端点的执行许可与最终回执分开落库。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Service
final class WorkshopStore implements AutoCloseable {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private final GeneralEasyData data;
    private final List<IWorkshopRecords> formats;
    private final FoliaExecutionService execution;
    private final KeyedStageQueue<UUID> queues = new KeyedStageQueue<>();
    private final Map<UUID, Map<UUID, MachineRecord>> owners = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> retired = new ConcurrentHashMap<>();
    private final Set<UUID> uncertain = ConcurrentHashMap.newKeySet();
    private final Set<String> heldEndpoints = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    WorkshopStore(IEasyDataService service, List<IWorkshopRecords> formats, FoliaExecutionService execution) {
        this.data = new GeneralEasyData(service, "teaneko.workshop");
        this.formats = List.copyOf(formats);
        this.execution = execution;
    }

    /** 按单一放置者串行。回调从异步域开始，完成后才允许下一笔读快照。 */
    <T> CompletionStage<T> serial(UUID owner, Supplier<CompletionStage<T>> work) {
        return queues.submit(owner, () -> execution.supplyAsync(work).thenCompose(stage -> stage));
    }

    /** 同一机器的字段只允许一个模块解码。未知字段保留原文并停止恢复。 */
    private Class<?> recordType(NamespacedKey type, String key) {
        Class<?> result = null;
        for (var format : formats) {
            var match = format.recordType(type, key);
            if (match != null) {
                if (result != null) {
                    throw new IllegalStateException("工坊记录类型重复：" + type + "/" + key);
                }
                result = match;
            }
        }
        if (result == null) {
            throw new IllegalStateException("未识别的工坊记录类型：" + type + "/" + key);
        }
        return result;
    }

    /** 启动时仅扫描工坊目录及未决端点，历史操作明细按原号单独读取。 */
    Recovery restore() {
        var directory = data.get("registry");
        directory.refresh();
        var records = new HashMap<UUID, Map<UUID, MachineRecord>>();
        var positions = new HashSet<FoliaBlockPosition>();
        var grants = new HashMap<String, String>();
        var unresolved = new ArrayList<UUID>();
        for (var key : directory.keySet()) {
            String raw = Objects.requireNonNull(directory.get(key));
            if (key.startsWith("site/")) {
                var body = JSON.readValue(raw, Body.class);
                if (body.version() != 1 || body.revision() < 1 || !key.equals("site/" + body.instance())) {
                    throw new IllegalStateException("工坊目录版本或实例异常：" + key);
                }
                var type = Objects.requireNonNull(NamespacedKey.fromString(body.type()));
                var ref = new MachineRef(body.position(), type, body.instance(), body.owner());
                var fields = new HashMap<String, Object>();
                body.fields().forEach((name, node) ->
                        fields.put(name, JSON.treeToValue(node, recordType(type, name))));
                if (!positions.add(ref.position())) {
                    throw new IllegalStateException("同一位置登记了多台工坊机器：" + ref.position());
                }
                records.computeIfAbsent(ref.ownerId(), ignored -> new HashMap<>())
                        .put(ref.instanceId(), new MachineRecord(ref, body.revision(), fields, raw));
            } else if (key.startsWith("open/")) {
                grants.put(key, raw);
            } else if (key.startsWith("removed/")) {
                retired.put(UUID.fromString(key.substring("removed/".length())), UUID.fromString(raw));
            } else if (key.startsWith("pending/")) {
                var intent = JSON.readValue(raw, Intent.class);
                unresolved.add(intent.opId());
                uncertain.addAll(intent.machines());
                heldEndpoints.add(intent.plan().endpoint());
            } else {
                throw new IllegalStateException("工坊目录包含未知的登记类型：" + key);
            }
        }
        var machines = new ArrayList<MachineRef>();
        records.forEach((owner, group) -> {
            owners.put(owner, Map.copyOf(group));
            group.values().forEach(record -> machines.add(record.ref()));
        });
        return new Recovery(List.copyOf(machines), Map.copyOf(grants), List.copyOf(unresolved));
    }

    Map<UUID, MachineRecord> snapshot(UUID owner) {
        return owners.getOrDefault(owner, Map.of());
    }

    @Nullable MachineRecord current(MachineRef ref) {
        var row = snapshot(ref.ownerId()).get(ref.instanceId());
        return row != null && row.ref().equals(ref) ? row : null;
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

    /** 在热点区块开放放置前写入可恢复标记，旧标记只能在本区块核对后替换。 */
    CompletionStage<Void> grant(String key, @Nullable String previous, @Nullable String next) {
        return execution.supplyAsync(() -> data.get("registry").getTaskConfig("工坊放置许可")
                        .replaceIfEqual(key, previous, next).pushWithFuture().finishStage())
                .thenCompose(stage -> stage)
                .thenApply(ignored -> null);
    }

    /** 仅在有实际变化时创建新修订，不把读前提计入变化通知。 */
    MachineRecord encode(MachineRef ref, long revision, Map<String, Object> fields) {
        var nodes = new TreeMap<String, JsonNode>();
        fields.forEach((name, value) -> {
            var expected = recordType(ref.type(), name);
            nodes.put(name, JSON.valueToTree(expected.cast(value)));
        });
        var body = new Body(1, ref.position(), ref.type().asString(), ref.instanceId(), ref.ownerId(), revision, nodes);
        return new MachineRecord(ref, revision, fields, JSON.writeValueAsString(body));
    }

    /** 在已受理的异步队列内按原号复核，重复请求不能第二次调用外部槽位。 */
    @Nullable Transfer previous(UUID owner, UUID opId) {
        var record = data.createUncached("operation/" + opId);
        var outcome = record.get("outcome");
        if (outcome != null) {
            var result = JSON.readValue(outcome, Receipt.class);
            if (!owner.equals(result.owner())) {
                throw new IllegalArgumentException("工坊操作号与放置者不符。");
            }
            return result.transfer();
        }
        if (data.get("registry").has("pending/" + opId)) {
            return new Transfer(opId, 0, Transfer.Status.UNCERTAIN);
        }
        return null;
    }

    /** 为机器、玩家或容器的每一次实际改槽保存可复核的前后像。 */
    String intent(Batch batch, Transfer.Plan plan) {
        var changes = new TreeMap<String, String>();
        batch.after().forEach((id, row) -> changes.put(id.toString(), row.raw()));
        var before = new TreeMap<String, String>();
        batch.before().forEach((id, row) -> before.put(id.toString(), row.raw()));
        return JSON.writeValueAsString(new Intent(batch.operation(), Set.copyOf(batch.before().keySet()),
                plan, before, changes, System.currentTimeMillis()));
    }

    boolean reserveEndpoint(String endpoint) {
        return heldEndpoints.add(endpoint);
    }

    void releaseEndpoint(String endpoint) {
        heldEndpoints.remove(endpoint);
    }

    /** 执行器未持久获准前绝不接触原版库存。 */
    CompletionStage<Void> prepare(Batch batch, String intent) {
        return checked(batch, false).replaceIfEqual("pending/" + batch.operation(), null, intent)
                .pushWithFuture().finishStage().thenApply(ignored -> null);
    }

    /** 校验旧修订，关联成员及读前提均在同一个数据库事务内。 */
    private IEasyDataDtoTaskConfig checked(Batch batch, boolean commit) {
        var task = data.get("registry").getTaskConfig("工坊事务 " + batch.operation());
        var keys = new HashSet<>(batch.before().keySet());
        keys.addAll(batch.after().keySet());
        for (var id : keys.stream().sorted().toList()) {
            var old = batch.before().get(id);
            var replacement = batch.after().get(id);
            String previous = old == null ? null : old.raw();
            String updated = commit && replacement != null ? replacement.raw() : previous;
            if (old == null) {
                task.replaceIfEqual("removed/" + id, null, null);
            }
            if (commit && id.equals(batch.removed())) {
                updated = null;
                task.replaceIfEqual("removed/" + id, null, batch.operation().toString());
            }
            task.replaceIfEqual("site/" + id, previous, updated);
        }
        return task;
    }

    /**
     * 将全部变更、未决清除和操作回执一同提交。缓存回调异常时重新查询独立的事务回执，
     * 只认已保存的同一份结果，不能把未知状态当作可以重试的失败。
     */
    CompletionStage<Transfer> finish(Batch batch, @Nullable String intent, Transfer result) {
        if (!batch.operation().equals(result.opId()) || result.status() == Transfer.Status.UNCERTAIN) {
            throw new IllegalArgumentException("操作号不匹配或结果未确认时不能结案。");
        }
        if (closed) {
            return CompletableFuture.failedStage(new IllegalStateException("工坊已停止受理提交。"));
        }
        boolean commit = result.status() == Transfer.Status.COMMITTED;
        var task = checked(batch, commit);
        if (intent != null) {
            task.replaceIfEqual("pending/" + batch.operation(), intent, null);
        }
        var target = "operation/" + batch.operation();
        var record = data.createUncached(target);
        var receipt = JSON.writeValueAsString(new Receipt(batch.owner(), result));
        var history = record.getTaskConfig("工坊交付回执").replaceIfEqual("outcome", null, receipt);
        if (intent != null) {
            history.replaceIfEqual("detail", null, intent);
        }
        task.merge(history);
        return task.pushWithFuture().finishStage().handle((ignored, failure) -> execution.supplyAsync(() -> {
            if (failure != null) {
                if (!receipt.equals(data.createUncached(target).get("outcome"))) {
                    throw new IllegalStateException("工坊写入结果未确认：" + batch.operation(), failure);
                }
                // 同号旧回执仅证明历史成交。只在该批次仍为数据库现状时补发内存快照。
                var directory = data.get("registry");
                directory.refresh();
                if (batch.after().entrySet().stream().anyMatch(pair ->
                        !pair.getValue().raw().equals(directory.get("site/" + pair.getKey())))
                        || batch.removed() != null && !batch.operation().toString()
                        .equals(directory.get("removed/" + batch.removed()))) {
                    return result;
                }
            }
            if (commit && !closed) {
                var next = new HashMap<>(snapshot(batch.owner()));
                next.putAll(batch.after());
                if (batch.removed() != null) {
                    next.remove(batch.removed());
                    retired.put(batch.removed(), batch.operation());
                }
                owners.put(batch.owner(), Map.copyOf(next));
            }
            return result;
        })).thenCompose(stage -> stage);
    }

    /** 已进入执行域的改槽由未决记录兜底，未开始的同主操作全部结束。 */
    @Override
    public void close() {
        closed = true;
        queues.close();
        owners.clear();
        retired.clear();
        uncertain.clear();
        heldEndpoints.clear();
    }

    /**
     * 异步恢复后一次交付的目录、区块标记与未决编号。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Recovery(List<MachineRef> machines, Map<String, String> grants, List<UUID> unresolved) {
    }

    /**
     * 一笔同主事务，未变更的相关方只在前置条件中出现。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Batch(UUID owner, UUID operation, Map<UUID, MachineRecord> before,
                 Map<UUID, MachineRecord> after, @Nullable UUID removed) {
        Batch {
            before = Map.copyOf(before);
            after = Map.copyOf(after);
        }
    }

    /**
     * 长期保存的单机状态，显式版本独立于业务修订。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Body(int version, FoliaBlockPosition position, String type, UUID instance, UUID owner,
                        long revision, Map<String, JsonNode> fields) {
    }

    /**
     * 外部存储尚无最终回执的保留，重启只核对证据，不发动原始执行器。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Intent(UUID opId, Set<UUID> machines, Transfer.Plan plan, Map<String, String> before,
                          Map<String, String> after, long preparedAt) {
    }

    /**
     * 已提交的原始业务回执，按编号隔离于启动装载的目录。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Receipt(UUID owner, Transfer transfer) {
    }
}
