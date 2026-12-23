package org.zexnocs.teaneko.app.response;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.zexnocs.teaneko.app.response.api.ResponseRegistration;
import org.zexnocs.teaneko.core.actuator.task.KeyedStageQueue;
import org.zexnocs.teaneko.core.actuator.task.TaskStageScanner;
import org.zexnocs.teaneko.core.actuator.task.TaskTestContext;
import org.zexnocs.teaneko.core.actuator.task.api.TaskConfig;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskDuplicateKeyException;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskNoRetryRuntimeException;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskService;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.actuator.task.result.TaskResult;
import org.zexnocs.teaneko.core.cache.interfaces.ICacheService;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 控制过期与解码的先后关系，验证同一登记的不同投递不会互相结束。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class ResponseServiceTest {
    @Test
    void closingDuringRegistrationDoesNotWaitForTheTaskOrLeaveAnOrphan() throws Exception {
        try (var context = TaskTestContext.create();
             var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            context.register(ResponseService.class);
            context.refresh();
            var service = context.getBean(ResponseService.class);
            var registration = new ResponseRegistration<>("正在登记", UUID.randomUUID(), Receipt.class, null);
            var task = spy(TaskConfig.<List<Receipt>>builder()
                    .name("注册期间关闭")
                    .delayDuration(Duration.ofHours(1))
                    .callable(() -> null)
                    .build());
            doAnswer(call -> {
                workers.submit(service::close).get(2, TimeUnit.SECONDS);
                return call.callRealMethod();
            }).when(task).getDelayDuration();
            var result = service.register(registration, task).finish(ignored -> {});
            assertThrows(ExecutionException.class, () -> result.get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void abortBeforeSubscriptionMustNotCancelAnotherTaskWithTheSameKey() throws Exception {
        try (var context = TaskTestContext.create()) {
            context.register(ResponseService.class);
            context.refresh();
            var service = context.getBean(ResponseService.class);
            var tasks = context.getBean(ITaskService.class);
            var registration = new ResponseRegistration<>("冲突登记", UUID.randomUUID(), Receipt.class, null);
            var config = TaskConfig.<List<Receipt>>builder()
                    .name("标识冲突")
                    .delayDuration(Duration.ofHours(1))
                    .callable(() -> null)
                    .build();
            var owner = tasks.subscribeWithFuture(registration.key(), TaskConfig.<Integer>builder()
                    .name("原订阅")
                    .delayDuration(Duration.ofHours(1))
                    .callable(() -> null)
                    .build(), Integer.class).finish();
            var conflict = spy(config);
            doAnswer(call -> {
                service.abort(registration, new IllegalStateException("撤回未完成的登记。"));
                return call.callRealMethod();
            }).when(conflict).getDelayDuration();
            assertThrows(TaskDuplicateKeyException.class, () -> service.register(registration, conflict));
            assertFalse(owner.isDone());
            tasks.complete(registration.key(), new TaskResult<>(true, 8));
            assertEquals(8, owner.get(2, TimeUnit.SECONDS).getResult());
        }
    }

    @Test
    void expiryDoesNotKeepRetryingAnUnfinishedTransport() throws Exception {
        try (var context = TaskTestContext.create(Executors::newSingleThreadExecutor)) {
            context.register(ResponseService.class);
            context.refresh();
            context.getBean(TaskStageScanner.class).init();
            var service = context.getBean(ResponseService.class);
            var logger = context.getBean(ILogger.class);
            var executor = context.getBean(ExecutorService.class);
            var delivery = new CompletableFuture<Void>();
            var registration = new ResponseRegistration<>("未完成的投递", UUID.randomUUID(), Receipt.class, null);
            try {
                var result = service.dispatch(registration, echo -> new TaskFuture<>(logger, "投递", delivery),
                        Duration.ZERO, 3, Duration.ZERO).finish(ignored -> {});
                executor.submit(() -> {}).get(3, TimeUnit.SECONDS);
                context.getBean(ICacheService.class).autoCleanAll(Instant.now().plusSeconds(360));
                var failure = assertThrows(ExecutionException.class, () -> result.get(3, TimeUnit.SECONDS));
                assertInstanceOf(TaskNoRetryRuntimeException.class, failure.getCause());
                assertTrue(delivery.isCancelled());
            } finally {
                delivery.complete(null);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"取消", "超时", "关闭"})
    void withdrawingAResponseAlsoWithdrawsItsTransport(String reason) throws Exception {
        try (var context = TaskTestContext.create(Executors::newSingleThreadExecutor)) {
            context.register(ResponseService.class);
            context.refresh();
            context.getBean(TaskStageScanner.class).init();
            var service = context.getBean(ResponseService.class);
            var logger = context.getBean(ILogger.class);
            var registration = new ResponseRegistration<>("在途投递", UUID.randomUUID(), Receipt.class, null);
            var delivery = new CompletableFuture<Void>();
            var withdrawn = delivery.handle((ignored, error) -> delivery.isCancelled());
            var request = service.dispatch(registration, echo -> new TaskFuture<>(logger, "投递", delivery),
                    Duration.ZERO, 0, Duration.ZERO).finish(ignored -> {});
            try {
                context.getBean(ExecutorService.class).submit(() -> {}).get(2, TimeUnit.SECONDS);
                switch (reason) {
                    case "取消" -> assertTrue(request.cancel(false));
                    case "超时" -> {
                        request.orTimeout(0, TimeUnit.SECONDS);
                        var failure = assertThrows(ExecutionException.class, () -> request.get(2, TimeUnit.SECONDS));
                        assertInstanceOf(TimeoutException.class, failure.getCause());
                    }
                    case "关闭" -> {
                        service.close();
                        service.close();
                        assertTrue(request.isCompletedExceptionally());
                    }
                    default -> fail(reason);
                }
                assertTrue(withdrawn.get(2, TimeUnit.SECONDS));
                if (!reason.equals("关闭")) {
                    var next = service.dispatch(registration, echo -> fail("未到新请求的投递时间。"),
                            Duration.ofHours(1), 0, Duration.ZERO).finish(ignored -> {});
                    assertTrue(next.cancel(false));
                }
            } finally {
                delivery.complete(null);
            }
        }
    }

    @Test
    void aTransportReturnedAfterCloseIsImmediatelyWithdrawn() throws Exception {
        try (var context = TaskTestContext.create(Executors::newSingleThreadExecutor)) {
            context.register(ResponseService.class);
            context.refresh();
            context.getBean(TaskStageScanner.class).init();
            var service = context.getBean(ResponseService.class);
            var logger = context.getBean(ILogger.class);
            var registration = new ResponseRegistration<>("迟到投递", UUID.randomUUID(), Receipt.class, null);
            var entered = new CompletableFuture<Void>();
            var release = new CountDownLatch(1);
            var delivery = new CompletableFuture<Void>();
            try {
                var request = service.dispatch(registration, echo -> {
                    entered.complete(null);
                    try {
                        assertTrue(release.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException interrupted) {
                        // 模拟外部库收到中断后仍返回已经创建的投递句柄。
                        Thread.currentThread().interrupt();
                    }
                    return new TaskFuture<>(logger, "迟到句柄", delivery);
                }, Duration.ZERO, 0, Duration.ZERO).finish(ignored -> {});
                entered.get(2, TimeUnit.SECONDS);
                service.close();
                release.countDown();
                context.getBean(ExecutorService.class).submit(() -> {}).get(2, TimeUnit.SECONDS);
                assertTrue(request.isCompletedExceptionally());
                assertTrue(delivery.isCancelled());
            } finally {
                release.countDown();
                delivery.complete(null);
            }
        }
    }

    @Test
    void aLateTransportWaitingForItsOwnResponseQueueCannotDeadlock() throws Exception {
        try (var context = TaskTestContext.create();
             var queue = new KeyedStageQueue<String>()) {
            context.register(ResponseService.class);
            context.refresh();
            context.getBean(TaskStageScanner.class).init();
            var service = context.getBean(ResponseService.class);
            var logger = context.getBean(ILogger.class);
            var registration = new ResponseRegistration<>("队列投递", UUID.randomUUID(), Receipt.class, null);
            var release = new CompletableFuture<Void>();
            var result = queue.submit("玩家", () -> service.dispatch(registration, echo ->
                    new TaskFuture<>(logger, "等待发送", release).thenCompose(ignored ->
                            queue.submit("玩家", () -> CompletableFuture.completedStage(1))),
                    Duration.ZERO, 0, Duration.ZERO).finish(ignored -> {}));
            release.complete(null);
            var failure = assertThrows(ExecutionException.class, () -> result.toCompletableFuture()
                    .get(2, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, failure.getCause());
            assertEquals(2, queue.submit("玩家", () -> CompletableFuture.completedStage(2))
                    .toCompletableFuture().get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void expiredAttemptCannotClaimAReceiptWhileRetryIsWaitingOnItsTimer() throws Exception {
        try (var context = TaskTestContext.create(Executors::newSingleThreadExecutor)) {
            context.register(ResponseService.class);
            context.refresh();
            context.getBean(TaskStageScanner.class).init();
            var service = context.getBean(ResponseService.class);
            var logger = context.getBean(ILogger.class);
            var executor = context.getBean(ExecutorService.class);
            var sent = new CompletableFuture<String>();
            var registration = new ResponseRegistration<>("等待下次发送", UUID.randomUUID(), Receipt.class, null);
            var result = service.dispatch(registration, echo -> {
                sent.complete(echo);
                return new TaskFuture<>(logger, "已投递", CompletableFuture.completedFuture(null));
            }, Duration.ZERO, 1, Duration.ofHours(1)).finish(ignored -> {});
            try {
                var first = sent.get(2, TimeUnit.SECONDS);
                executor.submit(() -> {}).get(2, TimeUnit.SECONDS);
                context.getBean(ICacheService.class).autoCleanAll(Instant.now().plusSeconds(360));
                var old = spy(new ResponseData(true, first, List.of(Map.of("number", 1))));
                service.onResponseEvent(new ResponseEvent(old, ResponseData.class));
                assertFalse(result.isDone());
                verify(old, never()).getRawData();
            } finally {
                result.cancel(false);
            }
        }
    }

    @Test
    void aLateDecodingFailureCannotAbortTheRetryThatAlreadyStarted() throws Exception {
        try (var context = TaskTestContext.create(Executors::newSingleThreadExecutor)) {
            context.register(ResponseService.class);
            context.refresh();
            context.getBean(TaskStageScanner.class).init();
            var service = context.getBean(ResponseService.class);
            var logger = context.getBean(ILogger.class);
            var executor = context.getBean(ExecutorService.class);
            var attempts = new LinkedBlockingQueue<String>();
            var retried = new CompletableFuture<String>();
            var registration = new ResponseRegistration<>("延迟解码", UUID.randomUUID(), Receipt.class, null);
            var result = service.dispatch(registration, echo -> {
                attempts.add(echo);
                return new TaskFuture<>(logger, "平台投递", CompletableFuture.completedFuture(null));
            }, Duration.ZERO, 1, Duration.ZERO).finish();
            var firstEcho = attempts.poll(3, TimeUnit.SECONDS);
            assertNotNull(firstEcho);
            executor.submit(() -> {}).get(3, TimeUnit.SECONDS);

            var old = spy(new ResponseData(true, firstEcho, List.of(Map.of("number", "不可转换"))));
            doAnswer(call -> {
                context.getBean(ICacheService.class).autoCleanAll(Instant.now().plusSeconds(360));
                var next = attempts.poll(3, TimeUnit.SECONDS);
                assertNotNull(next);
                retried.complete(next);
                executor.submit(() -> {}).get(3, TimeUnit.SECONDS);
                return call.callRealMethod();
            }).when(old).getRawData();
            service.onResponseEvent(new ResponseEvent(old, ResponseData.class));
            assertFalse(result.isDone());

            var secondEcho = retried.get(3, TimeUnit.SECONDS);
            assertNotEquals(firstEcho, secondEcho);
            var current = new ResponseData(true, secondEcho, List.of(Map.of("number", 2)));
            service.onResponseEvent(new ResponseEvent(current, ResponseData.class));
            assertEquals(List.of(new Receipt(2)), result.get(3, TimeUnit.SECONDS).getResult());
        }
    }

    /**
     * 为两次响应提供明确的整数解码边界。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Receipt(int number) {
    }
}
