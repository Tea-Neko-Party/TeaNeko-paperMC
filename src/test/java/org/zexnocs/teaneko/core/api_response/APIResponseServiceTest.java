package org.zexnocs.teaneko.core.api_response;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.zexnocs.teaneko.core.actuator.task.TaskScope;
import org.zexnocs.teaneko.core.actuator.task.TaskTestContext;
import org.zexnocs.teaneko.core.api_response.api.APIRequestData;
import org.zexnocs.teaneko.core.api_response.api.IAPIRequestData;
import org.zexnocs.teaneko.core.api_response.api.IAPIResponseData;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

/**
 * 使用回环 HTTP 服务控制外部响应顺序，验证异步交接、空响应和关闭结果。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class APIResponseServiceTest {
    private final AnnotationConfigApplicationContext context = TaskTestContext.create();
    private final LinkedBlockingQueue<HttpExchange> requests = new LinkedBlockingQueue<>();
    private HttpServer server;
    private APIResponseService service;
    private Request request;

    @BeforeEach
    void start() throws IOException {
        context.registerBean(Scheduler.class, () -> Schedulers.newSingle("接口测试"),
                definition -> definition.setDestroyMethodName("dispose"));
        context.register(APIResponseService.class);
        context.refresh();
        service = context.getBean(APIResponseService.class);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", requests::add);
        server.start();
        request = new Request(server.getAddress().getPort(), "默认");
    }

    @AfterEach
    void stop() {
        try {
            context.close();
        } finally {
            if (server != null) {
                server.stop(0);
            }
        }
    }

    @Test
    void lateResponseKeepsItsCallerButCannotReplaceANewerCachedResult() throws Exception {
        var scope = new TaskScope<String>();
        var previous = scope.where("先发").call(() -> service.addTask(request, Reply.class, false, true))
                .thenApply(value -> scope.orElse("空") + value.number()).finish();
        try (var first = received()) {
            var latest = scope.where("后发").call(() -> service.addTask(request, Reply.class, false, true))
                    .thenApply(value -> scope.orElse("空") + value.number()).finish();
            try (var second = received()) {
                reply(second, 2);
                assertEquals("后发2", latest.get(3, TimeUnit.SECONDS));
            }
            reply(first, 1);
            assertEquals("先发1", previous.get(3, TimeUnit.SECONDS));
        }
        var cached = service.addTask(request, Reply.class).finish();
        assertEquals(new Reply(2), cached.get(3, TimeUnit.SECONDS));
        assertTrue(requests.isEmpty());
    }

    @Test
    void anEmptyBodyEndsTheSubscriptionInsteadOfLeavingItsCallerPending() throws Exception {
        var stage = service.addTask(request, Reply.class).finish(ignored -> {});
        try (var exchange = received()) {
            exchange.sendResponseHeaders(204, -1);
        }
        var failure = assertThrows(ExecutionException.class, () -> stage.get(3, TimeUnit.SECONDS));
        assertInstanceOf(IllegalStateException.class, failure.getCause());
    }

    @Test
    void closingTheContainerEndsAnOutstandingHttpSubscription() throws Exception {
        var stage = service.addTask(request, Reply.class).finish(ignored -> {});
        try (var exchange = received()) {
            context.close();
            assertTrue(stage.isCompletedExceptionally());
            assertThrows(IllegalStateException.class, () -> service.addTask(request, Reply.class));
        }
    }

    @Test
    void equalParameterHashesCannotAssociateResponsesWithAnotherRequest() throws Exception {
        var first = new Request(request.port(), "Aa");
        var second = new Request(request.port(), "BB");
        assertEquals(first.hashCode(), second.hashCode());
        var original = service.addTask(first, Reply.class).finish();
        try (var exchange = received()) {
            reply(exchange, 1);
        }
        assertEquals(new Reply(1), original.get(3, TimeUnit.SECONDS));
        var other = service.addTask(second, Reply.class).finish();
        assertFalse(other.isDone(), "不同请求不应命中同一条缓存");
        try (var exchange = received()) {
            reply(exchange, 2);
        }
        assertEquals(new Reply(2), other.get(3, TimeUnit.SECONDS));
        assertEquals(new Reply(1), service.addTask(first, Reply.class).finish().get(3, TimeUnit.SECONDS));
    }

    @Test
    void matchingPayloadsStillRespectTheActualMethodAndHeaders() throws Exception {
        var data = spy(request);
        var original = service.addTask(data, Reply.class).finish();
        try (var exchange = received()) {
            reply(exchange, 1);
        }
        assertEquals(new Reply(1), original.get(3, TimeUnit.SECONDS));

        doReturn(Map.of("X-Locale", "zh")).when(data).headers();
        var localized = service.addTask(data, Reply.class).finish();
        assertFalse(localized.isDone());
        try (var exchange = received()) {
            assertEquals("zh", exchange.getRequestHeaders().getFirst("X-Locale"));
            reply(exchange, 2);
        }
        assertEquals(new Reply(2), localized.get(3, TimeUnit.SECONDS));

        doReturn("POST").when(data).getMethodOverride();
        var posted = service.addTask(data, Reply.class).finish();
        assertFalse(posted.isDone());
        try (var exchange = received()) {
            assertEquals("POST", exchange.getRequestMethod());
            assertEquals("zh", exchange.getRequestHeaders().getFirst("X-Locale"));
            reply(exchange, 3);
        }
        assertEquals(new Reply(3), posted.get(3, TimeUnit.SECONDS));
    }

    @Test
    void shutdownReleasesTheResponseWorkerWithoutClosingTheBorrowedScheduler() throws Exception {
        var result = service.addTask(request, Reply.class).thenApply(value -> Thread.currentThread()).finish();
        try (var exchange = received()) {
            reply(exchange, 1);
        }
        var worker = result.get(3, TimeUnit.SECONDS);
        service.close();
        service.close();
        assertFalse(context.getBean(Scheduler.class).isDisposed());
        assertTrue(worker.join(Duration.ofSeconds(5)), "HTTP 响应线程在服务关闭后仍未退出。");
    }

    @Test
    void invalidPolicyCannotIssueARequest() {
        var invalid = new InvalidPolicy(request.port());
        assertThrows(IllegalArgumentException.class, () -> service.addTask(invalid, Reply.class));
        assertTrue(requests.isEmpty());
    }

    @Test
    void exhaustedHttpDeadlineKeepsTheTimeoutAndHonoursTheDeclaredRetryCount() throws Exception {
        var data = new SlowRequest(request.port());
        var stage = service.addTask(data, Reply.class).finish(ignored -> {});
        try (var first = received(); var second = received()) {
            var failure = assertThrows(ExecutionException.class, () -> stage.get(4, TimeUnit.SECONDS));
            assertInstanceOf(TimeoutException.class, failure.getCause());
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void withdrawalOfAnInFlightRequestDoesNotStartAnotherAttempt() throws Exception {
        var stage = service.addTask(new SlowRequest(request.port()), Reply.class).finish(ignored -> {});
        try (var first = received()) {
            assertTrue(stage.cancel(false));
            assertNull(requests.poll(1300, TimeUnit.MILLISECONDS));
        }
    }

    private HttpExchange received() throws InterruptedException {
        var exchange = requests.poll(5, TimeUnit.SECONDS);
        assertNotNull(exchange, "本机未收到 HTTP 请求");
        return exchange;
    }

    private static void reply(HttpExchange exchange, int number) throws IOException {
        var data = ("{\"number\":" + number + "}").getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, data.length);
        try (var body = exchange.getResponseBody()) {
            body.write(data);
        }
    }

    /**
     * 仅向当前测试占用的回环端口请求一次。
     *
     * @param port 回环服务端口
     * @param query 查询内容
     * @author zExNocs
     * @date 2026/12/21
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @APIRequestData(baseUrl = "", retryCount = 0)
    private record Request(int port, String query) implements IAPIRequestData {
        @Override
        public String getBaseUrlOverride() {
            return "http://127.0.0.1:" + port;
        }
    }

    /**
     * 等待本机服务暂不回复的请求，验证每轮计时及重试。
     *
     * @author zExNocs
     * @date 2026/12/21
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @APIRequestData(baseUrl = "", timeoutInMillis = 800, retryCount = 1, retryDelayInMillis = 30)
    private record SlowRequest(int port) implements IAPIRequestData {
        @Override
        public String getBaseUrlOverride() {
            return "http://127.0.0.1:" + port;
        }
    }

    /**
     * 无效的等待策略必须在联网前拒绝。
     *
     * @author zExNocs
     * @date 2026/12/21
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @APIRequestData(baseUrl = "", timeoutInMillis = 0, retryCount = -1)
    private record InvalidPolicy(int port) implements IAPIRequestData {
        @Override
        public String getBaseUrlOverride() {
            return "http://127.0.0.1:" + port;
        }
    }

    /**
     * 标记回执来自哪次请求。
     *
     * @param number 响应编号
     * @author zExNocs
     * @date 2026/12/21
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Reply(int number) implements IAPIResponseData {
    }
}
