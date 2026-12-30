package org.zexnocs.teaneko.mc.core.block;

import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.actuator.task.KeyedStageQueue;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaRefillGuard;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaChunkCheckpoint;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 按物理区块串行化整块保存。方块登记、移除与原版容器交付共用这一队列，
 * 各扩展只声明现场需要核对的身份与字段，不能自行拼接区块存储键。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
@Service
public final class FoliaBlockPersistence implements AutoCloseable {
    private final KeyedStageQueue<FoliaBlockRuntime.ChunkKey> chunks = new KeyedStageQueue<>();
    private final FoliaBlockService blocks;
    private final FoliaExecutionService execution;
    private final FoliaStorageService storage;

    /**
     * @param blocks 本轮方块身份来源
     * @param execution 调度现场取证与原票释放
     * @param storage 负责正式保存与回读的原生存储
     */
    public FoliaBlockPersistence(FoliaBlockService blocks, FoliaExecutionService execution, FoliaStorageService storage) {
        this.blocks = blocks;
        this.execution = execution;
        this.storage = storage;
    }

    /**
     * 在补扫之前声明拆除凭据。引导必须直接读同一区块的原始字段，不能依赖异步恢复进度。
     *
     * @param field 拆除凭据与放置身份复用的字符串字段
     * @param prefix 拆除凭据独有的非空前缀
     * @throws IllegalStateException 引导和插件没有共用同一版交互桥
     */
    public void protectRemovals(FoliaBlockField<String> field, String prefix) {
        if (FoliaRefillGuard.class.getClassLoader() != FoliaPlacementUse.class.getClassLoader()) {
            throw new IllegalStateException("拆除保护与原生交互引导的版本不匹配。");
        }
        if (prefix.isBlank()) {
            throw new IllegalArgumentException("拆除标记前缀不能为空。");
        }
        new FoliaRefillGuard(field.field(), prefix).register();
    }

