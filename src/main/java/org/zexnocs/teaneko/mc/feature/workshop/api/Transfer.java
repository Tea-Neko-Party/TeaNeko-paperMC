package org.zexnocs.teaneko.mc.feature.workshop.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageRequest;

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
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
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
     * @param amount 单向实物件数，整批换物时只计产出件数
     * @param exchangeSlot 单品交付沿用旧原文，整批领取为 -1，换物为单件替换的原槽
     * @param debitSlot 纯扣时的原材料手槽，双手同时消耗时必须是副手
     * @param costSlot 主手原位换物时另扣一件的储物槽，其余计划不写此字段
     * @param costCount 按量换一件时的总扣料数，其余计划沿用旧原文
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.8.0
     * @version MC-1.14.0
     */
    public record Plan(String endpoint, List<Slot> slots, int amount,
                       @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Integer exchangeSlot,
                       @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Integer debitSlot,
                       @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Integer costSlot,
                       @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Integer costCount) {
        /** 保持双槽换物的原文与调用方式。 */
        public Plan(String endpoint, List<Slot> slots, int amount, @Nullable Integer exchangeSlot,
                    @Nullable Integer debitSlot, @Nullable Integer costSlot) {
            this(endpoint, slots, amount, exchangeSlot, debitSlot, costSlot, null);
        }

        /** 旧换物与单手、双手纯扣计划没有第二扣料槽。 */
        public Plan(String endpoint, List<Slot> slots, int amount, @Nullable Integer exchangeSlot,
                    @Nullable Integer debitSlot) {
            this(endpoint, slots, amount, exchangeSlot, debitSlot, null);
        }

        /** 保持旧版整笔交付的构造方式和原文。 */
        public Plan(String endpoint, List<Slot> slots, int amount, @Nullable Integer exchangeSlot) {
            this(endpoint, slots, amount, exchangeSlot, null);
        }

        /** 保持旧单品计划的构造方式和持久原文。 */
        public Plan(String endpoint, List<Slot> slots, int amount) {
            this(endpoint, slots, amount, null);
        }

        public Plan {
            slots = List.copyOf(slots);
            long delta = slots.stream().mapToLong(s -> s.afterCount() - s.beforeCount()).sum();
            long delivered = exchangeSlot == null ? Math.abs(delta) : delta + (exchangeSlot >= 0 ? 1 : 0);
            if (costCount != null) {
                if (exchangeSlot == null || exchangeSlot != -1 || costSlot != null || amount != 1
                        || costCount < 1 || costCount > 3) {
                    throw new IllegalArgumentException("按量换物只允许扣一至三件材料并交付单件产物。");
                }
                delivered += costCount;
            }
            if (costSlot != null) {
                if (exchangeSlot == null || exchangeSlot < 0 || amount != 1) {
                    throw new IllegalArgumentException("另扣一件材料必须同时在主手换得单件产物。");
                }
                delivered++;
            }
            if (Objects.requireNonNull(endpoint).isBlank() || amount <= 0 || slots.isEmpty()
                    || slots.stream().map(Slot::index).distinct().count() != slots.size()
                    || delivered != amount || exchangeSlot != null && debitSlot != null) {
                throw new IllegalArgumentException("交付端点或槽位变化与实际数量不符。");
            }
        }

        /**
         * @param endpoint 接收本批物品的玩家
         * @param slots 全部变更的储物槽
         * @param amount 本次产出总数
         * @param exchangeSlot 换物原槽，无扣料时为 -1
         * @return 已核对整批交付约束的计划
         * @throws IllegalArgumentException 槽位、品样或数量不能组成一次完整交付
         */
        public static Plan exchange(String endpoint, List<Slot> slots, int amount, int exchangeSlot) {
            var plan = new Plan(endpoint, slots, amount, exchangeSlot);
            plan.validateExchange();
            return plan;
        }

        /** @return 原生保护和冷核共用的槽位编码，整批及双手操作逐槽保留各自品样 */
        public List<FoliaStorageRequest.Slot> storageSlots() {
            boolean separate = exchangeSlot != null || debitSlot != null && slots.size() == 2;
            return slots.stream().map(slot -> new FoliaStorageRequest.Slot(
                    slot.index(), slot.beforeCount(), slot.afterCount(),
                    separate && slot.before() != null ? slot.before().encoded() : "",
                    separate && slot.after() != null ? slot.after().encoded() : "")).toList();
        }

        /**
         * 按量换物限定总消耗和一件产出，主手换物另扣一件。普通换物除单件原槽外只能填空或补入同品。
         * 核账时无需还原 Bukkit 物品。
         *
         * @throws IllegalArgumentException 非玩家整批计划、扣料不符或产出槽不合法
         */
        public void validateExchange() {
            if (debitSlot != null || exchangeSlot == null || exchangeSlot < -1 || !endpoint.startsWith("player:")
                    || !endpoint.equals("player:" + UUID.fromString(endpoint.substring("player:".length())))) {
                throw new IllegalArgumentException("整批交付必须绑定玩家和有效的换物原槽。");
            }
            if (costCount != null) {
                FoliaStorageRequest.validateCounted(storageSlots(), costCount);
                StackSample material = null;
                for (var slot : slots) {
                    if (slot.before() != null && slot.beforeCount() > slot.before().maxStackSize()
                            || slot.after() != null && slot.afterCount() > slot.after().maxStackSize()
                            || slot.before() != null && slot.after() != null
                            && slot.before().encoded().equals(slot.after().encoded()) && !slot.before().equals(slot.after())) {
                        throw new IllegalArgumentException("按量换物的堆叠上限不符。");
                    }
                    if (slot.before() != null && (slot.beforeCount() > slot.afterCount()
                            || !slot.before().equals(slot.after()))) {
                        if (material != null && !material.equals(slot.before())) {
                            throw new IllegalArgumentException("按量换物必须使用同品材料。");
                        }
                        material = slot.before();
                    }
                }
                return;
            }
            if (costSlot != null) {
                var hand = slots.getFirst();
                var cost = slots.getLast();
                if (slots.size() != 2 || hand.index() != exchangeSlot || hand.index() >= 9
                        || hand.before() == null || hand.after() == null || hand.beforeCount() != 1 || hand.afterCount() != 1
                        || hand.before().encoded().equals(hand.after().encoded())
                        || cost.index() != costSlot || cost.index() >= 36 || cost.before() == null
                        || cost.beforeCount() > cost.before().maxStackSize() || cost.beforeCount() > 99
                        || cost.afterCount() != cost.beforeCount() - 1
                        || cost.after() != null && !cost.before().equals(cost.after())
                        || cost.before().encoded().equals(hand.after().encoded())) {
                    throw new IllegalArgumentException("双槽换物必须依次在主手替换单件异品、在另一储物槽按原品样扣一件。");
                }
                return;
            }
            boolean found = exchangeSlot == -1;
            for (var slot : slots) {
                if (slot.index() >= 36 || slot.after() != null && slot.afterCount() > slot.after().maxStackSize()) {
                    throw new IllegalArgumentException("整批交付超出储物槽或物品堆叠上限。");
                }
                if (slot.index() == exchangeSlot) {
                    if (slot.beforeCount() != 1 || Objects.equals(slot.before(), slot.after())) {
                        throw new IllegalArgumentException("换物只能从原槽扣除完整的一件物品。");
                    }
                    found = true;
                } else if (slot.afterCount() <= slot.beforeCount()
                        || slot.before() != null && !slot.before().equals(slot.after())) {
                    throw new IllegalArgumentException("整批交付的产出槽只能填空或补入同品。");
                }
            }
            if (!found) {
                throw new IllegalArgumentException("换物计划缺少扣料原槽。");
            }
        }

        /**
         * 只允许实际使用的手各消耗一件。双手操作固定先记录副手材料，再记录主手工具。
         *
         * @param endpoint 真实玩家端点
         * @param slots 由玩家原手试算的槽位变化
         * @return 与机器存入、换物明确区分的纯扣计划
         * @throws IllegalArgumentException 手槽、方向或品样不符
         */
        public static Plan debit(String endpoint, List<Slot> slots) {
            var plan = new Plan(endpoint, slots, slots.size(), null, slots.isEmpty() ? null : slots.getFirst().index());
            plan.validateDebit();
            return plan;
        }

        /**
         * 在实扣和冷读时核对原手与数量，不接受从背包其他位置拼出的扣件计划。
         *
         * @throws IllegalArgumentException 原手、工具、数量或剩余品样不符
         */
        public void validateDebit() {
            if (debitSlot == null || exchangeSlot != null || !endpoint.startsWith("player:")
                    || !endpoint.equals("player:" + UUID.fromString(endpoint.substring("player:".length())))
                    || debitSlot != slots.getFirst().index() || amount != slots.size() || slots.size() > 2
                    || slots.size() == 2 && debitSlot != 40) {
                throw new IllegalArgumentException("原手扣件必须绑定玩家和本次使用的手。");
            }
            for (var slot : slots) {
                if (slot.index() > 8 && slot.index() != 40 || slot.before() == null
                        || slot.beforeCount() > slot.before().maxStackSize()
                        || slot.afterCount() != slot.beforeCount() - 1
                        || slot.after() != null && !slot.before().equals(slot.after())) {
                    throw new IllegalArgumentException("原手扣件只允许每手按原品样减少一件。");
                }
            }
        }

        /**
         * 核对当前协议的真实槽域、方向和样品，旧版原文仍按其原格式读取。
         *
         * @throws IllegalArgumentException 计划变更了物品类型、方向或不属于该端点的槽
         */
        public void validateExternal() {
            boolean player = endpoint.startsWith("player:");
            if (debitSlot != null || exchangeSlot != null || !player && !endpoint.startsWith("container:")) {
                throw new IllegalArgumentException("工坊单品交付端点或计划类型不符。");
            }
            String id = endpoint.substring(endpoint.indexOf(':') + 1);
            if (!UUID.fromString(id).toString().equals(id)) {
                throw new IllegalArgumentException("工坊外部端点标识不规范。");
            }
            var first = slots.getFirst();
            boolean debit = first.beforeCount() > first.afterCount();
            var sample = Objects.requireNonNull(debit ? first.before() : first.after(), "交付缺少物品。");
            if (debit && (slots.size() != 1 || !player && (first.index() >= 5 || amount != 1))) {
                throw new IllegalArgumentException("存入仅允许玩家原槽扣料，或顶部漏斗一个槽减一件。");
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
