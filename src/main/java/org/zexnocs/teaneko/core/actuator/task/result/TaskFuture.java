package org.zexnocs.teaneko.core.actuator.task.result;

import org.zexnocs.teaneko.core.actuator.task.exception.TaskNoRetryRuntimeException;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskRetryRuntimeException;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 每个回调优先使用登记时显式绑定的上下文，否则沿用上一步的上下文。
 * 末端通过 {@code finish()} 将未处理的异常交给调用方或日志服务。
 *
 * @param <T> 当前阶段的结果类型
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.2
 * @version MC-1.0.0
 */
public class TaskFuture<T> {
    private final SharedState state;
    private final ScopedStage<T> stage;
    private final CompletableFuture<T> future;

    /// 同一阶段只注册一次末端异常处理。
    private final AtomicBoolean finished = new AtomicBoolean(false);

    /**
     * @param logger 记录未处理异常的日志服务
     * @param taskName 订阅名称
     * @param future 订阅的初始完成阶段
     */
    public TaskFuture(ILogger logger, String taskName, CompletableFuture<T> future) {
        this(ScopedStage.from(future), new SharedState(logger, taskName));
    }

    private TaskFuture(ScopedStage<T> stage, SharedState state) {
        this.future = stage.ownedFuture();
        this.state = state;
        this.stage = stage;
    }

    /**
     * 各阶段共享的日志服务与订阅名称。
     *
     * @param logger 记录未处理异常的日志服务
     * @param taskName 订阅名称
     * @author zExNocs
     * @date 2026/12/20
     * @since 4.0.2
     * @version MC-1.0.0
     */
    private record SharedState(ILogger logger, String taskName) {}

    /** @return 可取消的任务结果。默认只记录未处理的失败，正常撤销仍会通知显式登记的处理器 */
    public CompletableFuture<T> finish() {
        return finish(failure -> {
            if (!(failure instanceof CancellationException)) {
                state.logger.errorWithReport(TaskFuture.class.getSimpleName(),
                        "执行任务：%s 时发生未处理的异常。".formatted(state.taskName), failure);
            }
        });
    }

    /**
     * 登记未处理的异常并将任务交给需要继续组合的调用方。后续操作保留分支上下文和队列等待关系。
     *
     * @return 支持跨线程组合的完成阶段
     * @since MC-1.0.0
     */
    public CompletionStage<T> finishStage() {
        finish();
        return stage;
    }

    /**
     * 只登记一次末端异常处理。调用方仍可通过原始阶段取消本次订阅。
     *
     * @param exceptionHandler 处理解包后的异常
     * @return 原始完成阶段
     */
    public CompletableFuture<T> finish(Consumer<Throwable> exceptionHandler) {
        if (finished.compareAndSet(false, true)) {
            future.whenComplete(stage.origin.continuation().biConsumer((ignored, failure) -> {
                if (failure != null) {
                    exceptionHandler.accept(unwrapException(failure));
                }
            }));
        }
        return future;
    }

    /**
     * 将本任务作为一组动态工作的最终结果，保留登记时的上下文和原有异常处理策略。
     * 只对独占任务使用，取消或超时会同时撤销登记的工作。
     *
     * @param scope 本次工作持有的取消句柄
     * @return 负责结束整组操作的任务
     */
    public TaskFuture<T> bind(StageScope scope) {
        return stage.origin.continuation().carrier().call(() ->
                new TaskFuture<>(ScopedStage.from(scope.bind(future)), state));
    }

    /** @return 本阶段是否已经成功、失败或取消 */
    public boolean isDone() {
        return future.isDone();
    }

    /**
     * 提交 Task 的执行结果。
     * @param result Task 的执行结果
     * @return 是否成功提交结果，若 Task 已经完成或以异常结束，则返回 false
     */
    public boolean complete(T result) {
        return stage.origin.carrier().call(() -> future.complete(result));
    }

    /**
     * 以异常结束 Future 的执行。
     * @param ex 结束 Task 的异常
     * @return 是否成功以异常结束 Task 的执行，若 Task 已经完成或以异常结束，则返回 false
     */
    public boolean completeExceptionally(Throwable ex) {
        return stage.origin.carrier().call(() -> future.completeExceptionally(ex));
    }

