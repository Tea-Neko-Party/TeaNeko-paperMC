package org.zexnocs.teaneko.mc.core.npc;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.KeyedStageQueue;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskExpirationException;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.database.easydata.general.GeneralEasyData;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcRecord;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 按规范短名串行保存。内存行保留读到的完整原文，防止重编码抹去未知差异。
 * 写入回执丢失时只看同一键的独立持久快照，不重新创建实例，也不自动补写。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
final class FoliaNpcStore implements AutoCloseable {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .build();
    private static final String TARGET = "instances";
    private final IEasyDataService service;
    private final GeneralEasyData data;
    private final Logger logger;
    private final ExecutorService workers = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("NPC 存档-", 0).factory());
    private final KeyedStageQueue<String> writes = new KeyedStageQueue<>();
    private final Map<String, String> originals = new ConcurrentHashMap<>();
    private final Set<String> unconfirmed = ConcurrentHashMap.newKeySet();
    private final CompletableFuture<Void> drained = new CompletableFuture<>();
    private int accepted;
    private boolean stopping;

    FoliaNpcStore(IEasyDataService service, Logger logger) {
        this.service = service;
        this.data = new GeneralEasyData(service, "teaneko.npc");
        this.logger = logger;
    }

    /** 只在启动时读取一次独立的事务快照，任何坏行都不能使空目录上线。 */
    Map<String, FoliaNpcRecord> restore() {
        var rows = service.snapshot(data, Set.of(TARGET)).getOrDefault(TARGET, Map.of());
        var restored = new HashMap<String, FoliaNpcRecord>();
        var seen = new HashSet<UUID>();
        for (var entry : rows.entrySet()) {
            var record = JSON.treeToValue(JSON.readTree(entry.getValue()), FoliaNpcRecord.class);
            if (!entry.getKey().equals(record.name()) || !seen.add(record.id())) {
                throw new IllegalStateException("NPC 存档键不一致或存在重复的实例标识。");
            }
            restored.put(record.name(), record);
        }
        originals.putAll(rows);
        return Map.copyOf(restored);
    }

    /**
     * 队首先在实际操作者与本体执行域复核，再由受管线程准备提交。
     * 准入覆盖排队、准备、原文核对、提交与发布。撤销调用方的结果观察不会提前退票。
     * 明确未写入时在释放同名队列前退回本轮停留占用，结果不明时保持隔离。
     */
    CompletionStage<Void> edit(String name, @Nullable FoliaNpcRecord expected,
                               Supplier<CompletionStage<@Nullable FoliaNpcRecord>> prepare,
                               Consumer<@Nullable FoliaNpcRecord> publish, Runnable rejected) {
        synchronized (this) {
            if (stopping) {
                return CompletableFuture.failedStage(new FoliaNpcFailure("npc.not_ready"));
            }
            accepted++;
        }
        try {
            var operation = writes.submit(name, () -> {
                if (unconfirmed.contains(name)) {
                    throw new FoliaNpcFailure("npc.unconfirmed");
                }
                return prepare.get().thenComposeAsync(next -> save(name, expected, next)
                        .thenRun(() -> {
                            publish.accept(next);
                            unconfirmed.remove(name);
                        }), workers).whenComplete((ignored, failure) -> {
                    if (failure != null && !unconfirmed.contains(name)) {
                        rejected.run();
                    }
                });
            });
            operation.whenComplete((ignored, failure) -> finished());
            return operation;
        } catch (RuntimeException | Error failure) {
            finished();
            throw failure;
        }
    }

    /** 只有同一实例的下一修订能够覆盖原文。删除后的同名新建必须从空行开始。 */
    private CompletionStage<Void> save(String name, @Nullable FoliaNpcRecord expected,
                                       @Nullable FoliaNpcRecord next) {
        var raw = originals.get(name);
        if (expected == null && raw != null) {
            throw new FoliaNpcFailure("npc.duplicate", Map.of("name", name));
        }
        if (expected != null && (raw == null || !expected.equals(JSON.readValue(raw, FoliaNpcRecord.class)))) {
            throw new FoliaNpcFailure("npc.stale");
        }
        if (next != null && (!name.equals(next.name())
                || (expected == null ? next.revision() != 1
                : !expected.id().equals(next.id()) || next.revision() != expected.revision() + 1))) {
            throw new IllegalArgumentException("NPC 修改没有保留实例或未递增修订。");
        }
        var update = next == null ? null : JSON.writeValueAsString(next);
        var transaction = data.createUncached(TARGET).getTaskConfig("保存 NPC 档案")
                .replaceIfEqual(name, raw, update);
        // 从这里起可能已交给数据库。直到确认未写入，或已确认的结果完整发布，均不能解除隔离。
        unconfirmed.add(name);
        CompletionStage<ITaskResult<Void>> writing;
        try {
            writing = transaction.pushWithFuture().finishStage();
        } catch (RuntimeException failure) {
            writing = CompletableFuture.failedStage(failure);
        }
        return writing.handleAsync((receipt, failure) -> {
            if (failure != null || receipt == null || !receipt.isSuccess()) {
                var cause = failure == null ? new IllegalStateException("NPC 数据库任务没有成功回执。")
                        : TaskFuture.unwrapException(failure);
                String actual;
                try {
                    actual = service.snapshot(data, Set.of(TARGET)).getOrDefault(TARGET, Map.of()).get(name);
                } catch (RuntimeException unavailable) {
                    logger.log(Level.SEVERE, "NPC 持久化结果无法核对，暂停该短名的写入：" + name, unavailable);
                    throw new FoliaNpcFailure("npc.unconfirmed");
                }
                if (!Objects.equals(actual, update)) {
                    // 超时或取消仅代表观察结束。旧值尚在不能证明写者以后也不会提交。
                    if (Objects.equals(actual, raw) && (receipt != null || failure != null)
                            && !(cause instanceof CancellationException || cause instanceof TimeoutException
                            || cause instanceof TaskExpirationException)) {
                        unconfirmed.remove(name);
                    }
                    logger.log(Level.WARNING, "NPC 档案未按预期保存：" + name, cause);
                    throw new FoliaNpcFailure("npc.unconfirmed");
                }
                logger.log(Level.WARNING, "NPC 写入回执异常，已按持久原文确认：" + name, cause);
            }
            if (update == null) {
                originals.remove(name);
            } else {
                originals.put(name, update);
            }
            return null;
        }, workers);
    }

    /** 这里只退准入票，绝不让迟到的完成回调覆盖同键下一笔写入的裁定。 */
    private void finished() {
        synchronized (this) {
            accepted--;
        }
        completeIfIdle();
    }

    /** 只封新写，不撤已受理的准备或事务。核对结果在锁外通知原生停服续行。 */
    CompletionStage<Void> drain() {
        synchronized (this) {
            stopping = true;
        }
        completeIfIdle();
        return drained.minimalCompletionStage();
    }

    private void completeIfIdle() {
        int unresolved;
        synchronized (this) {
            if (!stopping || accepted != 0) {
                return;
            }
            unresolved = unconfirmed.size();
        }
        if (unresolved == 0) {
            drained.complete(null);
        } else {
            drained.completeExceptionally(new IllegalStateException("仍有 " + unresolved + " 个 NPC 存档写入未确认。"));
        }
    }

    /** 无引导或异常停用时仍封住准入，不占用关闭线程，成功和失败都释放实际写者。 */
    @Override
    public void close() {
        drain().whenComplete((ignored, failure) -> {
            writes.close();
            workers.shutdown();
        });
    }
}
