package org.zexnocs.teaneko.core.actuator.task.result;

import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 交给仅接受 CompletableFuture 的库时，保留它通过实例方法建立的等待关系。
 * 普通映射沿用前驱。组合和双输入操作根据实际返回值或两侧条件重新绑定。
 * 完成、异常和执行器选择仍由 JDK 处理，取消观察不会取消原队列操作。
 *
 * @param <T> 观察的结果类型
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
final class StageFuture<T> extends CompletableFuture<T> {
    private @Nullable StageDependency dependency;

    StageFuture(@Nullable StageDependency dependency) {
        this.dependency = dependency;
    }

    static @Nullable StageDependency dependencyOf(CompletionStage<?> stage) {
        return stage instanceof StageFuture<?> tracked && !tracked.isDone() ? tracked.dependency : null;
    }

    /**
     * 外部句柄不一定接受取消。以本地终止信号参与竞争，结束观察时由 JDK 摘除另一侧登记。
     * 仅在原句柄已完成时读取其实际终态，保留原始异常和取消语义。
     */
    static <U> void observeUntil(CompletableFuture<U> source, CompletableFuture<?> stop,
                                 BiConsumer<? super U, ? super Throwable> callback) {
        if (source.isDone()) {
            source.whenComplete(callback);
        } else {
            CompletableFuture.anyOf(source, stop).whenComplete((ignored, failure) -> {
                if (source.isDone() && !stop.isDone()) {
                    source.whenComplete(callback);
                }
            });
        }
    }

    /** JDK 的实例组合方法通过此工厂创建同类型的后续阶段。 */
    @Override
    public <U> StageFuture<U> newIncompleteFuture() {
        return new StageFuture<>(dependencyOf(this));
    }

    /** 当前类型不可继承，后继由本类工厂创建。只在将它发布给调用方之前修改依赖。 */
    private static <U> StageFuture<U> bind(CompletableFuture<U> stage, @Nullable StageDependency next) {
        var result = (StageFuture<U>) stage;
        result.dependency = next;
        return result;
    }

    /** 外部组合函数可能稍后才给出实际目标。只转换一次，避免重复订阅外部阶段。 */
    private static <I, O> Function<I, CompletionStage<O>> follow(
            StageDependency next, Function<? super I, ? extends CompletionStage<O>> action) {
        Objects.requireNonNull(action, "组合回调不能为空。");
        return value -> {
            var target = Objects.requireNonNull(action.apply(value), "组合回调必须返回完成阶段。")
                    .toCompletableFuture();
            next.follow(dependencyOf(target));
            return target;
        };
    }

    @Override
    public <U> CompletableFuture<U> thenCompose(Function<? super T, ? extends CompletionStage<U>> action) {
        var next = new StageDependency(dependencyOf(this), false);
        return bind(super.thenCompose(follow(next, action)), next);
    }

    @Override
    public <U> CompletableFuture<U> thenComposeAsync(Function<? super T, ? extends CompletionStage<U>> action) {
        var next = new StageDependency(dependencyOf(this), false);
        return bind(super.thenComposeAsync(follow(next, action)), next);
    }

    @Override
    public <U> CompletableFuture<U> thenComposeAsync(
            Function<? super T, ? extends CompletionStage<U>> action, Executor executor) {
        var next = new StageDependency(dependencyOf(this), false);
        return bind(super.thenComposeAsync(follow(next, action), executor), next);
    }

    @Override
    public CompletableFuture<T> exceptionallyCompose(Function<Throwable, ? extends CompletionStage<T>> action) {
        var next = new StageDependency(dependencyOf(this), false);
        return bind(super.exceptionallyCompose(follow(next, action)), next);
    }

    @Override
    public CompletableFuture<T> exceptionallyComposeAsync(Function<Throwable, ? extends CompletionStage<T>> action) {
        var next = new StageDependency(dependencyOf(this), false);
        return bind(super.exceptionallyComposeAsync(follow(next, action)), next);
    }

    @Override
    public CompletableFuture<T> exceptionallyComposeAsync(
            Function<Throwable, ? extends CompletionStage<T>> action, Executor executor) {
        var next = new StageDependency(dependencyOf(this), false);
        return bind(super.exceptionallyComposeAsync(follow(next, action), executor), next);
    }

