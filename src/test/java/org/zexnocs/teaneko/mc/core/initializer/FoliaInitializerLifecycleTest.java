package org.zexnocs.teaneko.mc.core.initializer;

import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.framework.pair.IndependentPair;
import org.zexnocs.teaneko.core.framework.pair.Pair;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;
import org.zexnocs.teaneko.mc.core.initializer.api.IFoliaInitializerDependency;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 通过真实扫描和启停入口验证依赖失败传播、部分资源清理及逆序关闭。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class FoliaInitializerLifecycleTest {
    private final List<String> events = new ArrayList<>();

    @Test
    void failedOptionalDependencySkipsTransitiveConsumersButKeepsUnrelatedComponents() {
        var dependency = new OptionalDependency(events);
        dependency.startFailure = new IllegalStateException("依赖启动失败。");
        var lifecycle = lifecycle(dependency, new OptionalConsumer(events), new TailConsumer(events),
                new Independent(events));
        try {
            lifecycle.start(plugin());
            assertEquals(List.of("独立启动", "依赖启动", "依赖关闭"), events);
        } finally {
            lifecycle.close();
        }
        lifecycle.close();
        assertEquals(List.of("独立启动", "依赖启动", "依赖关闭", "独立关闭"), events);
    }

    @Test
    void requiredConsumerWithAFailedDependencyRollsBackWithoutInvokingIt() {
        var dependency = new OptionalDependency(events);
        dependency.startFailure = new IllegalStateException("依赖启动失败。");
        var lifecycle = lifecycle(new Independent(events), dependency, new OptionalConsumer(events),
                new RequiredConsumer(events));
        try {
            var failure = assertThrows(IllegalStateException.class, () -> lifecycle.start(plugin()));
            assertTrue(failure.getMessage().contains(RequiredConsumer.class.getName()));
            assertTrue(failure.getMessage().contains(OptionalConsumer.class.getName()));
        } finally {
            lifecycle.close();
        }
        assertEquals(List.of("独立启动", "依赖启动", "依赖关闭", "独立关闭"), events);
    }

    @Test
    void requiredFailureCleansItsPartialResourcesAndPreservesCleanupFailure() {
        var required = new RequiredFailure(events);
        var startFailure = new IllegalStateException("必须组件启动失败。");
        var closeFailure = new IllegalStateException("部分资源关闭失败。");
        required.startFailure = startFailure;
        required.closeFailure = closeFailure;
        var lifecycle = lifecycle(new Independent(events), required);
        try {
            var failure = assertThrows(IllegalStateException.class, () -> lifecycle.start(plugin()));
            assertSame(startFailure, failure.getCause());
            assertArrayEquals(new Throwable[]{closeFailure}, startFailure.getSuppressed());
        } finally {
            lifecycle.close();
        }
        assertEquals(List.of("独立启动", "必须启动", "必须关闭", "独立关闭"), events);
    }

    @Test
    void successfulResourcesCloseInReverseDependencyOrderAndOnlyOnce() {
        var lifecycle = lifecycle(new TailConsumer(events), new OptionalDependency(events),
                new OptionalConsumer(events));
        try {
            lifecycle.start(plugin());
            assertThrows(IllegalStateException.class, () -> lifecycle.start(plugin()));
        } finally {
            lifecycle.close();
        }
        lifecycle.close();
        assertEquals(List.of("依赖启动", "消费者启动", "末端启动", "末端关闭", "消费者关闭", "依赖关闭"), events);
        assertThrows(IllegalStateException.class, () -> lifecycle.start(plugin()));
    }

    @Test
    void closeFailureDoesNotPreventEarlierDependenciesFromClosing() {
        var consumer = new OptionalConsumer(events);
        consumer.closeFailure = new IllegalStateException("资源关闭失败。");
        var lifecycle = lifecycle(new OptionalDependency(events), consumer);
        try {
            lifecycle.start(plugin());
        } finally {
            lifecycle.close();
        }
        lifecycle.close();
        assertEquals(List.of("依赖启动", "消费者启动", "消费者关闭", "依赖关闭"), events);
    }

    @Test
    void fatalCloseErrorPropagatesOnlyAfterEarlierDependenciesAreReleased() {
        var consumer = new OptionalConsumer(events);
        var fatal = new AssertionError("不可恢复的关闭错误。");
        consumer.closeError = fatal;
        var lifecycle = lifecycle(new OptionalDependency(events), consumer);
        try {
            lifecycle.start(plugin());
            assertSame(fatal, assertThrows(AssertionError.class, lifecycle::close));
        } finally {
            lifecycle.close();
        }
        assertEquals(List.of("依赖启动", "消费者启动", "消费者关闭", "依赖关闭"), events);
    }

    @Test
    void fatalInitializationErrorStillReleasesTheFailingAndStartedResources() {
        var dependency = new OptionalDependency(events);
        var fatal = new AssertionError("不可恢复的初始化错误。");
        dependency.startError = fatal;
        var lifecycle = lifecycle(dependency, new Independent(events));
        try {
            assertSame(fatal, assertThrows(AssertionError.class, () -> lifecycle.start(plugin())));
        } finally {
            lifecycle.close();
        }
        assertEquals(List.of("独立启动", "依赖启动", "依赖关闭", "独立关闭"), events);
    }

    @Test
    void shutdownDuringInitializationStopsTheBatchAndClosesTheCurrentComponentFirst() {
        var dependency = new OptionalDependency(events);
        var lifecycle = lifecycle(new Independent(events), dependency, new OptionalConsumer(events));
        dependency.duringStart = lifecycle::close;
        try (lifecycle) {
            assertThrows(IllegalStateException.class, () -> lifecycle.start(plugin()));
        }
        assertEquals(List.of("独立启动", "依赖启动", "依赖关闭", "独立关闭"), events);
    }

    @Test
    void invalidPlanDoesNotStartOrCloseAnyInitializer() {
        var lifecycle = lifecycle(new OptionalConsumer(events));
        try {
            assertThrows(IllegalArgumentException.class, () -> lifecycle.start(plugin()));
        } finally {
            lifecycle.close();
        }
        assertTrue(events.isEmpty());
    }

    private static JavaPlugin plugin() {
        var plugin = mock(JavaPlugin.class);
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        return plugin;
    }

    /** 保留真实依赖扫描，只替换 Spring Bean 的发现边界。 */
    private static FoliaInitializerLifecycle lifecycle(ITeaNekoInitializer... initializers) {
        var beans = mock(IBeanScanner.class);
        Map<String, Pair<TeaNekoInitializer, ITeaNekoInitializer>> found = new LinkedHashMap<>();
        for (int index = 0; index < initializers.length; index++) {
            ITeaNekoInitializer initializer = initializers[index];
            var type = initializer.getClass();
            found.put("initializer" + index, IndependentPair.of(type.getAnnotation(TeaNekoInitializer.class),
                    initializer));
            when(beans.getBeanClass(initializer, ITeaNekoInitializer.class)).thenAnswer(ignored -> type);
        }
        when(beans.getBeansWithAnnotationAndInterface(TeaNekoInitializer.class, ITeaNekoInitializer.class))
                .thenReturn(found);
        return new FoliaInitializerLifecycle(new TeaNekoInitializerScanner(beans));
    }

    /**
     * 记录公开生命周期带来的副作用，异常可在部分资源已产生后触发。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private abstract static class RecordingInitializer implements ITeaNekoInitializer {
        private final List<String> events;
        private final String label;
        Runnable duringStart = () -> {};
        @Nullable RuntimeException startFailure;
        @Nullable RuntimeException closeFailure;
        @Nullable Error startError;
        @Nullable Error closeError;

        private RecordingInitializer(List<String> events, String label) {
            this.events = events;
            this.label = label;
        }

        /** @param plugin 本次初始化借用的插件 */
        @Override
        public void initialize(JavaPlugin plugin) {
            events.add(label + "启动");
            duringStart.run();
            if (startFailure != null) {
                throw startFailure;
            }
            if (startError != null) {
                throw startError;
            }
        }

        /** 记录关闭调用，以验证失败清理及幂等的拥有者行为。 */
        @Override
        public void close() {
            events.add(label + "关闭");
            if (closeFailure != null) {
                throw closeFailure;
            }
            if (closeError != null) {
                throw closeError;
            }
        }
    }

    /**
     * 比依赖链先启动且不依赖该链的独立组件。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @TeaNekoInitializer(priority = 200)
    private static final class Independent extends RecordingInitializer {
        private Independent(List<String> events) {
            super(events, "独立");
        }
    }

    /**
     * 验证通过接口声明的依赖也参与失败传播和逆序关闭。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private interface IOptionalDependency extends IFoliaInitializerDependency {
    }

    /**
     * 可以模拟启动失败的可选基础组件。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @TeaNekoInitializer(priority = 100)
    private static final class OptionalDependency extends RecordingInitializer implements IOptionalDependency {
        private OptionalDependency(List<String> events) {
            super(events, "依赖");
        }
    }

    /**
     * 依赖基础组件的可选消费者。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @TeaNekoInitializer(priority = 1000, dependsOn = IOptionalDependency.class)
    private static final class OptionalConsumer extends RecordingInitializer {
        private OptionalConsumer(List<String> events) {
            super(events, "消费者");
        }
    }

    /**
     * 验证传递依赖失败传播的末端消费者。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @TeaNekoInitializer(priority = 2000, dependsOn = OptionalConsumer.class)
    private static final class TailConsumer extends RecordingInitializer {
        private TailConsumer(List<String> events) {
            super(events, "末端");
        }
    }

    /**
     * 无法满足传递依赖时必须终止启动的消费者。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @TeaNekoInitializer(required = true, dependsOn = OptionalConsumer.class)
    private static final class RequiredConsumer extends RecordingInitializer {
        private RequiredConsumer(List<String> events) {
            super(events, "必须消费者");
        }
    }

    /**
     * 自身初始化失败时必须回滚的平台组件。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @TeaNekoInitializer(required = true)
    private static final class RequiredFailure extends RecordingInitializer {
        private RequiredFailure(List<String> events) {
            super(events, "必须");
        }
    }
}
