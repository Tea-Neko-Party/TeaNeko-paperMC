package org.zexnocs.teaneko.mc.core.storage.bridge;

import org.jspecify.annotations.Nullable;

import java.nio.ByteBuffer;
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
 * @param carrier 原版承载方块标识，旧凭据未约定时传空字符串
 * @param fields 必须逐字匹配的区块持久字符串
 * @param absent 必须已移除的区块持久键
 * @param pair 垂直相邻两格共同保存时的附加约束，单格检查点为空
 * @param second 需要同代核验的另一组上下格，身份和标记并入同一份区块字段
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
public record FoliaChunkCheckpoint(UUID run, UUID token, UUID world, int x, int y, int z, String carrier,
                                   Map<String, String> fields, Set<String> absent, @Nullable Pair pair,
                                   @Nullable Second second) {
    /** 保留单格和一组上下格的原请求形状。 */
    public FoliaChunkCheckpoint(UUID run, UUID token, UUID world, int x, int y, int z, String carrier,
                                Map<String, String> fields, Set<String> absent, @Nullable Pair pair) {
        this(run, token, world, x, y, z, carrier, fields, absent, pair, null);
    }

    /** @throws IllegalArgumentException 位置跨块、相互重叠、缺少核验字段或持久键冲突 */
    public FoliaChunkCheckpoint {
        Objects.requireNonNull(run);
        Objects.requireNonNull(token);
        Objects.requireNonNull(world);
        Objects.requireNonNull(carrier);
        fields = Map.copyOf(fields);
        absent = Set.copyOf(absent);
        if (fields.isEmpty() || !Collections.disjoint(fields.keySet(), absent)
                || pair != null && (carrier.isBlank() || y == Integer.MAX_VALUE
                || fields.containsKey(pair.stateKey()) || absent.contains(pair.stateKey()))) {
            throw new IllegalArgumentException("区块检查点缺少核验字段或持久键要求互相冲突。");
        }
        if (second != null) {
            if (pair == null || x >> 4 != second.x() >> 4 || z >> 4 != second.z() >> 4
                    || x == second.x() && z == second.z() && Math.abs((long) y - second.y()) <= 1) {
                throw new IllegalArgumentException("联合检查点必须是同一区块内互不重叠的两组上下格。");
            }
            var key = second.pair().stateKey();
            if (pair.stateKey().equals(key) || fields.containsKey(key) || absent.contains(key)) {
                throw new IllegalArgumentException("联合检查点的状态键重复：" + key);
            }
        }
    }

    /**
     * 联合检查点的另一处下格和正上方，世界与首格共用。
     *
     * @param x 下格横坐标
     * @param y 下格高度
     * @param z 下格纵坐标
     * @param carrier 下格原版载体标识
     * @param pair 上格载体与下格状态
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    public record Second(int x, int y, int z, String carrier, Pair pair) {
        /** @throws IllegalArgumentException 下格载体缺失或没有有效的上格高度 */
        public Second {
            Objects.requireNonNull(pair);
            if (carrier.isBlank() || y == Integer.MAX_VALUE) {
                throw new IllegalArgumentException("联合检查点的下格载体或高度无效。");
            }
        }
    }

    /**
     * 同一区块内正上方的方块及下格实例的二进制状态，两格的身份仍使用字符串和缺席键核对。
     *
     * @param upperCarrier 上格方块标识，即使已移除也须明示预期载体
     * @param stateKey 下格实例的完整持久键
     * @param state 原始字节，按缓冲区剩余范围取不可变副本
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    public record Pair(String upperCarrier, String stateKey, ByteBuffer state) {
        /** @throws IllegalArgumentException 上格载体或下格状态键缺失 */
        public Pair {
            if (upperCarrier.isBlank() || stateKey.isBlank()) {
                throw new IllegalArgumentException("双格检查点缺少上格载体或下格状态键。");
            }
            state = ByteBuffer.allocate(state.remaining()).put(state.duplicate()).flip().asReadOnlyBuffer();
        }

        /** @return 独立的只读视图，读取位置不影响后续正式回读或原票相等性 */
        @Override
        public ByteBuffer state() {
            return state.asReadOnlyBuffer();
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
