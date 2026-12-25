package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 一次工坊操作的最终回执。待核时不能重发，也不能把计划量当成实交量。
 *
 * @param opId 幂等操作号
 * @param amount 已确认的实际件数，配置成功为一
 * @param status 结果
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public record Transfer(UUID opId, int amount, Status status) {
    /**
     * 已提交、明确未执行与需要核账的三种终态。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public enum Status {
        COMMITTED, REJECTED, UNCERTAIN
    }

    /**
     * 某次修订下可取的产品，不包含母种、插件和余料。
     *
     * @param ref 生产机器
     * @param revision 业务修订
     * @param sample 产品
     * @param available 可取件数
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Offer(MachineRef ref, long revision, StackSample sample, int available) {
    }

    /**
     * 一次外部改槽的前后像，空槽数量必须为零。
     *
     * @param index 储物槽索引
     * @param before 原样品
     * @param beforeCount 原件数
     * @param after 新样品
     * @param afterCount 新件数
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Slot(int index, @Nullable StackSample before, int beforeCount,
                       @Nullable StackSample after, int afterCount) {
        public Slot {
            if (index < 0 || beforeCount < 0 || afterCount < 0 || (before == null) != (beforeCount == 0)
                    || (after == null) != (afterCount == 0)) {
                throw new IllegalArgumentException("交付槽位样品与数量不符。");
            }
        }
    }

    /**
     * 已试装的玩家或箱桶改槽计划。必须在改槽前持久化。
     *
     * @param endpoint 可核对的端点身份
     * @param slots 本笔操作涉及的所有槽位
     * @param amount 单向交付量
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Plan(String endpoint, List<Slot> slots, int amount) {
        public Plan {
            slots = List.copyOf(slots);
            if (Objects.requireNonNull(endpoint).isBlank() || amount <= 0 || slots.isEmpty()
                    || slots.stream().map(Slot::index).distinct().count() != slots.size()
                    || Math.abs(slots.stream().mapToLong(s -> s.afterCount() - s.beforeCount()).sum()) != amount) {
                throw new IllegalArgumentException("交付端点或槽位变化与实际数量不符。");
            }
        }

        /**
         * 核对当前协议的真实槽域、方向和样品，旧版原文仍按其原格式读取。
         *
         * @throws IllegalArgumentException 计划变更了物品类型、方向或不属于该端点的槽
         */
        public void validateExternal() {
            boolean player = endpoint.startsWith("player:");
            if (!player && !endpoint.startsWith("container:")) {
                throw new IllegalArgumentException("未知工坊外部端点。");
            }
            String id = endpoint.substring(endpoint.indexOf(':') + 1);
            if (!UUID.fromString(id).toString().equals(id)) {
                throw new IllegalArgumentException("工坊外部端点标识不规范。");
            }
            var first = slots.getFirst();
            boolean debit = first.beforeCount() > first.afterCount();
            var sample = Objects.requireNonNull(debit ? first.before() : first.after(), "交付缺少物品。");
            if (debit && (!player || slots.size() != 1)) {
                throw new IllegalArgumentException("存入只能扣除玩家选中的原槽。");
            }
            for (var slot : slots) {
                if (slot.index() >= (player ? 36 : 27)
                        || slot.beforeCount() > sample.maxStackSize() || slot.afterCount() > sample.maxStackSize()
                        || (debit ? slot.beforeCount() <= slot.afterCount() : slot.beforeCount() >= slot.afterCount())
                        || (slot.before() != null && !sample.equals(slot.before()))
                        || (slot.after() != null && !sample.equals(slot.after()))) {
                    throw new IllegalArgumentException("工坊计划中存在越界槽、反向变化或不同品样。");
                }
            }
        }
    }
}
