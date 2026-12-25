package org.zexnocs.teaneko.mc.feature.workshop;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDto;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.database.easydata.general.GeneralEasyData;
import org.zexnocs.teaneko.mc.feature.workshop.api.Delivery;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;

import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopEncoding.JSON;

/**
 * 在线交付和停写核对共用的工坊账本。原文作条件前提，所有多目标变更均合并为一笔短事务。
 * 本类只在受管数据线程上读写，不持有玩家、原版文件句柄和运行期目录。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class WorkshopJournal {
    static final String REGISTRY = "registry";
    static final String SCHEMA = "durability";
    private final IEasyDataService service;
    private final GeneralEasyData data;
    private final Executor executor;

    WorkshopJournal(IEasyDataService service, Executor executor) {
        this.service = service;
        this.data = new GeneralEasyData(service, "teaneko.workshop");
        this.executor = executor;
    }

    /** 停写时独立遍历命名空间，不能只依赖可能损坏的活动索引。 */
    Map<String, Map<String, String>> snapshot() {
        return service.snapshot(data, null);
    }

    /** 可定位的单元原文另存。索引用固定长度的小写文本，避免数据库排序规则混淆不同路径。 */
    static String unitKey(String unit) {
        return "unit/" + WorkshopEncoding.digest(unit);
    }

    /** 在业务计算前以主库原号判断重提。旧回执无参数信息，只允许原主人读取既有结论。 */
    @Nullable Transfer previous(Identity identity, UUID archive) {
        UUID opId = identity.request().opId();
        var row = data.createUncached("operation/" + opId);
        String declared = row.get("claim");
        String outcome = row.get("outcome");
        if (declared == null) {
            if (outcome == null) {
                if (!row.keySet().isEmpty()) {
                    throw new IllegalStateException("操作号只有残缺明细：" + opId);
                }
                return null;
            }
        } else {
            var claim = JSON.readValue(declared, Claim.class);
            if (!claim.identity().equals(identity) || !archive.equals(claim.archive())) {
                throw new Conflict(opId);
            }
            if (claim.status() == Transfer.Status.UNCERTAIN) {
                if (outcome != null || row.has("detail") || row.has("proof")) {
                    throw new IllegalStateException("在途请求和结案凭据冲突：" + opId);
                }
                return new Transfer(opId, 0, Transfer.Status.UNCERTAIN);
            }
            var checked = receipt(opId, Objects.requireNonNull(outcome, "工坊终态缺少回执。"));
            if (!identity.owner().equals(checked.owner()) || claim.status() != checked.transfer().status()
                    || claim.amount() != checked.transfer().amount() || !claim.matches(row.get("detail"), row.get("proof"))) {
                throw new IllegalStateException("工坊回执和请求声明矛盾：" + opId);
            }
            return checked.transfer();
        }
        var legacy = receipt(opId, outcome);
        if (!identity.owner().equals(legacy.owner())) {
            throw new Conflict(opId);
        }
        return legacy.transfer();
    }

    /** 新旧版本共用的终态格式。未决不能伪装成零件成交或最终拒绝。 */
    static Receipt receipt(UUID operation, String raw) {
        var receipt = JSON.readValue(raw, Receipt.class);
        var result = receipt.transfer();
        if (!operation.equals(result.opId())) {
            throw new IllegalStateException("工坊回执缺少合法终态：" + operation);
        }
        return receipt;
    }

    /** 只在首次建立可信停写基线时写入，旧回执和旧机器原文全部保留。 */
    CompletionStage<Void> bind(Baseline baseline, Map<String, Map<String, String>> rows) {
        var change = new Write(data, service, executor, "工坊存档世代登记");
        change.check(REGISTRY, SCHEMA, null, JSON.writeValueAsString(baseline));
        rows.forEach((target, values) -> values.forEach((key, raw) -> change.check(target, key, raw, raw)));
        return change.commit();
    }

    /** 无外部库存的变更沿用单事务。拒绝也登记请求，以免重新执行已拒绝的业务。 */
    CompletionStage<Void> internal(UUID archive, Changes changes, Transfer result) {
        var write = new Write(data, service, executor, "工坊内部事务 " + result.opId());
        write.machines(changes, result.status() == Transfer.Status.COMMITTED);
        write.check(REGISTRY, "pending/" + result.opId(), null, null);
        write.result(archive, changes.identity(), result, null, null, null);
        return write.commit();
    }

    /**
     * 预留时只创建声明、未决和单元占用。复核每一台参与者的前值，不写机器后像。
     */
    CompletionStage<Pending> prepare(UUID archive, UUID run, Changes changes, Delivery.Target target,
                                     Transfer.Plan plan) {
        var opId = changes.identity().request().opId();
        var key = unitKey(target.unit());
        String previous = data.createUncached(key).get("state");
        long sequence = 1;
        long watermark = 0;
        long generation = 0;
        if (previous != null) {
            var unit = JSON.readValue(previous, Unit.class);
            if (unit.token() != null || !unit.archive().equals(archive) || !unit.unit().equals(target.unit())) {
                throw new IllegalStateException("工坊单元占用或存档世代异常：" + opId);
            }
            sequence = Math.incrementExact(unit.sequence());
            watermark = unit.committed();
            generation = unit.generation();
        }
        var ticket = new Delivery.Ticket(archive, run, opId, UUID.randomUUID(), sequence, watermark, target, plan);
        var intent = new Intent(2, Stage.PREPARED, changes, ticket, generation, null);
        var pending = Pending.create(intent);
        var write = new Write(data, service, executor, "工坊预留 " + opId);
        write.machines(changes, false);
        write.check(REGISTRY, "pending/" + opId, null, pending.raw());
        write.check(key, "state", previous, pending.unit());
        String operation = "operation/" + opId;
        write.check(operation, "claim", null, pending.claim());
        write.check(operation, "detail", null, null);
        write.check(operation, "proof", null, null);
        write.check(operation, "outcome", null, null);
        return write.commit().thenApply(ignored -> pending);
    }

    /** 只有真实前像持久后才改变相位，保存单元与所涉机器必须仍被同一原票占有。 */
    CompletionStage<Pending> arm(Pending pending, Delivery.Proof proof) {
        var intent = pending.intent();
        if (intent.stage() != Stage.PREPARED) {
            throw new IllegalStateException("不能重复授予改槽权。");
        }
        var armed = Pending.create(new Intent(2, Stage.ARMED, intent.changes(), intent.ticket(),
                intent.floor(), proof));
        var opId = intent.ticket().opId();
        var write = new Write(data, service, executor, "工坊授权 " + opId);
        write.machines(intent.changes(), false);
        write.check(REGISTRY, "pending/" + opId, pending.raw(), armed.raw());
        write.check(unitKey(intent.ticket().target().unit()), "state", pending.unit(), armed.unit());
        write.check("operation/" + opId, "claim", pending.claim(), armed.claim());
        write.check("operation/" + opId, "outcome", null, null);
        write.check("operation/" + opId, "detail", null, null);
        write.check("operation/" + opId, "proof", null, null);
        return write.commit().thenApply(ignored -> armed);
    }

    /**
     * 在线和离线共享唯一外部结案入口。有后像才推进机器与成交水位，拒绝仅消费尝试序号。
     * 调用者必须先证明未改槽或盘面为精确前像，才能提交拒绝。
     */
    CompletionStage<Transfer> finish(Pending pending, Delivery.@Nullable Proof evidence) {
        var intent = pending.intent();
        var ticket = intent.ticket();
        var changes = intent.changes();
        boolean committed = evidence != null && evidence.phase() == Delivery.Phase.AFTER;
        if (evidence != null) {
            intent.verifyEvidence(evidence);
        }
        var result = new Transfer(ticket.opId(), committed ? ticket.plan().amount() : 0,
                committed ? Transfer.Status.COMMITTED : Transfer.Status.REJECTED);
        var known = evidence == null ? intent.before() : evidence;
        var state = new Unit(2, ticket.archive(), ticket.target().unit(), ticket.sequence(),
                committed ? ticket.sequence() : ticket.previous(), known == null ? intent.floor() : known.generation(),
                ticket.opId(), null);
        var write = new Write(data, service, executor, "工坊外部结案 " + ticket.opId());
        write.machines(changes, committed);
        write.check(REGISTRY, "pending/" + ticket.opId(), pending.raw(), null);
        write.check(unitKey(state.unit()), "state", pending.unit(), JSON.writeValueAsString(state));
        write.result(ticket.archive(), changes.identity(), result, pending.claim(), pending.raw(),
                evidence == null || evidence.equals(intent.before()) ? null : JSON.writeValueAsString(evidence));
        return write.commit().thenApply(ignored -> result);
    }

    /**
     * 同一条件写集固定按首插、已有行、缺席断言的次序合并。插入前不锁定 InnoDB 缺行间隙。
     * 提交回调失联时仅复读，绝不重新执行原业务或原版改槽。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private static final class Write {
        private final GeneralEasyData data;
        private final IEasyDataService service;
        private final Executor executor;
        private final String name;
        private final ArrayList<Row> rows = new ArrayList<>();

        Write(GeneralEasyData data, IEasyDataService service, Executor executor, String name) {
            this.data = data;
            this.service = service;
            this.executor = executor;
            this.name = name;
        }

        void check(String target, String key, @Nullable String expected, @Nullable String value) {
            rows.add(new Row(target, key, expected, value));
        }

        void machines(Changes changes, boolean committed) {
            var ids = new HashSet<>(changes.before().keySet());
            ids.addAll(changes.after().keySet());
            for (String id : ids) {
                String old = changes.before().get(id);
                String next = committed ? changes.after().getOrDefault(id, old) : old;
                if (old == null) {
                    check(REGISTRY, "removed/" + id, null, null);
                }
                if (committed && id.equals(changes.removed())) {
                    check(REGISTRY, "removed/" + id, null, changes.identity().request().opId().toString());
                    next = null;
                }
                check(REGISTRY, "site/" + id, old, next);
            }
        }

        void result(UUID archive, Identity identity, Transfer transfer, @Nullable String claim,
                    @Nullable String detail, @Nullable String proof) {
            var opId = identity.request().opId();
            var key = "operation/" + opId;
            String outcome = JSON.writeValueAsString(new Receipt(identity.owner(), transfer));
            if (!opId.equals(transfer.opId())) {
                throw new IllegalArgumentException("工坊声明与回执编号不同。");
            }
            check(key, "claim", claim, Claim.encode(archive, identity, transfer.status(), transfer.amount(), detail, proof));
            check(key, "outcome", null, outcome);
            check(key, "detail", null, detail);
            check(key, "proof", null, proof);
        }

        CompletionStage<Void> commit() {
            rows.sort(Comparator.comparingInt(Row::order).thenComparing(Row::target).thenComparing(Row::key));
            var targets = new HashMap<String, IEasyDataDto>();
            var primary = data.get(REGISTRY).getTaskConfig(name);
            for (var row : rows) {
                var dto = targets.computeIfAbsent(row.target(), target -> REGISTRY.equals(target)
                        ? data.get(REGISTRY) : data.createUncached(target));
                primary.merge(dto.getTaskConfig(name).replaceIfEqual(row.key(), row.expected(), row.value()));
            }
            return primary.pushWithFuture().finishStage().handleAsync((ignored, failure) -> {
                if (failure != null) {
                    // 读取的是一次新事务视图。旧终态或部分写入均不足以发布本次目录。
                    var actual = service.snapshot(data, targets.keySet());
                    for (var row : rows) {
                        var value = actual.getOrDefault(row.target(), Map.of()).get(row.key());
                        if (!Objects.equals(value, row.value())) {
                            throw new IllegalStateException(name + " 未确认，原号保留待核。", failure);
                        }
                    }
                    data.get(REGISTRY).refresh();
                }
                return null;
            }, executor);
        }
    }

    /**
     * 操作发起人和入口与本次连接解耦。系统写入、自动物流与真实玩家不能互相冒认。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Identity(UUID owner, @Nullable UUID actor, UUID entry, boolean system, WorkshopRequest request) {
        Identity {
            Objects.requireNonNull(owner);
            Objects.requireNonNull(entry);
            Objects.requireNonNull(request);
            if (actor != null && (system || !actor.equals(owner))) {
                throw new IllegalArgumentException("工坊操作的发起人与放置者不一致。");
            }
        }
    }

    /**
     * 所有参与机器的原文，包括只读前提。只封存真实变化的后像。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Changes(Identity identity, Map<String, String> before, Map<String, String> after,
                   @Nullable String removed) {
        Changes {
            Objects.requireNonNull(identity);
            before = Collections.unmodifiableMap(new TreeMap<>(before));
            after = Collections.unmodifiableMap(new TreeMap<>(after));
        }
    }

    /**
     * 新操作的独立唯一声明，摘要绑定整个请求、封存的机器和原生凭据。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Claim(int version, UUID archive, Identity identity, Transfer.Status status, int amount, String digest) {
        Claim {
            Objects.requireNonNull(archive);
            Objects.requireNonNull(identity);
            Objects.requireNonNull(status);
            if (version != 2 || digest.length() != 64 || amount < 0
                    || (status == Transfer.Status.COMMITTED) != (amount > 0)) {
                throw new IllegalArgumentException("工坊声明版本或摘要无效。");
            }
        }

        static String encode(UUID archive, Identity identity, Transfer.Status status, int amount,
                             @Nullable String detail, @Nullable String proof) {
            String digest = WorkshopEncoding.digest(JSON.writeValueAsString(
                    new Object[]{archive, identity, status, amount, detail, proof}));
            return JSON.writeValueAsString(new Claim(2, archive, identity, status, amount, digest));
        }

        boolean matches(@Nullable String detail, @Nullable String proof) {
            return encode(archive, identity, status, amount, detail, proof).equals(JSON.writeValueAsString(this));
        }
    }

    /**
     * 旧回执保留，迁移只新增存档世代与旧记录集摘要。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Baseline(int version, UUID archive, String registration, String legacyDigest, int legacyCount) {
        Baseline {
            Objects.requireNonNull(archive);
            if (version != 2 || legacyCount < 0 || !registration.matches("[0-9a-f]{64}")
                    || !legacyDigest.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("工坊迁移凭据不完整。");
            }
        }
    }

    /**
     * 单元序号涵盖所有尝试，成交水位只在后像已持久的结案中推进。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Unit(int version, UUID archive, String unit, long sequence, long committed, long generation,
                UUID operation, @Nullable UUID token) {
        Unit {
            Objects.requireNonNull(archive);
            Objects.requireNonNull(operation);
            if (version != 2 || unit.isBlank() || sequence <= 0 || committed < 0 || committed > sequence
                    || generation < 0 || committed > 0 && generation == 0) {
                throw new IllegalArgumentException("工坊单元水位无效。");
            }
        }
    }

    /**
     * 未授予写权与前像已确认的两个数据库相位。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    enum Stage {
        PREPARED, ARMED
    }

    /**
     * 仍受保护的操作。授权前不存在后像，授权后必须有本票的完整持久前像。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Intent(int version, Stage stage, Changes changes, Delivery.Ticket ticket, long floor,
                  Delivery.@Nullable Proof before) {
        Intent {
            var identity = changes.identity();
            if (version != 2 || stage == null || floor < 0 || !ticket.opId().equals(identity.request().opId())
                    || changes.removed() != null || !changes.before().containsKey(identity.entry().toString())
                    || changes.after().size() != 1 || !changes.before().keySet().containsAll(changes.after().keySet())
                    || (stage == Stage.ARMED) != (before != null)
                    || before != null && (!before.ticket().equals(ticket) || before.phase() != Delivery.Phase.BEFORE
                    || before.generation() <= floor)) {
                throw new IllegalArgumentException("工坊预留的相位、机器或前像无效：" + ticket.opId());
            }
        }

        /** 未授权时也可能真实存下前像。保留它的代次，不能因此升级为已授权或成交。 */
        void verifyEvidence(Delivery.Proof proof) {
            if (!proof.ticket().equals(ticket) || proof.generation() <= floor) {
                throw new IllegalStateException("原生凭证与票据或基准代次不符：" + ticket.opId());
            }
            if (proof.phase() == Delivery.Phase.BEFORE) {
                if (before != null && !before.equals(proof)) {
                    throw new IllegalStateException("存档前像与授权时的前像不符：" + ticket.opId());
                }
            } else if (before == null || proof.generation() <= before.generation()
                    || !before.before().equals(proof.before()) || !before.after().equals(proof.after())) {
                throw new IllegalStateException("后像与已授权票据、代次或槽位原文不一致：" + ticket.opId());
            }
        }
    }

    /**
     * 条件结案时同时比较目录、请求和单元三份原文。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Pending(Intent intent, String raw, String claim, String unit) {
        static Pending create(Intent intent) {
            var ticket = intent.ticket();
            String raw = JSON.writeValueAsString(intent);
            var unit = new Unit(2, ticket.archive(), ticket.target().unit(), ticket.sequence(), ticket.previous(),
                    intent.floor(), ticket.opId(), ticket.token());
            String claim = Claim.encode(ticket.archive(), intent.changes().identity(),
                    Transfer.Status.UNCERTAIN, 0, raw, null);
            return new Pending(intent, raw, claim, JSON.writeValueAsString(unit));
        }
    }

    /**
     * 已发布回执继续使用原有读取格式。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Receipt(UUID owner, Transfer transfer) {
        Receipt {
            Objects.requireNonNull(owner, "工坊回执缺少放置者。");
            if (transfer.opId() == null || transfer.status() == Transfer.Status.UNCERTAIN
                    || transfer.status() == null || transfer.amount() < 0
                    || (transfer.status() == Transfer.Status.COMMITTED) != (transfer.amount() > 0)) {
                throw new IllegalArgumentException("工坊回执缺少合法终态。");
            }
        }
    }

    /**
     * 排序在所有缺席断言之前完成真实写入。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Row(String target, String key, @Nullable String expected, @Nullable String value) {
        int order() {
            return expected == null ? value == null ? 2 : 0 : 1;
        }
    }

    /**
     * 操作号复用冲突只拒绝本次请求，不能让另一个调用者中断已经在执行的合法写者。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    static final class Conflict extends IllegalArgumentException {
        @java.io.Serial
        private static final long serialVersionUID = 1L;

        Conflict(UUID operation) {
            super("操作号已用于不同的工坊请求：" + operation);
        }
    }
}
