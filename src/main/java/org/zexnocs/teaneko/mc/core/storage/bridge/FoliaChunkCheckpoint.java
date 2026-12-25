package org.zexnocs.teaneko.mc.core.storage.bridge;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 在目标 Region 捕获整块快照，要求正式区块同时满足指定位置和区块持久数据的约束。
 *
 * @param run 服务器轮次
 * @param token 本次独占票
 * @param world 世界身份
 * @param x 方块横坐标
 * @param y 方块高度
 * @param z 方块纵坐标
 * @param carrier 原版承载方块标识，拆除时传空字符串
 * @param fields 必须逐字匹配的区块持久字符串
 * @param absent 必须已移除的区块持久键
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public record FoliaChunkCheckpoint(UUID run, UUID token, UUID world, int x, int y, int z, String carrier,
                                   Map<String, String> fields, Set<String> absent) {
    /** @throws IllegalArgumentException 缺少核验字段或键的约束互相冲突 */
    public FoliaChunkCheckpoint {
        Objects.requireNonNull(run);
        Objects.requireNonNull(token);
        Objects.requireNonNull(world);
        Objects.requireNonNull(carrier);
        fields = Map.copyOf(fields);
        absent = Set.copyOf(absent);
        if (fields.isEmpty() || !Collections.disjoint(fields.keySet(), absent)) {
            throw new IllegalArgumentException("区块检查点缺少核验字段或持久键要求互相冲突。");
        }
    }

    /**
     * 已从正式区域文件读回并核验的区块代次。
     *
     * @param run 服务器轮次
     * @param token 原请求独占票
     * @param unit 区块的物理存档单元
     * @param generation 区块保存代次
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Published(UUID run, UUID token, String unit, long generation) {
        /** @throws IllegalArgumentException 存档单元或代次无效 */
        public Published {
            Objects.requireNonNull(run);
            Objects.requireNonNull(token);
            if (unit.isBlank() || generation <= 0) {
                throw new IllegalArgumentException("区块检查点的正式单元或代次无效。");
            }
        }
    }
}
