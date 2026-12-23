package org.zexnocs.teaneko.core.actuator.task.result;

import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * 管理同一次操作交付的取消句柄。结束时只撤回仍未完成的工作，迟到的句柄立即撤回。
 * 可绑定一个最终结果，让动态加入的必需阶段参与队列等待检查。独立任务只登记，不绑定共同结果。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class StageScope implements AutoCloseable {
    private final Set<CompletableFuture<?>> pending = Collections.newSetFromMap(new IdentityHashMap<>());
    private final CompletableFuture<Void> stopped = new CompletableFuture<>();
    private @Nullable StageFuture<?> outcome;
    private boolean bound;
    private boolean closed;

    /**
     * 接管本次操作独占的句柄。借用共享结果时应传入只读观察阶段。
     *
     * @param operation 需要在关闭时撤销的阶段
     * @param <T> 操作结果类型
     * @return 实际登记的句柄，关闭后登记会立即请求取消
     * @throws IllegalStateException 本次登记使已绑定的结果形成循环等待
     */
    public <T> CompletableFuture<T> track(CompletionStage<T> operation) {
        var handle = operation.toCompletableFuture();
        if (handle.isDone()) {
            return handle;
        }
        boolean withdrawn;
        StageFuture<?> owner = null;
        try {
            synchronized (this) {
                withdrawn = closed;
                if (!withdrawn && !pending.add(handle)) {
                    return handle;
                }
                if (!withdrawn && outcome != null) {
                    owner = outcome;
                    refreshWaits(owner);
                }
            }
        } catch (IllegalStateException cycle) {
            if (owner != null) {
                owner.completeExceptionally(cycle);
            }
            throw cycle;
        }
        if (withdrawn) {
            withdraw(handle);
        } else {
            StageFuture.observeUntil(handle, stopped, (ignored, failure) -> {
                synchronized (this) {
                    if (pending.remove(handle) && outcome != null) {
                        refreshWaits(outcome);
                    }
                }
            });
        }
        return handle;
    }

    /**
     * 最终结果和已登记的工作共用生命周期。调用方可对返回值使用 cancel 或 orTimeout，
     * 不会修改原阶段的超时设置。阶段已交付的外部副作用不受撤销影响。
     *
     * @param terminal 本次操作的最终阶段，调用方转交取消权
     * @param <T> 最终结果类型
     * @return 同步原阶段终态并在结束时回收其余工作的句柄
     * @throws IllegalStateException 已经绑定过最终结果
     */
    public <T> CompletableFuture<T> bind(CompletionStage<T> terminal) {
        var link = new StageDependency(null, false);
        var result = new StageFuture<T>(link);
        boolean alreadyClosed;
        synchronized (this) {
            if (bound) {
                throw new IllegalStateException("同一次操作只能绑定一个最终结果。");
            }
            bound = true;
            alreadyClosed = closed;
            if (!alreadyClosed) {
                outcome = result;
                refreshWaits(result);
            }
        }
        result.whenComplete((ignored, failure) -> {
            link.release();
            close();
        });
        try {
            StageFuture.observeUntil(track(terminal), stopped, (value, failure) -> {
                // 先清理本轮剩余工作，再允许收到终态的调用方立即复用标识。
                release(false);
                if (failure == null) {
                    result.complete(value);
                } else {
                    result.completeExceptionally(failure);
                }
            });
        } catch (RuntimeException | Error failure) {
            result.completeExceptionally(failure);
            throw failure;
        }
        if (alreadyClosed && !result.isDone()) {
            result.cancel(false);
        }
        return result;
    }

    /** 持有登记锁时只处理轻量等待节点，不在锁内调用第三方阶段的转换、取消或回调。 */
    private void refreshWaits(StageFuture<?> owner) {
        var dependency = StageFuture.dependencyOf(owner);
        if (dependency == null) {
            return;
        }
        StageDependency combined = null;
        for (var handle : pending) {
            combined = StageDependency.combine(combined, StageFuture.dependencyOf(handle), false);
        }
        dependency.follow(combined);
    }

    /** @return 是否已经停止接收工作，正在交付的句柄仍由 {@link #track} 复核 */
    public synchronized boolean isClosed() {
        return closed;
    }

    /** 取消可能同步触发外部回调，先摘除全部句柄再在锁外逐个释放。 */
    @Override
    public void close() {
        release(true);
    }

    /** 主动关闭还要独立结束对外结果，避免第三方拒绝取消时留下永久等待。 */
    private void release(boolean cancelOutcome) {
        List<CompletableFuture<?>> remaining;
        StageFuture<?> owner;
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            remaining = List.copyOf(pending);
            pending.clear();
            owner = outcome;
            outcome = null;
        }
        stopped.complete(null);
        if (cancelOutcome && owner != null && !owner.isDone()) {
            owner.cancel(false);
        }
        for (var handle : remaining) {
            withdraw(handle);
        }
    }

    /** 外部 Future 可以自行实现取消，单个句柄的异常不能阻止其他资源释放。 */
    private static void withdraw(CompletableFuture<?> handle) {
        try {
            if (!handle.isDone()) {
                handle.cancel(false);
            }
        } catch (RuntimeException failure) {
            System.getLogger(StageScope.class.getName()).log(System.Logger.Level.WARNING,
                    "撤回外部异步阶段失败，继续释放其他任务。", failure);
        }
    }
}