    /**
     * @param fn 成功结果的转换函数
     * @param <U> 转换后的结果类型
     * @return 使用本次登记的上下文转换成功结果的阶段
     */
    public <U> TaskFuture<U> thenApply(Function<? super T, ? extends U> fn) {
        return new TaskFuture<>(stage.thenApply(fn), state);
    }

    /**
     * @param fn 返回下一阶段的回调
     * @param <U> 下一阶段的结果类型
     * @return 等待外部阶段完成并保留当前分支的阶段
     */
    public <U> TaskFuture<U> thenCompose(Function<? super T, ? extends CompletionStage<U>> fn) {
        return new TaskFuture<>(stage.thenCompose(fn), state);
    }

    /**
     * 将独占的原任务和后续工作交给同一作用域。适用于在原任务返回前就可能登记实际句柄的适配器。
     * 共享输入应使用 {@link #thenCompose(Function)}。
     *
     * @param scope 本次操作的作用域，尚未绑定最终结果
     * @param fn 成功后返回后续工作的回调
     * @param <U> 后续工作结果类型
     * @return 撤回时同时停止原任务与后续工作的阶段
     */
    public <U> TaskFuture<U> thenComposeOwned(StageScope scope,
                                               Function<? super T, ? extends CompletionStage<U>> fn) {
        scope.track(future);
        return thenCompose(value -> scope.track(fn.apply(value))).bind(scope);
    }

    /**
     * @param fn 返回后续任务的回调
     * @param <U> 后续任务的结果类型
     * @return 串接后续任务并共用末端错误处理信息的阶段
     */
    public <U> TaskFuture<U> thenComposeTask(Function<? super T, ? extends TaskFuture<U>> fn) {
        return thenCompose(value -> {
            TaskFuture<U> next = fn.apply(value);
            return next.stage;
        });
    }

    /**
     * @param action 消费成功结果的回调
     * @return 在成功回调退出后结束的阶段
     */
    public TaskFuture<Void> thenAccept(Consumer<? super T> action) {
        return new TaskFuture<>(stage.thenAccept(action), state);
    }

    /**
     * 在本任务独占的操作结束后执行回调。取消返回值或令其超时会同时撤回尚未结束的原任务。
     * 多个分支共享输入时使用 {@link #thenAccept(Consumer)}。
     *
     * @param action 成功后执行的操作
     * @return 同时持有本次工作取消权的结果
     */
    public TaskFuture<Void> thenAcceptOwned(Consumer<? super T> action) {
        var scope = new StageScope();
        scope.track(future);
        return thenAccept(action).bind(scope);
    }

    /**
     * @param fn 根据失败原因生成恢复值的回调
     * @return 从异常中恢复结果的阶段
     */
    public TaskFuture<T> exceptionally(Function<Throwable, ? extends T> fn) {
        return new TaskFuture<>(stage.exceptionally(fn), state);
    }

    /**
     * @param fn 根据结果或异常生成返回值的回调
     * @param <U> 转换后的结果类型
     * @return 统一转换正常结果和失败原因的阶段
     */
    public <U> TaskFuture<U> handle(BiFunction<? super T, Throwable, ? extends U> fn) {
        return new TaskFuture<>(stage.handle(fn), state);
    }

    /**
     * @param action 接收结果或异常的观察回调
     * @return 观察完成结果并继续传递该结果的阶段
     */
    public TaskFuture<T> whenComplete(BiConsumer<? super T, ? super Throwable> action) {
        return new TaskFuture<>(stage.whenComplete(action), state);
    }

    /**
     * 解开完成阶段或重试策略附加的包装异常。
     * @param t 需要解包的异常。
     * @return 解包后的异常
     */
    public static Throwable unwrapException(Throwable t) {
        while (t instanceof CompletionException
                || t instanceof ExecutionException
                || t instanceof TaskNoRetryRuntimeException
                || t instanceof TaskRetryRuntimeException) {
            if (t.getCause() == null) {
                // 如果没有可用的异常，则直接返回当前异常
                return t;
            }
            t = t.getCause();
        }
        return t;
    }
}
