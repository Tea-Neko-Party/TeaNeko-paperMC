package org.zexnocs.teaneko.core.event;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Profile;
import org.zexnocs.teaneko.core.actuator.task.TaskStageScanner;
import org.zexnocs.teaneko.core.actuator.task.TaskTestContext;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskService;
import org.zexnocs.teaneko.core.actuator.task.result.EmptyTaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.event.core.EventHandler;
import org.zexnocs.teaneko.core.event.core.EventHandlerScanner;
import org.zexnocs.teaneko.core.event.core.EventListener;
import org.zexnocs.teaneko.core.event.core.EventScanner;
import org.zexnocs.teaneko.core.event.interfaces.IEvent;
import org.zexnocs.teaneko.core.event.interfaces.IEventService;
import org.zexnocs.teaneko.core.event.object.AEvent;
import org.zexnocs.teaneko.core.event.object.AListener;
import org.zexnocs.teaneko.core.event.object.BEvent;
import org.zexnocs.teaneko.core.event.object.BListener;
import org.zexnocs.teaneko.core.scanner.ClassScanner;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 通过任务服务实际派发父子事件，验证继承的监听器及两个独立的完成阶段。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.8
 * @version MC-1.0.0
 */
class EventTest {
    @Test
    void testEventInheritance() throws Exception {
        try (var context = create(AListener.class, BListener.class)) {
            var events = context.getBean(IEventService.class);
            var counterA = new AtomicInteger();
            var counterB = new AtomicInteger();

            var futureA = events.pushEventWithFuture(new AEvent(counterA)).finish();
            var futureB = events.pushEventWithFuture(new BEvent(counterB)).finish();
            CompletableFuture.allOf(futureA, futureB).get(3, TimeUnit.SECONDS);
            assertEquals(1, counterA.get());
            assertEquals(2, counterB.get());
        }
    }

