package org.zexnocs.teaneko.mc.feature.workshop;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;
import org.zexnocs.teaneko.mc.feature.workshop.api.Delivery;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopEncoding.JSON;

/**
 * 在停写视图中核对同一玩家文件或区块的全部尝试。尝试序号、成交水位与持久代次分别推进。
 * 已结案实物可以继续流转，不通过盘面数量重建旧成交。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class WorkshopUnitHistory {
    private final TreeMap<Long, Attempt> attempts = new TreeMap<>();

    /** 历史成交必须有真实后像。未决只在整条链及最终原版标记都通过后才产生裁定。 */
    void add(WorkshopJournal.Intent intent, Transfer.Status status, Delivery.@Nullable Proof evidence,
             Map<String, Long> revisions) {
        var ticket = intent.ticket();
        boolean applied = evidence != null && evidence.phase() == Delivery.Phase.AFTER;
        if ((status == Transfer.Status.COMMITTED) != applied || evidence != null && !applied
                && (status != Transfer.Status.REJECTED || intent.before() != null)) {
            throw new IllegalStateException("交付终态与持久凭据不符：" + ticket.opId());
        }
        if (evidence != null) {
            intent.verifyEvidence(evidence);
        }
        if (attempts.putIfAbsent(ticket.sequence(), new Attempt(intent, status, evidence, Map.copyOf(revisions))) != null) {
            throw new IllegalStateException("保存单元存在重复尝试序号：" + ticket.opId());
        }
    }

    /**
     * 检查单元内没有跳号、重复占用、授权后回退或终态被覆盖。
     *
     * @param state 原始数据库单元行
     * @param fact 完成物理重做后的实际存档标记，未登记或尚未留下首个标记时可空
     * @param receipts 全部单元共享的端点末次成交索引，同一区块中不同的封签各自保留回执
     * @return 仅在本单元末笔未决时返回可执行的结案决定
     */
    @Nullable Decision check(String state, @Nullable FoliaStorageFact fact, Map<String, Delivery.Target> receipts) {
        var revisions = new HashMap<String, Long>();
        long sequence = 0;
        long committed = 0;
        long generation = 0;
        for (var attempt : attempts.values()) {
            var intent = attempt.intent();
            var ticket = intent.ticket();
            sequence = Math.incrementExact(sequence);
            if (ticket.sequence() != sequence || ticket.previous() != committed || intent.floor() != generation
                    || attempt.status() == Transfer.Status.UNCERTAIN && sequence != attempts.lastKey()) {
                throw new IllegalStateException("保存单元的历史尝试、成交水位或占用不连续：" + ticket.opId());
            }
            boolean applied = attempt.status() == Transfer.Status.COMMITTED;
            attempt.revisions().forEach((id, revision) -> {
                if (revision < revisions.getOrDefault(id, 0L)) {
                    throw new IllegalStateException("同一保存单元的后续交付使用了旧机器修订：" + ticket.opId());
                }
                boolean changed = applied && intent.changes().after().containsKey(id);
                revisions.put(id, changed ? Math.incrementExact(revision) : revision);
            });
            var target = ticket.target();
            if ((intent.before() != null || attempt.evidence() != null || fact != null && fact.sequence() == sequence)
                    && !follows(target, receipts.get(target.endpoint()))) {
                throw new IllegalStateException("持久前像丢失了本端点上次成交的业务回执：" + ticket.opId());
            }
            if (applied) {
                committed = sequence;
                receipts.put(target.endpoint(), target);
            }
            if (attempt.evidence() != null) {
                generation = attempt.evidence().generation();
            } else if (attempt.status() == Transfer.Status.REJECTED && intent.before() != null) {
                generation = intent.before().generation();
            }
        }
        var last = attempts.lastEntry().getValue();
        var intent = last.intent();
        var ticket = intent.ticket();
        boolean pending = last.status() == Transfer.Status.UNCERTAIN;
        var expected = new WorkshopJournal.Unit(2, ticket.archive(), ticket.target().unit(), sequence,
                committed, generation, ticket.opId(), pending ? ticket.token() : null);
        if (!JSON.writeValueAsString(expected).equals(state)) {
            throw new IllegalStateException("保存单元末笔、占用或成交水位与数据库不一致：" + ticket.opId());
        }
        if (fact == null || fact.sequence() != sequence || !pending) {
            // 没有本次标记时，只能沿一条完整历史回到最后一个有证据的成交或前像。
            if (fact == null) {
                if (committed != 0 || generation != 0) {
                    throw new IllegalStateException("已有持久写入的保存单元缺少原版标记：" + ticket.opId());
                }
            } else {
                verifyHistory(fact, committed, generation);
            }
            if (!pending) {
                return null;
            }
            if (intent.before() != null) {
                throw new IllegalStateException("已授权交付找不到本票的前像或后像：" + ticket.opId());
            }
            return new Decision(WorkshopJournal.Pending.create(intent), null);
        }
        if (!fact.exact()) {
            throw new IllegalStateException("未决实物的身份、槽位或回执与原版标记不符：" + ticket.opId());
        }
        var proof = last.proof(fact);
        return new Decision(WorkshopJournal.Pending.create(intent), proof);
    }

    /** 首笔原版回执可以来自旧版。之后只有同一实体、同一原生位置和上一成交回执才可接续。 */
    static boolean follows(Delivery.Target target, Delivery.@Nullable Target previous) {
        return previous == null || previous.unit().equals(target.unit())
                && previous.identity().equals(target.identity()) && previous.afterReceipt().equals(target.beforeReceipt());
    }

    /** 拒绝时可能留下同号前像，也可能只有旧标记。后继拒绝不能掩盖历史水位回退。 */
    private void verifyHistory(FoliaStorageFact fact, long committed, long generation) {
        var marked = attempts.get(fact.sequence());
        if (marked == null || marked.status() == Transfer.Status.UNCERTAIN
                || fact.watermark() != committed || fact.generation() < generation
                || fact.applied() != (marked.status() == Transfer.Status.COMMITTED)) {
            throw new IllegalStateException("存档标记无法回溯到数据库的最后持久状态：" + fact.opId());
        }
        var actual = marked.proof(fact);
        var expected = marked.evidence() == null ? marked.intent().before() : marked.evidence();
        if (!actual.equals(expected)) {
            throw new IllegalStateException("历史凭据和最终存档的标记不一致：" + fact.opId());
        }
    }

    /**
     * 禁止向恢复层提供原版改槽能力。即使业务事务需再次执行，也只有同号的条件结案可用。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Decision(WorkshopJournal.Pending pending, Delivery.@Nullable Proof evidence) {
    }

    /**
     * 一张原票对应的授权记录、业务状态和结案时额外取得的持久凭证。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Attempt(WorkshopJournal.Intent intent, Transfer.Status status, Delivery.@Nullable Proof evidence,
                           Map<String, Long> revisions) {
        /** 从独立物理事实重建证明，逐字段核对同档身份，不用受影响物品的总数推断结果。 */
        Delivery.Proof proof(FoliaStorageFact fact) {
            var ticket = intent.ticket();
            var target = ticket.target();
            if (!ticket.archive().equals(fact.archive()) || !ticket.run().equals(fact.run())
                    || !ticket.opId().equals(fact.opId()) || !ticket.token().equals(fact.token())
                    || ticket.sequence() != fact.sequence() || ticket.previous() != fact.previous()
                    || !target.unit().equals(fact.unit()) || !target.endpoint().equals(fact.endpoint())
                    || !target.identity().equals(fact.identity()) || !target.beforeReceipt().equals(fact.beforeReceipt())
                    || !target.afterReceipt().equals(fact.afterReceipt())) {
                throw new IllegalStateException("盘面票据和业务原票不一致：" + ticket.opId());
            }
            var proof = new Delivery.Proof(ticket, fact.applied() ? Delivery.Phase.AFTER : Delivery.Phase.BEFORE,
                    fact.generation(), fact.before(), fact.after());
            intent.verifyEvidence(proof);
            return proof;
        }
    }
}
