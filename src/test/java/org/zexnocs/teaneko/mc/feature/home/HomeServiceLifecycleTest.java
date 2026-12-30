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
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 通过实际的家读写和登录预加载入口，验证数量上限、旧记录和服务关闭时的缓存行为。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.0.0
 * @version MC-1.14.0
 */
class HomeServiceLifecycleTest {
    @Test
    void tenthHomeFitsAndPersonalLimitsPreserveExistingHomes() throws Exception {
        var owner = UUID.randomUUID();
        var data = mock(IEasyDataDto.class);
        var tasks = mock(IEasyDataDtoTaskConfig.class, RETURNS_SELF);
        var execution = mock(FoliaExecutionService.class);
        when(execution.supplyAsync(any())).thenAnswer(call -> {
            Supplier<?> work = call.getArgument(0);
            return CompletableFuture.completedFuture(work.get());
        });
        var values = new HashMap<String, Object>();
        when(data.keySet()).thenReturn(values.keySet());
        when(data.has(anyString())).thenAnswer(call -> values.containsKey(call.getArgument(0)));
        when(data.get(anyString(), eq(Integer.class), anyInt()))
                .thenAnswer(call -> values.getOrDefault(call.getArgument(0), call.getArgument(2)));
        when(data.get(anyString(), eq(HomeService.HomeSnapshot.class)))
                .thenAnswer(call -> values.get(call.getArgument(0)));
        when(data.getTaskConfig(anyString())).thenReturn(tasks);
        when(tasks.set(anyString(), any())).thenAnswer(call -> {
            values.put(call.getArgument(0), call.getArgument(1));
            return tasks;
        });
        var logger = mock(ILogger.class);
        when(tasks.pushWithFuture()).thenAnswer(call ->
                new TaskFuture<ITaskResult<Void>>(logger, "保存家", CompletableFuture.completedFuture(null)));
        IEasyDataService storage = mock();
        when(storage.getEasyData(any(), eq(owner.toString()))).thenReturn(data);
        try (var service = new HomeService(execution, storage)) {
            assertEquals(10, service.getHomeLimit(owner).toCompletableFuture().get(1, TimeUnit.SECONDS));
            for (int i = 1; i <= 9; i++) {
                values.put("home:旧家" + i, new HomeService.HomeSnapshot("旧家" + i, "世界", i, 70, 0, 0, 0));
            }
            var tenth = service.saveHome(owner, "村庄", "世界", 10, 70, 0, 0, 0);
            assertEquals(HomeService.SaveStatus.CREATED, tenth.toCompletableFuture().get(1, TimeUnit.SECONDS).status());
            var extra = service.saveHome(owner, "矿区", "世界", 11, 70, 0, 0, 0);
            assertEquals(HomeService.SaveStatus.LIMIT_REACHED,
                    extra.toCompletableFuture().get(1, TimeUnit.SECONDS).status());
            var update = service.saveHome(owner, "旧家1", "世界", 42, 70, 0, 0, 0);
            assertEquals(HomeService.SaveStatus.UPDATED, update.toCompletableFuture().get(1, TimeUnit.SECONDS).status());
            service.setHomeLimit(owner, 3).toCompletableFuture().get(1, TimeUnit.SECONDS);
            assertEquals(3, service.getHomeLimit(owner).toCompletableFuture().get(1, TimeUnit.SECONDS));
            var homes = service.findAllHomes(owner).toCompletableFuture().get(1, TimeUnit.SECONDS);
            assertEquals(10, homes.size());
            assertEquals(42, homes.stream().filter(home -> home.homeName().equals("旧家1")).findFirst().orElseThrow().x());
            assertTrue(homes.stream().noneMatch(home -> home.homeName().equals("矿区")));
        }
    }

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
