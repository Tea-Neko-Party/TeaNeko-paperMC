package org.zexnocs.teaneko.core.actuator.task;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

/**
 * 按业务键串行组合异步操作。一次操作实际结束后才启动同键的下一项，
 * 不同键独立推进。调用方负责选择执行域，队列自身不创建线程。
 *
 * @param <K> 串行化所依据的业务键
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class KeyedStageQueue<K> implements AutoCloseable {
    private final Map<K, CompletableFuture<Void>> tails = new HashMap<>();
    private final Map<CompletableFuture<Void>, CompletableFuture<?>> waiting = new HashMap<>();
    private boolean closed;

    /**
     * 依提交顺序进入队列。首项可能在调用线程启动，后续项可能在前项完成线程启动。
     * 操作应及时返回代表其实际完成的阶段，失败只反馈给该项的调用方。
     *
     * @param key 操作所属业务键
     * @param operation 启动一次异步操作
     * @param <T> 操作结果类型
     * @return 此项操作的只读完成阶段；队列关闭后提交的操作以取消结束
     */
    public <T> CompletionStage<T> submit(K key, Supplier<? extends CompletionStage<T>> operation) {
        Objects.requireNonNull(key, "队列键不能为空。");
        Objects.requireNonNull(operation, "队列操作不能为空。");
        var registered = new CompletableFuture<Void>();
        CompletableFuture<T> result;
        synchronized (this) {
            if (closed) {
                return CompletableFuture.failedStage(new CancellationException("串行队列已经关闭。"));
            }
            var previous = tails.get(key);
            var turn = previous == null ? registered : registered.thenCompose(ignored -> previous);
            result = turn.thenCompose(ignored -> {
                synchronized (this) {
                    if (waiting.remove(registered) == null) {
                        throw new CancellationException("排队操作已取消。");
                    }
                }
                return Objects.requireNonNull(operation.get(), "队列操作必须返回完成阶段。");
            });
            var tail = result.<Void>handle((value, failure) -> null);
            waiting.put(registered, result);
            tails.put(key, tail);
            tail.whenComplete((value, failure) -> {
                synchronized (this) {
                    tails.remove(key, tail);
                }
            });
        }
        // 发布队尾后才允许启动，业务回调可以安全地再次入队。
        registered.complete(null);
        return result.minimalCompletionStage();
    }

    /**
     * 停止接收并取消仍在等待的操作。已经启动的操作由其执行方收尾，
     * 调用方仍可观察到真实结果。
     */
    @Override
    public void close() {
        List<CompletableFuture<?>> cancelled;
        synchronized (this) {
            closed = true;
            cancelled = List.copyOf(waiting.values());
            waiting.clear();
            tails.clear();
        }
        for (var result : cancelled) {
            result.completeExceptionally(new CancellationException("串行队列已经关闭。"));
        }
    }
}
