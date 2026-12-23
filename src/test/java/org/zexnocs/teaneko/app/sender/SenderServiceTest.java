package org.zexnocs.teaneko.app.sender;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.zexnocs.teaneko.app.client.api.IClient;
import org.zexnocs.teaneko.app.response.ResponseData;
import org.zexnocs.teaneko.app.response.ResponseEvent;
import org.zexnocs.teaneko.app.response.ResponseService;
import org.zexnocs.teaneko.app.response.api.ResponseRegistration;
import org.zexnocs.teaneko.app.response.exception.ResponseEchoDuplicateException;
import org.zexnocs.teaneko.app.sender.api.ISendData;
import org.zexnocs.teaneko.app.sender.api.ISendTransport;
import org.zexnocs.teaneko.app.sender.api.SentEvent;
import org.zexnocs.teaneko.core.actuator.task.KeyedStageQueue;
import org.zexnocs.teaneko.core.actuator.task.TaskScope;
import org.zexnocs.teaneko.core.actuator.task.TaskStageScanner;
import org.zexnocs.teaneko.core.actuator.task.TaskTestContext;
import org.zexnocs.teaneko.core.actuator.task.api.TaskConfig;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskDuplicateKeyException;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.event.EventService;
import org.zexnocs.teaneko.core.event.core.EventHandlerScanner;
import org.zexnocs.teaneko.core.event.core.EventScanner;
import org.zexnocs.teaneko.core.event.interfaces.IEventService;
import org.zexnocs.teaneko.core.scanner.ClassScanner;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 通过真实任务、事件、响应监听器验证平台请求的生命周期，不依赖外部消息服务器。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class SenderServiceTest {
    private AnnotationConfigApplicationContext context;
    private SenderService sender;
    private ResponseService responses;
    private IEventService events;

    @BeforeEach
    void start() {
        context = TaskTestContext.create();
        AutoConfigurationPackages.register(context,
                SentEvent.class.getPackageName(), ResponseEvent.class.getPackageName());
        context.register(ClassScanner.class, EventScanner.class, EventHandlerScanner.class,
                EventService.class, ResponseService.class, SenderService.class);
        context.refresh();
        context.getBean(TaskStageScanner.class).init();
        context.getBean(EventScanner.class).init();
        context.getBean(EventHandlerScanner.class).init();
        sender = context.getBean(SenderService.class);
        responses = context.getBean(ResponseService.class);
        events = context.getBean(IEventService.class);
    }

    @AfterEach
    void stop() {
        context.close();
    }

    @Test
    void sendsOnlyWireFieldsOnceAndDecodesWithThePlatformMapper() throws Exception {
        var payload = new CompletableFuture<String>();
        var client = mock(IClient.class, CALLS_REAL_METHODS);
        doAnswer(call -> {
            payload.complete(call.getArgument(0, String.class));
            return null;
        }).when(client).send(anyString());
        var request = spy(new MessageRequest(client));
        var result = sender.send(request, Duration.ZERO, 0, Duration.ZERO).finish();
        var json = JsonMapper.builder().build();
        var delivered = json.readTree(payload.get(3, TimeUnit.SECONDS));
        var echo = delivered.get("echo").asString();
        assertNotEquals(request.getEcho(), echo);
        assertEquals(json.valueToTree(Map.of("echo", echo, "text", "消息")), delivered);
        var response = new ResponseData(true, echo, List.of(Map.of("message_id", 42)));
        events.pushEventWithFuture(new ResponseEvent(response, ResponseData.class)).finish().get(3, TimeUnit.SECONDS);
        var received = result.get(3, TimeUnit.SECONDS);
        assertTrue(received.isSuccess());
        assertEquals(List.of(new Receipt(42)), received.getResult());
        verify(request).toSendString();
    }

    @Test
    void duplicateDoesNotSerializeOrDisplaceTheFirstRequestAndCancellationReleasesItsEcho() throws Exception {
        var delivered = new CompletableFuture<String>();
        var request = spy(new MessageRequest(data -> delivered.complete(data.getEcho())));
        var first = sender.send(request, Duration.ofMinutes(1), 0, Duration.ZERO).finish();
        assertThrows(ResponseEchoDuplicateException.class,
                () -> sender.send(request, Duration.ZERO, 0, Duration.ZERO));
        assertFalse(first.isDone());
        var replacement = first.handle((ignored, failure) -> {
            assertInstanceOf(CancellationException.class, failure);
            return sender.send(request, Duration.ZERO, 0, Duration.ZERO).finish();
        });
        assertTrue(first.cancel(false));
        var next = replacement.get(2, TimeUnit.SECONDS);
        var response = new ResponseData(true, delivered.get(3, TimeUnit.SECONDS), List.of());
        responses.onResponseEvent(new ResponseEvent(response, ResponseData.class));
        assertEquals(List.of(), next.get(3, TimeUnit.SECONDS).getResult());
        verify(request, never()).toSendString();
    }

    @Test
    void returnsTransportFailureAndAllowsAnImmediateRetryByTheCaller() throws Exception {
        var failure = new IllegalStateException("投递失败");
        var sends = new AtomicInteger();
        var request = new MessageRequest(data -> {
            if (sends.incrementAndGet() == 1) {
                throw failure;
            }
            responses.onResponseEvent(new ResponseEvent(new ResponseData(true, data.getEcho(), List.of()),
                    ResponseData.class));
        });
        var first = sender.send(request, Duration.ZERO, 0, Duration.ZERO).finish();
        var error = assertThrows(ExecutionException.class, () -> first.get(3, TimeUnit.SECONDS));
        assertSame(failure, TaskFuture.unwrapException(error).getCause());
        var next = sender.send(request, Duration.ZERO, 0, Duration.ZERO).finish();
        assertTrue(next.get(3, TimeUnit.SECONDS).isSuccess());
        assertEquals(2, sends.get());
    }

    @Test
    void cancelledEventNeverSendsAndDoesNotHoldItsEcho() throws Exception {
        var request = new MessageRequest(data -> fail("已取消事件不允许发送"));
        var event = new SentEvent<>(request);
        event.setCancelled(true);
        var cancelled = sender.send(event, Duration.ZERO, 0, Duration.ZERO).finish();
        var failure = assertThrows(ExecutionException.class, () -> cancelled.get(3, TimeUnit.SECONDS));
        assertInstanceOf(CancellationException.class, TaskFuture.unwrapException(failure));
        assertTrue(sender.send(request, Duration.ofMinutes(1), 0, Duration.ZERO).finish().cancel(false));
    }

    @Test
    void malformedResponseTerminatesWithoutRetryAndTheNextRequestCanReuseTheEcho() throws Exception {
        var sends = new AtomicInteger();
        var request = new MessageRequest(data -> {
            int attempt = sends.incrementAndGet();
            var response = new ResponseData(true, data.getEcho(),
                    List.of(Map.of("message_id", attempt == 1 ? "不是数字" : 17)));
            responses.onResponseEvent(new ResponseEvent(response, ResponseData.class));
        });
        var broken = sender.send(request, Duration.ZERO, 2, Duration.ZERO).finish();
        assertThrows(ExecutionException.class, () -> broken.get(3, TimeUnit.SECONDS));
        assertEquals(1, sends.get());
        var valid = sender.send(request, Duration.ZERO, 0, Duration.ZERO).finish();
        assertEquals(List.of(new Receipt(17)), valid.get(3, TimeUnit.SECONDS).getResult());
    }

    @Test
    void inlineNegativeResponseRetriesAndReturnsTheLastPlatformStatus() throws Exception {
        var attempts = new AtomicInteger();
        var registration = new ResponseRegistration<>("inline", UUID.randomUUID(), Void.class, null);
        var task = TaskConfig.<List<Void>>builder()
                .name("立即收到平台拒绝")
                .maxRetries(1)
                .callable(() -> {
                    attempts.incrementAndGet();
                    var echo = responses.beginAttempt(registration);
                    var rejected = new ResponseData(false, echo, List.of(Map.of("unused", 1)));
                    responses.onResponseEvent(new ResponseEvent(rejected, ResponseData.class));
                    return null;
                })
                .build();
        var result = responses.register(registration, task)
                .finish().get(3, TimeUnit.SECONDS);
        assertEquals(2, attempts.get());
        assertFalse(result.isSuccess());
        assertTrue(result.getResult().isEmpty());
    }

    @Test
    void anInlineReceiptCannotHideTheTransportFailureThatFollowsIt() {
        var failure = new IllegalStateException("平台在回执后拒绝投递");
        var sends = new AtomicInteger();
        var request = new MessageRequest(data -> {
            sends.incrementAndGet();
            responses.onResponseEvent(new ResponseEvent(
                    new ResponseData(true, data.getEcho(), List.of()), ResponseData.class));
            throw failure;
        });
        var result = sender.send(request, Duration.ZERO, 1, Duration.ZERO).finish(ignored -> {});
        var thrown = assertThrows(ExecutionException.class, () -> result.get(3, TimeUnit.SECONDS));
        assertSame(failure, TaskFuture.unwrapException(thrown).getCause());
        assertEquals(1, sends.get());
    }

    @Test
    void inlineRejectionRetriesOnlyAfterTheEventEndsAndConsumesOneReceiptPerAttempt() throws Exception {
        var attempts = new AtomicInteger();
        var request = new MessageRequest(data -> {
            int attempt = attempts.incrementAndGet();
            var first = new ResponseData(attempt > 1, data.getEcho(), List.of(Map.of("message_id", attempt)));
            responses.onResponseEvent(new ResponseEvent(first, ResponseData.class));
            if (attempt == 1) {
                var duplicate = new ResponseData(true, data.getEcho(), List.of(Map.of("message_id", 99)));
                responses.onResponseEvent(new ResponseEvent(duplicate, ResponseData.class));
            }
        });
        var sent = sender.send(request, Duration.ZERO, 1, Duration.ZERO).finish().get(3, TimeUnit.SECONDS);
        assertTrue(sent.isSuccess());
        assertEquals(List.of(new Receipt(2)), sent.getResult());
        assertEquals(2, attempts.get());
    }

    @Test
    void rejectionFollowedByALateSuccessCannotFinishTheRetry() throws Exception {
        var writes = new LinkedBlockingQueue<ISendData<?>>();
        var request = new MessageRequest(writes::add);
        var logical = request.getEcho();
        var result = sender.send(request, Duration.ZERO, 1, Duration.ZERO).finish();
        var first = writes.poll(3, TimeUnit.SECONDS);
        assertNotNull(first);
        respond(first.getEcho(), false, 1);
        var second = writes.poll(3, TimeUnit.SECONDS);
        assertNotNull(second);
        var old = spy(new ResponseData(true, first.getEcho(), List.of(Map.of("message_id", 99))));
        responses.onResponseEvent(new ResponseEvent(old, ResponseData.class));
        respond(second.getEcho(), true, 2);
        assertEquals(List.of(new Receipt(2)), result.get(3, TimeUnit.SECONDS).getResult());
        verify(old, never()).getRawData();
        assertNotEquals(first.getEcho(), second.getEcho());
        assertEquals(logical, request.getEcho());
        var mapper = JsonMapper.builder().build();
        for (var delivery : List.of(first, second)) {
            assertEquals(delivery.getEcho(), mapper.readTree(delivery.toSendString()).get("echo").asString());
        }
    }

    @Test
    void cancelledOrCompletedRequestCannotAffectReuseOfTheSamePayload() throws Exception {
        var writes = new LinkedBlockingQueue<ISendData<?>>();
        var request = new MessageRequest(writes::add);
        var cancelled = sender.send(request, Duration.ZERO, 0, Duration.ZERO).finish(ignored -> {});
        var first = writes.poll(3, TimeUnit.SECONDS);
        assertNotNull(first);
        assertTrue(cancelled.cancel(false));
        var next = sender.send(request, Duration.ZERO, 0, Duration.ZERO).finish();
        var second = writes.poll(3, TimeUnit.SECONDS);
        assertNotNull(second);
        respond(first.getEcho(), true, 11);
        respond(second.getEcho(), true, 22);
        assertEquals(List.of(new Receipt(22)), next.get(3, TimeUnit.SECONDS).getResult());

        var last = sender.send(request, Duration.ZERO, 0, Duration.ZERO).finish();
        var third = writes.poll(3, TimeUnit.SECONDS);
        assertNotNull(third);
        respond(second.getEcho(), false, 88);
        respond(third.getEcho(), true, 33);
        assertEquals(List.of(new Receipt(33)), last.get(3, TimeUnit.SECONDS).getResult());
    }

    @Test
    void logicalIdIsNotAReceiptForADelayedRequest() {
        var request = new MessageRequest(data -> fail("延迟投递尚未到期"));
        var result = sender.send(request, Duration.ofMinutes(1), 0, Duration.ZERO).finish(ignored -> {});
        try {
            var unsolicited = spy(new ResponseData(true, request.getEcho(), List.of(Map.of("message_id", 7))));
            responses.onResponseEvent(new ResponseEvent(unsolicited, ResponseData.class));
            verify(unsolicited, never()).getRawData();
            assertFalse(result.isDone());
        } finally {
            result.cancel(false);
        }
    }

    @Test
    void externalResponseDecodesInItsOwnRequestAndRestoresTheReceivingThread() throws Exception {
        try (var worker = Executors.newSingleThreadExecutor()) {
            var branch = new TaskScope<String>();
            var writes = new LinkedBlockingQueue<ISendData<?>>();
            var request = new MessageRequest(writes::add);
            var result = branch.where("发送").call(() -> sender.send(request, Duration.ZERO, 0, Duration.ZERO))
                    .thenApply(receipt -> branch.orElse("空") + receipt.getResult().getFirst().messageId())
                    .finish();
            var delivery = writes.poll(3, TimeUnit.SECONDS);
            assertNotNull(delivery);
            var response = spy(new ResponseData(true, delivery.getEcho(), List.of(Map.of("message_id", 8))));
            var decoded = new CompletableFuture<String>();
            doAnswer(call -> {
                decoded.complete(branch.orElse("空"));
                return call.callRealMethod();
            }).when(response).getRawData();
            var receiving = worker.submit(() -> branch.where("接收").call(() -> {
                responses.onResponseEvent(new ResponseEvent(response, ResponseData.class));
                return branch.orElse("空");
            }));
            assertEquals("发送", decoded.get(3, TimeUnit.SECONDS));
            assertEquals("发送8", result.get(3, TimeUnit.SECONDS));
            assertEquals("接收", receiving.get(3, TimeUnit.SECONDS));
            assertEquals("空", worker.submit(() -> branch.orElse("空")).get(3, TimeUnit.SECONDS));
        }
    }

    @Test
    void failureReadingAClaimedResponseEndsOnlyItsOriginalRequest() throws Exception {
        var writes = new LinkedBlockingQueue<ISendData<?>>();
        var request = new MessageRequest(writes::add);
        var result = sender.send(request, Duration.ZERO, 1, Duration.ZERO).finish(ignored -> {});
        var first = writes.poll(3, TimeUnit.SECONDS);
        assertNotNull(first);
        var unreadable = spy(new ResponseData(true, first.getEcho(), List.of()));
        var cause = new IllegalStateException("平台回执无法读取");
        doThrow(cause).when(unreadable).getRawData();
        responses.onResponseEvent(new ResponseEvent(unreadable, ResponseData.class));
        var failure = assertThrows(ExecutionException.class, () -> result.get(3, TimeUnit.SECONDS));
        assertSame(cause, failure.getCause());
        var next = sender.send(request, Duration.ZERO, 0, Duration.ZERO).finish();
        var second = writes.poll(3, TimeUnit.SECONDS);
        assertNotNull(second);
        respond(first.getEcho(), true, 99);
        respond(second.getEcho(), true, 7);
        assertEquals(List.of(new Receipt(7)), next.get(3, TimeUnit.SECONDS).getResult());
    }

    @Test
    void earlyReceiptCannotCompleteAnUnconfirmedAsyncWrite() throws Exception {
        ISendTransport<ISendData<?>> client = mock();
        var write = new CompletableFuture<Void>();
        var early = new CompletableFuture<Void>();
        var error = new IllegalStateException("平台写入失败。");
        when(client.sendAsync(any())).thenAnswer(call -> {
            ISendData<?> data = call.getArgument(0);
            respond(data.getEcho(), true, 41);
            early.complete(null);
            return write;
        });
        var request = new MessageRequest(client);
        var result = sender.send(request, Duration.ZERO, 0, Duration.ZERO).finish(ignored -> {});
        try {
            early.get(3, TimeUnit.SECONDS);
            assertFalse(result.isDone());
            write.completeExceptionally(error);
            assertSame(error, assertThrows(ExecutionException.class,
                    () -> result.get(3, TimeUnit.SECONDS)).getCause());
            verify(client, never()).send(any());
        } finally {
            result.cancel(false);
            write.cancel(false);
        }
    }

    @Test
    void transportDeadlineAbortsAnOpaqueWriteAndAllowsReuseWithoutItsLateReceipt() throws Exception {
        ISendTransport<ISendData<?>> client = mock();
        var writes = new LinkedBlockingQueue<String>();
        var opaque = new CompletableFuture<Void>();
        var aborted = new CompletableFuture<Void>();
        when(client.sendAsync(any())).thenAnswer(call -> {
            ISendData<?> data = call.getArgument(0);
            writes.add(data.getEcho());
            return ScopedStage.external(opaque, Duration.ofMillis(80), () -> aborted.complete(null));
        }).thenAnswer(call -> {
            ISendData<?> data = call.getArgument(0);
            writes.add(data.getEcho());
            return CompletableFuture.completedStage(null);
        });
        var request = new MessageRequest(client);
        try {
            var result = sender.send(request, Duration.ZERO, 1, Duration.ZERO).finish(ignored -> {});
            var failure = assertThrows(ExecutionException.class, () -> result.get(3, TimeUnit.SECONDS));
            assertInstanceOf(TimeoutException.class, failure.getCause());
            aborted.get(2, TimeUnit.SECONDS);
            var first = writes.remove();
            assertTrue(writes.isEmpty());
            var next = sender.send(request, Duration.ZERO, 0, Duration.ZERO).finish();
            var second = writes.poll(3, TimeUnit.SECONDS);
            assertNotNull(second);
            assertTrue(opaque.complete(null));
            respond(first, true, 1);
            respond(second, true, 2);
            assertEquals(List.of(new Receipt(2)), next.get(3, TimeUnit.SECONDS).getResult());
        } finally {
            opaque.cancel(false);
        }
    }

    @Test
    void sendingCannotWaitOnItsOwnQueueThroughAnExternalAdapter() throws Exception {
        ISendTransport<ISendData<?>> client = mock();
        var opaque = new CompletableFuture<Void>();
        var aborted = new CompletableFuture<Void>();
        try (var queue = new KeyedStageQueue<String>()) {
            when(client.sendAsync(any())).thenAnswer(call -> {
                var blocked = queue.submit("发送", () -> CompletableFuture.completedStage(1));
                return ScopedStage.external(opaque, Duration.ofMinutes(1), () -> aborted.complete(null), blocked);
            });
            var request = new MessageRequest(client);
            var queued = queue.submit("发送", () ->
                    sender.send(request, Duration.ZERO, 0, Duration.ZERO).finish(ignored -> {}));
            var failure = assertThrows(ExecutionException.class,
                    () -> queued.toCompletableFuture().get(3, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, failure.getCause());
            aborted.get(2, TimeUnit.SECONDS);
            assertEquals(2, queue.submit("发送", () -> CompletableFuture.completedStage(2))
                    .toCompletableFuture().get(2, TimeUnit.SECONDS));
        } finally {
            opaque.cancel(false);
        }
    }

    @Test
    void aLateTransportHandleIsWithdrawnAfterTheCallerCancels() throws Exception {
        ISendTransport<ISendData<?>> client = mock();
        var started = new CompletableFuture<Void>();
        var release = new CompletableFuture<Void>();
        var write = new CompletableFuture<Void>();
        var withdrawn = write.handle((ignored, failure) -> write.isCancelled());
        when(client.sendAsync(any())).thenAnswer(call -> {
            started.complete(null);
            try {
                release.get(3, TimeUnit.SECONDS);
            } catch (InterruptedException consumed) {
                // 模拟库提前结束等待，仍向适配器交付已经启动的写入。
                Thread.currentThread().interrupt();
            }
            return write;
        });
        var result = sender.send(new MessageRequest(client), Duration.ZERO, 0, Duration.ZERO).finish();
        try {
            started.get(3, TimeUnit.SECONDS);
            assertTrue(result.cancel(false));
            release.complete(null);
            assertTrue(withdrawn.get(3, TimeUnit.SECONDS));
        } finally {
            release.complete(null);
            write.cancel(false);
        }
    }

    @Test
    void shutdownWithdrawsTheWriteAndTheOldReceiptCannotSettleTheNewContext() throws Exception {
        ISendTransport<ISendData<?>> client = mock();
        var writes = new LinkedBlockingQueue<String>();
        var opaque = new CompletableFuture<Void>();
        var stopped = new CompletableFuture<Void>();
        when(client.sendAsync(any())).thenAnswer(call -> {
            ISendData<?> data = call.getArgument(0);
            writes.add(data.getEcho());
            return ScopedStage.external(opaque, Duration.ofMinutes(1), () -> stopped.complete(null));
        }).thenAnswer(call -> {
            ISendData<?> data = call.getArgument(0);
            writes.add(data.getEcho());
            return CompletableFuture.completedStage(null);
        });
        var request = new MessageRequest(client);
        try {
            var before = sender.send(request, Duration.ZERO, 0, Duration.ZERO).finish(ignored -> {});
            var first = writes.poll(3, TimeUnit.SECONDS);
            assertNotNull(first);
            context.close();
            stopped.get(3, TimeUnit.SECONDS);
            assertTrue(before.isCompletedExceptionally());
            assertEquals(0, opaque.getNumberOfDependents());

            start();
            var after = sender.send(request, Duration.ZERO, 0, Duration.ZERO).finish();
            var second = writes.poll(3, TimeUnit.SECONDS);
            assertNotNull(second);
            assertTrue(opaque.complete(null));
            respond(first, true, 3);
            respond(second, true, 4);
            assertEquals(List.of(new Receipt(4)), after.get(3, TimeUnit.SECONDS).getResult());
        } finally {
            opaque.cancel(false);
        }
    }

    private void respond(String echo, boolean success, int id) {
        var response = new ResponseData(success, echo, List.of(Map.of("message_id", id)));
        responses.onResponseEvent(new ResponseEvent(response, ResponseData.class));
    }

    @Test
    void springShutdownEndsTheOriginalSendingStage() {
        var request = new MessageRequest(data -> fail("关闭后不能投递延迟的请求"));
        var result = sender.send(request, Duration.ofMinutes(1), 0, Duration.ZERO).finish();
        assertFalse(result.isDone());
        context.close();
        assertTrue(result.isCompletedExceptionally());
    }

    @Test
    void failedSubscriptionReleasesOnlyItsOwnEchoAndShutdownEndsWaitingTasks() {
        var key = UUID.randomUUID();
        var task = TaskConfig.<List<Void>>builder()
                .name("等待无内容响应")
                .delayDuration(Duration.ofMinutes(1))
                .callable(() -> null)
                .build();
        var one = new ResponseRegistration<>("first", key, Void.class, null);
        var conflict = new ResponseRegistration<>("second", key, Void.class, null);
        var two = new ResponseRegistration<>("second", UUID.randomUUID(), Void.class, null);
        var first = responses.register(one, task).finish();
        assertThrows(TaskDuplicateKeyException.class, () -> responses.register(conflict, task));
        var second = responses.register(two, task).finish();
        assertFalse(first.isDone());
        responses.close();
        responses.close();
        assertTrue(first.isCompletedExceptionally());
        assertTrue(second.isCompletedExceptionally());
        assertThrows(IllegalStateException.class, () -> responses.register(one, task));
    }

    @Test
    void oldAbortCannotTerminateANewRegistrationAndFallbackMapperDecodesRows() throws Exception {
        var task = TaskConfig.<List<Receipt>>builder()
                .name("等待平台消息标识")
                .delayDuration(Duration.ofMinutes(1))
                .callable(() -> null)
                .build();
        var previous = new ResponseRegistration<>("same", UUID.randomUUID(), Receipt.class, null);
        var active = new ResponseRegistration<>("same", previous.key(), Receipt.class, null);
        var first = responses.register(previous, task).finish();
        var firstEcho = responses.beginAttempt(previous);
        responses.abort(previous, new CancellationException("取消第一次请求"));
        assertTrue(first.isCompletedExceptionally());
        var next = responses.register(active, task).finish();
        responses.abort(previous, new CancellationException("旧请求的延迟回调"));
        assertFalse(next.isDone());
        var activeEcho = responses.beginAttempt(active);
        assertNotEquals(firstEcho, activeEcho);
        var stale = new ResponseData(true, firstEcho, List.of(Map.of("messageId", 11)));
        responses.onResponseEvent(new ResponseEvent(stale, ResponseData.class));
        assertFalse(next.isDone());
        var response = new ResponseData(true, activeEcho, List.of(Map.of("messageId", 23)));
        responses.onResponseEvent(new ResponseEvent(response, ResponseData.class));
        assertEquals(List.of(new Receipt(23)), next.get(3, TimeUnit.SECONDS).getResult());
    }

    /**
     * 以蛇形字段命名的消息平台请求。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class MessageRequest extends AbstractJsonSendData<Receipt> {
        @JsonProperty("text")
        private final String text = "消息";

        private MessageRequest(ISendTransport<ISendData<?>> transport) {
            super(transport, JsonMapper.builder().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build(),
                    Receipt.class);
        }
    }

    /**
     * 验证平台映射器如何从响应中读取消息标识。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Receipt(int messageId) {
    }
}