    /**
     * 在原号清标后让邻接流体按原版节奏重新判断能否流入。新占用或另一笔拆除不能继承本次更新。
     *
     * @param block 所属区域刚清除拆除标记的原格
     */
    public void resumeFluids(Block block) {
        if (block.getType() != Material.AIR || blocks.current().refillPending(block)) {
            return;
        }
        storage.bridge().resumeFluids(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
    }

    /**
     * 同一区块先排队再进入业务串行队列，不能持有玩家队列反向等候区块。
     *
     * @param position 本次变更所在区块内的位置
     * @param work 直到原生写入和释放均完成的操作
     * @param <T> 业务结果
     * @return 本次操作的完成阶段
     */
    public <T> CompletionStage<T> serialize(FoliaBlockPosition position, Supplier<? extends CompletionStage<T>> work) {
        var key = new FoliaBlockRuntime.ChunkKey(position.worldId(), position.chunkX(), position.chunkZ());
        return chunks.submit(key, work);
    }

    /**
     * 在事件完成后的所属 Region 复查现场，整块写入并回读，最后回原 Region 释放原票。
     * 尚未取得现场就已卸载时保留业务标记，等待下次加载。接管之后的任何异常均向上传播。
     *
     * @param position 目标位置
     * @param expected 预期实物，移除后要求该处没有平台身份
     * @param field 同一位置的扩展持久字段
     * @param value 必须逐字一致的业务标记
     * @param broken 当前破坏事件的原格，仅用于同步轮到队首时登记一刻延时取证
     * @param removedCarrier 移除后必须在现场和正式文件同时核对的方块，旧凭据未约定时为空
     * @return 正式文件已经核验并释放时为真，接管前区块已卸载时为假
     */
    public CompletionStage<Boolean> checkpoint(FoliaBlockPosition position, @Nullable FoliaBlockInstance expected,
                                              FoliaBlockField<String> field, String value, @Nullable Block broken,
                                              @Nullable Material removedCarrier) {
        var carrier = expected == null ? removedCarrier : expected.carrier();
        // 每笔独立的原生键不会随任务上下文传播。队首晚到或嵌套另一笔时，不能借用别人的事件现场。
        var origin = ScopedValue.<Block>newInstance();
        Supplier<CompletionStage<Boolean>> work = () -> visit(position, true,
                origin.isBound() ? origin.get() : null, block -> {
            var chunk = block.getChunk();
            var runtime = blocks.current();
            if (!Objects.equals(expected, runtime.find(block).orElse(null))
                    || carrier != null && block.getType() != carrier
                    || field.read(chunk, position).filter(value::equals).isEmpty()) {
                throw new IllegalStateException("保存前方块身份、载体或扩展标记已变化：" + position);
            }
            var identity = runtime.identities.keyAt(chunk, position).toString();
            var marker = field.keyAt(chunk, position).toString();
            var fields = expected == null ? Map.of(marker, value)
                    : Map.of(marker, value, identity, runtime.identities.read(chunk, position).orElseThrow());
            return publish(position, carrier, fields, expected == null ? Set.of(identity) : Set.of(), null, null);
        });
        return broken == null ? serialize(position, work)
                : ScopedValue.where(origin, broken).call(() -> serialize(position, work));
    }

    /**
     * 在所属 Region 核对上下两格后，以同一张票保存并回读同一代区块。排队期间不借用调用方的数组。
     *
     * @param position 下格位置
     * @param lower 下格的预期实例
     * @param upper 上格的预期实例，为空时必须没有平台身份
     * @param upperCarrier 上格必须保留的原版载体，移除后也须明示
     * @param state 已绑定下格实例的状态字段
     * @param bytes 下格原始状态
     * @param field 下格的操作标记字段
     * @param value 必须逐字匹配的标记，为空时要求该键已移除
     * @return 正式文件核验并归票后为真，接管前卸载为假，现场不符或存盘失败时异常完成
     * @throws IllegalArgumentException 上格预期实例和载体不符
     */
    public CompletionStage<Boolean> checkpointPair(FoliaBlockPosition position, FoliaBlockInstance lower,
                                                  @Nullable FoliaBlockInstance upper, Material upperCarrier,
                                                  FoliaBlockField<byte[]> state, byte[] bytes,
                                                  FoliaBlockField<String> field, @Nullable String value) {
        return checkpointColumns(new Column(position, lower, upper, upperCarrier, state, bytes, field, value), null);
    }

    /**
     * 一处上下格的不可变检查条件。入队前冻结下格原文，不与业务调用方共享可变数组。
     *
     * @param position 下格位置
     * @param lower 下格实例
     * @param upper 上格实例，为空时要求无平台身份
     * @param upperCarrier 上格预期载体
     * @param state 绑定下格实例的状态字段
     * @param bytes 下格状态原文
     * @param marker 下格操作标记字段
     * @param value 标记原文，为空时要求该键已移除
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    public record Column(FoliaBlockPosition position, FoliaBlockInstance lower, @Nullable FoliaBlockInstance upper,
                         Material upperCarrier, FoliaBlockField<byte[]> state, byte[] bytes,
                         FoliaBlockField<String> marker, @Nullable String value) {
        /** @throws IllegalArgumentException 上格实例和载体不符或状态与标记同键 */
        public Column {
            if (upper != null && upper.carrier() != upperCarrier) {
                throw new IllegalArgumentException("双格检查点的上格实例和载体不符。");
            }
            if (state.field().equals(marker.field())) {
                throw new IllegalArgumentException("双格检查点的状态和标记不能使用同一持久键。");
            }
            bytes = bytes.clone();
        }

        /** @return 下格原文的独立副本 */
        @Override
        public byte[] bytes() {
            return bytes.clone();
        }

        /** 从已持有的同一区块取上下两格，现场完全匹配后才将身份与标记并入本票。 */
        private FoliaChunkCheckpoint.Pair capture(Chunk chunk, FoliaBlockRuntime runtime,
                                                   Map<String, String> fields, Set<String> absent) {
            if (runtime.identities.field().equals(marker.field()) || runtime.identities.field().equals(state.field())) {
                throw new IllegalArgumentException("双格检查点的扩展字段不能复用方块身份键。");
            }
            var above = new FoliaBlockPosition(position.worldId(), position.x(), position.y() + 1, position.z());
            var lowerKey = runtime.identities.keyAt(chunk, position).toString();
            var upperKey = runtime.identities.keyAt(chunk, above).toString();
            var block = chunk.getBlock(position.x() & 15, position.y(), position.z() & 15);
            var top = chunk.getBlock(above.x() & 15, above.y(), above.z() & 15);
            if (block.getType() != lower.carrier() || !lower.equals(runtime.find(block).orElse(null))
                    || top.getType() != upperCarrier || !Objects.equals(upper, runtime.find(top).orElse(null))
                    || !Arrays.equals(bytes, state.read(chunk, position).orElse(null))
                    || !Objects.equals(value, marker.read(chunk, position).orElse(null))) {
                throw new IllegalStateException("保存前上下格身份、载体、实例状态或操作标记已变化：" + position);
            }
            fields.put(lowerKey, runtime.identities.read(chunk, position).orElseThrow());
            if (upper == null) {
                absent.add(upperKey);
            } else {
                fields.put(upperKey, runtime.identities.read(chunk, above).orElseThrow());
            }
            var markerKey = marker.keyAt(chunk, position).toString();
            if (value == null) {
                absent.add(markerKey);
            } else {
                fields.put(markerKey, value);
            }
            return new FoliaChunkCheckpoint.Pair(upperCarrier.getKey().toString(),
                    state.keyAt(chunk, position).toString(), ByteBuffer.wrap(bytes));
        }
    }

    /**
     * 仅在同一区块的一次 Region 回调中取两处现场，以同一张原生票验证同一代区块。
     *
     * @param first 第一组上下格
     * @param second 另一组上下格
     * @return 正式回读并归票后为真，接管前卸载为假，现场变化或存盘失败时异常完成
     * @throws IllegalArgumentException 位置跨世界、跨区块或两组上下格重叠
     */
    public CompletionStage<Boolean> checkpointPair(Column first, Column second) {
        var a = first.position();
        var b = second.position();
        if (!a.worldId().equals(b.worldId()) || a.chunkX() != b.chunkX() || a.chunkZ() != b.chunkZ()
                || a.x() == b.x() && a.z() == b.z() && Math.abs((long) a.y() - b.y()) <= 1) {
            throw new IllegalArgumentException("联合检查点必须是同一区块内互不重叠的两组上下格。");
        }
        return checkpointColumns(first, second);
    }

