package org.zexnocs.teaneko.mc.core.storage.bridge;

import java.util.Objects;
import java.util.UUID;

/**
 * 原生文件中最近的交付检查点。普通保存继承检查点，不把后来移动过的库存当成原交付的证明。
 *
 * @param archive 存档世代
 * @param run 本票所在的服务端轮次
 * @param opId 请求号
 * @param token 本票独占标识
 * @param sequence 本单元的尝试序号
 * @param previous 之前的成交水位
 * @param unit 玩家文件或实际区块
 * @param endpoint 玩家或实物标识
 * @param identity 实物定位、封签及回执格式
 * @param beforeReceipt 原回执，无值为空串
 * @param afterReceipt 新回执
 * @param applied 已发布后像时为真
 * @param generation 本次受保护快照的代次
 * @param before 完整受影响槽位原文
 * @param after 完整目标槽位原文
 * @param exact 本次复读时实物、槽位和回执仍逐项一致
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public record FoliaStorageFact(UUID archive, UUID run, UUID opId, UUID token, long sequence, long previous,
                               String unit, String endpoint, String identity, String beforeReceipt, String afterReceipt,
                               boolean applied, long generation, String before, String after, boolean exact) {
    /** @throws IllegalArgumentException 标记缺失不可变身份、槽位或完整递增序号 */
    public FoliaStorageFact {
        Objects.requireNonNull(archive);
        Objects.requireNonNull(run);
        Objects.requireNonNull(opId);
        Objects.requireNonNull(token);
        if (previous < 0 || sequence <= previous || generation <= 0 || unit.isBlank() || endpoint.isBlank()
                || identity.isBlank() || afterReceipt.isBlank() || beforeReceipt.equals(afterReceipt)
                || before.isBlank() || after.isBlank() || before.equals(after)) {
            throw new IllegalArgumentException("原生持久标记的序号、回执或槽位原文无效。");
        }
    }

    /** @return 此档中最后一次已发布后像的序号，前像不能推进水位 */
    public long watermark() {
        return applied ? sequence : previous;
    }
}
