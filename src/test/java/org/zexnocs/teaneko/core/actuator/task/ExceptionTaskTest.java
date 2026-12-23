package org.zexnocs.teaneko.core.actuator.task;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.actuator.task.api.ITaskStage;
import org.zexnocs.teaneko.core.actuator.task.api.TaskConfig;
import org.zexnocs.teaneko.core.actuator.task.api.TaskRetryStrategy;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskExpirationException;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskService;
import org.zexnocs.teaneko.core.actuator.task.result.TaskResult;
import org.zexnocs.teaneko.core.cache.interfaces.ICacheService;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 在每次实际执行结束后推进缓存清理时间，验证等待外部结果的任务按预算重试并最终过期。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.5
 * @version MC-1.0.0
 */
class ExceptionTaskTest {
    @Test
    void expirationReleasesTheKeyBeforeNotifyingSubscribers() throws Exception {
        try (var context = TaskTestContext.create(Executors::newSingleThreadExecutor)) {
            context.refresh();
            var tasks = context.getBean(ITaskService.class);
            var key = UUID.randomUUID();
            var started = new LinkedBlockingQueue<Boolean>();
            var config = TaskConfig.<String>builder()
                    .name("复用过期订阅标识")
                    .taskStages(List.of())
                    .callable(() -> {
                        started.add(true);
                        return null;
                    })
                    .expirationDuration(Duration.ofSeconds(2))
                    .build();
            var expired = tasks.subscribeWithFuture(key, config, String.class).finish();
            var replacement = expired.handle((result, failure) -> {
                assertInstanceOf(TaskExpirationException.class, failure);
                return tasks.subscribeWithFuture(key, config, String.class).finish();
            });
            assertEquals(Boolean.TRUE, started.poll(3, TimeUnit.SECONDS));
            context.getBean(ExecutorService.class).submit(() -> {}).get(3, TimeUnit.SECONDS);
            context.getBean(ICacheService.class).autoCleanAll(Instant.now().plusSeconds(5));
            var next = replacement.get(3, TimeUnit.SECONDS);
            assertTrue(tasks.complete(key, new TaskResult<>(true, "新的结果")));
            assertEquals("新的结果", next.get(3, TimeUnit.SECONDS).getResult());
        }
    }

    @Test
    void rejectionAfterDelayedSubmissionEndsTheSubscription() {
        try (var context = TaskTestContext.create()) {
            context.refresh();
            context.getBean(ExecutorService.class).shutdown();
            var config = TaskConfig.<Void>builder()
                    .name("延时提交被拒绝")
                    .delayDuration(Duration.ofMillis(1))
                    .taskStages(List.of())
                    .callable(() -> null)
                    .build();
            var future = context.getBean(ITaskService.class).subscribeWithFuture(config, Void.class).finish();
            var failure = assertThrows(ExecutionException.class, () -> future.get(3, TimeUnit.SECONDS));
            assertInstanceOf(RejectedExecutionException.class, failure.getCause());
        }
    }

    @Test
    void expiryRetriesThreeTimesThenCompletesExceptionally() throws Exception {
        try (var context = TaskTestContext.create(Executors::newSingleThreadExecutor)) {
            context.refresh();
            var tasks = context.getBean(ITaskService.class);
            var caches = context.getBean(ICacheService.class);
            var executor = context.getBean(ExecutorService.class);
            var attempts = new LinkedBlockingQueue<Integer>();
            ITaskStage observer = chain -> {
                attempts.add(chain.getCurrentRetryCount());
                return chain.next();
            };
            var config = TaskConfig.<Void>builder()
                    .name("等待外部结果")
                    .taskStages(List.of(observer))
                    .callable(() -> null)
                    .maxRetries(3)
                    .retryStrategy(TaskRetryStrategy.ALWAYS_RETRY)
                    .retryInterval(Duration.ZERO)
                    .expirationDuration(Duration.ofSeconds(2))
                    .build();
            var future = tasks.subscribeWithFuture(config, Void.class).finish();

            for (int retry = 0; retry <= 3; retry++) {
                assertEquals(retry, attempts.poll(3, TimeUnit.SECONDS));
                // 串行执行器完成下一个任务时，当前尝试已退出，避免提前触发执行超时。
                executor.submit(() -> {}).get(3, TimeUnit.SECONDS);
                assertFalse(future.isDone());
                caches.autoCleanAll(Instant.now().plusSeconds(5L * (retry + 1)));
            }
            var failure = assertThrows(ExecutionException.class, () -> future.get(3, TimeUnit.SECONDS));
            assertInstanceOf(TaskExpirationException.class, failure.getCause());
            assertTrue(attempts.isEmpty());
        }
    }
}