    /** 原生双输入操作必须在 JDK 开始执行回调之前取得双方的等待关系。 */
    private <U, V> CompletableFuture<V> combine(CompletionStage<U> other, boolean either,
            Function<CompletableFuture<U>, CompletableFuture<V>> operation) {
        var right = other.toCompletableFuture();
        var next = StageDependency.combine(dependencyOf(this), dependencyOf(right), either);
        return bind(operation.apply(right), next);
    }

    @Override
    public <U, V> CompletableFuture<V> thenCombine(
            CompletionStage<? extends U> other,
            BiFunction<? super T, ? super U, ? extends V> action) {
        return combine(other, false, right -> super.thenCombine(right, action));
    }

    @Override
    public <U, V> CompletableFuture<V> thenCombineAsync(
            CompletionStage<? extends U> other,
            BiFunction<? super T, ? super U, ? extends V> action) {
        return combine(other, false, right -> super.thenCombineAsync(right, action));
    }

    @Override
    public <U, V> CompletableFuture<V> thenCombineAsync(
            CompletionStage<? extends U> other,
            BiFunction<? super T, ? super U, ? extends V> action, Executor executor) {
        return combine(other, false, right -> super.thenCombineAsync(right, action, executor));
    }

    @Override
    public <U> CompletableFuture<Void> thenAcceptBoth(
            CompletionStage<? extends U> other,
            BiConsumer<? super T, ? super U> action) {
        return combine(other, false, right -> super.thenAcceptBoth(right, action));
    }

    @Override
    public <U> CompletableFuture<Void> thenAcceptBothAsync(
            CompletionStage<? extends U> other,
            BiConsumer<? super T, ? super U> action) {
        return combine(other, false, right -> super.thenAcceptBothAsync(right, action));
    }

    @Override
    public <U> CompletableFuture<Void> thenAcceptBothAsync(
            CompletionStage<? extends U> other,
            BiConsumer<? super T, ? super U> action, Executor executor) {
        return combine(other, false, right -> super.thenAcceptBothAsync(right, action, executor));
    }

    @Override
    public CompletableFuture<Void> runAfterBoth(CompletionStage<?> other, Runnable action) {
        return combine(other, false, right -> super.runAfterBoth(right, action));
    }

    @Override
    public CompletableFuture<Void> runAfterBothAsync(CompletionStage<?> other, Runnable action) {
        return combine(other, false, right -> super.runAfterBothAsync(right, action));
    }

    @Override
    public CompletableFuture<Void> runAfterBothAsync(CompletionStage<?> other, Runnable action, Executor executor) {
        return combine(other, false, right -> super.runAfterBothAsync(right, action, executor));
    }

    @Override
    public <U> CompletableFuture<U> applyToEither(CompletionStage<? extends T> other, Function<? super T, U> action) {
        return combine(other, true, right -> super.applyToEither(right, action));
    }

    @Override
    public <U> CompletableFuture<U> applyToEitherAsync(
            CompletionStage<? extends T> other,
            Function<? super T, U> action) {
        return combine(other, true, right -> super.applyToEitherAsync(right, action));
    }

    @Override
    public <U> CompletableFuture<U> applyToEitherAsync(
            CompletionStage<? extends T> other,
            Function<? super T, U> action, Executor executor) {
        return combine(other, true, right -> super.applyToEitherAsync(right, action, executor));
    }

    @Override
    public CompletableFuture<Void> acceptEither(CompletionStage<? extends T> other, Consumer<? super T> action) {
        return combine(other, true, right -> super.acceptEither(right, action));
    }

    @Override
    public CompletableFuture<Void> acceptEitherAsync(CompletionStage<? extends T> other, Consumer<? super T> action) {
        return combine(other, true, right -> super.acceptEitherAsync(right, action));
    }

    @Override
    public CompletableFuture<Void> acceptEitherAsync(
            CompletionStage<? extends T> other,
            Consumer<? super T> action, Executor executor) {
        return combine(other, true, right -> super.acceptEitherAsync(right, action, executor));
    }

    @Override
    public CompletableFuture<Void> runAfterEither(CompletionStage<?> other, Runnable action) {
        return combine(other, true, right -> super.runAfterEither(right, action));
    }

    @Override
    public CompletableFuture<Void> runAfterEitherAsync(CompletionStage<?> other, Runnable action) {
        return combine(other, true, right -> super.runAfterEitherAsync(right, action));
    }

    @Override
    public CompletableFuture<Void> runAfterEitherAsync(CompletionStage<?> other, Runnable action, Executor executor) {
        return combine(other, true, right -> super.runAfterEitherAsync(right, action, executor));
    }
}
