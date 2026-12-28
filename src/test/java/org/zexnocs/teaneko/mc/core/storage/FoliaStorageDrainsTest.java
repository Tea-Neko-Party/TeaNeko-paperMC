package org.zexnocs.teaneko.mc.core.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageBridge;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 从实际引导注册边界取出本轮回调，核对多个组件是否共用唯一续行及失败仲裁。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
class FoliaStorageDrainsTest {
    private final IFoliaStorageBridge bridge = mock();
    private final List<String> trace = new ArrayList<>();
    private final Function<Runnable, CompletionStage<Void>> global = action -> {
        action.run();
        return CompletableFuture.completedStage(null);
    };
    private final FoliaStorageDrains drains = new FoliaStorageDrains(bridge, global);
    private final ArgumentCaptor<Supplier<? extends CompletionStage<Void>>> close = ArgumentCaptor.captor();
    private final ArgumentCaptor<Runnable> approved = ArgumentCaptor.captor();

    @Test
    void bindsOnceClosesEveryAdmissionAndDoesNotApproveBeforeTheNativeContinuation() throws Exception {
        var first = new CompletableFuture<Void>();
        var second = new CompletableFuture<Void>();
        drains.register(FoliaExecutionService.class, () -> {
            trace.add("甲封口");
            return first;
        }, () -> trace.add("甲获准"));
        assertThrows(IllegalStateException.class,
                () -> drains.register(FoliaExecutionService.class, () -> first, () -> trace.add("重复")));
        drains.register(FoliaStorageService.class, () -> {
            trace.add("乙封口");
            return second;
        }, () -> trace.add("乙获准"));
        verify(bridge).register(close.capture(), approved.capture(), same(global));
        var combined = close.getValue().get().toCompletableFuture();
        assertEquals(List.of("甲封口", "乙封口"), trace);
        assertThrows(IllegalStateException.class,
                () -> drains.register(FoliaMenuService.class, () -> second, () -> trace.add("迟到")));
        second.complete(null);
        assertFalse(combined.isDone());
        first.complete(null);
        combined.get(3, TimeUnit.SECONDS);
        assertEquals(List.of("甲封口", "乙封口"), trace);
        approved.getValue().run();
        assertEquals(List.of("甲封口", "乙封口", "甲获准", "乙获准"), trace);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aFailedWriterStillClosesAndWaitsForIndependentWriters(boolean synchronous) {
        var failure = new IllegalStateException("一笔写入没有确认。");
        var remaining = new CompletableFuture<Void>();
        drains.register(FoliaExecutionService.class, () -> {
            if (synchronous) {
                throw failure;
            }
            return CompletableFuture.failedStage(failure);
        }, () -> trace.add("误报成功"));
        drains.register(FoliaStorageService.class, () -> {
            trace.add("乙封口");
            return remaining;
        }, () -> trace.add("误报成功"));
        verify(bridge).register(close.capture(), approved.capture(), same(global));
        var combined = close.getValue().get().toCompletableFuture();
        assertEquals(List.of("乙封口"), trace);
        assertFalse(combined.isDone());
        remaining.complete(null);
        var error = assertThrows(ExecutionException.class, () -> combined.get(3, TimeUnit.SECONDS));
        assertSame(failure, error.getCause());
        assertEquals(List.of("乙封口"), trace);
    }
}
