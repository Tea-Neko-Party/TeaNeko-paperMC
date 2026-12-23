package org.zexnocs.teaneko.core.actuator.task;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.zexnocs.teaneko.core.actuator.task.api.TaskConfig;
import org.zexnocs.teaneko.core.actuator.task.api.TaskRegistration;
import org.zexnocs.teaneko.core.actuator.task.api.TaskRetryStrategy;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskExpirationException;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskNotFoundException;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskExecuteService;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskRetryService;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskService;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.actuator.task.result.TaskResult;
import org.zexnocs.teaneko.core.cache.interfaces.ICacheService;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 验证任务实际入队、阶段准备、重试与调用方收到的完成结果。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.5
 * @version MC-1.0.0
 */
class TaskTest {
    @Test
    void replaceableExecutorOnlyNeedsToReturnTheAttemptResult() throws Exception {
        try (var context = TaskTestContext.create()) {
            var attempts = new AtomicInteger();
            context.registerBean(ITaskExecuteService.class, () -> task -> {
                int number = attempts.incrementAndGet();
                return CompletableFuture.completedFuture(new TaskResult<>(number == 2, number));
            }, definition -> definition.setPrimary(true));
            context.refresh();
            var tasks = context.getBean(ITaskService.class);
            var config = TaskConfig.<Integer>builder()
                    .name("替换单次执行器")
                    .callable(() -> null)
                    .maxRetries(1)
                    .retryStrategy(TaskRetryStrategy.ALWAYS_RETRY)
                    .build();
            var result = tasks.subscribeWithFuture(config, Integer.class).finish().get(3, TimeUnit.SECONDS);
            assertEquals(2, result.getResult());
            assertEquals(2, attempts.get());
        }
    }

