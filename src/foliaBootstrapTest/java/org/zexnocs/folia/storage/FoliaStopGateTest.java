package org.zexnocs.folia.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static java.util.concurrent.CompletableFuture.failedFuture;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 模拟写者和 Global 各自独立结束，验证正常停服、排空超时和插件提前断开的唯一续行权。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class FoliaStopGateTest {
    @Test
    void repeatedStopClosesBeforeReturningButWaitsForBothWritersAndGlobal() throws Exception {
        var trace = new ArrayList<String>();
        var drained = new CompletableFuture<Void>();
        var queued = new CompletableFuture<Runnable>();
        try (var gate = new FoliaStopGate(() -> true, () -> true, () -> trace.add("停服"), Duration.ofSeconds(10))) {
            gate.register(() -> {
                trace.add("关闭准入");
                return drained;
            }, () -> trace.add("排空确认"), callback -> {
                queued.complete(callback);
                return completedFuture(null);
            });
            assertTrue(gate.accepting());
            assertThrows(IllegalStateException.class, () -> gate.register(() -> drained, () -> {},
                    callback -> completedFuture(null)));
            gate.request();
            assertFalse(gate.accepting());
            assertTrue(gate.healthy());
            gate.request();
            assertFalse(queued.isDone());
            assertEquals(List.of("关闭准入"), trace);
            drained.complete(null);
            var actual = queued.get(2, TimeUnit.SECONDS);
            gate.request();
            assertEquals(List.of("关闭准入"), trace);
            actual.run();
            actual.run();
            gate.request();
            gate.disconnect();
            assertFalse(gate.healthy());
            assertEquals(List.of("关闭准入", "排空确认", "停服"), trace);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"业务异常", "同步失败", "调度取消", "原生未决", "提前关闭"})
    void failedOrDisconnectedDrainNeverApproves(String failure) {
        var approves = new AtomicInteger();
        var stops = new AtomicInteger();
        var pending = new CompletableFuture<Void>();
        var fault = new IOException("试验写入没有回执。");
        try (var gate = new FoliaStopGate(() -> true, () -> !failure.equals("原生未决"),
                stops::incrementAndGet, Duration.ofSeconds(10))) {
            gate.register(() -> switch (failure) {
                case "业务异常" -> failedFuture(fault);
                case "同步失败" -> throw new IllegalStateException(fault);
                case "提前关闭" -> pending;
                default -> completedFuture(null);
            }, approves::incrementAndGet, callback -> {
                if (failure.equals("调度取消")) {
                    return failedFuture(fault);
                }
                callback.run();
                return completedFuture(null);
            });
            gate.request();
            gate.disconnect();
            pending.complete(null);
            gate.request();
            assertFalse(gate.healthy());
            assertEquals(0, approves.get());
            assertEquals(1, stops.get());
        }
    }

    /** 计时器由独立引导持有，排空阶段及 Global 回调都可能完全失去响应。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deadlineWinsOverLateDrainOrGlobal(boolean stallDrain) throws Exception {
        var stops = new AtomicInteger();
        var approvals = new AtomicInteger();
        var drained = new CompletableFuture<Void>();
        var queued = new AtomicReference<Runnable>();
        var halted = new CompletableFuture<Void>();
        try (var gate = new FoliaStopGate(() -> true, () -> true, () -> {
            stops.incrementAndGet();
            halted.complete(null);
        }, Duration.ofMillis(250))) {
            gate.register(() -> stallDrain ? drained : completedFuture(null), approvals::incrementAndGet, action -> {
                queued.set(action);
                return new CompletableFuture<>();
            });
            gate.request();
            halted.get(5, TimeUnit.SECONDS);
            drained.complete(null);
            if (stallDrain) {
                assertNull(queued.get());
            } else {
                queued.get().run();
            }
            gate.disconnect();
            gate.request();
            assertEquals(1, stops.get());
            assertEquals(0, approvals.get());
        }
    }

    /** 没有开放过工坊时，原始停服依旧可用，不能产生排空凭据。 */
    @Test
    void noInstalledHooksAndRepeatedFinalCloseDoNotBlockOriginalHalt() {
        var stopped = new AtomicInteger();
        try (var gate = new FoliaStopGate(() -> true, () -> false, stopped::incrementAndGet, Duration.ofSeconds(5))) {
            assertFalse(gate.accepting());
            gate.request();
            gate.request();
            assertEquals(1, stopped.get());
            gate.close();
            assertThrows(IllegalStateException.class, () -> gate.register(() -> completedFuture(null), () -> {},
                    callback -> completedFuture(null)));
        }
    }
}
