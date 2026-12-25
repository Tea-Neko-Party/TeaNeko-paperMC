package org.zexnocs.teaneko.mc.core.block;

import org.bukkit.block.Block;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.actuator.task.KeyedStageQueue;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaChunkCheckpoint;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 按物理区块串行化整块保存。方块登记、移除与原版容器交付共用这一队列，
 * 各扩展只声明现场需要核对的身份与字段，不能自行拼接区块存储键。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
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
     * @return 正式文件已经核验并释放时为真，接管前区块已卸载时为假
     */
    public CompletionStage<Boolean> checkpoint(FoliaBlockPosition position, @Nullable FoliaBlockInstance expected,
                                              FoliaBlockField<String> field, String value) {
        return serialize(position, () -> visit(position, true, block -> {
            var chunk = block.getChunk();
            var runtime = blocks.current();
            if (!Objects.equals(expected, runtime.find(block).orElse(null))
                    || expected != null && block.getType() != expected.carrier()
                    || field.read(chunk, position).filter(value::equals).isEmpty()) {
                throw new IllegalStateException("保存前方块身份、载体或扩展标记已变化：" + position);
            }
            var identity = runtime.identities.keyAt(chunk, position).toString();
            var marker = field.keyAt(chunk, position).toString();
            var fields = expected == null ? Map.of(marker, value)
                    : Map.of(marker, value, identity, runtime.identities.read(chunk, position).orElseThrow());
            var bridge = storage.bridge();
            var request = new FoliaChunkCheckpoint(bridge.run(), UUID.randomUUID(), position.worldId(),
                    position.x(), position.y(), position.z(), expected == null ? "" : expected.carrier().getKey().toString(),
                    fields, expected == null ? Set.of(identity) : Set.of());
            return bridge.checkpoint(request).handle((proof, failure) -> visit(position, false, ignored -> {
                try {
                    bridge.releaseCheckpoint(request);
                } catch (RuntimeException | Error release) {
                    if (failure != null && failure != release) {
                        release.addSuppressed(failure);
                    }
                    throw release;
                }
                if (failure != null) {
                    return CompletableFuture.<Boolean>failedStage(failure);
                }
                if (proof == null || !request.run().equals(proof.run()) || !request.token().equals(proof.token())) {
                    throw new IllegalStateException("区块正式保存回执与本轮请求不符：" + position);
                }
                return CompletableFuture.completedFuture(true);
            })).thenCompose(Function.identity());
        }));
    }

    /**
     * 现场操作获得执行权后，即使调度阶段被取消，也要等实际操作交回结果才能移交队列。
     *
     * @param position 所属区块的位置
     * @param acquiring 只有接管之前的取消才允许交回下次加载
     * @param action 在 Region 内借用方块，返回不再持有该对象的阶段
     * @return 实际操作的完成结果
     */
    private CompletionStage<Boolean> visit(FoliaBlockPosition position, boolean acquiring,
                                          Function<Block, CompletionStage<Boolean>> action) {
        var claimed = new AtomicBoolean();
        var result = new CompletableFuture<CompletionStage<Boolean>>();
        execution.runAtBlock(position, block -> {
            if (!claimed.compareAndSet(false, true)) {
                return;
            }
            try {
                result.complete(action.apply(block));
            } catch (RuntimeException | Error failure) {
                result.completeExceptionally(failure);
            }
        }).whenComplete((ignored, failure) -> {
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
