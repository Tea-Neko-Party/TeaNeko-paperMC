package org.zexnocs.teaneko.core.actuator.task.result;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.context.TaskContext;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 回调优先使用登记时的显式绑定，否则沿用原阶段的上下文。执行器和完成时机由原阶段决定。
 * 映射沿用前驱，组合回调实际返回后切换等待目标，使不同串行队列可以识别间接等待。
 * 需要保留这些语义时，先包装外部阶段，再在本视图上组合操作。
 *
 * @param <T> 阶段的结果类型
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class ScopedStage<T> implements CompletionStage<T> {
    private final CompletionStage<T> source;
    private final @Nullable StageDependency dependency;
    final TaskContext origin;

    ScopedStage(CompletionStage<T> source, @Nullable StageDependency dependency) {
        this(source, dependency, TaskContext.capture());
    }

    private ScopedStage(CompletionStage<T> source, @Nullable StageDependency dependency, TaskContext origin) {
        this.origin = origin;
        this.source = source;
        this.dependency = dependency;
    }

    /**
     * 适配第三方阶段。已包装的阶段保持原有等待关系，外部阶段内部的依赖对本视图不可见。
     *
     * @param source 已经创建的完成阶段
     * @param <T> 阶段的结果类型
     * @return 组合回调时恢复登记上下文的视图
     */
    public static <T> ScopedStage<T> from(CompletionStage<T> source) {
        Objects.requireNonNull(source, "完成阶段不能为空。");
        return source instanceof ScopedStage<T> scoped ? scoped
                : new ScopedStage<>(source, StageFuture.dependencyOf(source));
    }

    /**
     * 只交付观察权，调用方取消自己的 Future 不会取消原阶段或使队列提前放行。
     *
     * @param source 生命周期归服务所有的阶段
     * @param <T> 阶段的结果类型
     * @return 保留原等待关系的只读视图
     */
    public static <T> CompletionStage<T> readOnly(CompletableFuture<T> source) {
        return new ScopedStage<>(source.minimalCompletionStage(), StageFuture.dependencyOf(source));
    }

    /**
     * 借用一个外部结果。取消本次观察时摘除转发回调，不取消共享操作，也不影响其他观察者。
     *
     * @param source 外部所有者提供的完成阶段
     * @param <T> 结果类型
     * @return 可单独撤回的观察句柄
     */
    public static <T> CompletableFuture<T> observe(CompletionStage<T> source) {
        var handle = handleOf(Objects.requireNonNull(source, "被观察的阶段不能为空。"));
        return observe(handle, dependencyOf(source, handle), TaskContext.capture());
    }

    /** 只给借用方交付本地句柄，原操作完成时在登记分支内转发实际终态。 */
    private static <T> StageFuture<T> observe(CompletableFuture<T> handle, @Nullable StageDependency dependency,
                                              TaskContext context) {
        var result = new StageFuture<T>(dependency);
        StageFuture.observeUntil(handle, result, context.biConsumer((value, failure) -> {
            if (failure == null) {
                result.complete(value);
            } else {
                result.completeExceptionally(failure);
            }
        }));
        return result;
    }

    /**
     * 声明外部结果必须等待的前驱，适用于第三方库另建结果并手动转发的情况。
     * 仅补充等待关系，完成时机和取消权仍归原操作。可独立完成的备选项不应声明为必需前驱。
     *
     * @param required 外部结果确实需要的阶段
     * @return 带有等待关系的原结果视图
     */
    public ScopedStage<T> dependsOn(CompletionStage<?> required) {
        var predecessor = requiredDependency(required);
        if (predecessor == null) {
            return this;
        }
        // 仅记录关系。直接向外部结果登记清理回调，会让拒绝取消的库长期保留插件类型。
        var link = new StageDependency(StageDependency.combine(dependency, predecessor, false), false);
        return new ScopedStage<>(source, link, origin);
    }

    /**
     * 一次接入有独立撤销操作的外部调用。只观察外部结果，超时或调用方撤回时通知适配器停止本次工作。
     * 必需前驱只参与循环检查，不能据此取得它们的取消权。
     *
     * @param source 已启动的外部操作所提供的结果
     * @param timeout 从登记开始的正等待期限
     * @param abort 只撤销本次操作的非阻塞回调，在登记上下文中至多运行一次
     * @param required 外部库未公开在结果链上、实际必须等到的前驱
     * @param <T> 操作结果类型
     * @return 保留依赖及上下文、可独立取消的有界结果
     * @throws IllegalArgumentException 等待期限不是正数
     */
    public static <T> ScopedStage<T> external(CompletionStage<T> source, Duration timeout, Runnable abort,
                                               CompletionStage<?>... required) {
        if (!timeout.isPositive()) {
            throw new IllegalArgumentException("外部操作等待期限必须大于零。");
        }
        Objects.requireNonNull(abort, "外部操作撤回回调不能为空。");
        var handle = handleOf(Objects.requireNonNull(source, "外部操作结果不能为空。"));
        var combined = dependencyOf(source, handle);
        for (var predecessor : required) {
            combined = StageDependency.combine(combined, requiredDependency(predecessor), false);
        }
        var context = TaskContext.capture();
        var link = new StageDependency(combined, false);
        var result = observe(handle, link, context);
        result.whenComplete((ignored, failure) -> {
            link.release();
            if (!handle.isDone()) {
                try {
                    context.carrier().run(abort);
                } catch (RuntimeException exception) {
                    System.getLogger(ScopedStage.class.getName()).log(System.Logger.Level.WARNING,
                            "外部调用撤回失败，本次等待已结束。", exception);
                }
            }
        });
        result.orTimeout(TimeUnit.NANOSECONDS.convert(timeout), TimeUnit.NANOSECONDS);
        return new ScopedStage<>(result, link, context);
    }

    /** 第三方视图可能仅在转换后才交付可识别的原生等待节点。 */
    private static @Nullable StageDependency requiredDependency(CompletionStage<?> required) {
        Objects.requireNonNull(required, "等待的前驱不能为空。");
        return dependencyOf(required, handleOf(required));
    }

    /**
     * 等待全部阶段并保留每个输入的等待关系。取消观察不影响其他观察者和各个输入。
     *
     * @param stages 必须全部结束的阶段
     * @return 全部结束后的只读结果，任一输入失败时异常完成
     */
    public static CompletionStage<Void> allOf(CompletionStage<?>... stages) {
        var inputs = new CompletableFuture<?>[stages.length];
        StageDependency combined = null;
        for (int i = 0; i < stages.length; i++) {
            inputs[i] = handleOf(stages[i]);
            combined = StageDependency.combine(combined, dependencyOf(stages[i], inputs[i]), false);
        }
        return new ScopedStage<>(CompletableFuture.allOf(inputs).minimalCompletionStage(), combined);
    }

    /** 内部读取视图的实际输入，避免每次叠加适配器都向外部源登记一个无法撤销的中间观察。 */
    private static <U> CompletableFuture<U> handleOf(CompletionStage<U> stage) {
        var source = stage instanceof ScopedStage<U> scoped ? scoped.source : stage;
        return source.toCompletableFuture();
    }

    /** 复用同一次转换。已结算的结果不再等待声明的前驱。 */
    private static @Nullable StageDependency dependencyOf(CompletionStage<?> stage, CompletableFuture<?> handle) {
        if (stage instanceof ScopedStage<?> scoped && scoped.dependency != null) {
            return handle.isDone() ? null : scoped.dependency;
        }
        return StageFuture.dependencyOf(handle);
    }

    /** 组合函数可能在登记时同步执行，必须先建立节点，再交给原阶段安装回调。 */
    static <I, O> Function<I, CompletionStage<O>> compose(
            TaskContext context, StageDependency link, Function<? super I, ? extends CompletionStage<O>> action) {
        Objects.requireNonNull(action, "组合回调不能为空。");
        return context.function(value -> {
            var target = Objects.requireNonNull(action.apply(value), "组合回调必须返回完成阶段。");
            var future = handleOf(target);
            link.follow(dependencyOf(target, future));
            return future;
        });
    }

    /**
     * 任务持有组合阶段的完成权。主动取消或提前结算时同步结束本阶段，防止上游完成后再执行回调。
     * 已由队列隔离的观察者直接沿用，不能通过它取消原始队列操作。
     */
    CompletableFuture<T> ownedFuture() {
        var owner = source.toCompletableFuture();
        if (dependency == null || StageFuture.dependencyOf(owner) == dependency) {
            return owner;
        }
        var outcome = observe(owner, dependency, origin.continuation());
        outcome.whenComplete((value, failure) -> {
            if (!owner.isDone()) {
                if (failure == null) {
                    owner.complete(value);
                } else {
                    owner.completeExceptionally(failure);
                }
            }
        });
        return outcome;
    }

    /**
     * 队列视图交付独立观察者，已携带相同等待关系的句柄与普通外部阶段沿用其原有取消语义。
     * 在观察者上继续组合时保留等待关系。外部库另建的结果仍需显式关联。
     *
     * @return 可供原生异步接口使用的结果
     */
    @Override
    public CompletableFuture<T> toCompletableFuture() {
        if (dependency == null || StageFuture.dependencyOf(source) == dependency) {
            return source.toCompletableFuture();
        }
        return observe(source.toCompletableFuture(), dependency, origin.continuation());
    }

    @Override
    public <U> ScopedStage<U> thenApply(Function<? super T, ? extends U> action) {
        var context = origin.continuation();
        return new ScopedStage<>(source.thenApply(context.function(action)), dependency, context);
    }

    @Override
    public <U> ScopedStage<U> thenApplyAsync(Function<? super T, ? extends U> action) {
        var context = origin.continuation();
        return new ScopedStage<>(source.thenApplyAsync(context.function(action)), dependency, context);
    }

    @Override
    public <U> ScopedStage<U> thenApplyAsync(Function<? super T, ? extends U> action, Executor executor) {
        var context = origin.continuation();
        return new ScopedStage<>(source.thenApplyAsync(context.function(action), executor), dependency, context);
    }

    @Override
    public ScopedStage<Void> thenAccept(Consumer<? super T> action) {
        var context = origin.continuation();
        return new ScopedStage<>(source.thenAccept(context.consumer(action)), dependency, context);
    }

    @Override
    public ScopedStage<Void> thenAcceptAsync(Consumer<? super T> action) {
        var context = origin.continuation();
        return new ScopedStage<>(source.thenAcceptAsync(context.consumer(action)), dependency, context);
    }

    @Override
    public ScopedStage<Void> thenAcceptAsync(Consumer<? super T> action, Executor executor) {
        var context = origin.continuation();
        return new ScopedStage<>(source.thenAcceptAsync(context.consumer(action), executor), dependency, context);
    }

    @Override
    public ScopedStage<Void> thenRun(Runnable action) {
        var context = origin.continuation();
        return new ScopedStage<>(source.thenRun(context.runnable(action)), dependency, context);
    }

    @Override
    public ScopedStage<Void> thenRunAsync(Runnable action) {
        var context = origin.continuation();
        return new ScopedStage<>(source.thenRunAsync(context.runnable(action)), dependency, context);
    }

    @Override
    public ScopedStage<Void> thenRunAsync(Runnable action, Executor executor) {
        var context = origin.continuation();
        return new ScopedStage<>(source.thenRunAsync(context.runnable(action), executor), dependency, context);
    }

    @Override
    public <U> ScopedStage<U> thenCompose(Function<? super T, ? extends CompletionStage<U>> action) {
        var context = origin.continuation();
        var link = new StageDependency(dependency, false);
        return new ScopedStage<>(source.thenCompose(compose(context, link, action)), link, context);
    }

    @Override
    public <U> ScopedStage<U> thenComposeAsync(Function<? super T, ? extends CompletionStage<U>> action) {
        var context = origin.continuation();
        var link = new StageDependency(dependency, false);
        return new ScopedStage<>(source.thenComposeAsync(compose(context, link, action)), link, context);
    }

    @Override
    public <U> ScopedStage<U> thenComposeAsync(
            Function<? super T, ? extends CompletionStage<U>> action, Executor executor) {
        var context = origin.continuation();
        var link = new StageDependency(dependency, false);
        return new ScopedStage<>(source.thenComposeAsync(compose(context, link, action), executor), link, context);
    }

    @Override
    public <U> ScopedStage<U> handle(BiFunction<? super T, Throwable, ? extends U> action) {
        var context = origin.continuation();
        return new ScopedStage<>(source.handle(context.biFunction(action)), dependency, context);
    }

    @Override
    public <U> ScopedStage<U> handleAsync(BiFunction<? super T, Throwable, ? extends U> action) {
        var context = origin.continuation();
        return new ScopedStage<>(source.handleAsync(context.biFunction(action)), dependency, context);
    }

    @Override
    public <U> ScopedStage<U> handleAsync(BiFunction<? super T, Throwable, ? extends U> action, Executor executor) {
        var context = origin.continuation();
        return new ScopedStage<>(source.handleAsync(context.biFunction(action), executor), dependency, context);
    }

    @Override
    public ScopedStage<T> whenComplete(BiConsumer<? super T, ? super Throwable> action) {
        var context = origin.continuation();
        return new ScopedStage<>(source.whenComplete(context.biConsumer(action)), dependency, context);
    }

    @Override
    public ScopedStage<T> whenCompleteAsync(BiConsumer<? super T, ? super Throwable> action) {
        var context = origin.continuation();
        return new ScopedStage<>(source.whenCompleteAsync(context.biConsumer(action)), dependency, context);
    }

    @Override
    public ScopedStage<T> whenCompleteAsync(BiConsumer<? super T, ? super Throwable> action, Executor executor) {
        var context = origin.continuation();
        return new ScopedStage<>(source.whenCompleteAsync(context.biConsumer(action), executor), dependency, context);
    }

    @Override
    public ScopedStage<T> exceptionally(Function<Throwable, ? extends T> action) {
        var context = origin.continuation();
        return new ScopedStage<>(source.exceptionally(context.function(action)), dependency, context);
    }

    @Override
    public ScopedStage<T> exceptionallyAsync(Function<Throwable, ? extends T> action) {
        var context = origin.continuation();
        return new ScopedStage<>(source.exceptionallyAsync(context.function(action)), dependency, context);
    }

    @Override
    public ScopedStage<T> exceptionallyAsync(Function<Throwable, ? extends T> action, Executor executor) {
        var context = origin.continuation();
        return new ScopedStage<>(source.exceptionallyAsync(context.function(action), executor), dependency, context);
    }

    @Override
    public ScopedStage<T> exceptionallyCompose(Function<Throwable, ? extends CompletionStage<T>> action) {
        var context = origin.continuation();
        var link = new StageDependency(dependency, false);
        return new ScopedStage<>(source.exceptionallyCompose(compose(context, link, action)), link, context);
    }

    @Override
    public ScopedStage<T> exceptionallyComposeAsync(Function<Throwable, ? extends CompletionStage<T>> action) {
        var context = origin.continuation();
        var link = new StageDependency(dependency, false);
        return new ScopedStage<>(source.exceptionallyComposeAsync(compose(context, link, action)), link, context);
    }

    @Override
    public ScopedStage<T> exceptionallyComposeAsync(
            Function<Throwable, ? extends CompletionStage<T>> action, Executor executor) {
        var context = origin.continuation();
        var link = new StageDependency(dependency, false);
        return new ScopedStage<>(
                source.exceptionallyComposeAsync(compose(context, link, action), executor), link, context);
    }

    /** 组合前只转换一次外部输入，登记上下文、等待判断和实际操作使用同一组输入。 */
    private <U, V> ScopedStage<V> combine(CompletionStage<U> other, boolean either,
            BiFunction<CompletableFuture<U>, TaskContext, CompletionStage<V>> operation) {
        var context = origin.continuation();
        var right = handleOf(other);
        var link = StageDependency.combine(dependency, dependencyOf(other, right), either);
        return new ScopedStage<>(operation.apply(right, context), link, context);
    }

    @Override
    public <U, V> CompletionStage<V> thenCombine(
            CompletionStage<? extends U> other,
            BiFunction<? super T, ? super U, ? extends V> action) {
        return combine(other, false, (right, context) -> source.thenCombine(right, context.biFunction(action)));
    }

    @Override
    public <U, V> CompletionStage<V> thenCombineAsync(
            CompletionStage<? extends U> other,
            BiFunction<? super T, ? super U, ? extends V> action) {
        return combine(other, false, (right, context) -> source.thenCombineAsync(right, context.biFunction(action)));
    }

    @Override
    public <U, V> CompletionStage<V> thenCombineAsync(
            CompletionStage<? extends U> other,
            BiFunction<? super T, ? super U, ? extends V> action, Executor executor) {
        return combine(other, false, (right, context) ->
                source.thenCombineAsync(right, context.biFunction(action), executor));
    }

    @Override
    public <U> ScopedStage<Void> thenAcceptBoth(
            CompletionStage<? extends U> other,
            BiConsumer<? super T, ? super U> action) {
        return combine(other, false, (right, context) -> source.thenAcceptBoth(right, context.biConsumer(action)));
    }

    @Override
    public <U> ScopedStage<Void> thenAcceptBothAsync(
            CompletionStage<? extends U> other,
            BiConsumer<? super T, ? super U> action) {
        return combine(other, false, (right, context) ->
                source.thenAcceptBothAsync(right, context.biConsumer(action)));
    }

    @Override
    public <U> ScopedStage<Void> thenAcceptBothAsync(
            CompletionStage<? extends U> other,
            BiConsumer<? super T, ? super U> action, Executor executor) {
        return combine(other, false, (right, context) ->
                source.thenAcceptBothAsync(right, context.biConsumer(action), executor));
    }

    @Override
    public ScopedStage<Void> runAfterBoth(CompletionStage<?> other, Runnable action) {
        return combine(other, false, (right, context) -> source.runAfterBoth(right, context.runnable(action)));
    }

    @Override
    public ScopedStage<Void> runAfterBothAsync(CompletionStage<?> other, Runnable action) {
        return combine(other, false, (right, context) -> source.runAfterBothAsync(right, context.runnable(action)));
    }

    @Override
    public ScopedStage<Void> runAfterBothAsync(CompletionStage<?> other, Runnable action, Executor executor) {
        return combine(other, false, (right, context) ->
                source.runAfterBothAsync(right, context.runnable(action), executor));
    }

    @Override
    public <U> ScopedStage<U> applyToEither(CompletionStage<? extends T> other, Function<? super T, U> action) {
        return combine(other, true, (right, context) -> source.applyToEither(right, context.function(action)));
    }

    @Override
    public <U> ScopedStage<U> applyToEitherAsync(
            CompletionStage<? extends T> other,
            Function<? super T, U> action) {
        return combine(other, true, (right, context) -> source.applyToEitherAsync(right, context.function(action)));
    }

    @Override
    public <U> ScopedStage<U> applyToEitherAsync(
            CompletionStage<? extends T> other,
            Function<? super T, U> action, Executor executor) {
        return combine(other, true, (right, context) ->
                source.applyToEitherAsync(right, context.function(action), executor));
    }

    @Override
    public ScopedStage<Void> acceptEither(CompletionStage<? extends T> other, Consumer<? super T> action) {
        return combine(other, true, (right, context) -> source.acceptEither(right, context.consumer(action)));
    }

    @Override
    public ScopedStage<Void> acceptEitherAsync(CompletionStage<? extends T> other, Consumer<? super T> action) {
        return combine(other, true, (right, context) -> source.acceptEitherAsync(right, context.consumer(action)));
    }

    @Override
    public ScopedStage<Void> acceptEitherAsync(
            CompletionStage<? extends T> other,
            Consumer<? super T> action, Executor executor) {
        return combine(other, true, (right, context) ->
                source.acceptEitherAsync(right, context.consumer(action), executor));
    }

    @Override
    public ScopedStage<Void> runAfterEither(CompletionStage<?> other, Runnable action) {
        return combine(other, true, (right, context) -> source.runAfterEither(right, context.runnable(action)));
    }

    @Override
    public ScopedStage<Void> runAfterEitherAsync(CompletionStage<?> other, Runnable action) {
        return combine(other, true, (right, context) -> source.runAfterEitherAsync(right, context.runnable(action)));
    }

    @Override
    public ScopedStage<Void> runAfterEitherAsync(CompletionStage<?> other, Runnable action, Executor executor) {
        return combine(other, true, (right, context) ->
                source.runAfterEitherAsync(right, context.runnable(action), executor));
    }
}
