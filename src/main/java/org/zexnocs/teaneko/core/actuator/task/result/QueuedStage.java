package org.zexnocs.teaneko.core.actuator.task.result;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.context.TaskContext;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

/**
 * 串行操作的登记对象。队列通过内部完成阶段连接前后项，调用方只能观察结果。
 * 连续完成时由同一条阶段链推进，避免每个队列位置在回调里手动完成下一项。
 *
 * @param <T> 业务操作的结果类型
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class QueuedStage<T> {
    private final CompletableFuture<QueuedStage<T>> registration = new CompletableFuture<>();
    private final StageDependency dependency;
    private final CompletableFuture<T> result;
    private final CompletionStage<T> view;

    /**
     * 登记后仍需调用 {@link #publish()} 才能启动。前项失败不会阻断后续操作。
     *
     * @param previous 同键上一项，首项为空
     * @param operation 轮到本项时由队列核对关闭状态并启动实际操作
     */
    public QueuedStage(@Nullable QueuedStage<?> previous,
                       Function<QueuedStage<T>, ? extends CompletionStage<T>> operation) {
        dependency = new StageDependency(previous == null ? null : previous.dependency, previous != null);
        var turn = previous == null ? registration
                : registration.thenCompose(self -> previous.result.handle((value, failure) -> self));
        result = turn.thenCompose(ScopedStage.compose(TaskContext.capture(), dependency, self -> {
            if (!dependency.start()) {
                throw new CancellationException("排队操作已取消。");
            }
            return operation.apply(self);
        }));
        result.whenComplete((value, failure) -> dependency.release());
        view = new ScopedStage<>(result.minimalCompletionStage(), dependency);
    }

    /** @return 独立取消观察不会影响队列顺序的结果视图 */
    public CompletionStage<T> view() {
        return view;
    }

    /** 队列位置已登记完毕，在队列锁外允许业务操作启动。 */
    public void publish() {
        registration.complete(this);
    }

    /** 队列关闭时只对确认尚未启动的项调用，在锁外通知等待方。 */
    public void cancel() {
        result.completeExceptionally(new CancellationException("串行队列已经关闭。"));
    }
}
