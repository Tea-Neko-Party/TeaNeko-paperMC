package org.zexnocs.teaneko.core.actuator.task;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 验证第三方阶段的等待、取消权与关闭边界。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.0.0
 * @version MC-1.11.0
 */
class StageScopeTest {
    @Test
    void aLateRequiredStageCannotWaitForTheBoundResultItself() {
        try (var work = new StageScope()) {
            var transport = new CompletableFuture<Void>();
            var response = work.bind(transport);
            var dependent = response.thenRun(() -> fail("循环工作不应执行。"));
            var cycle = assertThrows(IllegalStateException.class, () -> work.track(dependent));
            var error = assertThrows(ExecutionException.class, () -> response.get(2, TimeUnit.SECONDS));
            assertSame(cycle, error.getCause());
            assertTrue(transport.isCancelled());
        }
    }

    @Test
    void anOpaqueRelayCanBeBoundedWithoutTimingOutTheSharedSource() throws Exception {
        try (var queue = new KeyedStageQueue<String>(); var work = new StageScope()) {
            var shared = new CompletableFuture<Integer>();
            var observer = work.track(ScopedStage.readOnly(shared));
            var relay = new CompletableFuture<Integer>();
            var cancelled = relay.handle((ignored, failure) -> relay.isCancelled());
            var owned = work.bind(relay);
            var waiting = queue.submit("请求", () -> owned);
            var next = queue.submit("请求", () -> CompletableFuture.completedStage(3));
            var delayed = new CompletableFuture<Void>();
            next.thenCompose(value -> delayed.thenRun(() -> relay.complete(value)));
            assertFalse(next.toCompletableFuture().isDone());
            owned.orTimeout(0, TimeUnit.SECONDS);
            var error = assertThrows(ExecutionException.class, () -> waiting.toCompletableFuture()
                    .get(2, TimeUnit.SECONDS));
            assertInstanceOf(TimeoutException.class, error.getCause());
            assertEquals(3, next.toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertTrue(cancelled.get(2, TimeUnit.SECONDS));
            delayed.complete(null);
            assertTrue(relay.isCancelled());
            assertTrue(observer.handle((ignored, failure) -> observer.isCancelled()).get(2, TimeUnit.SECONDS));
            assertTrue(shared.complete(5));
        }
    }

    @Test
    void aFailingCancellationCannotSkipTheOtherOwnedHandles() {
        var refusal = new IllegalStateException("外部库无法撤销。");
        var first = new CompletableFuture<Void>() {
            @Override
            public boolean cancel(boolean mayInterruptIfRunning) {
                throw refusal;
            }
        };
        var second = new CompletableFuture<Void>();
        try (var work = new StageScope()) {
            work.track(first);
            work.track(second);
            work.close();
            assertTrue(second.isCancelled());
        } finally {
            first.complete(null);
            second.complete(null);
        }
    }

    @Test
    void closingFinishesTheOwnedResultEvenWhenAnExternalOperationRefusesCancellation() {
        var external = new CompletableFuture<Void>() {
            @Override
            public boolean cancel(boolean mayInterruptIfRunning) {
                return false;
            }
        };
        try (var work = new StageScope()) {
            var result = work.bind(external);
            var other = work.track(new CompletableFuture<>());
            work.close();
            assertTrue(result.isCancelled());
            assertThrows(IllegalStateException.class, () -> work.bind(CompletableFuture.completedStage(null)));
            assertTrue(other.isCancelled());
            assertEquals(0, external.getNumberOfDependents(), "拒绝取消的外部结果仍持有本轮回调。");
            assertTrue(external.complete(null));
            assertTrue(result.isCancelled());
        } finally {
            external.complete(null);
        }
    }

    @Test
    void externalDeadlineStopsOnlyTheOwnedCallAndDetachesItsObservation() throws Exception {
        var branch = new TaskScope<String>();
        var cancelled = new CompletableFuture<String>();
        var shared = new CompletableFuture<Integer>();
        var calls = new AtomicInteger();
        try {
            var stage = branch.where("发送").call(() -> ScopedStage.external(shared, Duration.ofMillis(50), () -> {
                calls.incrementAndGet();
                cancelled.complete(branch.orElse("未绑定"));
            }));
            var result = stage.toCompletableFuture();
            var failure = assertThrows(ExecutionException.class, () -> result.get(3, TimeUnit.SECONDS));
            assertInstanceOf(TimeoutException.class, failure.getCause());
            assertEquals("发送", cancelled.get(2, TimeUnit.SECONDS));
            assertFalse(result.cancel(false));
            // 超时撤回可先于 anyOf 摘除观察，必须在原所有者完成共享源之前确认清理。
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            int dependents = shared.getNumberOfDependents();
            while (dependents != 0) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    break;
                }
                LockSupport.parkNanos(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(1)));
                dependents = shared.getNumberOfDependents();
            }
            assertEquals(0, dependents);
            assertTrue(shared.complete(1));
            assertEquals(1, calls.get());
        } finally {
            shared.cancel(false);
        }
    }

    @Test
    void externalCompletionAndWithdrawalHaveSeparateOwnership() throws Exception {
        var source = new CompletableFuture<Integer>();
        var aborts = new AtomicInteger();
        try {
            assertThrows(IllegalArgumentException.class,
                    () -> ScopedStage.external(source, Duration.ZERO, aborts::incrementAndGet));
            var first = ScopedStage.external(source, Duration.ofMinutes(1), aborts::incrementAndGet);
            var second = ScopedStage.external(source, Duration.ofMinutes(1), aborts::incrementAndGet);
            try (var work = new StageScope()) {
                work.track(first);
            }
            assertTrue(first.toCompletableFuture().isCancelled());
            assertTrue(source.complete(2));
            assertEquals(2, second.toCompletableFuture().get(2, TimeUnit.SECONDS));
            var error = new IllegalArgumentException("外部投递失败。");
            var failed = ScopedStage.external(CompletableFuture.failedStage(error),
                    Duration.ofMinutes(1), aborts::incrementAndGet);
            assertSame(error, assertThrows(ExecutionException.class,
                    () -> failed.toCompletableFuture().get(2, TimeUnit.SECONDS)).getCause());
            assertEquals(1, aborts.get());
        } finally {
            source.cancel(false);
        }
    }

    @Test
    void explicitAdapterWaitRejectsAQueueCycleBeforeTheDeadline() throws Exception {
        var opaque = new CompletableFuture<Integer>();
        var aborts = new AtomicInteger();
        try (var queue = new KeyedStageQueue<String>(); var work = new StageScope()) {
            var response = queue.submit("请求", () -> {
                var target = queue.submit("请求", () -> CompletableFuture.completedStage(1));
                return work.track(ScopedStage.external(opaque, Duration.ofMinutes(1),
                        aborts::incrementAndGet, target));
            });
            var failure = assertThrows(ExecutionException.class,
                    () -> response.toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, failure.getCause());
            assertEquals(2, queue.submit("请求", () -> CompletableFuture.completedStage(2))
                    .toCompletableFuture().get(2, TimeUnit.SECONDS));
        } finally {
            opaque.cancel(false);
        }
        assertEquals(1, aborts.get());
    }

    @Test
    void aDeclaredWaitDetachesWhenItsLastLocalObserverLeaves() throws Exception {
        var relay = new CompletableFuture<Integer>();
        var pending = new CompletableFuture<Integer>();
        try (var queue = new KeyedStageQueue<String>()) {
            var required = queue.submit("共享", () -> pending);
            var view = ScopedStage.from(relay).dependsOn(required);
            var first = view.toCompletableFuture();
            var second = view.toCompletableFuture();
            assertTrue(first.cancel(false));
            assertFalse(second.isDone());
            try (var work = new StageScope()) {
                work.track(second);
            }
            assertTrue(second.isCancelled());
            assertEquals(0, relay.getNumberOfDependents(), "已撤销的依赖声明不能留在第三方结果上。");
            try (var work = new StageScope()) {
                work.track(ScopedStage.observe(view));
                work.track(ScopedStage.external(view, Duration.ofMinutes(1), () -> {}));
            }
            assertEquals(0, relay.getNumberOfDependents(), "组合适配器不能在外部源上留下中间观察。");
            var next = view.toCompletableFuture();
            assertTrue(pending.complete(5));
            assertTrue(relay.complete(6));
            assertEquals(6, next.get(2, TimeUnit.SECONDS));
        } finally {
            pending.cancel(false);
            relay.cancel(false);
        }
    }
}
