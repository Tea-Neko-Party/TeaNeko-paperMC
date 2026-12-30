package org.zexnocs.teaneko.mc.feature.workshop;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageView;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.Delivery;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopEncoding.JSON;
import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopJournal.REGISTRY;
import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopJournal.SCHEMA;

/**
 * 按同一停写视图核对目录、声明、记录、占用和原版事实。整套检查完成前不写任何一台机器。
 * 在线只接收已经收敛的目录，离线才可将裁定交给账本执行。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
record WorkshopInspection(Map<UUID, MachineRecord> machines, Map<UUID, UUID> retired, Map<String, String> grants,
                          Map<UUID, WorkshopReturn> available, Map<UUID, String> exchanges,
                          Map<String, Delivery.Target> receipts, List<WorkshopUnitHistory.Decision> decisions) {
    WorkshopInspection {
        machines = Map.copyOf(machines);
        retired = Map.copyOf(retired);
        available = Map.copyOf(available);
        exchanges = Map.copyOf(exchanges);
        grants = Map.copyOf(grants);
        receipts = Map.copyOf(receipts);
        decisions = List.copyOf(decisions);
    }

    List<UUID> ids() {
        return decisions.stream().map(value -> value.pending().intent().ticket().opId()).toList();
    }

    /** 旧回执与明细不可改写。目录和开放许可会自然变化，不能作为旧回执清单的组成部分。 */
    static WorkshopJournal.Baseline baseline(UUID archive, String registration,
                                              Map<String, Map<String, String>> rows) {
        var legacy = new TreeMap<String, Map<String, String>>();
        rows.forEach((target, values) -> {
            if (target.startsWith("operation/") && !values.containsKey("claim")) {
                legacy.put(target, new TreeMap<>(values));
            }
        });
        return new WorkshopJournal.Baseline(2, archive, registration,
                WorkshopEncoding.digest(JSON.writeValueAsString(legacy)), legacy.size());
    }

    /** 可信旧库应只有旧版已结案记录。遗留未决既无授权票也无原版持久证明，不能推断。 */
    static void verifyLegacy(Map<String, Map<String, String>> rows, WorkshopCodec codec) {
        if (rows.isEmpty() || rows.getOrDefault(REGISTRY, Map.of()).containsKey(SCHEMA)) {
            throw new IllegalArgumentException("迁移只接受尚未绑定存档世代的旧库。");
        }
        var reader = new Reader(rows, codec, null);
        reader.read();
    }

    /**
     * 只在启动核对或离线停写时调用。任何孤立、冲突或缺失的事实都阻止开放。
     *
     * @param rows 工坊命名空间的一致原文视图
     * @param storage 完成物理重做后的受保护单元
     * @param codec 当前构建的机器格式
     * @return 通过检查的目录和仍需原号结案的操作
     */
    static WorkshopInspection check(Map<String, Map<String, String>> rows, IFoliaStorageView storage,
                                    WorkshopCodec codec) {
        var archive = storage.archive();
        String raw = rows.getOrDefault(REGISTRY, Map.of()).get(SCHEMA);
        var stamp = raw == null ? null : JSON.readValue(raw, WorkshopJournal.Baseline.class);
        if (stamp == null || !stamp.equals(baseline(archive, stamp.registration(), rows))) {
            throw new IllegalStateException("工坊存档世代或旧回执摘要不符，禁止在线补建。");
        }
        var reader = new Reader(rows, codec, archive);
        reader.read();
        var registered = storage.units();
        if (!reader.units.keySet().equals(reader.histories.keySet())
                || !reader.units.keySet().containsAll(registered)) {
            throw new IllegalStateException("保护登记、业务尝试和数据库保存单元互不对应。");
        }
        var decisions = new ArrayList<WorkshopUnitHistory.Decision>();
        var receipts = new HashMap<String, Delivery.Target>();
        for (var pair : reader.histories.entrySet()) {
            var unit = pair.getKey();
            try {
                // 首笔预留可能先于原生登记落库。也要读实际路径，区分真无标记与登记丢失。
                var fact = storage.inspect(unit).orElse(null);
                if (fact != null && !registered.contains(unit)) {
                    throw new IllegalStateException("原版标记缺少对应保存单元登记：" + fact.opId());
                }
                var decision = pair.getValue().check(reader.units.get(unit), fact, receipts);
                if (decision != null) {
                    decisions.add(decision);
                }
            } catch (IOException failure) {
                throw new UncheckedIOException("工坊无法核实原版保存单元：" + WorkshopJournal.unitKey(unit), failure);
            }
        }
        return new WorkshopInspection(reader.machines, reader.retired, reader.grants, reader.available,
                reader.exchanges, receipts, decisions);
    }

    /**
     * 每轮核对独占的索引。先读所有机器和未决，再按操作和单元建立交叉引用，避免依赖查询返回顺序。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.8.0
     * @version MC-1.13.0
     */
    private static final class Reader {
        private final Map<String, Map<String, String>> rows;
        private final WorkshopCodec codec;
        private final @Nullable UUID archive;
        private final Map<UUID, MachineRecord> machines = new HashMap<>();
        private final Map<UUID, UUID> retired = new HashMap<>();
        private final Map<UUID, String> rights = new HashMap<>();
        private final Map<UUID, WorkshopReturn> available = new HashMap<>();
        private final Map<UUID, UUID> receiving = new HashMap<>();
        private final Set<UUID> received = new HashSet<>();
        private final Map<UUID, String> exchangeIndex = new HashMap<>();
        private final Map<UUID, String> exchanges = new HashMap<>();
        private final Map<String, String> grants = new HashMap<>();
        private final Map<UUID, String> pending = new HashMap<>();
        private final Map<String, String> units = new HashMap<>();
        private final Map<String, WorkshopUnitHistory> histories = new TreeMap<>();
        private final Set<String> held = new HashSet<>();
        private final Set<String> endpoints = new HashSet<>();
        private final Set<UUID> tokens = new HashSet<>();
        private final Map<String, Map<Long, String>> revisions = new HashMap<>();
        private final Map<String, Set<Long>> committedRevisions = new HashMap<>();

        Reader(Map<String, Map<String, String>> rows, WorkshopCodec codec, @Nullable UUID archive) {
            this.rows = rows;
            this.codec = codec;
            this.archive = archive;
        }

        /** 拒绝宽松解析、大小写和截短格式产生的别名，保证逻辑主键只有一种拼写。 */
        private static UUID id(String value) {
            var parsed = UUID.fromString(value);
            if (!parsed.toString().equals(value)) {
                throw new IllegalArgumentException("工坊目录存在不规范的标识。");
            }
            return parsed;
        }

        /** 按原始键空间核对，防止运行中看不到的孤立声明或重复单元在恢复时漏检。 */
        void read() {
            directory(rows.getOrDefault(REGISTRY, Map.of()));
            rows.forEach((target, row) -> {
                if (target.equals(REGISTRY)) {
                    return;
                }
                if (target.startsWith("operation/")) {
                    operation(id(target.substring("operation/".length())), row);
                } else if (archive != null && target.startsWith("unit/") && row.keySet().equals(Set.of("state"))) {
                    String raw = row.get("state");
                    var unit = JSON.readValue(raw, WorkshopJournal.Unit.class);
                    if (!archive.equals(unit.archive()) || !target.equals(WorkshopJournal.unitKey(unit.unit()))
                            || units.putIfAbsent(unit.unit(), raw) != null) {
                        throw new IllegalStateException("工坊保存单元的索引、归属或世代不符：" + target);
                    }
                } else {
                    throw new IllegalStateException("工坊存在未识别的持久化目标：" + target);
                }
            });
            if (!pending.isEmpty()) {
                throw new IllegalStateException("未决缺少对应的唯一声明：" + pending.keySet());
            }
            if (!exchangeIndex.isEmpty()) {
                throw new IllegalStateException("整笔交付占用或成交索引缺少对应的操作：" + exchangeIndex.keySet());
            }
            retired.forEach((instance, operation) -> {
                var row = rows.getOrDefault("operation/" + operation, Map.of());
                if (machines.containsKey(instance) || !row.containsKey("outcome")
                        || WorkshopJournal.receipt(operation, row.get("outcome")).transfer().status()
                        != Transfer.Status.COMMITTED || row.containsKey("detail")) {
                    throw new IllegalStateException("已回收机器仍在目录中或缺少拆机成交凭据：" + instance);
                }
                if (row.containsKey("claim")) {
                    var identity = JSON.readValue(row.get("claim"), WorkshopJournal.Claim.class).identity();
                    if (!identity.system() || !instance.equals(identity.entry())
                            || !"remove".equals(identity.request().action())) {
                        throw new IllegalStateException("回收凭据不是这台机器的拆机操作：" + instance);
                    }
                    if (!identity.request().arguments().isEmpty()) {
                        var receipt = WorkshopReturn.decode(identity.request().arguments().getFirst());
                        var checked = WorkshopJournal.retirement(receipt);
                        var claim = WorkshopJournal.Claim.encode(receipt.archive(), checked,
                                Transfer.Status.COMMITTED, 1, null, null);
                        var outcome = JSON.writeValueAsString(new WorkshopJournal.Receipt(receipt.actor(),
                                new Transfer(operation, 1, Transfer.Status.COMMITTED)));
                        if (!receipt.archive().equals(archive) || !claim.equals(row.get("claim"))
                                || !outcome.equals(row.get("outcome"))) {
                            throw new IllegalStateException("退役回执与实物凭据矛盾：" + operation);
                        }
                        if (receipt.sample() != null && !received.contains(operation)) {
                            UUID heldBy = receiving.get(operation);
                            String expected = heldBy == null ? receipt.encode() : receipt.held(heldBy);
                            if (!expected.equals(rights.remove(operation))) {
                                throw new IllegalStateException("返还权缺失或与在途领件不一致：" + operation);
                            }
                            if (heldBy == null) {
                                available.put(operation, receipt);
                            }
                        }
                    }
                }
            });
            if (!rights.isEmpty()) {
                throw new IllegalStateException("存在孤立、已兑或无权的返还记录：" + rights.keySet());
            }
        }

        /** 入口、锚点和旧许可在真正加载任何区块前即可核查基本身份。 */
        private void directory(Map<String, String> registry) {
            var positions = new HashSet<FoliaBlockPosition>();
            registry.forEach((key, raw) -> {
                if (key.equals(SCHEMA) && archive != null) {
                    return;
                }
                if (key.startsWith("site/")) {
                    var record = codec.decode(key.substring("site/".length()), raw);
                    if (!positions.add(record.ref().position())) {
                        throw new IllegalStateException("工坊机器占用同一位置：" + key);
                    }
                    machines.put(record.ref().instanceId(), record);
                } else if (key.startsWith("removed/")) {
                    retired.put(id(key.substring("removed/".length())), id(raw));
                } else if (archive != null && key.startsWith("return/")) {
                    rights.put(id(key.substring("return/".length())), raw);
                } else if (archive != null && key.startsWith("exchange/")) {
                    exchangeIndex.put(id(key.substring("exchange/".length())), raw);
                } else if (key.startsWith("open/") && key.equals(WorkshopArea.parse(key).key()) && !raw.isBlank()) {
                    grants.put(key, raw);
                } else if (key.startsWith("pending/")) {
                    if (archive == null) {
                        throw new IllegalStateException("旧版未决缺少可裁定的原生持久凭据：" + key);
                    }
                    pending.put(id(key.substring("pending/".length())), raw);
                } else {
                    throw new IllegalStateException("工坊目录存在未识别的记录：" + key);
                }
            });
        }

        /** 一个操作只能有在途声明或唯一终态。旧版记录不能混入新凭证。 */
        private void operation(UUID opId, Map<String, String> row) {
            if (!Set.of("claim", "outcome", "detail", "proof").containsAll(row.keySet())) {
                throw new IllegalStateException("工坊操作存在未知字段：" + opId);
            }
            String claimRaw = row.get("claim");
            String intentRaw = pending.remove(opId);
            if (intentRaw != null) {
                if (archive == null || claimRaw == null || row.size() != 1) {
                    throw new IllegalStateException("未决存在终态、缺少声明或来自旧版：" + opId);
                }
                reserve(opId, intentRaw, claimRaw);
                return;
            }
            String result = row.get("outcome");
            if (result == null) {
                throw new IllegalStateException("孤立的工坊声明或明细：" + opId);
            }
            var receipt = WorkshopJournal.receipt(opId, result);
            String detail = row.get("detail");
            String proof = row.get("proof");
            if (claimRaw == null) {
                if (proof != null) {
                    throw new IllegalStateException("旧版回执混入新版原版证明：" + opId);
                }
                if (detail != null) {
                    legacy(receipt, JSON.readValue(detail, Legacy.class));
                }
                return;
            }
            var claim = JSON.readValue(claimRaw, WorkshopJournal.Claim.class);
            if (archive == null || !archive.equals(claim.archive()) || !claim.identity().request().opId().equals(opId)
                    || !claim.identity().owner().equals(receipt.owner()) || claim.status() != receipt.transfer().status()
                    || claim.amount() != receipt.transfer().amount() || !claim.matches(detail, proof)) {
                throw new IllegalStateException("工坊声明和结案凭据不一致：" + opId);
            }
            if (detail != null) {
                var intent = JSON.readValue(detail, WorkshopJournal.Intent.class);
                if (!claim.identity().equals(intent.changes().identity())
                        || claim.amount() > 0 && claim.amount() != intent.ticket().plan().amount()) {
                    throw new IllegalStateException("外部交付回执和原始计划不一致：" + opId);
                }
                external(intent, claim.status(), proof == null ? null : JSON.readValue(proof, Delivery.Proof.class));
            } else if (proof != null || WorkshopReturn.ACTION.equals(claim.identity().request().action())
                    || claim.identity().playerAction()) {
                throw new IllegalStateException("内部操作不能持有外部证明：" + opId);
            } else if (claim.identity().system() && claim.status() == Transfer.Status.COMMITTED) {
                var identity = claim.identity();
                var entry = identity.entry();
                if ("remove".equals(identity.request().action()) && !opId.equals(retired.get(entry))) {
                    throw new IllegalStateException("已有拆机成交但目录缺少同号回收记录：" + entry);
                }
                verifyOwner(entry, identity.owner());
            }
        }

        /** 系统成交与外部实存都要求目录能定位到同主机器，或能以拆机凭证解释其退役。 */
        private void verifyOwner(UUID instance, UUID owner) {
            var current = machines.get(instance);
            if (current != null && owner.equals(current.ref().ownerId())) {
                return;
            }
            var removed = retired.get(instance);
            if (removed != null) {
                var outcome = rows.getOrDefault("operation/" + removed, Map.of()).get("outcome");
                if (outcome != null && owner.equals(WorkshopJournal.receipt(removed, outcome).owner())) {
                    return;
                }
            }
            throw new IllegalStateException("工坊成交或历史修订没有对应的同主机器及回收凭证：" + instance);
        }

        /** 核对占用的所有只读前提，任一参与者改变都不能套用其他时刻的后像。 */
        private void reserve(UUID opId, String raw, String claim) {
            var intent = JSON.readValue(raw, WorkshopJournal.Intent.class);
            var expected = WorkshopJournal.Pending.create(intent);
            if (!opId.equals(intent.ticket().opId()) || !raw.equals(expected.raw()) || !claim.equals(expected.claim())
                    || !endpoints.add(intent.ticket().target().endpoint())) {
                throw new IllegalStateException("未决声明、端点占用或原文不一致：" + opId);
            }
            var registry = rows.get(REGISTRY);
            intent.changes().before().forEach((instance, original) -> {
                if (!held.add(instance) || !original.equals(registry.get("site/" + instance))) {
                    throw new IllegalStateException("未决机器被重复占用或前提已改变：" + opId + "/" + instance);
                }
            });
            external(intent, Transfer.Status.UNCERTAIN, null);
        }

        /** 对所有外部写集按原始品样和数量复验，不能从今天的生产进度重算本笔。 */
        private void external(WorkshopJournal.Intent intent, Transfer.Status status, Delivery.@Nullable Proof evidence) {
            var ticket = intent.ticket();
            if (!ticket.archive().equals(archive) || !tokens.add(ticket.token())) {
                throw new IllegalStateException("保存原票来自不同存档世代或票号重复：" + ticket.opId());
            }
            codec.verify(intent.changes(), ticket.plan());
            if ((intent.version() == 4 || intent.version() == 5) && status != Transfer.Status.REJECTED) {
                var identity = intent.changes().identity();
                var key = identity.entry();
                // 逐号消去目录项，同号跨玩家并发、重复成交或在途与成交共存都会缺少唯一索引。
                String expected = status == Transfer.Status.COMMITTED ? ticket.opId().toString() : "held|" + ticket.opId();
                if (!expected.equals(exchangeIndex.remove(key))) {
                    throw new IllegalStateException("整笔交付业务号重复、缺失或与原操作不符：" + key);
                }
                if (status == Transfer.Status.COMMITTED) {
                    exchanges.put(key, identity.request().arguments().getFirst());
                }
            } else if (intent.version() == 3) {
                var source = WorkshopReturn.decode(intent.changes().identity().request().arguments().getFirst());
                var removal = source.removal();
                String original = rows.getOrDefault("operation/" + removal, Map.of()).get("claim");
                String expected = WorkshopJournal.Claim.encode(ticket.archive(), WorkshopJournal.retirement(source),
                        Transfer.Status.COMMITTED, 1, null, null);
                if (!removal.equals(retired.get(source.ref().instanceId())) || !expected.equals(original)) {
                    throw new IllegalStateException("领取没有对应的退役原文：" + ticket.opId());
                }
                if (status == Transfer.Status.COMMITTED && !received.add(removal)
                        || status == Transfer.Status.UNCERTAIN && receiving.putIfAbsent(removal, ticket.opId()) != null
                        || received.contains(removal) && receiving.containsKey(removal)) {
                    throw new IllegalStateException("一笔退役存在重复成交或重复占用：" + removal);
                }
            }
            var before = new HashMap<String, Long>();
            intent.changes().before().forEach((key, raw) -> before.put(key, verifyRevision(key, raw).revision()));
            if (status == Transfer.Status.COMMITTED) {
                intent.changes().after().forEach(this::committed);
            }
            histories.computeIfAbsent(ticket.target().unit(), ignored -> new WorkshopUnitHistory())
                    .add(intent, status, evidence, before);
        }

        /** 拒绝也证明原机器和前值曾经存在。只有独立拆机回执或后续修订才允许它不再匹配当前值。 */
        private MachineRecord verifyRevision(String key, String raw) {
            var instance = id(key);
            var saved = codec.decode(key, raw);
            verifyOwner(instance, saved.ref().ownerId());
            var recorded = revisions.computeIfAbsent(key, ignored -> new HashMap<>())
                    .putIfAbsent(saved.revision(), raw);
            if (recorded != null && !recorded.equals(raw)) {
                throw new IllegalStateException("同一机器修订对应多份不同原文：" + key);
            }
            var current = machines.get(instance);
            if (!retired.containsKey(instance) && (current == null || !current.ref().equals(saved.ref())
                    || current.revision() < saved.revision()
                    || current.revision() == saved.revision() && !raw.equals(current.raw()))) {
                throw new IllegalStateException("机器目录回退或不再符合交付时已确认的修订：" + key);
            }
            return saved;
        }

        /** 单一修订只能结算一次。相同的两份后像也不能抵扣两个独立端点的实际交付。 */
        private MachineRecord committed(String key, String raw) {
            var saved = verifyRevision(key, raw);
            if (!committedRevisions.computeIfAbsent(key, ignored -> new HashSet<>()).add(saved.revision())) {
                throw new IllegalStateException("多笔工坊成交共用同一次机器修订：" + key + "/" + saved.revision());
            }
            return saved;
        }

        /** 旧协议没有原版前后像。这里只核对历史格式与归属，不据此改动历史数量。 */
        private void legacy(WorkshopJournal.Receipt receipt, Legacy detail) {
            var result = receipt.transfer();
            if (detail.plan().exchangeSlot() != null || detail.plan().debitSlot() != null
                    || !result.opId().equals(detail.opId())
                    || detail.preparedAt() <= 0 || detail.machines().isEmpty()
                    || detail.after().isEmpty() || !detail.before().keySet().containsAll(detail.after().keySet())
                    || detail.before().size() != detail.machines().size()
                    || result.amount() > 0 && result.amount() != detail.plan().amount()) {
                throw new IllegalStateException("旧版交付明细与回执不符：" + result.opId());
            }
            detail.before().forEach((key, raw) -> {
                var before = verifyRevision(key, raw);
                if (!detail.machines().contains(before.ref().instanceId())
                        || !receipt.owner().equals(before.ref().ownerId())) {
                    throw new IllegalStateException("旧版交付机器归属不符：" + result.opId());
                }
                String updated = detail.after().get(key);
                if (updated != null) {
                    var changed = result.status() == Transfer.Status.COMMITTED
                            ? committed(key, updated) : codec.decode(key, updated);
                    if (!changed.ref().equals(before.ref())
                            || changed.revision() != Math.incrementExact(before.revision())) {
                        throw new IllegalStateException("旧版交付的机器身份或修订不一致：" + result.opId());
                    }
                }
            });
        }
    }

    /**
     * 仅用于识别已经结案的原版旧明细，不用于恢复外部实物。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Legacy(UUID opId, Set<UUID> machines, Transfer.Plan plan, Map<String, String> before,
                          Map<String, String> after, long preparedAt) {
    }
}