    @Test
    void rejectsTheSameEventInItsContinuationButAllowsNewInstances() throws Exception {
        try (var context = create(AListener.class)) {
            var service = context.getBean(IEventService.class);
            var looping = new ChainEvent(0);
            var failed = service.pushEventWithFuture(looping).finish(ignored -> {});
            var failure = assertThrows(ExecutionException.class, () -> failed.get(3, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, failure.getCause());
            assertEquals(1, looping.getData().get());

            var finite = new ChainEvent(3);
            service.pushEventWithFuture(finite).finish().get(3, TimeUnit.SECONDS);
            assertEquals(3, finite.getData().get());

            var tooLong = new ChainEvent(11);
            var excessive = service.pushEventWithFuture(tooLong).finish(ignored -> {});
            assertThrows(ExecutionException.class, () -> excessive.get(3, TimeUnit.SECONDS));
            assertEquals(10, tooLong.getData().get());
        }
    }

    @Test
    void genericListenerReceivesTheConcreteTypeOnlyOnce() throws Exception {
        try (var context = create(SpecializedListener.class)) {
            var events = context.getBean(IEventService.class);
            var count = new AtomicInteger();
            events.pushEventWithFuture(new BEvent(count)).finish().get(3, TimeUnit.SECONDS);
            assertEquals(1, count.get());
            events.pushEventWithFuture(new AEvent(count)).finish().get(3, TimeUnit.SECONDS);
            assertEquals(1, count.get());
        }
    }

    @Test
    void detectsReentryAcrossAsyncListenerAndManagedTaskButAllowsANewRoot() throws Exception {
        try (var context = create(ForwardingListener.class)) {
            var service = context.getBean(IEventService.class);
            var listener = context.getBean(ForwardingListener.class);
            var event = new AEvent(new AtomicInteger());
            service.pushEventWithFuture(event).finish().get(3, TimeUnit.SECONDS);
            var failure = assertThrows(ExecutionException.class,
                    () -> listener.forwarded.get(3, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, failure.getCause());
            assertEquals(1, event.getData().get());

            service.pushEventWithFuture(event).finish().get(3, TimeUnit.SECONDS);
            listener.independent.get(3, TimeUnit.SECONDS);
            assertEquals(2, event.getData().get());
        }
    }

    @Test
    void limitsFreshEventsForwardedByAsynchronousListenersPerBranch() throws Exception {
        try (var context = create(ChainedListener.class)) {
            var events = context.getBean(IEventService.class);
            var listener = context.getBean(ChainedListener.class);
            var count = new AtomicInteger();
            events.pushEventWithFuture(new AEvent(count)).finish().get(3, TimeUnit.SECONDS);
            var failure = assertThrows(ExecutionException.class, () -> listener.stopped.get(3, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, failure.getCause());
            assertEquals(10, count.get());
        }
    }

    @Test
    void wrappedExternalCallbackRetainsOnlyItsOwnEventBranch() throws Exception {
        try (var context = create(ExternalListener.class); var worker = Executors.newSingleThreadExecutor()) {
            var events = context.getBean(IEventService.class);
            var listener = context.getBean(ExternalListener.class);
            var event = new AEvent(new AtomicInteger());
            events.pushEventWithFuture(event).finish().get(3, TimeUnit.SECONDS);
            assertTrue(worker.submit(() -> listener.external.complete(null)).get(3, TimeUnit.SECONDS));
            var failure = assertThrows(ExecutionException.class,
                    () -> listener.forwarded.get(3, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, failure.getCause());
            assertEquals(1, event.getData().get());

            var independent = worker.submit(() -> events.pushEventWithFuture(event).finish());
            independent.get(3, TimeUnit.SECONDS).get(3, TimeUnit.SECONDS);
            assertEquals(2, event.getData().get());
        }
    }

    @Test
    void aCancelledDispatchCannotResumeAfterAListenerConsumesTheInterrupt() throws Exception {
        try (var context = create(TaskTestContext.create(Executors::newSingleThreadExecutor),
                PausingListener.class, AListener.class)) {
            var service = context.getBean(IEventService.class);
            var listener = context.getBean(PausingListener.class);
            var count = new AtomicInteger();
            var result = service.pushEventWithFuture(new AEvent(count)).finish();
            try {
                listener.entered.get(2, TimeUnit.SECONDS);
                assertTrue(result.cancel(false));
                listener.release.countDown();
                context.getBean(ExecutorService.class).submit(() -> {}).get(2, TimeUnit.SECONDS);
                assertEquals(0, count.get());
                service.pushEventWithFuture(new AEvent(count)).finish().get(2, TimeUnit.SECONDS);
                assertEquals(1, count.get());
            } finally {
                listener.release.countDown();
            }
        }
    }

    private static AnnotationConfigApplicationContext create(Class<?>... listeners) {
        return create(TaskTestContext.create(), listeners);
    }

    private static AnnotationConfigApplicationContext create(
            AnnotationConfigApplicationContext context, Class<?>... listeners) {
        try {
            context.getEnvironment().setActiveProfiles("event-test");
            AutoConfigurationPackages.register(context, AEvent.class.getPackageName());
            context.register(ClassScanner.class, EventScanner.class, EventHandlerScanner.class, EventService.class);
            context.register(listeners);
            context.refresh();
            context.getBean(TaskStageScanner.class).init();
            context.getBean(EventScanner.class).init();
            context.getBean(EventHandlerScanner.class).init();
            return context;
        } catch (RuntimeException | Error failure) {
            context.close();
            throw failure;
        }
    }

    /**
     * 模拟阻塞式适配器消耗中断后正常返回，验证后续监听器不会继续执行。
     *
     * @author zExNocs
     * @date 2026/12/21
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @EventListener
    @Profile("event-test")
    public static final class PausingListener {
        private final CompletableFuture<Void> entered = new CompletableFuture<>();
        private final CountDownLatch release = new CountDownLatch(1);

        /** 在低优先级监听器之前等待调用方撤销。 */
        @EventHandler(priority = 10)
        public void onEvent(AEvent event) {
            entered.complete(null);
            try {
                assertTrue(release.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException consumed) {
                // 外部库可能已经清除了线程的中断标记。
            }
        }
    }

    /**
     * 零表示原对象回传，正数表示相同类型的有限后继数量。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class ChainEvent extends AbstractEvent<AtomicInteger> {
        private final int length;

        private ChainEvent(int length) {
            super(new AtomicInteger());
            this.length = length;
        }

        @Override
        public IEvent<?> _getNextEvent() {
            int count = getData().incrementAndGet();
            if (length == 0) {
                return this;
            }
            if (count == length) {
                return null;
            }
            var next = new ChainEvent(length);
            next.setData(getData());
            return next;
        }
    }

    /**
     * 让编译器为具体监听方法生成桥接方法。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    interface IListener<T extends AEvent> {
        void accept(T event);
    }

    /**
     * 只应匹配具体的子事件。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @Profile("event-test")
    @EventListener
    public static final class SpecializedListener implements IListener<BEvent> {
        @Override
        @EventHandler
        public void accept(BEvent event) {
            event.getData().incrementAndGet();
        }
    }

    /**
     * 借助额外的托管任务转发一次，避免测试自身无限派发。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @Profile("event-test")
    @EventListener
    public static final class ForwardingListener {
        private final ITaskService tasks;
        private final IEventService events;
        private final CompletableFuture<Void> forwarded = new CompletableFuture<>();
        private final CompletableFuture<Void> independent = new CompletableFuture<>();

        ForwardingListener(ITaskService tasks, IEventService events) {
            this.tasks = tasks;
            this.events = events;
        }

        @EventHandler(async = true)
        public void accept(AEvent event) {
            if (event.getData().incrementAndGet() > 1) {
                independent.complete(null);
                return;
            }
            tasks.subscribeWithFuture("异步转发", () -> {
                events.pushEventWithFuture(event).finish(forwarded::completeExceptionally)
                        .thenRun(() -> forwarded.complete(null));
                return EmptyTaskResult.INSTANCE;
            }, Void.class).finish(forwarded::completeExceptionally);
        }
    }

    /**
     * 每次转发都创建同类新事件。测试在第十一次通知处自行终止，避免失效的深度检查导致无限派发。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @Profile("event-test")
    @EventListener
    public static final class ChainedListener {
        private final IEventService events;
        private final CompletableFuture<Void> stopped = new CompletableFuture<>();

        ChainedListener(IEventService events) {
            this.events = events;
        }

        @EventHandler(async = true)
        public void accept(AEvent event) {
            var count = event.getData();
            if (count.incrementAndGet() > 10) {
                stopped.complete(null);
                return;
            }
            events.pushEventWithFuture(new AEvent(count)).finish(stopped::completeExceptionally);
        }
    }

    /**
     * 外部阶段由独立线程完成，随后在另一执行器上尝试重新派发原事件。
     *
     * @author zExNocs
     * @date 2026/12/21
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @Profile("event-test")
    @EventListener
    public static final class ExternalListener {
        private final IEventService events;
        private final CompletableFuture<Void> external = new CompletableFuture<>();
        private CompletableFuture<?> forwarded;

        ExternalListener(IEventService events) {
            this.events = events;
        }

        /** 只在首次收到事件时转发，便于同时验证独立派发和重入拒绝。 */
        @EventHandler
        public void accept(AEvent event) {
            if (event.getData().incrementAndGet() == 1) {
                forwarded = ScopedStage.from(external)
                        .thenComposeAsync(ignored -> events.pushEventWithFuture(event).finish(failure -> {}))
                        .toCompletableFuture();
            }
        }
    }
}
