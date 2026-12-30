package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.KeyedStageQueue;
import org.zexnocs.teaneko.core.database.easydata.core.exception.EasyDataConflictException;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.database.easydata.general.GeneralEasyData;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange.Outcome;
import org.zexnocs.teaneko.mc.core.storage.FoliaDataCheckpoint;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import static java.util.concurrent.CompletableFuture.completedFuture;

/**
 * 本人移景资格的持久账。舍株、试用和练成各留原号；播种前先占试用，只有同号同文的玩家成交才兑现。
 * 同一玩家串行改写一行，正式复读前不发布。田间写者负责正常操作的停服排空，本类负责冷启动续办。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
@TeaNekoInitializer(dependsOn = FoliaStorageService.class)
final class ElementPractice implements ITeaNekoInitializer {
    static final int TRIAL_PERCENT = 50;
    private static final String NAMESPACE = "teaneko.element.practice";
    private static final String KEY = "shift";
    private static final JsonMapper JSON = JsonMapper.shared();
    private final IEasyDataService service;
    private final GeneralEasyData data;
    private final DataSource source;
    private final IFoliaPlayerExchange exchange;
    private final FoliaExecutionService execution;
    private final FoliaStorageService storage;
    private final ILogger logger;
    private final KeyedStageQueue<UUID> queue = new KeyedStageQueue<>();
    private final Map<UUID, Lesson> lessons = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> writing = new ConcurrentHashMap<>();
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private @Nullable FoliaDataCheckpoint checkpoint;
    private volatile boolean closed;

    /**
     * 无资格、待学可先试、待学仅手练、已会、仍在恢复或核账。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    enum Status {
        NONE, TRIAL, PRACTICE, LEARNED, BUSY
    }

    /**
     * 解种原号和试用抽取结果不随练习覆盖。播种占用期间保留玩家交付原文，清账后只留实际扣除号。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private record Lesson(UUID archive, UUID owner, UUID teacher, UUID plant, boolean trial,
                          @Nullable UUID spent, @Nullable UUID learned, @Nullable UUID reserved,
                          @Nullable String payload) {
        Lesson {
            Objects.requireNonNull(archive);
            Objects.requireNonNull(owner);
            Objects.requireNonNull(teacher);
            Objects.requireNonNull(plant);
            if (!trial && (spent != null || reserved != null)
                    || reserved != null && (spent != null || learned != null)
                    || (reserved == null) != (payload == null) || payload != null && payload.isBlank()) {
                throw new IllegalArgumentException("移景试用资格与消耗或占用记录矛盾。");
            }
        }

        /** 先判占用，再判练成；已用掉先试仍可继续手练。 */
        Status status() {
            if (reserved != null) {
                return Status.BUSY;
            }
            if (learned != null) {
                return Status.LEARNED;
            }
            return trial && spent == null ? Status.TRIAL : Status.PRACTICE;
        }
    }

    ElementPractice(IEasyDataService service, DataSource source, IFoliaPlayerExchange exchange,
                    FoliaExecutionService execution, FoliaStorageService storage, ILogger logger) {
        this.service = service;
        this.data = new GeneralEasyData(service, NAMESPACE);
        this.source = source;
        this.exchange = exchange;
        this.execution = execution;
        this.storage = storage;
        this.logger = logger;
    }

    /** {@inheritDoc} 先核对玩家成交索引，再恢复所有播种占用。原田尚未加载也能裁决试用。 */
    @Override
    public void initialize(JavaPlugin plugin) {
        if (!storage.available()) {
            ready.completeExceptionally(new IllegalStateException("存档保护未开放，移景记录不能恢复。"));
            return;
        }
        storage.registerDrain(ElementPractice.class, this::restored,
                () -> logger.info("育种田", "移景资格和播种试用恢复已结束。"));
        exchange.restored().thenCompose(ignored -> execution.runAsync(() -> {
            checkpoint = new FoliaDataCheckpoint(source);
            service.snapshot(data, null).forEach((target, row) -> {
                if (!row.keySet().equals(Set.of(KEY))) {
                    throw new IllegalStateException("移景记录缺少本人资格或存在未知字段。");
                }
                var lesson = decode(target, row.get(KEY));
                lessons.put(lesson.owner(), lesson);
            });
        })).thenCompose(ignored -> {
            CompletionStage<Void> recovery = completedFuture(null);
            for (var lesson : lessons.values()) {
                if (lesson.reserved() != null) {
                    recovery = recovery.thenCompose(unused -> settle(lesson.owner(), lesson.reserved(),
                            Objects.requireNonNull(lesson.payload()), null).thenAccept(paid -> {
                        if (lessons.get(lesson.owner()).reserved() != null) {
                            throw new IllegalStateException("播种试用仍在占用，不能开放移景资格。");
                        }
                    }));
                }
            }
            return recovery;
        }).whenComplete((ignored, failure) -> {
            if (failure == null) {
                ready.complete(null);
            } else {
                ready.completeExceptionally(failure);
                logger.error("育种田", "移景记录恢复失败，保留待办并停用移景。", failure);
            }
        });
    }

    /** {@inheritDoc} 尚未开放时也必须结束等待恢复的田间回调。 */
    @Override
    public void close() {
        closed = true;
        queue.close();
        ready.completeExceptionally(new IllegalStateException("移景服务已关闭。"));
    }

    /** @return 玩家账及全部试用占用均已核实的信号 */
    CompletionStage<Void> restored() {
        return ready.minimalCompletionStage();
    }

    /** 现场和菜单只读正式确认的结果。写入或复读失败后保留本人封锁。 */
    Status status(UUID owner) {
        if (closed || !ready.isDone() || ready.isCompletedExceptionally() || writing.containsKey(owner)) {
            return Status.BUSY;
        }
        var lesson = lessons.get(owner);
        return lesson == null ? Status.NONE : lesson.status();
    }

    /** 复载原田不能把未完成正式复读的原号当作未成交。 */
    private @Nullable Lesson verified(UUID owner, UUID id) {
        if (closed || !ready.isDone() || ready.isCompletedExceptionally() || id.equals(writing.get(owner))) {
            throw new IllegalStateException("移景原号未完成核实，须保留原田待办。");
        }
        return lessons.get(owner);
    }

    boolean taught(UUID owner, UUID id) {
        var lesson = verified(owner, id);
        return lesson != null && id.equals(lesson.teacher());
    }

    boolean consumed(UUID owner, UUID id) {
        var lesson = verified(owner, id);
        return lesson != null && id.equals(lesson.spent());
    }

    /** 首次舍株才抽一次，重开或同号恢复必须复用原株的决定。 */
    CompletionStage<Boolean> teach(UUID owner, UUID id, UUID plantId) {
        return restored().thenCompose(ignored -> change(owner, id, old -> {
            if (old != null) {
                return old.teacher().equals(id) && old.plant().equals(plantId) ? old : null;
            }
            boolean trial = ThreadLocalRandom.current().nextInt(100) < TRIAL_PERCENT;
            return new Lesson(storage.archive(), owner, id, plantId, trial, null, null, null, null);
        }));
    }

    /** 仅确认同一笔练成，保留此前舍株和试用的恢复依据。 */
    CompletionStage<Boolean> learn(UUID owner, UUID id) {
        return restored().thenCompose(ignored -> change(owner, id, old -> {
            if (old == null || old.reserved() != null || old.learned() != null && !id.equals(old.learned())) {
                return null;
            }
            return new Lesson(old.archive(), owner, old.teacher(), old.plant(), old.trial(),
                    old.spent(), id, null, null);
        }));
    }

    /** 续养开段以原田待办号扣试用，没有玩家换物。 */
    CompletionStage<Boolean> consume(UUID owner, UUID id) {
        return restored().thenCompose(ignored -> change(owner, id, old -> {
            if (old == null || old.status() != Status.TRIAL && !id.equals(old.spent())) {
                return null;
            }
            return new Lesson(old.archive(), owner, old.teacher(), old.plant(), true, id, old.learned(), null, null);
        }));
    }

    /** 播种的原田预留已正式回读，先占用本人的一次试用，再由玩家端尝试交付。 */
    CompletionStage<Boolean> reserve(UUID owner, UUID id, String payload) {
        return restored().thenCompose(ignored -> change(owner, id, old -> {
            if (old == null || old.status() != Status.TRIAL) {
                return null;
            }
            return new Lesson(old.archive(), owner, old.teacher(), old.plant(), true, null, null, id, payload);
        }));
    }

    /**
     * @param outcome 本次播种的玩家交付结果，停服关闭准入后仍须结清已受理的占用
     * @return 仅同号同文成交并正式扣掉试用时为真，未决或冲突仍保留占用
     */
    CompletionStage<Boolean> finish(UUID owner, UUID id, String payload, Outcome outcome) {
        return restored().thenCompose(ignored -> settle(owner, id, payload, Objects.requireNonNull(outcome)));
    }

    /** 冷核必须等索引就绪。现场停写后只凭本次明确未执行且原号无回执，才能释放原文一致的占用。 */
    private CompletionStage<Boolean> settle(UUID owner, UUID id, String payload, @Nullable Outcome outcome) {
        if (exchange.pending(id) || outcome == Outcome.UNCERTAIN) {
            return CompletableFuture.failedStage(new IllegalStateException("播种凭证尚未结案，保留移景试用占用。"));
        }
        return change(owner, id, old -> {
            if (old == null) {
                return null;
            }
            if (id.equals(old.spent())) {
                return outcome == Outcome.COMMITTED && exchange.committed(id).filter(payload::equals).isPresent()
                        ? old : null;
            }
            if (!id.equals(old.reserved()) || !payload.equals(old.payload())) {
                return null;
            }
            var receipt = exchange.committed(id);
            boolean paid = receipt.filter(payload::equals).isPresent();
            boolean confirmed = switch (outcome) {
                case null -> exchange.ready();
                case REJECTED, FULL -> receipt.isEmpty();
                case COMMITTED -> paid;
                case UNCERTAIN -> false;
            };
            if (!confirmed || exchange.pending(id)) {
                throw new IllegalStateException("播种结果与玩家成交记录尚未核实，保留移景试用占用。");
            }
            return new Lesson(old.archive(), owner, old.teacher(), old.plant(), true, paid ? id : null,
                    null, null, null);
        }).thenApply(changed -> changed && id.equals(lessons.get(owner).spent()));
    }

    /** 只接受本人、本存档世代的规范原文，防止冷启动后拿别人的资格续办。 */
    private Lesson decode(String target, String raw) {
        var lesson = JSON.readValue(raw, Lesson.class);
        if (!storage.archive().equals(lesson.archive()) || !target.equals(lesson.owner().toString())
                || !raw.equals(JSON.writeValueAsString(lesson))) {
            throw new IllegalStateException("移景记录的世代、本人或原文不符。");
        }
        return lesson;
    }

    /** 同主排队期间不持有数据库连接，只有确认无写入或完成持久复读才能解除本次封锁。 */
    private CompletionStage<Boolean> change(UUID owner, UUID id, UnaryOperator<@Nullable Lesson> update) {
        return queue.submit(owner, () -> {
            if (closed || writing.putIfAbsent(owner, id) != null) {
                return CompletableFuture.failedStage(new IllegalStateException("移景原号仍待核实。"));
            }
            return execution.supplyAsync(() -> {
                var old = lessons.get(owner);
                var next = update.apply(old);
                if (next == null || next.equals(old)) {
                    return completedFuture(next != null);
                }
                String target = owner.toString();
                String previous = old == null ? null : JSON.writeValueAsString(old);
                String value = JSON.writeValueAsString(next);
                var write = data.createUncached(target).getTaskConfig("移景本人资格 " + target);
                return write.replaceIfEqual(KEY, previous, value).pushWithFuture().finishStage()
                        .handle((ignored, failure) -> failure)
                        .thenCompose(failure -> execution.supplyAsync(() -> verify(next, value, failure)));
            }).thenCompose(Function.identity()).thenApply(result -> {
                writing.remove(owner, id);
                return result;
            });
        });
    }

    /** 提交回调异常时先查可见性，不能把同步前的命中当作正式证明。条件竞争只公布真实胜者。 */
    private boolean verify(Lesson next, String expected, @Nullable Throwable failure) {
        String target = next.owner().toString();
        var keys = Map.of(target, Set.of(KEY));
        var proof = Objects.requireNonNull(checkpoint);
        boolean conflict = false;
        for (var cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof EasyDataConflictException) {
                conflict = true;
                break;
            }
        }
        if (failure != null && !conflict && !expected.equals(proof.readBack(NAMESPACE, keys, false).get(target).get(KEY))) {
            throw new IllegalStateException("移景条件写尚未确认，保留原号待核。", failure);
        }
        var actual = proof.readBack(NAMESPACE, keys, true).get(target).get(KEY);
        if (conflict && actual != null) {
            lessons.put(next.owner(), decode(target, actual));
            return false;
        }
        if (expected.equals(actual)) {
            lessons.put(next.owner(), next);
            return true;
        }
        throw new IllegalStateException("移景正式复读与原单不符，保留本人资格封锁。", failure);
    }
}
