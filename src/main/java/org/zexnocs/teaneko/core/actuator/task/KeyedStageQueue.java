package org.zexnocs.teaneko.core.actuator.task;

import org.zexnocs.teaneko.core.actuator.task.result.QueuedStage;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;

import java.util.*;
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
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class KeyedStageQueue<K> implements AutoCloseable {
    private final Map<K, QueuedStage<?>> tails = new HashMap<>();
    private final Set<QueuedStage<?>> waiting = new HashSet<>();
    private boolean closed;

    /**
     * 依提交顺序进入队列。首项可能在调用线程启动，后续项可能在前项完成线程启动。
     * 操作始终继承提交时的 TaskScope，不继承前项的回执分支。
     * 允许跨队列登记后续工作。直接返回队列阶段或在其上组合时，若形成循环等待，
     * 闭环操作以异常结束。外部异步结果可先通过 {@link ScopedStage#from} 接入。
     *
     * @param key 操作所属业务键
     * @param operation 启动一次异步操作
     * @param <T> 操作结果类型
     * @return 此项操作的只读完成阶段；队列关闭后提交的操作以取消结束
     */
    public <T> CompletionStage<T> submit(K key, Supplier<? extends CompletionStage<T>> operation) {
        Objects.requireNonNull(key, "队列键不能为空。");
        Objects.requireNonNull(operation, "队列操作不能为空。");
        QueuedStage<T> entry;
        synchronized (this) {
            if (closed) {
                return CompletableFuture.failedStage(new CancellationException("串行队列已经关闭。"));
            }
            entry = new QueuedStage<>(tails.get(key), self -> {
                synchronized (this) {
                    if (closed) {
                        throw new CancellationException("排队操作已取消。");
                    }
                    waiting.remove(self);
                }
                return operation.get();
            });
            waiting.add(entry);
            tails.put(key, entry);
            entry.view().whenComplete((value, failure) -> {
                synchronized (this) {
                    waiting.remove(entry);
                    tails.remove(key, entry);
                }
            });
        }
        entry.publish();
        return entry.view();
    }

    /**
     * 停止接收并取消仍在等待的操作。已经启动的操作由其执行方收尾，
     * 调用方仍可观察到真实结果。
     */
    @Override
    public void close() {
        List<QueuedStage<?>> cancelled;
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            cancelled = List.copyOf(waiting);
            waiting.clear();
            tails.clear();
        }
        for (var entry : cancelled) {
            entry.cancel();
        }
    }
}
