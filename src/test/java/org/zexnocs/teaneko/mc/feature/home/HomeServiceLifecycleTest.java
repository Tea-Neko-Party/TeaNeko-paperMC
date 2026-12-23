package org.zexnocs.teaneko.mc.feature.home;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDto;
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
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class HomeServiceLifecycleTest {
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
        try (var service = new HomeService(execution, (namespace, target) -> {
            assertEquals("teaneko-mc-home", namespace.getNamespace());
            assertEquals(player.toString(), target);
            return data;
        })) {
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
