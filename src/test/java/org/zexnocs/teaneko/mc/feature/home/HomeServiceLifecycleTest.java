package org.zexnocs.teaneko.mc.feature.home;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDto;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDtoTaskConfig;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;

import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 通过实际的 Home 读取和登录预加载入口，验证旧服务关闭后的缓存及排队行为。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.0.0
 * @version MC-1.8.0
 */
class HomeServiceLifecycleTest {
    @Test
    void onlyCommittedChangesNotifyTheOwnersOpenDirectory() throws Exception {
        var owner = UUID.randomUUID();
        var data = mock(IEasyDataDto.class);
        var tasks = mock(IEasyDataDtoTaskConfig.class, RETURNS_SELF);
        var execution = mock(FoliaExecutionService.class);
        when(execution.supplyAsync(any())).thenAnswer(call -> {
            Supplier<?> work = call.getArgument(0);
            return CompletableFuture.completedFuture(work.get());
        });
        when(data.getTaskConfig(anyString())).thenReturn(tasks);
        when(data.get("max-homes", Integer.class, HomeService.DEFAULT_HOME_LIMIT)).thenReturn(3);
        var writes = new ArrayDeque<CompletableFuture<ITaskResult<Void>>>();
        when(tasks.pushWithFuture()).thenAnswer(call -> {
            var pending = new CompletableFuture<ITaskResult<Void>>();
            writes.add(pending);
            return new TaskFuture<>(mock(ILogger.class), "修改家", pending);
        });
        var refresh = mock(Runnable.class);
        var other = mock(Runnable.class);
        IEasyDataService storage = mock();
        when(storage.getEasyData(any(), eq(owner.toString()))).thenReturn(data);
        try (var service = new HomeService(execution, storage);
             var subscribed = service.watch(owner, refresh);
             var unrelated = service.watch(UUID.randomUUID(), other)) {
            assertFalse(service.deleteHome(owner, "村庄").toCompletableFuture().get(1, TimeUnit.SECONDS));
            var save = service.saveHome(owner, "村庄", "世界", 0, 70, 0, 0, 0);
            verifyNoInteractions(refresh);
            writes.remove().complete(null);
            save.toCompletableFuture().get(1, TimeUnit.SECONDS);
            verify(refresh).run();
            when(data.has("home:村庄")).thenReturn(true);
            var failing = service.deleteHome(owner, "村庄");
            writes.remove().completeExceptionally(new IllegalStateException("事务失败"));
            assertThrows(ExecutionException.class, () -> failing.toCompletableFuture().get(1, TimeUnit.SECONDS));
            verifyNoMoreInteractions(refresh);
            var deleting = service.deleteHome(owner, "村庄");
            writes.remove().complete(null);
            assertTrue(deleting.toCompletableFuture().get(1, TimeUnit.SECONDS));
            verify(refresh, times(2)).run();
            verifyNoInteractions(other);
        }
    }

    @Test
    void latePreloadFinishesWithoutRepopulatingClosedCache() throws Exception {
        var player = UUID.randomUUID();
        var data = mock(IEasyDataDto.class);
        when(data.keySet()).thenReturn(List.of("home:village", "max-homes", "home:mine"));
        var execution = mock(FoliaExecutionService.class);
        var dispatched = new ArrayDeque<Runnable>();
        when(execution.supplyAsync(any())).thenAnswer(invocation -> {
            Supplier<?> work = invocation.getArgument(0);
            var completed = new CompletableFuture<>();
            dispatched.add(() -> completed.complete(work.get()));
            return completed;
        });
        IEasyDataService storage = mock();
        when(storage.getEasyData(argThat(entry -> "teaneko-mc-home".equals(entry.getNamespace())),
                eq(player.toString()))).thenReturn(data);
        try (var service = new HomeService(execution, storage)) {
            var first = service.preloadHomeNames(player);
            dispatched.remove().run();
            first.toCompletableFuture().get(2, TimeUnit.SECONDS);
            assertEquals(List.of("mine", "village"), service.findCachedHomeNames(player));

            var previous = service.preloadHomeNames(player);
            service.clearCachedHomeNames();
            dispatched.remove().run();
            previous.toCompletableFuture().get(2, TimeUnit.SECONDS);
            assertTrue(service.findCachedHomeNames(player).isEmpty(), "注销的预加载不能回填下一轮缓存");

            var running = service.preloadHomeNames(player);
            var queued = service.getHomeLimit(player);
            service.close();
            assertThrows(ExecutionException.class, () -> queued.toCompletableFuture().get(2, TimeUnit.SECONDS));
            dispatched.remove().run();
            running.toCompletableFuture().get(2, TimeUnit.SECONDS);
            assertTrue(dispatched.isEmpty());
            assertTrue(service.findCachedHomeNames(player).isEmpty());
        }
    }
}
