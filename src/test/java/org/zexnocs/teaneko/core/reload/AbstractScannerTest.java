package org.zexnocs.teaneko.core.reload;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.core.reload.api.IReloadable;
import org.zexnocs.teaneko.core.reload.interfaces.IReloadService;
import org.zexnocs.teaneko.core.scanner.BeanScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 验证扫描失败恢复、读写隔离和显式重载。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
 */
class AbstractScannerTest {
    @Test
    void shouldAllowRetryAfterInitialScanFailure() {
        var scanner = new RetriableScanner();
        assertThrows(IllegalStateException.class, scanner::init);
        assertThrows(IllegalStateException.class, scanner::snapshot);
        assertEquals(1, scanner.scanCount);

        scanner.fail = false;
        scanner.init();
        scanner.init();
        assertEquals(2, scanner.snapshot());
        assertEquals(2, scanner.scanCount);
    }

    @Test
    void shouldPreservePublishedSnapshotWhileBuildingAndAfterFailure() throws Exception {
        var scanner = new RetriableScanner();
        scanner.fail = false;
        scanner.reload();
        scanner.init();
        assertEquals(1, scanner.scanCount);

        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        scanner.duringScan = () -> {
            entered.countDown();
            try {
                assertTrue(release.await(3, TimeUnit.SECONDS));
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new AssertionError(exception);
            }
        };
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var reload = executor.submit(scanner::reload);
            try {
                assertTrue(entered.await(3, TimeUnit.SECONDS));
                assertEquals(1, executor.submit(scanner::snapshot).get(2, TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
            reload.get(3, TimeUnit.SECONDS);
        }

        assertEquals(2, scanner.snapshot());
        scanner.fail = true;
        assertThrows(IllegalStateException.class, scanner::reload);
        assertEquals(2, scanner.snapshot());
        scanner.init();
        assertEquals(3, scanner.scanCount);
    }

    @Test
    void shouldKeepFailedSpringScannerForExplicitRecovery() {
        var scanner = new RetriableScanner();
        var beans = mock(IBeanScanner.class);
        when(beans.getBeansOfType(IReloadable.class)).thenReturn(Map.of("scanner", scanner));
        doReturn(RetriableScanner.class).when(beans).getBeanClass(scanner);
        var service = new ReloadService(beans, mock(ILogger.class));
        service.init();
        assertThrows(IllegalStateException.class, scanner::snapshot);
        scanner.fail = false;
        service.reloadAll();
        assertEquals(2, scanner.snapshot());
        verify(beans, times(1)).getBeansOfType(IReloadable.class);
    }

    /**
     * 控制扫描进度和失败时机的测试扫描器。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since paperMC-1.0.0alpha
     * @version MC-1.0.0
     */
    private static final class RetriableScanner extends AbstractScanner<Integer> {
        private int scanCount;
        private boolean fail = true;
        private Runnable duringScan = () -> {};

        @Override
        protected Integer scan() {
            scanCount++;
            duringScan.run();
            if (fail) {
                throw new IllegalStateException("模拟扫描失败。");
            }
            return scanCount;
        }
    }

    @Test
    void rejectsRecursiveScanAndKeepsThePublishedSnapshot() {
        var scanner = new RetriableScanner();
        scanner.fail = false;
        scanner.init();
        scanner.duringScan = () -> {
            if (scanner.scanCount == 2) {
                scanner.reload();
            }
        };

        assertThrows(IllegalStateException.class, scanner::reload);
        assertEquals(1, scanner.snapshot());
        scanner.reload();
        assertEquals(3, scanner.snapshot());
    }

    @Test
    void discoversExtensionsAfterCreationAndRetainsRegistrationsAddedDuringInit() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getDefaultListableBeanFactory().setAllowCircularReferences(false);
            context.registerBean(ILogger.class, () -> mock(ILogger.class));
            context.register(BeanScanner.class, ReloadService.class, RegisteringExtension.class);
            context.refresh();

            var extension = context.getBean(RegisteringExtension.class);
            var reloads = context.getBean(IReloadService.class);
            reloads.reloadAll();
            verify(extension.child).init();
            verify(extension.child).reload();
            assertEquals(1, extension.reloads);
        }
    }

    @Test
    void failedDiscoveryReleasesClaimsWithoutRemovingNestedRegistrations() {
        var beans = mock(IBeanScanner.class);
        var first = mock(IReloadable.class);
        var failing = mock(IReloadable.class);
        var child = mock(IReloadable.class);
        var discovered = new LinkedHashMap<String, IReloadable>();
        discovered.put("first", first);
        discovered.put("failing", failing);
        when(beans.getBeansOfType(IReloadable.class)).thenReturn(discovered);
        try (var service = new ReloadService(beans, mock(ILogger.class))) {
            when(failing.getPriority()).thenAnswer(invocation -> {
                service.addReloadable(child);
                throw new IllegalStateException("首次读取优先级失败。");
            }).thenReturn(0);
            assertThrows(IllegalStateException.class, service::init);
            service.init();
            service.reloadAll();
            for (var component : List.of(first, failing, child)) {
                verify(component).init();
                verify(component).reload();
            }
        }
    }

    @Test
    void failedRegistrationCanRetryAndNestedReloadCannotRunAnotherBatch() {
        var service = new ReloadService(mock(IBeanScanner.class), mock(ILogger.class));
        var component = mock(IReloadable.class);
        var entries = new AtomicInteger();
        doAnswer(invocation -> {
            if (entries.incrementAndGet() == 1) {
                service.addReloadable(component);
            }
            return null;
        }).when(component).init();

        assertThrows(IllegalStateException.class, () -> service.addReloadable(component));
        service.addReloadable(component);
        assertThrows(IllegalStateException.class, () -> service.addReloadable(component));
        assertEquals(2, entries.get());

        var attempts = new AtomicInteger();
        doAnswer(invocation -> {
            if (attempts.incrementAndGet() == 1) {
                assertThrows(IllegalStateException.class, service::reloadAll);
            }
            return null;
        }).when(component).reload();
        service.reloadAll();
        assertEquals(1, attempts.get());
        service.reloadAll();
        assertEquals(2, attempts.get());
    }

    /**
     * 验证直接注入注册入口的扩展可在首次初始化时登记下游组件。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    static final class RegisteringExtension implements IReloadable {
        private final IReloadService service;
        private final IReloadable child = mock(IReloadable.class);
        private int reloads;

        RegisteringExtension(IReloadService service) {
            this.service = service;
        }

        @Override
        public void init() {
            service.addReloadable(child);
        }

        @Override
        public void reload() {
            reloads++;
        }
    }
}
