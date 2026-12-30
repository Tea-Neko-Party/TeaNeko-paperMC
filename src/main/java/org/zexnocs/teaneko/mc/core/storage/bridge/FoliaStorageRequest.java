package org.zexnocs.teaneko.mc.core.storage.bridge;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 在原生拥有域安装保护的请求。桥上只传不可变身份及原版编码，不传 Bukkit 实例。
 *
 * @param archive 存档世代
 * @param run 服务器轮次
 * @param opId 业务请求号
 * @param token 独占票
 * @param sequence 单元尝试序号
 * @param previous 上一成交水位
 * @param target 拥有域取得的物理位置和实物身份
 * @param endpoint 业务端点标识
 * @param beforeReceipt 原回执
 * @param afterReceipt 改槽后回执
 * @param sample 单品请求共用的压缩编码，玩家整批请求用空串并逐槽指定
 * @param slots 受保护的全部槽位变化，副手仅可单独扣一或与主手依次各扣一
 * @param costCount 按量换一件的总扣料数，其他操作为零
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
public record FoliaStorageRequest(UUID archive, UUID run, UUID opId, UUID token, long sequence, long previous,
                                  Target target, String endpoint, String beforeReceipt, String afterReceipt,
                                  String sample, List<Slot> slots, int costCount) {
    /** 单品、原手和旧整批换物均不按量扣料。 */
    public FoliaStorageRequest(UUID archive, UUID run, UUID opId, UUID token, long sequence, long previous,
                               Target target, String endpoint, String beforeReceipt, String afterReceipt,
                               String sample, List<Slot> slots) {
        this(archive, run, opId, token, sequence, previous, target, endpoint, beforeReceipt, afterReceipt,
                sample, slots, 0);
    }

    /** @throws IllegalArgumentException 序号、回执、槽位或样品无效 */
    public FoliaStorageRequest {
        Objects.requireNonNull(archive);
        Objects.requireNonNull(run);
        Objects.requireNonNull(opId);
        Objects.requireNonNull(token);
        Objects.requireNonNull(target);
        slots = List.copyOf(slots);
        boolean exchange = sample.isEmpty();
        if (previous < 0 || sequence <= previous || sequence > Long.MAX_VALUE / 2 || endpoint.isBlank()
                || (exchange ? !endpoint.startsWith("player:") : sample.isBlank() || costCount != 0)
                || slots.isEmpty() || slots.size() > 36
                || afterReceipt.isBlank() || beforeReceipt.equals(afterReceipt)) {
            throw new IllegalArgumentException("原生保护请求的身份、票号或物品信息无效。");
        }
        if (costCount != 0) {
            validateCounted(slots, costCount);
        } else {
            validateSlots(endpoint, slots, exchange);
        }
    }

    /**
     * 逐槽约束同品扣料和唯一异品产出。用尽原叠时允许产物占用刚腾出的槽，部分扣料只能发生在末个材料槽。
     *
     * @param slots 按储物槽号升序封存的完整前后像
     * @param costCount 报价要求的总扣料数
     * @throws IllegalArgumentException 槽域、扣料品样、扣料顺序、总数或产物不符
     */
    public static void validateCounted(List<Slot> slots, int costCount) {
        if (costCount < 1 || costCount > 3 || slots.size() > costCount + 1) {
            throw new IllegalArgumentException("按量换物只允许扣一至三件材料。");
        }
        int last = -1;
        int remaining = costCount;
        String material = "";
        String product = "";
        for (var slot : slots) {
            if (slot.index() <= last || slot.index() >= 36 || slot.before() > 99 || slot.after() > 99
                    || slot.before() > 0 && slot.beforeSample().isBlank()
                    || slot.after() > 0 && slot.afterSample().isBlank()) {
                throw new IllegalArgumentException("按量换物必须按储物槽号升序记录完整品样。");
            }
            last = slot.index();
            boolean same = slot.beforeSample().equals(slot.afterSample());
            if (slot.before() > 0 && (!same || slot.before() > slot.after())) {
                int spent = slot.before() - (same ? slot.after() : 0);
                if (spent != Math.min(slot.before(), remaining)
                        || !material.isEmpty() && !material.equals(slot.beforeSample())) {
                    throw new IllegalArgumentException("按量换物必须依次扣足同品材料。");
                }
                material = slot.beforeSample();
                remaining -= spent;
            }
            if (slot.after() > 0 && (!same || slot.after() > slot.before())) {
                if (!product.isEmpty() || slot.after() != (same ? slot.before() : 0) + 1) {
                    throw new IllegalArgumentException("按量换物只能交付一件产物。");
                }
                product = slot.afterSample();
            }
        }
        if (remaining != 0 || product.isEmpty() || product.equals(material)) {
            throw new IllegalArgumentException("按量换物的材料总数或异品产出不符。");
        }
    }

    /** 原手、单品及原槽换物仍按原有协议校验。 */
    private static void validateSlots(String endpoint, List<Slot> slots, boolean exchange) {
        var first = slots.getFirst();
        boolean offhand = first.index() == 40;
        if (offhand && (!endpoint.startsWith("player:") || slots.size() != (exchange ? 2 : 1)
                || exchange && slots.getLast().index() >= 9)) {
            throw new IllegalArgumentException("副手只能单独扣一件或与主手各扣一件。");
        }
        var seen = new HashSet<Integer>();
        boolean debit = first.before() > first.after();
        boolean spent = false;
        for (var slot : slots) {
            boolean separate = !slot.beforeSample().isEmpty() || !slot.afterSample().isEmpty();
            if (!seen.add(slot.index()) || exchange != separate) {
                throw new IllegalArgumentException("原生保护请求存在重复槽位或混用单品与整批编码。");
            }
            if (offhand) {
                if (slot.before() > 99 || slot.before() - 1 != slot.after()
                        || exchange && (slot.beforeSample().isBlank()
                        || slot.after() > 0 && !slot.beforeSample().equals(slot.afterSample()))) {
                    throw new IllegalArgumentException("手持扣件必须在每个原槽按原品样恰好扣一件。");
                }
            } else if (slot.index() == 40) {
                throw new IllegalArgumentException("双手扣件必须先扣副手。");
            } else if (!exchange) {
                if (debit != (slot.before() > slot.after())) {
                    throw new IllegalArgumentException("原生单品请求存在相反方向的改动。");
                }
            } else if (spent && slots.size() == 2 && slot.before() > slot.after()) {
                // 首槽已经按单件换品验证。仅主手原位换一件时，末槽可以额外按原样扣一件。
                if (first.index() >= 9 || first.after() != 1 || first.beforeSample().isBlank()
                        || first.afterSample().isBlank() || slot.beforeSample().isBlank()
                        || first.afterSample().equals(slot.beforeSample())
                        || slot.before() > 99 || slot.after() != slot.before() - 1
                        || slot.after() > 0 && !slot.beforeSample().equals(slot.afterSample())) {
                    throw new IllegalArgumentException("原生双槽换物只允许主手换一件异品并在另一储物槽按原样扣一件。");
                }
            } else if (slot.before() > 0 && !slot.beforeSample().equals(slot.afterSample())) {
                if (spent || slot.before() != 1) {
                    throw new IllegalArgumentException("原生整批换物只能扣除一槽中的单件物品。");
                }
                spent = true;
            } else if (slot.before() >= slot.after()) {
                throw new IllegalArgumentException("原生整批产出槽必须增加同品物品。");
            }
        }
        if (exchange && spent && slots.size() == 1 && slots.getFirst().after() == 0) {
            throw new IllegalArgumentException("原生整批换物缺少产出。");
        }
    }

    /**
     * @param unit 按服务器根相对路径定位的玩家文件或区块
     * @param identity 完整实物身份及原生回执位置
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Target(String unit, String identity) {
        public Target {
            if (unit.isBlank() || identity.isBlank()) {
                throw new IllegalArgumentException("原生保护目标缺少单元或实物身份。");
            }
        }
    }

    /**
     * @param index 原版储物槽号 0 至 35，玩家扣件另允许副手 40
     * @param before 原件数，空槽为零
     * @param after 目标件数，空槽为零
     * @param beforeSample 原品样压缩编码，空槽或使用共用品样时为空串
     * @param afterSample 新品样压缩编码，空槽或使用共用品样时为空串
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.8.0
     * @version MC-1.13.0
     */
    public record Slot(int index, int before, int after, String beforeSample, String afterSample) {
        /** 单品请求的所有非空槽共用请求中的同一品样。 */
        public Slot(int index, int before, int after) {
            this(index, before, after, "", "");
        }

        public Slot {
            if (index < 0 || index >= 36 && index != 40 || before < 0 || after < 0
                    || before == after && beforeSample.equals(afterSample)) {
                throw new IllegalArgumentException("原生储物槽或数量变化无效。");
            }
            if ((!beforeSample.isEmpty() || !afterSample.isEmpty())
                    && ((before == 0) != beforeSample.isEmpty() || (after == 0) != afterSample.isEmpty())) {
                throw new IllegalArgumentException("原生储物槽的品样与数量不符。");
            }
        }
    }
}