    @Test
    void stageLookupFailureCompletesTheSubscriptionAndReleasesTheKey() throws Exception {
        try (var context = TaskTestContext.create()) {
            context.refresh();
            var tasks = context.getBean(ITaskService.class);
            var key = UUID.randomUUID();
            var attempts = new AtomicInteger();
            var config = TaskConfig.<Boolean>builder()
                    .name("阶段未就绪")
                    .callable(() -> new TaskResult<>(true, attempts.incrementAndGet() == 1))
                    .build();

            var failed = tasks.subscribeWithFuture(key, config, Boolean.class).finish();
            var error = assertThrows(ExecutionException.class, () -> failed.get(3, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, error.getCause());
            assertEquals(0, attempts.get());

            context.getBean(TaskStageScanner.class).init();
            var result = tasks.subscribeWithFuture(key, config, Boolean.class).finish().get(3, TimeUnit.SECONDS);
            assertTrue(result.getResult());
            assertEquals(1, attempts.get());
        }
    }

    @Test
    void rejectedResultKeepsTheSubscriptionAndTerminalFailureReleasesItsKey() throws Exception {
        try (var context = TaskTestContext.create()) {
            context.refresh();
            var tasks = context.getBean(ITaskService.class);
            var key = UUID.randomUUID();
            var config = TaskConfig.<String>builder()
                    .name("外部回执")
                    .taskStages(List.of())
                    .callable(() -> null)
                    .build();
            var pending = tasks.subscribeWithFuture(key, config, String.class).finish();
            assertThrows(ClassCastException.class, () -> tasks.complete(key, new TaskResult<>(true, 1)));
            assertFalse(pending.isDone());
            var cause = new IllegalArgumentException("终止订阅");
            tasks.forceCompleteExceptionally(key, cause);
            var failure = assertThrows(ExecutionException.class, () -> pending.get(3, TimeUnit.SECONDS));
            assertSame(cause, failure.getCause());
            assertThrows(TaskNotFoundException.class, () -> tasks.completeExceptionally(key, cause));

            var next = tasks.subscribeWithFuture(key, config, String.class).finish();
            var response = new TaskResult<>(true, "有效回执");
            assertTrue(tasks.complete(key, response));
            assertSame(response, next.get(3, TimeUnit.SECONDS));
        }
    }

    @Test
    void earlyNegativeRepliesRetryOnlyAfterTheActiveStageHasExited() throws Exception {
        try (var context = TaskTestContext.create()) {
            context.refresh();
            var tasks = context.getBean(ITaskService.class);
            var key = UUID.randomUUID();
            var calls = new ConcurrentLinkedQueue<String>();
            var config = TaskConfig.<String>builder()
                    .name("投递期间收到失败回执")
                    .maxRetries(2)
                    .retryStrategy(TaskRetryStrategy.ALWAYS_RETRY)
                    .taskStages(List.of(chain -> {
                        int retry = chain.getCurrentRetryCount();
                        calls.add("进入" + retry);
                        try {
                            if (retry == 0) {
                                assertFalse(tasks.complete(key, new TaskResult<>(false, "稍后再试")));
                                return null;
                            }
                            if (retry == 1) {
                                assertFalse(tasks.completeExceptionally(key, new IOException("投递失败")));
                                return null;
                            }
                            return chain.next();
                        } finally {
                            calls.add("退出" + retry);
                        }
                    }))
                    .callable(() -> new TaskResult<>(true, "完成"))
                    .build();
            var result = tasks.subscribeWithFuture(key, config, String.class).finish().get(3, TimeUnit.SECONDS);
            assertEquals("完成", result.getResult());
            assertEquals(List.of("进入0", "退出0", "进入1", "退出1", "进入2", "退出2"), List.copyOf(calls));
        }
    }

    @Test
    void explicitStagesWrapEachAttemptAndPropagateCheckedFailures() throws Exception {
        try (var context = TaskTestContext.create()) {
            context.refresh();
            var calls = new ConcurrentLinkedQueue<String>();
            var config = TaskConfig.<String>builder()
                    .name("阶段扩展")
                    .taskStages(List.of(
                            chain -> {
                                var retry = chain.getCurrentRetryCount();
                                calls.add("进入" + retry);
                                try {
                                    return chain.next();
                                } finally {
                                    calls.add("退出" + retry);
                                }
                            },
                            chain -> {
                                if (chain.getCurrentRetryCount() == 0) {
                                    throw new IOException("首次阶段失败");
                                }
                                return chain.next();
                            }))
                    .callable(() -> {
                        calls.add("执行");
                        return new TaskResult<>(true, "完成");
                    })
                    .maxRetries(1)
                    .retryStrategy(TaskRetryStrategy.ONLY_EXCEPTION)
                    .build();

            var tasks = context.getBean(ITaskService.class);
            var result = tasks.subscribeWithFuture(config, String.class).finish().get(3, TimeUnit.SECONDS);
            assertEquals("完成", result.getResult());
            assertEquals(List.of("进入0", "退出0", "进入1", "执行", "退出1"), List.copyOf(calls));
        }
    }

    @Test
    void succeedsAfterScheduledRetryAndCompletesTheOriginalChain() throws Exception {
        try (var context = TaskTestContext.create()) {
            context.refresh();
            context.getBean(TaskStageScanner.class).init();
            var attempts = new AtomicInteger();
            var config = TaskConfig.<Integer>builder()
                    .name("重试后完成")
                    .callable(() -> {
                        int attempt = attempts.incrementAndGet();
                        return new TaskResult<>(attempt == 2, attempt);
                    })
                    .delayDuration(Duration.ofMillis(1))
                    .maxRetries(1)
                    .retryStrategy(TaskRetryStrategy.ALWAYS_RETRY)
                    .retryInterval(Duration.ofMillis(1))
                    .build();
            var tasks = context.getBean(ITaskService.class);
            var result = tasks.subscribeWithFuture(config, Integer.class).finish().get(3, TimeUnit.SECONDS);
            assertTrue(result.isSuccess());
            assertEquals(2, result.getResult());
            assertEquals(2, attempts.get());
        }
    }

    @Test
    void immediateRetryResultsDrainWithoutStackingCompletionCallbacks() throws Exception {
        try (var context = TaskTestContext.create()) {
            int limit = 4096;
            var attempts = new AtomicInteger();
            context.registerBean(ITaskExecuteService.class, () -> task -> {
                int attempt = attempts.incrementAndGet();
                return CompletableFuture.completedFuture(new TaskResult<>(attempt == limit, attempt));
            }, definition -> definition.setPrimary(true));
            context.refresh();
            var config = TaskConfig.<Integer>builder()
                    .name("同步完成的重试")
                    .callable(() -> null)
                    .maxRetries(limit - 1)
                    .build();
            var result = context.getBean(ITaskService.class).subscribeWithFuture(config, Integer.class)
                    .finish().get(3, TimeUnit.SECONDS);
            assertEquals(limit, result.getResult());
            assertEquals(limit, attempts.get());
        }
    }

    @Test
    void cancellingDelayedWorkReleasesItsKeyBeforeTheNextRequest() throws Exception {
        try (var context = TaskTestContext.create()) {
            context.refresh();
            var tasks = context.getBean(ITaskService.class);
            var key = UUID.randomUUID();
            var delayed = TaskConfig.<Integer>builder()
                    .name("取消延迟任务")
                    .delayDuration(Duration.ofHours(1))
                    .callable(() -> fail("撤销的任务不应执行"))
                    .build();
            var first = tasks.subscribeWithFuture(key, delayed, Integer.class).finish(ignored -> {});
            var replacement = first.handle((result, failure) -> {
                assertInstanceOf(CancellationException.class, failure);
                return tasks.subscribeWithFuture(key, delayed, Integer.class).finish();
            });
            assertTrue(first.cancel(false));
            var next = replacement.get(2, TimeUnit.SECONDS);
            assertTrue(tasks.complete(key, new TaskResult<>(true, 2)));
            assertEquals(2, next.get(2, TimeUnit.SECONDS).getResult());
        }
    }

    @Test
    void aThrowingRetryPolicyCannotStrandAnAsynchronousFailure() throws Exception {
        try (var context = TaskTestContext.create()) {
            var policy = mock(ITaskRetryService.class);
            var failure = new IllegalStateException("重试策略不可用。");
            when(policy.shouldRetry(any(), any(Throwable.class))).thenThrow(failure);
            context.registerBean(ITaskRetryService.class, () -> policy, definition -> definition.setPrimary(true));
            context.refresh();
            var tasks = context.getBean(ITaskService.class);
            var key = UUID.randomUUID();
            var config = TaskConfig.<Integer>builder()
                    .name("重试策略失败")
                    .taskStages(List.of())
                    .callable(() -> {
                        throw new IOException("首次执行失败。");
                    }).build();
            var first = tasks.subscribeWithFuture(key, config, Integer.class).finish(ignored -> {});
            var thrown = assertThrows(ExecutionException.class, () -> first.get(2, TimeUnit.SECONDS));
            assertSame(failure, thrown.getCause());
            var next = tasks.subscribeWithFuture(key, config, Integer.class).finish(ignored -> {});
            assertThrows(ExecutionException.class, () -> next.get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void failedBindingReleasesTheKeyAndAStaleTokenCannotCompleteItsReplacement() throws Exception {
        try (var context = TaskTestContext.create()) {
            context.refresh();
            var tasks = context.getBean(ITaskService.class);
            var key = UUID.randomUUID();
            var tokens = new ArrayList<TaskRegistration>();
            var delayed = TaskConfig.<Integer>builder()
                    .name("绑定平台回执")
                    .delayDuration(Duration.ofHours(1))
                    .callable(() -> fail("绑定失败的任务不应执行。"))
                    .build();
            var cause = new IllegalStateException("绑定失败。");
            assertSame(cause, assertThrows(IllegalStateException.class,
                    () -> tasks.subscribeWithFuture(key, delayed, Integer.class, token -> {
                        tokens.add(token);
                        throw cause;
                    })));
            var next = tasks.subscribeWithFuture(key, delayed, Integer.class, tokens::add).finish();
            assertEquals(2, tokens.size());
            assertFalse(tasks.complete(tokens.getFirst(), new TaskResult<>(true, 1)));
            assertFalse(tasks.forceCompleteExceptionally(tokens.getFirst(), cause));
            assertFalse(next.isDone());
            assertTrue(tasks.complete(tokens.getLast(), new TaskResult<>(true, 2)));
            assertEquals(2, next.get(2, TimeUnit.SECONDS).getResult());
        }
    }

    @Test
    void closingEndsDelayedAndWaitingWorkBeforeCompletionCallbacksCanRegisterMore() throws Exception {
        try (var context = TaskTestContext.create()) {
            context.refresh();
            var tasks = context.getBean(ITaskService.class);
            var entered = new CompletableFuture<Void>();
            var waiting = TaskConfig.<Void>builder()
                    .name("等待外部响应")
                    .taskStages(List.of())
                    .callable(() -> {
                        entered.complete(null);
                        return null;
                    }).build();
            var delayed = TaskConfig.<Void>builder()
                    .name("关闭前提交的延迟任务")
                    .delayDuration(Duration.ofHours(1))
                    .callable(() -> fail("关闭后不能执行任务"))
                    .build();
            var first = tasks.subscribeWithFuture(waiting, Void.class).finish(ignored -> {});
            var second = tasks.subscribeWithFuture(delayed, Void.class).finish(ignored -> {});
            var callback = first.handle((result, failure) -> {
                assertInstanceOf(CancellationException.class, failure);
                return assertThrows(IllegalStateException.class, () -> tasks.subscribeWithFuture(delayed, Void.class));
            });
            entered.get(3, TimeUnit.SECONDS);
            context.close();
            assertTrue(first.isCompletedExceptionally());
            assertTrue(second.isCompletedExceptionally());
            callback.get(3, TimeUnit.SECONDS);
        }
    }

    @Test
    void retryUsesTheOriginalSubmissionScopeInsteadOfTheReceiptCallback() throws Exception {
        try (var context = TaskTestContext.create(Executors::newSingleThreadExecutor)) {
            context.refresh();
            var tasks = context.getBean(ITaskService.class);
            var executor = context.getBean(ExecutorService.class);
            var scope = new TaskScope<String>();
            for (var origin : List.of("发送", "独立请求")) {
                var key = UUID.randomUUID();
                var entered = new CompletableFuture<Void>();
                var config = TaskConfig.<String>builder()
                        .name("回执触发的重试")
                        .taskStages(List.of())
                        .maxRetries(1)
                        .callable(() -> {
                            if (entered.complete(null)) {
                                return null;
                            }
                            return new TaskResult<>(true, scope.orElse("独立请求"));
                        })
                        .build();
                var result = origin.equals("发送")
                        ? scope.where(origin)
                                .call(() -> tasks.subscribeWithFuture(key, config, String.class))
                        : tasks.subscribeWithFuture(key, config, String.class);
                var future = result.finish();
                entered.get(3, TimeUnit.SECONDS);
                executor.submit(() -> {}).get(3, TimeUnit.SECONDS);
                scope.where("平台回执").run(() ->
                        tasks.complete(key, new TaskResult<>(false, "再次投递")));
                assertEquals(origin, future.get(3, TimeUnit.SECONDS).getResult());
            }
        }
    }

    @Test
    void foreignReceiptRestoresBothSubscriptionAndObserverScopes() throws Exception {
        try (var context = TaskTestContext.create(); var worker = Executors.newSingleThreadExecutor()) {
            var branch = new TaskScope<String>();
            var policy = mock(ITaskRetryService.class);
            var policyScope = new CompletableFuture<String>();
            when(policy.shouldRetry(any(), ArgumentMatchers.<ITaskResult<?>>any())).thenAnswer(invocation -> {
                policyScope.complete(branch.orElse("空"));
                return false;
            });
            context.registerBean(ITaskRetryService.class, () -> policy, definition -> definition.setPrimary(true));
            context.refresh();
            var tasks = context.getBean(ITaskService.class);
            var key = UUID.randomUUID();
            var entered = new CompletableFuture<Void>();
            var config = TaskConfig.<String>builder()
                    .name("等待第三方回执")
                    .taskStages(List.of())
                    .callable(() -> {
                        entered.complete(null);
                        return null;
                    })
                    .build();
            var task = branch.where("发送").call(() -> tasks.subscribeWithFuture(key, config, String.class));
            var result = task.thenApply(ignored -> branch.orElse("空")).finish();
            var other = branch.where("独立观察").call(() ->
                    task.thenApply(ignored -> branch.orElse("空")).finish());
            var terminal = task.finish().thenApply(ignored -> branch.orElse("空"));
            var decoded = new CompletableFuture<String>();
            var response = spy(new TaskResult<>(true, "成功"));
            doAnswer(call -> {
                decoded.complete(branch.orElse("空"));
                return call.callRealMethod();
            }).when(response).getResult();
            entered.get(2, TimeUnit.SECONDS);
            var caller = worker.submit(() -> branch.where("外部线程").call(() -> {
                tasks.complete(key, response);
                return branch.orElse("空");
            }));
            assertEquals("外部线程", caller.get(2, TimeUnit.SECONDS));
            assertEquals("发送", result.get(2, TimeUnit.SECONDS));
            assertEquals("独立观察", other.get(2, TimeUnit.SECONDS));
            assertEquals("发送", decoded.get(2, TimeUnit.SECONDS));
            assertEquals("发送", policyScope.get(2, TimeUnit.SECONDS));
            assertEquals("发送", terminal.get(2, TimeUnit.SECONDS));
            assertEquals("空", worker.submit(() -> branch.orElse("空")).get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void failedExternalCompositionAndTerminalCallbackCarryTheRegistrationScope() throws Exception {
        try (var worker = Executors.newSingleThreadExecutor()) {
            var branch = new TaskScope<String>();
            var first = new CompletableFuture<Integer>();
            var second = new CompletableFuture<String>();
            var observed = new CompletableFuture<String>();
            var completion = new CompletableFuture<String>();
            var errorHandler = new CompletableFuture<String>();
            var chain = branch.where("指令").call(() ->
                    new TaskFuture<>(mock(ILogger.class), "第三方阶段", first)
                            .thenCompose(ignored -> {
                                observed.complete(branch.orElse("空"));
                                return second;
                            })
                            .whenComplete((ignored, failure) -> completion.complete(branch.orElse("空"))));
            var terminal = chain.finish(failure -> errorHandler.complete(branch.orElse("空")));
            var recovered = chain.exceptionally(failure -> branch.orElse("空")).finish();
            var clean = new TaskFuture<>(mock(ILogger.class), "独立请求", second)
                    .handle((value, failure) -> branch.orElse("空")).finish();
            var cause = new IOException("外部调用失败");
            worker.submit(() -> branch.where("外部线程").run(() -> {
                first.complete(1);
                second.completeExceptionally(cause);
            })).get(2, TimeUnit.SECONDS);
            assertSame(cause, assertThrows(ExecutionException.class,
                    () -> terminal.get(2, TimeUnit.SECONDS)).getCause());
            assertEquals("指令", observed.get(2, TimeUnit.SECONDS));
            assertEquals("指令", completion.get(2, TimeUnit.SECONDS));
            assertEquals("指令", errorHandler.get(2, TimeUnit.SECONDS));
            assertEquals("指令", recovered.get(2, TimeUnit.SECONDS));
            assertEquals("空", clean.get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void anAttemptMustStillOwnItsCredentialWhenDecodedDataIsCommitted() throws Exception {
        try (var context = TaskTestContext.create(Executors::newSingleThreadExecutor)) {
            context.refresh();
            var tasks = context.getBean(ITaskService.class);
            var executor = context.getBean(ExecutorService.class);
            var subscription = new CompletableFuture<TaskRegistration>();
            var config = TaskConfig.<Integer>builder()
                    .name("解码期间超时")
                    .taskStages(List.of())
                    .maxRetries(1)
                    .expirationDuration(Duration.ofSeconds(30))
                    .retryInterval(Duration.ofHours(1))
                    .callable(() -> null)
                    .build();
            var result = tasks.subscribeWithFuture(UUID.randomUUID(), config, Integer.class, subscription::complete)
                    .finish(ignored -> {});
            try {
                executor.submit(() -> {}).get(2, TimeUnit.SECONDS);
                var owner = subscription.get(2, TimeUnit.SECONDS);
                var first = tasks.currentAttempt(owner);
                assertNotNull(first);
                assertThrows(ClassCastException.class,
                        () -> tasks.complete(first, new TaskResult<>(true, "错误的结果类型")));
                assertSame(first, tasks.currentAttempt(owner));
                var old = spy(new TaskResult<>(true, 1));
                doAnswer(call -> {
                    context.getBean(ICacheService.class).autoCleanAll(Instant.now().plusSeconds(60));
                    return call.callRealMethod();
                }).when(old).getResult();
                assertFalse(tasks.complete(first, old));
                assertFalse(tasks.forceCompleteExceptionally(first, new IOException("上一轮回执迟到")));
                assertFalse(result.isDone());
                var current = tasks.currentAttempt(owner);
                assertNotNull(current);
                assertNotSame(first, current);
                assertTrue(tasks.complete(current, new TaskResult<>(true, 2)));
                assertEquals(2, result.get(2, TimeUnit.SECONDS).getResult());
                assertNull(tasks.currentAttempt(owner));
            } finally {
                result.cancel(false);
            }
        }
    }

    @Test
    void earlyRetryableReceiptCannotDisableTheExecutingAttemptsDeadline() throws Exception {
        try (var context = TaskTestContext.create()) {
            var executing = new CompletableFuture<ITaskResult<?>>();
            context.registerBean(ITaskExecuteService.class, () -> task -> executing,
                    definition -> definition.setPrimary(true));
            context.refresh();
            var tasks = context.getBean(ITaskService.class);
            var subscription = new CompletableFuture<TaskRegistration>();
            var config = TaskConfig.<Integer>builder()
                    .name("提前收到失败回执但投递未退出")
                    .callable(() -> null)
                    .maxRetries(1)
                    .expirationDuration(Duration.ofSeconds(30))
                    .build();
            var result = tasks.subscribeWithFuture(UUID.randomUUID(), config, Integer.class, subscription::complete)
                    .finish(ignored -> {});
            var owner = subscription.get(2, TimeUnit.SECONDS);
            var attempt = tasks.currentAttempt(owner);
            assertNotNull(attempt);
            assertFalse(tasks.complete(attempt, new TaskResult<>(false, 1)));
            assertFalse(result.isDone());
            context.getBean(ICacheService.class).autoCleanAll(Instant.now().plusSeconds(60));
            var failure = assertThrows(ExecutionException.class, () -> result.get(2, TimeUnit.SECONDS));
            assertInstanceOf(TaskExpirationException.class, failure.getCause());
            assertTrue(executing.isCancelled());
            assertNull(tasks.currentAttempt(owner));
        }
    }

    @Test
    void resultProducedOnAForeignExecutorIsReadInTheSubmissionContext() throws Exception {
        try (var context = TaskTestContext.create(); var worker = Executors.newSingleThreadExecutor()) {
            var executing = new CompletableFuture<ITaskResult<?>>();
            context.registerBean(ITaskExecuteService.class, () -> task -> executing,
                    definition -> definition.setPrimary(true));
            context.refresh();
            var branch = new TaskScope<String>();
            var tasks = context.getBean(ITaskService.class);
            var config = TaskConfig.<Integer>builder()
                    .name("外部执行器返回结果")
                    .callable(() -> null)
                    .build();
            var response = spy(new TaskResult<>(true, 1));
            var reader = new CompletableFuture<String>();
            doAnswer(call -> {
                reader.complete(branch.orElse("空"));
                return call.callRealMethod();
            }).when(response).getResult();
            var result = branch.where("提交").call(() -> tasks.subscribeWithFuture(config, Integer.class)).finish();
            var source = worker.submit(() -> branch.where("平台").call(() -> {
                executing.complete(response);
                return branch.orElse("空");
            }));
            assertSame(response, result.get(2, TimeUnit.SECONDS));
            assertEquals("提交", reader.get(2, TimeUnit.SECONDS));
            assertEquals("平台", source.get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void composedTaskReturningAQueuedStageRetainsTheWaitThroughFinish() {
        try (var first = new KeyedStageQueue<String>(); var second = new KeyedStageQueue<Integer>()) {
            var gate = new CompletableFuture<Integer>();
            var input = new TaskFuture<>(mock(ILogger.class), "外部结果", gate);
            var blocked = new AtomicInteger();
            var result = first.submit("玩家", () -> second.submit(1, () -> input.thenCompose(value ->
                    first.submit("玩家", () -> {
                        blocked.incrementAndGet();
                        return CompletableFuture.completedStage(value);
                    })).thenApply(value -> value + 1).finish(ignored -> {})));
            gate.complete(1);
            var failure = assertThrows(ExecutionException.class,
                    () -> result.toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, failure.getCause());
            assertEquals(0, blocked.get());
        }
    }

    @Test
    void cancellingTheComposedTaskSkipsItsActionAndEndsItsDependents() {
        var input = new CompletableFuture<Integer>();
        var calls = new AtomicInteger();
        var composed = new TaskFuture<>(mock(ILogger.class), "待组合", input).thenCompose(value -> {
            calls.incrementAndGet();
            return CompletableFuture.completedStage(value);
        });
        var dependent = composed.thenApply(value -> value + 1).finish(ignored -> {});
        var result = composed.finish(ignored -> {});
        assertTrue(result.cancel(false));
        input.complete(1);
        assertTrue(input.isDone());
        assertFalse(input.isCancelled());
        assertEquals(0, calls.get());
        var error = assertThrows(ExecutionException.class, () -> dependent.get(2, TimeUnit.SECONDS));
        assertInstanceOf(CancellationException.class, error.getCause());
    }

    @ParameterizedTest
    @ValueSource(strings = {"取消", "超时", "过期", "关闭"})
    void withdrawnSubscriptionsInterruptTheirWorkerAndKeepTheOriginalCause(String reason) throws Exception {
        try (var context = TaskTestContext.create()) {
            context.refresh();
            var tasks = context.getBean(TaskService.class);
            var entered = new CompletableFuture<Void>();
            var interrupted = new CompletableFuture<Void>();
            var release = new CountDownLatch(1);
            var config = TaskConfig.<Void>builder()
                    .name("可中断的外部调用")
                    .expirationDuration(Duration.ofSeconds(30))
                    .taskStages(List.of())
                    .callable(() -> {
                        entered.complete(null);
                        try {
                            release.await(10, TimeUnit.SECONDS);
                        } catch (InterruptedException failure) {
                            interrupted.complete(null);
                            throw failure;
                        }
                        return null;
                    })
                    .build();
            var result = tasks.subscribeWithFuture(config, Void.class).finish(ignored -> {});
            try {
                entered.get(2, TimeUnit.SECONDS);
                switch (reason) {
                    case "取消" -> assertTrue(result.cancel(false));
                    case "超时" -> result.orTimeout(0, TimeUnit.SECONDS);
                    case "过期" -> context.getBean(ICacheService.class).autoCleanAll(Instant.now().plusSeconds(60));
                    case "关闭" -> tasks.close();
                    default -> fail(reason);
                }
                if (reason.equals("取消") || reason.equals("关闭")) {
                    assertThrows(CancellationException.class, () -> result.get(2, TimeUnit.SECONDS));
                } else {
                    var failure = assertThrows(ExecutionException.class, () -> result.get(2, TimeUnit.SECONDS));
                    assertEquals(reason.equals("过期") ? TaskExpirationException.class : TimeoutException.class,
                            failure.getCause().getClass());
                }
                interrupted.get(2, TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void anExecutorCancellationCannotTriggerAnotherAttempt() {
        try (var context = TaskTestContext.create()) {
            var attempts = new AtomicInteger();
            context.registerBean(ITaskExecuteService.class, () -> task -> {
                attempts.incrementAndGet();
                var result = new CompletableFuture<ITaskResult<?>>();
                result.cancel(false);
                return result;
            }, definition -> definition.setPrimary(true));
            context.refresh();
            var config = TaskConfig.<Void>builder().name("外部执行器取消")
                    .callable(() -> null)
                    .maxRetries(2)
                    .retryInterval(Duration.ZERO)
                    .retryStrategy(TaskRetryStrategy.ALWAYS_RETRY)
                    .build();
            var result = context.getBean(ITaskService.class).subscribeWithFuture(config, Void.class)
                    .finish(ignored -> {});
            assertTrue(result.isCancelled());
            assertEquals(1, attempts.get());
        }
    }

    @Test
    void closingCompletesAllSubscriptionsEvenIfAnExecutorCannotCancelItsAttempt() {
        try (var context = TaskTestContext.create()) {
            var rejected = new IllegalStateException("外部执行器撤销异常。");
            var first = new CompletableFuture<ITaskResult<?>>() {
                @Override
                public boolean cancel(boolean mayInterruptIfRunning) {
                    throw rejected;
                }
            };
            var second = new CompletableFuture<ITaskResult<?>>();
            var submitted = new AtomicInteger();
            context.registerBean(ITaskExecuteService.class,
                    () -> task -> submitted.getAndIncrement() == 0 ? first : second,
                    definition -> definition.setPrimary(true));
            context.refresh();
            var tasks = context.getBean(TaskService.class);
            var config = TaskConfig.<Void>builder().name("替换执行器关闭").callable(() -> null).build();
            var one = tasks.subscribeWithFuture(config, Void.class).finish();
            var two = tasks.subscribeWithFuture(config, Void.class).finish();
            try {
                tasks.close();
                assertTrue(one.isCancelled());
                assertTrue(two.isCancelled());
                assertTrue(second.isCancelled());
                verify(context.getBean(ILogger.class)).errorWithReport(anyString(), anyString(), same(rejected));
            } finally {
                first.complete(null);
                second.complete(null);
            }
        }
    }

    @Test
    void aStageThatConsumesTheInterruptCannotContinueIntoTheTaskBody() throws Exception {
        try (var context = TaskTestContext.create(Executors::newSingleThreadExecutor)) {
            context.refresh();
            var service = context.getBean(ITaskService.class);
            var started = new CompletableFuture<Void>();
            var release = new CountDownLatch(1);
            var actions = new AtomicInteger();
            var config = TaskConfig.<Void>builder()
                    .name("中断后继续调用下一阶段")
                    .taskStages(List.of(chain -> {
                        started.complete(null);
                        try {
                            assertTrue(release.await(5, TimeUnit.SECONDS));
                        } catch (InterruptedException consumed) {
                            // 模拟外部阶段处理了中断，随后仍按原计划调用 next。
                        }
                        return chain.next();
                    }))
                    .callable(() -> {
                        actions.incrementAndGet();
                        return null;
                    }).build();
            var result = service.subscribeWithFuture(config, Void.class).finish();
            try {
                started.get(2, TimeUnit.SECONDS);
                assertTrue(result.cancel(false));
                release.countDown();
                context.getBean(ExecutorService.class).submit(() -> {}).get(2, TimeUnit.SECONDS);
                assertEquals(0, actions.get());
            } finally {
                release.countDown();
            }
        }
    }
}
