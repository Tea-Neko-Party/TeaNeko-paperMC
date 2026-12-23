package org.zexnocs.teaneko.core.actuator.task;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 验证按键排队只受操作实际完成顺序约束，以及关闭时等待者的可观察结果。
 *
 * @author zExNocs
 * @date 2026/12/21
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

    @Test
    void rejectsWaitingOnOwnSuccessorWithoutPoisoningTheQueue() throws Exception {
        try (var queue = new KeyedStageQueue<String>()) {
            var cycle = queue.submit("a", () -> queue.submit("b", () ->
                    queue.submit("a", () -> CompletableFuture.completedStage(1))));
            var failure = assertThrows(ExecutionException.class,
                    () -> cycle.toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, failure.getCause());
            var later = queue.submit("a", () -> CompletableFuture.completedStage(2));
            assertEquals(2, later.toCompletableFuture().get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void permitsIndependentRequestsAndDifferentQueuesWithTheSameKey() throws Exception {
        try (var first = new KeyedStageQueue<String>(); var second = new KeyedStageQueue<String>()) {
            var result = first.submit("a", () -> second.submit("a", () -> CompletableFuture.completedStage(1)))
                    .thenCompose(value -> first.submit("a", () -> CompletableFuture.completedStage(value + 1)));
            assertEquals(2, result.toCompletableFuture().get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void detectsAlreadyQueuedCrossKeyWaitsWhenSuppliersStartLater() throws Exception {
        try (var queue = new KeyedStageQueue<String>()) {
            var trigger = new CompletableFuture<Void>();
            queue.submit("a", () -> trigger);
            queue.submit("b", () -> trigger);
            var second = new AtomicReference<CompletionStage<Integer>>();
            var first = queue.submit("a", second::get);
            second.set(queue.submit("b", () -> first));
            trigger.complete(null);

            for (var result : List.of(first, second.get())) {
                var failure = assertThrows(ExecutionException.class,
                        () -> result.toCompletableFuture().get(2, TimeUnit.SECONDS));
                assertInstanceOf(IllegalStateException.class, failure.getCause());
            }
        }
    }

    @Test
    void independentFollowUpKeepsItsPlaceAndIsNotMistakenForAWait() throws Exception {
        try (var queue = new KeyedStageQueue<String>()) {
            var trigger = new CompletableFuture<Integer>();
            var followUp = new AtomicReference<CompletionStage<Integer>>();
            var first = queue.submit("a", () -> {
                followUp.set(queue.submit("a", () -> CompletableFuture.completedStage(2)));
                return trigger;
            });
            assertFalse(followUp.get().toCompletableFuture().isDone());
            trigger.complete(1);
            assertEquals(1, first.toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertEquals(2, followUp.get().toCompletableFuture().get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void closingDuringAStartedOperationStillRejectsItsOwnStage() throws Exception {
        try (var queue = new KeyedStageQueue<String>()) {
            var trigger = new CompletableFuture<Void>();
            queue.submit("a", () -> trigger);
            var self = new AtomicReference<CompletionStage<Integer>>();
            self.set(queue.submit("a", () -> {
                queue.close();
                return self.get();
            }));
            trigger.complete(null);
            var failure = assertThrows(ExecutionException.class,
                    () -> self.get().toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, failure.getCause());
        }
    }

    @Test
    void delayedOperationRunsInItsOwnSubmissionBranch() throws Exception {
        try (var queue = new KeyedStageQueue<String>()) {
            var branch = new TaskScope<String>();
            var first = new CompletableFuture<Void>();
            queue.submit("玩家", () -> first);
            var template = new TaskScope<String>();
            var queued = branch.where("后续请求").call(() -> template.where("编辑").call(() ->
                    queue.submit("玩家", () -> CompletableFuture.completedFuture(
                            List.of(branch.orElse("无标记"), template.orElse("无模板"))))));
            var independent = queue.submit("玩家",
                    () -> CompletableFuture.completedFuture(branch.orElse("无标记")));
            branch.where("前一回执").run(() -> first.complete(null));
            assertEquals(List.of("后续请求", "编辑"), queued.toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertEquals("无标记", independent.toCompletableFuture().get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void crossQueueCycleFailsAndDoesNotExecuteTheBlockedSuccessor() throws Exception {
        try (var players = new KeyedStageQueue<String>(); var files = new KeyedStageQueue<Integer>()) {
            var work = new ArrayList<String>();
            var result = players.submit("玩家", () -> files.submit(1, () ->
                    players.submit("玩家", () -> {
                        work.add("闭环中的操作");
                        return CompletableFuture.completedStage(1);
                    })));
            assertWaitCycle(result);
            var subsequent = players.submit("玩家", () -> files.submit(1, () -> {
                work.add("下一次请求");
                return CompletableFuture.completedStage(2);
            }));
            assertEquals(2, subsequent.toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertEquals(List.of("下一次请求"), work);
        }
    }

    @Test
    void independentlyStartedQueuesRejectAThreeWayWaitEvenAcrossThreads() throws Exception {
        try (var a = new KeyedStageQueue<String>(); var b = new KeyedStageQueue<String>();
             var c = new KeyedStageQueue<String>(); var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var gateA = new CompletableFuture<Void>();
            var gateB = new CompletableFuture<Void>();
            var gateC = new CompletableFuture<Void>();
            a.submit("键", () -> gateA);
            b.submit("键", () -> gateB);
            c.submit("键", () -> gateC);
            var third = new AtomicReference<CompletionStage<Integer>>();
            var first = a.submit("键", third::get);
            var second = b.submit("键", () -> first);
            third.set(c.submit("键", () -> second));
            var startedA = workers.submit(() -> gateA.complete(null));
            var startedB = workers.submit(() -> gateB.complete(null));
            var startedC = workers.submit(() -> gateC.complete(null));
            assertTrue(startedA.get(2, TimeUnit.SECONDS));
            assertTrue(startedB.get(2, TimeUnit.SECONDS));
            assertTrue(startedC.get(2, TimeUnit.SECONDS));
            assertWaitCycle(first);
            assertWaitCycle(second);
            assertWaitCycle(third.get());
        }
    }

    @Test
    void detectsMappedQueueDependenciesButAllowsUnrelatedWorkAndRecovery() throws Exception {
        try (var a = new KeyedStageQueue<String>(); var b = new KeyedStageQueue<String>()) {
            var result = a.submit("位置", () -> b.submit("位置", () -> a.submit("位置",
                    () -> CompletableFuture.completedStage(1)).thenApply(value -> value + 1)));
            assertWaitCycle(result);
            var valid = b.submit("位置", () -> a.submit("位置", () -> CompletableFuture.completedStage(7))
                    .thenApply(value -> value + 1));
            assertEquals(8, valid.toCompletableFuture().get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void aDelayedComposeCanCloseACrossQueueCycle() {
        try (var a = new KeyedStageQueue<String>(); var b = new KeyedStageQueue<String>()) {
            var gate = new CompletableFuture<Integer>();
            var result = a.submit("位置", () -> b.submit("位置", () -> gate)
                    .thenCompose(value -> a.submit("位置", () -> CompletableFuture.completedStage(value))));
            assertFalse(result.toCompletableFuture().isDone());
            gate.complete(1);
            assertWaitCycle(result);
        }
    }

    @Test
    void crossQueueFireAndForgetDoesNotCreateAWait() throws Exception {
        try (var a = new KeyedStageQueue<String>(); var b = new KeyedStageQueue<String>()) {
            var followUp = new AtomicReference<CompletionStage<Integer>>();
            var gate = new CompletableFuture<Integer>();
            var first = a.submit("相同", () -> b.submit("相同", () -> {
                followUp.set(a.submit("相同", () -> CompletableFuture.completedStage(2)));
                return gate;
            }));
            assertFalse(followUp.get().toCompletableFuture().isDone());
            gate.complete(1);
            assertEquals(1, first.toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertEquals(2, followUp.get().toCompletableFuture().get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void independentChoiceBreaksAWaitButRequiringBothKeepsTheCycle() throws Exception {
        try (var a = new KeyedStageQueue<String>(); var b = new KeyedStageQueue<String>()) {
            var independent = new CompletableFuture<Integer>();
            var result = a.submit("玩家", () -> a.submit("玩家", () -> CompletableFuture.completedStage(1))
                    .applyToEither(b.submit("文件", () -> independent), value -> value));
            assertFalse(result.toCompletableFuture().isDone());
            independent.complete(2);
            assertEquals(2, result.toCompletableFuture().get(2, TimeUnit.SECONDS));

            var cycle = a.submit("玩家", () -> b.submit("文件", () -> CompletableFuture.completedStage(3))
                    .thenCombine(a.submit("玩家", () -> CompletableFuture.completedStage(4)), Integer::sum));
            assertWaitCycle(cycle);
        }
    }

    @Test
    void completionOfAnAlternativeCannotIntroduceAnUndetectedCycle() {
        try (var a = new KeyedStageQueue<String>(); var b = new KeyedStageQueue<String>()) {
            var gate = new CompletableFuture<Void>();
            var result = a.submit("玩家", () -> {
                var queued = a.submit("玩家", () -> CompletableFuture.completedStage(1));
                var alternative = b.submit("文件", () -> gate)
                        .thenCompose(ignored -> a.submit("玩家", () -> CompletableFuture.completedStage(2)));
                return queued.applyToEither(alternative, value -> value);
            });
            gate.complete(null);
            assertWaitCycle(result);
        }
    }

    @Test
    void returningAnObserverOrComposingAfterAnExternalFailureRetainsTheWait() throws Exception {
        try (var a = new KeyedStageQueue<String>(); var b = new KeyedStageQueue<String>();
             var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var observer = a.submit("玩家", () -> b.submit("文件", () ->
                    a.submit("玩家", () -> CompletableFuture.completedStage(1)).toCompletableFuture()));
            assertWaitCycle(observer);

            var rejected = new CompletableFuture<Integer>();
            var recovery = a.submit("玩家", () -> ScopedStage.from(rejected).exceptionallyComposeAsync(
                    failure -> b.submit("文件", () -> a.submit("玩家",
                            () -> CompletableFuture.completedStage(2))), workers));
            workers.submit(() -> rejected.completeExceptionally(new IllegalArgumentException("外部阶段失败")))
                    .get(2, TimeUnit.SECONDS);
            assertWaitCycle(recovery);
        }
    }

    @Test
    void followUpsRegisteredOnTheSameStageHaveSeparateContexts() throws Exception {
        try (var queue = new KeyedStageQueue<String>(); var worker = Executors.newSingleThreadExecutor()) {
            var branch = new TaskScope<String>();
            var gate = new CompletableFuture<Integer>();
            var stage = queue.submit("玩家", () -> gate);
            var first = branch.where("读取").call(() ->
                    stage.thenApply(value -> branch.orElse("无") + value));
            var other = branch.where("保存").call(() ->
                    stage.thenApplyAsync(value -> branch.orElse("无") + value, worker));
            var clean = stage.handle((value, failure) -> branch.orElse("无"));
            var sourceThread = worker.submit(() -> branch.where("回执").call(() -> {
                gate.complete(2);
                return branch.orElse("无");
            }));
            assertEquals("回执", sourceThread.get(2, TimeUnit.SECONDS));
            assertEquals("读取2", first.toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertEquals("保存2", other.toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertEquals("无", clean.toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertEquals("无", worker.submit(() -> branch.orElse("无")).get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void rejectsEachRequiredSuccessorWithoutCancellingItsUnrelatedPredecessor() throws Exception {
        try (var a = new KeyedStageQueue<String>(); var b = new KeyedStageQueue<Integer>()) {
            var work = new ArrayList<Integer>();
            var cycle = a.submit("玩家", () -> b.submit(1, () -> {
                a.submit("玩家", () -> {
                    work.add(1);
                    return CompletableFuture.completedStage(1);
                });
                var first = a.submit("玩家", () -> {
                    work.add(2);
                    return CompletableFuture.completedStage(2);
                });
                var second = a.submit("玩家", () -> {
                    work.add(3);
                    return CompletableFuture.completedStage(3);
                });
                return first.thenCombine(second, Integer::sum);
            }));
            assertWaitCycle(cycle);
            var next = a.submit("玩家", () -> CompletableFuture.completedStage(List.copyOf(work)));
            assertEquals(List.of(1), next.toCompletableFuture().get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void releasingALongBacklogOfImmediateResultsDoesNotStrandTheTail() throws Exception {
        try (var queue = new KeyedStageQueue<String>()) {
            var gate = new CompletableFuture<Integer>();
            var tail = queue.submit("文件", () -> gate);
            for (int index = 1; index <= 2000; index++) {
                int number = index;
                tail = queue.submit("文件", () -> CompletableFuture.completedStage(number));
            }
            gate.complete(0);
            assertEquals(2000, tail.toCompletableFuture().get(3, TimeUnit.SECONDS));
        }
    }

    @Test
    void nativeFutureMappingCannotHideACrossQueueWait() throws Exception {
        try (var first = new KeyedStageQueue<String>(); var second = new KeyedStageQueue<Integer>()) {
            var actions = new ArrayList<Integer>();
            var outer = first.submit("玩家", () -> second.submit(1, () -> first.submit("玩家", () -> {
                actions.add(1);
                return CompletableFuture.completedStage(1);
            }).toCompletableFuture().thenApply(value -> value + 1).copy()));
            assertWaitCycle(outer);
            var next = first.submit("玩家", () -> CompletableFuture.completedStage(List.copyOf(actions)));
            assertTrue(next.toCompletableFuture().get(2, TimeUnit.SECONDS).isEmpty());
        }
    }

    @Test
    void nativeAsyncCompositionRechecksTheStageReturnedOnTheForeignThread() throws Exception {
        try (var queue = new KeyedStageQueue<String>(); var worker = Executors.newSingleThreadExecutor()) {
            var gate = new CompletableFuture<Integer>();
            var outer = queue.submit("玩家", () -> queue.submit("文件", () -> gate)
                    .toCompletableFuture()
                    .thenComposeAsync(value -> queue.submit("玩家", () -> CompletableFuture.completedStage(value)),
                            worker));
            gate.complete(1);
            assertWaitCycle(outer);
            assertEquals(2, queue.submit("玩家", () -> CompletableFuture.completedStage(2))
                    .toCompletableFuture().get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void nativeCombinationsFollowTheOtherOperandAndAllowAnIndependentAlternative() throws Exception {
        try (var queue = new KeyedStageQueue<String>()) {
            var gate = new CompletableFuture<Integer>();
            var valid = queue.submit("玩家", () -> queue.submit("玩家", () -> CompletableFuture.completedStage(1))
                    .toCompletableFuture().applyToEither(gate, value -> value));
            gate.complete(2);
            assertEquals(2, valid.toCompletableFuture().get(2, TimeUnit.SECONDS));
            var cycle = queue.submit("玩家", () -> queue.submit("独立", () -> CompletableFuture.completedStage(3))
                    .toCompletableFuture().thenCombine(
                            queue.submit("玩家", () -> CompletableFuture.completedStage(4)), Integer::sum));
            assertWaitCycle(cycle);
        }
    }

    @Test
    void nativeRecoveryCannotWaitForItsOwnQueue() {
        try (var queue = new KeyedStageQueue<String>()) {
            var gate = new CompletableFuture<Integer>();
            var outer = queue.submit("玩家", () -> queue.submit("文件", () -> gate)
                    .toCompletableFuture().exceptionallyCompose(failure ->
                            queue.submit("玩家", () -> CompletableFuture.completedStage(7))));
            gate.completeExceptionally(new IllegalStateException("外部失败"));
            assertWaitCycle(outer);
        }
    }

    @Test
    void declaredDependencyMakesAnOpaqueRelayVisibleWithoutCancellingUnrelatedWork() throws Exception {
        try (var queue = new KeyedStageQueue<String>()) {
            var effects = new ArrayList<Integer>();
            var cycle = queue.submit("玩家", () -> {
                queue.submit("玩家", () -> {
                    effects.add(1);
                    return CompletableFuture.completedStage(1);
                });
                var dependency = queue.submit("玩家", () -> {
                    effects.add(2);
                    return CompletableFuture.completedStage(2);
                });
                var relay = new CompletableFuture<Integer>();
                dependency.whenComplete((value, failure) -> {
                    if (failure == null) {
                        relay.complete(value);
                    } else {
                        relay.completeExceptionally(failure);
                    }
                });
                return ScopedStage.from(relay).dependsOn(dependency);
            });
            assertWaitCycle(cycle);
            var next = queue.submit("玩家", () -> CompletableFuture.completedStage(List.copyOf(effects)));
            assertEquals(List.of(1), next.toCompletableFuture().get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void alreadySettledRelayDoesNotKeepAWaitForItsFormerSource() throws Exception {
        try (var queue = new KeyedStageQueue<String>()) {
            var result = queue.submit("玩家", () -> {
                var queued = queue.submit("玩家", () -> CompletableFuture.completedStage(1));
                var independent = new CompletableFuture<Integer>();
                var relay = ScopedStage.from(independent).dependsOn(queued);
                independent.complete(2);
                return relay;
            });
            assertEquals(2, result.toCompletableFuture().get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void aggregationRetainsEveryRequiredWaitAndDoesNotGiveAwayCancellation() throws Exception {
        try (var queue = new KeyedStageQueue<String>()) {
            var gate = new CompletableFuture<Integer>();
            var combined = queue.submit("玩家", () -> ScopedStage.allOf(
                    gate, queue.submit("玩家", () -> CompletableFuture.completedStage(1))));
            assertWaitCycle(combined);
            assertFalse(gate.isDone());
            var valid = ScopedStage.allOf(CompletableFuture.completedStage(2), gate);
            assertTrue(valid.toCompletableFuture().cancel(false));
            assertFalse(valid.toCompletableFuture().isDone());
            gate.complete(3);
            valid.toCompletableFuture().get(2, TimeUnit.SECONDS);
            ScopedStage.allOf().toCompletableFuture().get(2, TimeUnit.SECONDS);
        }
    }

    @Test
    void aThirdPartyViewCanExposeItsQueueWaitThroughOneConversion() {
        try (var queue = new KeyedStageQueue<String>()) {
            CompletionStage<Integer> relay = mock();
            var response = queue.submit("请求", () -> {
                var target = queue.submit("请求", () -> CompletableFuture.completedStage(1));
                when(relay.toCompletableFuture()).thenReturn(target.toCompletableFuture());
                return ScopedStage.from(relay);
            });
            assertWaitCycle(response);
            verify(relay).toCompletableFuture();

            CompletionStage<Integer> other = mock();
            var paired = queue.submit("请求", () -> {
                var target = queue.submit("请求", () -> CompletableFuture.completedStage(1));
                when(other.toCompletableFuture()).thenReturn(target.toCompletableFuture());
                return ScopedStage.from(CompletableFuture.completedStage(2)).thenCombine(other, Integer::sum);
            });
            assertWaitCycle(paired);
            verify(other).toCompletableFuture();
        }
    }

    @Test
    void aDeclaredWaitCanBeExposedByAThirdPartyView() throws Exception {
        try (var queue = new KeyedStageQueue<String>()) {
            CompletionStage<Integer> view = mock();
            var relay = new CompletableFuture<Integer>();
            try {
                var response = queue.submit("请求", () -> {
                    var target = queue.submit("请求", () -> CompletableFuture.completedStage(1));
                    when(view.toCompletableFuture()).thenReturn(target.toCompletableFuture());
                    return ScopedStage.from(relay).dependsOn(view);
                });
                assertWaitCycle(response);
                verify(view).toCompletableFuture();
                var next = queue.submit("请求", () -> CompletableFuture.completedStage(2));
                assertEquals(2, next.toCompletableFuture().get(2, TimeUnit.SECONDS));
            } finally {
                relay.cancel(false);
            }
        }
    }

    private static void assertWaitCycle(CompletionStage<?> result) {
        var error = assertThrows(ExecutionException.class,
                () -> result.toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertInstanceOf(IllegalStateException.class, error.getCause());
    }
}
