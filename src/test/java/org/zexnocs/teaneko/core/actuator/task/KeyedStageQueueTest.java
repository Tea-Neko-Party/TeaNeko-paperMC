package org.zexnocs.teaneko.core.actuator.task;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 验证按键排队只受操作实际完成顺序约束，以及关闭时等待者的可观察结果。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class KeyedStageQueueTest {
    @Test
    void serializesOneKeyDespiteObserverCancellationAndRunsOtherKeys() throws Exception {
        try (var queue = new KeyedStageQueue<String>()) {
            var first = new CompletableFuture<Integer>();
            var observer = queue.submit("a", () -> first).toCompletableFuture();
            assertTrue(observer.cancel(false));
            List<Integer> order = new ArrayList<>();
            var second = queue.submit("a", () -> {
                order.add(2);
                throw new IllegalArgumentException("第二项失败");
            });
            var third = queue.submit("a", () -> {
                order.add(3);
                return CompletableFuture.completedFuture(3);
            });
            assertEquals(4, queue.submit("b", () -> CompletableFuture.completedFuture(4))
                    .toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertTrue(order.isEmpty());
            first.complete(1);
            var failure = assertThrows(ExecutionException.class,
                    () -> second.toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertInstanceOf(IllegalArgumentException.class, failure.getCause());
            assertEquals(3, third.toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertEquals(List.of(2, 3), order);
        }
    }

    @Test
    void closesWaitingOperationsWhilePreservingStartedResults() throws Exception {
        try (var queue = new KeyedStageQueue<String>()) {
            var running = new CompletableFuture<Integer>();
            var first = queue.submit("a", () -> running);
            var waiting = queue.submit("a", () -> fail("已关闭的队列启动了等待项。"));
            queue.close();
            var refused = queue.submit("b", () -> fail("已关闭的队列接受了新操作。"));
            for (var stage : List.of(waiting, refused)) {
                var failure = assertThrows(ExecutionException.class,
                        () -> stage.toCompletableFuture().get(2, TimeUnit.SECONDS));
                assertInstanceOf(CancellationException.class, failure.getCause());
            }
            running.complete(1);
            assertEquals(1, first.toCompletableFuture().get(2, TimeUnit.SECONDS));
        }
    }
}
