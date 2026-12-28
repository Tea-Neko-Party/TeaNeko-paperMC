package org.zexnocs.teaneko.mc.core.npc;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDto;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDtoTaskConfig;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcRecord;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 刻意分开提交与回执，核对同号恢复、未决保护和停用时真正的排空时机。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
class FoliaNpcStoreTest {
    private final IEasyDataService service = mock(IEasyDataService.class);
    private final IEasyDataDtoTaskConfig task = mock(IEasyDataDtoTaskConfig.class);
    private final CompletableFuture<String> submitted = new CompletableFuture<>();
    private final CompletableFuture<ITaskResult<Void>> receipt = new CompletableFuture<>();
    private final AtomicReference<FoliaNpcRecord> published = new AtomicReference<>();
    private final AtomicBoolean released = new AtomicBoolean();
    private final FoliaNpcRecord record = new FoliaNpcRecord(1, "cha", UUID.randomUUID(), 1, "teaneko:chachamao",
            1, true, null, new FoliaNpcRecord.Anchor(UUID.randomUUID(), -0.5, 70, 2.5, 90),
            FoliaNpcRecord.Look.MODEL, FoliaNpcRecord.Mode.STAY);

    private CompletionStage<Void> create(FoliaNpcStore store) {
        var dto = mock(IEasyDataDto.class);
        when(service.createUncached(any(), eq("instances"))).thenReturn(dto);
        when(dto.getTaskConfig(anyString())).thenReturn(task);
        var raw = new AtomicReference<String>();
        when(task.replaceIfEqual(eq("cha"), isNull(), anyString())).thenAnswer(call -> {
            raw.set(call.getArgument(2));
            return task;
        });
        var future = new TaskFuture<>(mock(ILogger.class), "存档回执", receipt);
        when(task.pushWithFuture()).thenAnswer(call -> {
            submitted.complete(raw.get());
            return future;
        });
        return store.edit("cha", null, () -> CompletableFuture.completedStage(record), published::set,
                () -> released.set(true));
    }

    @Test
    void shutdownDrainsTheOriginalWriteAndVerifiesTheCommittedImageOnce() throws Exception {
        try (var store = new FoliaNpcStore(service, mock(Logger.class))) {
            var operation = create(store);
            var raw = submitted.get(5, TimeUnit.SECONDS);
            when(service.snapshot(any(), eq(Set.of("instances")))).thenReturn(Map.of("instances", Map.of("cha", raw)));
            operation.toCompletableFuture().cancel(false);
            var drained = store.drain().toCompletableFuture();
            assertFalse(drained.isDone());
            assertNull(published.get());
            receipt.completeExceptionally(new IllegalStateException("提交后回执丢失"));
            drained.get(5, TimeUnit.SECONDS);
            assertEquals(record, published.get());
            assertFalse(released.get());
            verify(task).pushWithFuture();
        }
    }

    @Test
    void aRejectedTransactionWithTheUnchangedOriginalReleasesTheReservation() throws Exception {
        try (var store = new FoliaNpcStore(service, mock(Logger.class))) {
            var operation = create(store);
            submitted.get(5, TimeUnit.SECONDS);
            when(service.snapshot(any(), eq(Set.of("instances")))).thenReturn(Map.of());
            receipt.complete(mock());
            assertThrows(ExecutionException.class, () -> operation.toCompletableFuture().get(5, TimeUnit.SECONDS));
            assertTrue(released.get());
            assertNull(published.get());
            store.drain().toCompletableFuture().get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void anOldRowAtTimeoutCannotRuleOutALateCommit() throws Exception {
        try (var store = new FoliaNpcStore(service, mock(Logger.class))) {
            var operation = create(store);
            submitted.get(5, TimeUnit.SECONDS);
            when(service.snapshot(any(), eq(Set.of("instances")))).thenReturn(Map.of());
            receipt.completeExceptionally(new TimeoutException("原写者仍可能提交。"));
            assertThrows(ExecutionException.class, () -> operation.toCompletableFuture().get(5, TimeUnit.SECONDS));
            var drain = store.drain().toCompletableFuture();
            assertThrows(ExecutionException.class, () -> drain.get(5, TimeUnit.SECONDS));
            assertFalse(released.get());
            assertNull(published.get());
        }
    }

    @Test
    void anotherInstanceInTheSameRowCannotValidateOrTriggerARepeatedCreation() throws Exception {
        try (var store = new FoliaNpcStore(service, mock(Logger.class))) {
            var operation = create(store);
            var raw = submitted.get(5, TimeUnit.SECONDS);
            var other = raw.replace(record.id().toString(), UUID.randomUUID().toString());
            when(service.snapshot(any(), eq(Set.of("instances"))))
                    .thenReturn(Map.of("instances", Map.of("cha", other)));
            receipt.completeExceptionally(new IllegalStateException("回执丢失且同名行已改变"));
            var failure = assertThrows(ExecutionException.class,
                    () -> operation.toCompletableFuture().get(5, TimeUnit.SECONDS));
            assertEquals("npc.unconfirmed", assertInstanceOf(FoliaNpcFailure.class, failure.getCause()).key());
            var retry = store.edit("cha", null, () -> CompletableFuture.completedStage(record), published::set,
                    () -> released.set(true));
            var rejected = assertThrows(ExecutionException.class,
                    () -> retry.toCompletableFuture().get(5, TimeUnit.SECONDS));
            assertEquals("npc.unconfirmed", assertInstanceOf(FoliaNpcFailure.class, rejected.getCause()).key());
            var drain = store.drain().toCompletableFuture();
            assertThrows(ExecutionException.class, () -> drain.get(5, TimeUnit.SECONDS));
            verify(task).pushWithFuture();
            assertNull(published.get());
            assertFalse(released.get());
        }
    }

    @Test
    void anUnsuccessfulReceiptWithNoReadableSnapshotCannotApproveAStop() throws Exception {
        try (var store = new FoliaNpcStore(service, mock(Logger.class))) {
            var operation = create(store);
            submitted.get(5, TimeUnit.SECONDS);
            when(service.snapshot(any(), eq(Set.of("instances"))))
                    .thenThrow(new IllegalStateException("无法核对当前持久行。"));
            var draining = store.drain().toCompletableFuture();
            assertFalse(draining.isDone());
            receipt.complete(mock());
            var failed = assertThrows(ExecutionException.class,
                    () -> operation.toCompletableFuture().get(5, TimeUnit.SECONDS));
            assertEquals("npc.unconfirmed", assertInstanceOf(FoliaNpcFailure.class, failed.getCause()).key());
            assertThrows(ExecutionException.class, () -> draining.get(5, TimeUnit.SECONDS));
            assertNull(published.get());
            assertFalse(released.get());
        }
    }
}
