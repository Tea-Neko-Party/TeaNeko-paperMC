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
 * @param sample 单件的原版压缩物品编码
 * @param slots 同一品种、同一方向的槽位变化
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public record FoliaStorageRequest(UUID archive, UUID run, UUID opId, UUID token, long sequence, long previous,
                                  Target target, String endpoint, String beforeReceipt, String afterReceipt,
                                  String sample, List<Slot> slots) {
    /** @throws IllegalArgumentException 序号、回执、槽位或样品无效 */
    public FoliaStorageRequest {
        Objects.requireNonNull(archive);
        Objects.requireNonNull(run);
        Objects.requireNonNull(opId);
        Objects.requireNonNull(token);
        Objects.requireNonNull(target);
        slots = List.copyOf(slots);
        if (previous < 0 || sequence <= previous || sequence > Long.MAX_VALUE / 2 || endpoint.isBlank()
                || sample.isBlank() || slots.isEmpty() || slots.size() > 36
                || afterReceipt.isBlank() || beforeReceipt.equals(afterReceipt)) {
            throw new IllegalArgumentException("原生保护请求的身份、票号或物品信息无效。");
        }
        var seen = new HashSet<Integer>();
        boolean debit = slots.getFirst().before() > slots.getFirst().after();
        for (var slot : slots) {
            if (!seen.add(slot.index()) || debit != (slot.before() > slot.after())) {
                throw new IllegalArgumentException("原生保护请求存在重复槽位或相反方向的改动。");
            }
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
     * @param index 原版储物槽号
     * @param before 原件数，空槽为零
     * @param after 目标件数，空槽为零
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Slot(int index, int before, int after) {
        public Slot {
            if (index < 0 || index >= 36 || before < 0 || after < 0 || before == after) {
                throw new IllegalArgumentException("原生储物槽或数量变化无效。");
            }
        }
    }
}