    /** 单组和联合检查点共用一次区块排队、现场取证和归票。 */
    private CompletionStage<Boolean> checkpointColumns(Column first, @Nullable Column second) {
        var position = first.position();
        return serialize(position, () -> visit(position, true, null, block -> {
            var chunk = block.getChunk();
            var runtime = blocks.current();
            var fields = new HashMap<String, String>();
            var absent = new HashSet<String>();
            var pair = first.capture(chunk, runtime, fields, absent);
            FoliaChunkCheckpoint.Second other = null;
            if (second != null) {
                var site = second.position();
                other = new FoliaChunkCheckpoint.Second(site.x(), site.y(), site.z(),
                        second.lower().carrier().getKey().toString(), second.capture(chunk, runtime, fields, absent));
            }
            return publish(position, first.lower().carrier(), fields, absent, pair, other);
        }));
    }

    /** 原生接管后，即使正式发布失败也要回原 Region 归还本票，两次失败均保留。 */
    private CompletionStage<Boolean> publish(FoliaBlockPosition position, @Nullable Material carrier,
                                             Map<String, String> fields, Set<String> absent,
                                             FoliaChunkCheckpoint.@Nullable Pair pair,
                                             FoliaChunkCheckpoint.@Nullable Second second) {
        var bridge = storage.bridge();
        var request = new FoliaChunkCheckpoint(bridge.run(), UUID.randomUUID(), position.worldId(),
                position.x(), position.y(), position.z(), carrier == null ? "" : carrier.getKey().toString(),
                fields, absent, pair, second);
        return bridge.checkpoint(request).handle((proof, failure) -> visit(position, false, null, ignored -> {
            bridge.releaseCheckpoint(request);
            return CompletableFuture.completedFuture(true);
        }).handle((released, releaseFailure) -> {
            if (releaseFailure != null) {
                if (failure != null && failure != releaseFailure) {
                    var both = new IllegalStateException("区块保存和归票均未确认：" + position, releaseFailure);
                    both.addSuppressed(failure);
                    throw both;
                }
                throw new CompletionException(releaseFailure);
            }
            if (failure != null) {
                throw new CompletionException(failure);
            }
            if (proof == null || !request.run().equals(proof.run()) || !request.token().equals(proof.token())) {
                throw new IllegalStateException("区块正式保存回执与本轮请求不符：" + position);
            }
            return true;
        })).thenCompose(Function.identity());
    }

    /**
     * 现场操作获得执行权后，即使调度阶段被取消，也要等实际操作交回结果才能移交队列。
     *
     * @param position 所属区块的位置
     * @param acquiring 只有接管之前的取消才允许交回下次加载
     * @param borrowed 仅同步到达队首时可用的原格，不进入调度回调
     * @param action 在 Region 内借用方块，返回不再持有该对象的阶段
     * @return 实际操作的完成结果
     */
    private CompletionStage<Boolean> visit(FoliaBlockPosition position, boolean acquiring, @Nullable Block borrowed,
                                          Function<Block, CompletionStage<Boolean>> action) {
        var claimed = new AtomicBoolean();
        var result = new CompletableFuture<CompletionStage<Boolean>>();
        Consumer<Block> callback = block -> {
            if (!claimed.compareAndSet(false, true)) {
                return;
            }
            try {
                result.complete(action.apply(block));
            } catch (RuntimeException | Error failure) {
                result.completeExceptionally(failure);
            }
        };
        CompletionStage<Void> dispatch;
        try {
            if (borrowed == null) {
                dispatch = execution.runAtBlock(position, callback);
            } else {
                if (!position.equals(FoliaBlockPosition.capture(borrowed))) {
                    throw new IllegalArgumentException("破坏事件与区块取证位置不符：" + position);
                }
                dispatch = execution.runAtBlockLater(borrowed, 1L, callback);
            }
        } catch (RuntimeException | Error failure) {
            // 同步投递失败不属于取证前的卸载。若回调已认领，仍须等待其真实结果。
            if (claimed.compareAndSet(false, true)) {
                result.completeExceptionally(failure);
            }
            return result.thenCompose(Function.identity());
        }
        dispatch.whenComplete((ignored, failure) -> {
            if (!claimed.compareAndSet(false, true)) {
                return;
            }
            if (acquiring && (failure instanceof CancellationException
                    || failure instanceof CompletionException && failure.getCause() instanceof CancellationException)) {
                result.complete(CompletableFuture.completedFuture(false));
            } else {
                result.completeExceptionally(failure != null ? failure
                        : new IllegalStateException("区块保存未执行所属区域回调：" + position));
            }
        });
        return result.thenCompose(Function.identity());
    }

    /** 取消尚未取得区块的操作，已开始的操作由所属写者跟踪到释放。 */
    @Override
    public void close() {
        chunks.close();
    }
}
