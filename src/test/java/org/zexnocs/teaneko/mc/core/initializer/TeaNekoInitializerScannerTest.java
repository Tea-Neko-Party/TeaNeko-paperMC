package org.zexnocs.teaneko.mc.core.initializer;

import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.framework.pair.IndependentPair;
import org.zexnocs.teaneko.core.framework.pair.Pair;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;
import org.zexnocs.teaneko.mc.core.initializer.api.IFoliaInitializerDependency;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;

import java.lang.annotation.Annotation;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

/**
 * 验证初始化器依赖校验、就绪节点排序和重扫快照保留。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
 */
class TeaNekoInitializerScannerTest {
    @Test
    void publicationCannotReenterTheScannerOrReplaceAReadyPlan() {
        var publisher = spy(new LowDependency());
        var scanner = new TeaNekoInitializerScanner(new TestBeanScanner(publisher));
        scanner.init();
        var previous = scanner.getInitializerDefinitions();
        var calls = new AtomicInteger();
        doAnswer(invocation -> {
            if (calls.incrementAndGet() == 1) {
                scanner.reload();
            }
            return publisher;
        }).when(publisher).publication();
        assertThrows(IllegalStateException.class, scanner::reload);
        assertSame(previous, scanner.getInitializerDefinitions());
        scanner.reload();
        assertEquals(2, calls.get());
    }

    /**
     * 验证优先级降序以及相同优先级下的稳定类名顺序。
     */
    @Test
    void shouldSortInitializersByPriorityAndClassName() {
        TeaNekoInitializerScanner scanner = new TeaNekoInitializerScanner(new TestBeanScanner());

        scanner.init();

        List<String> classNames = scanner.getInitializerDefinitions().stream()
                .map(definition -> definition.initializer().getClass().getName())
                .toList();
        assertEquals(List.of(
                RequiredHighPriorityInitializer.class.getName(),
                AlphaDefaultInitializer.class.getName(),
                BetaDefaultInitializer.class.getName()
        ), classNames);
    }

    /**
     * 验证初始化器默认可选，并保留必须初始化器声明。
     */
    @Test
    void shouldKeepRequiredMetadataAndOptionalDefault() {
        TeaNekoInitializerScanner scanner = new TeaNekoInitializerScanner(new TestBeanScanner());

        scanner.init();

        var initializerDefinitions = scanner.getInitializerDefinitions();
        assertTrue(initializerDefinitions.getFirst().metadata().required());
        assertFalse(initializerDefinitions.get(1).metadata().required());
        assertEquals(100, initializerDefinitions.getFirst().metadata().priority());
        assertEquals(0, initializerDefinitions.get(1).metadata().priority());
        assertTrue(initializerDefinitions.get(1).dependencies().isEmpty());
    }

    @Test
    void dependenciesOverridePriorityAndNewlyReadyNodesUseTheirOwnPriority() {
        var scanner = new TeaNekoInitializerScanner(new TestBeanScanner(
                new HighConsumer(), new LowDependency(), new AlphaDefaultInitializer(), new MiddleConsumer()));
        scanner.init();

        assertEquals(List.of(AlphaDefaultInitializer.class, LowDependency.class,
                        MiddleConsumer.class, HighConsumer.class),
                scanner.getInitializerDefinitions().stream().map(definition -> definition.type()).toList());
        assertEquals(List.of(MiddleConsumer.class), scanner.getInitializerDefinitions().getLast().dependencies());
        assertThrows(UnsupportedOperationException.class, () -> scanner.getInitializerDefinitions().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> scanner.getInitializerDefinitions().getLast().dependencies().clear());
    }

    @Test
    void twoContractsFromOneProviderShareOneDependencyAndAmbiguityPreservesThePlan() {
        var beans = new TestBeanScanner(new ContractConsumer(), new LowDependency());
        var scanner = new TeaNekoInitializerScanner(beans);
        scanner.init();
        var plan = scanner.getInitializerDefinitions();
        assertEquals(List.of(LowDependency.class, ContractConsumer.class),
                plan.stream().map(definition -> definition.type()).toList());
        assertEquals(List.of(LowDependency.class), plan.getLast().dependencies());

        beans.replace(new ContractConsumer(), new LowDependency(), new OtherProvider());
        var failure = assertThrows(IllegalArgumentException.class, scanner::reload);
        assertTrue(failure.getMessage().contains(IFirstContract.class.getName()));
        assertTrue(failure.getMessage().contains(LowDependency.class.getName()));
        assertTrue(failure.getMessage().contains(OtherProvider.class.getName()));
        assertSame(plan, scanner.getInitializerDefinitions());

        beans.replace(new ContractConsumer(), new OtherProvider());
        var missing = assertThrows(IllegalArgumentException.class, scanner::reload);
        assertTrue(missing.getMessage().contains(ISecondContract.class.getName()));
        assertSame(plan, scanner.getInitializerDefinitions());
    }

    @Test
    void publishedContractsResolveToTheirInitializerAndAmbiguityPreservesThePlan() {
        var publisher = new Publisher();
        var beans = new TestBeanScanner(new ContractConsumer(), publisher);
        var scanner = new TeaNekoInitializerScanner(beans);
        scanner.init();
        var plan = scanner.getInitializerDefinitions();
        assertEquals(List.of(Publisher.class), plan.getLast().dependencies());
        assertEquals(1, publisher.reads);

        beans.replace(new ContractConsumer(), publisher, new OtherProvider());
        var failure = assertThrows(IllegalArgumentException.class, scanner::reload);
        assertTrue(failure.getMessage().contains(Publisher.class.getName()));
        assertTrue(failure.getMessage().contains(OtherProvider.class.getName()));
        assertSame(plan, scanner.getInitializerDefinitions());
        assertEquals(2, publisher.reads);
    }

    @Test
    void rejectsMissingSelfDuplicateAndCircularDependenciesBeforePublishing() {
        List<ITeaNekoInitializer[]> invalid = List.of(
                new ITeaNekoInitializer[]{new HighConsumer()},
                new ITeaNekoInitializer[]{new SelfDependency()},
                new ITeaNekoInitializer[]{new DuplicateDependency(), new LowDependency()},
                new ITeaNekoInitializer[]{new LowDependency(), new LowDependency()},
                new ITeaNekoInitializer[]{new CircularFirst(), new CircularSecond()});
        for (var definitions : invalid) {
            var scanner = new TeaNekoInitializerScanner(new TestBeanScanner(definitions));
            assertThrows(IllegalArgumentException.class, scanner::init);
            assertTrue(scanner.getInitializerDefinitions().isEmpty());
        }
    }

    @Test
    void failedReloadKeepsThePreviousCompletePlanAndCanRecoverExplicitly() {
        var beans = new TestBeanScanner(new LowDependency(), new MiddleConsumer());
        var scanner = new TeaNekoInitializerScanner(beans);
        scanner.init();
        var previous = scanner.getInitializerDefinitions();

        beans.replace(new HighConsumer());
        assertThrows(IllegalArgumentException.class, scanner::reload);
        assertSame(previous, scanner.getInitializerDefinitions());
        beans.replace(new HighConsumer(), new LowDependency(), new MiddleConsumer());
        scanner.reload();
        assertEquals(3, scanner.getInitializerDefinitions().size());
        assertNotSame(previous, scanner.getInitializerDefinitions());
    }

    @Test
    void failedFirstScanCanBeRetriedWithoutPublishingPartialDefinitions() {
        var beans = new TestBeanScanner(new HighConsumer());
        var scanner = new TeaNekoInitializerScanner(beans);
        assertThrows(IllegalArgumentException.class, scanner::init);
        beans.replace(new LowDependency());
        scanner.init();
        assertEquals(LowDependency.class, scanner.getInitializerDefinitions().getFirst().type());
    }

    @Test
    void explicitReloadBeforeInitPublishesAReadyPlanWithoutAnotherImplicitScan() {
        var beans = new TestBeanScanner(new LowDependency());
        var scanner = new TeaNekoInitializerScanner(beans);
        scanner.reload();
        var published = scanner.getInitializerDefinitions();
        beans.replace(new HighConsumer());

        scanner.init();
        assertSame(published, scanner.getInitializerDefinitions());
    }

    @Test
    void explicitReloadRecoveryAfterInitialFailureAlsoMarksThePlanReady() {
        var beans = new TestBeanScanner(new HighConsumer());
        var scanner = new TeaNekoInitializerScanner(beans);
        assertThrows(IllegalArgumentException.class, scanner::init);
        beans.replace(new LowDependency());
        scanner.reload();
        var published = scanner.getInitializerDefinitions();
        beans.replace(new HighConsumer());

        scanner.init();
        assertSame(published, scanner.getInitializerDefinitions());
    }

    /**
     * 为扫描器测试提供固定的初始化器 Bean 集合。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since paperMC-1.0.0alpha
     * @version MC-1.0.0
     */
    private static final class TestBeanScanner implements IBeanScanner {
        private final Map<String, Pair<TeaNekoInitializer, ITeaNekoInitializer>> initializers;

        private TestBeanScanner() {
            this(new BetaDefaultInitializer(), new RequiredHighPriorityInitializer(), new AlphaDefaultInitializer());
        }

        private TestBeanScanner(ITeaNekoInitializer... definitions) {
            initializers = new LinkedHashMap<>();
            replace(definitions);
        }

        private void replace(ITeaNekoInitializer... definitions) {
            initializers.clear();
            for (int index = 0; index < definitions.length; index++) {
                addInitializer("initializer" + index, definitions[index]);
            }
        }

        /**
         * 将测试初始化器及其类注解写入模拟扫描结果。
         *
         * @param name Bean 名称
         * @param initializer 初始化器实例
         */
        private void addInitializer(String name, ITeaNekoInitializer initializer) {
            initializers.put(
                    name,
                    IndependentPair.of(
                            initializer.getClass().getAnnotation(TeaNekoInitializer.class),
                            initializer
                    )
            );
        }

        /**
         * 返回测试 Bean 的实际类型。
         *
         * @param bean Bean 实例
         * @return Bean 实际类型
         */
        @Override
        public Class<?> getBeanClass(Object bean) {
            return bean.getClass();
        }

        /**
         * 返回符合指定接口的测试 Bean 类型。
         *
         * @param bean Bean 实例
         * @param beanInterface 期望接口
         * @param <T> 接口类型
         * @return Bean 实际类型
         */
        @Override
        public <T> Class<? extends T> getBeanClass(Object bean, Class<T> beanInterface) {
            return bean.getClass().asSubclass(beanInterface);
        }

        /**
         * 当前测试不需要按接口查询 Bean。
         *
         * @param interfaceType 接口类型
         * @param <T> Bean 类型
         * @return 空映射
         */
        @Override
        public <T> Map<String, T> getBeansOfType(Class<T> interfaceType) {
            return Map.of();
        }

        /**
         * 当前测试不需要仅按注解查询 Bean。
         *
         * @param annotationType 注解类型
         * @param <A> 注解类型
         * @return 空映射
         */
        @Override
        public <A extends Annotation> Map<String, Pair<A, Object>> getBeansWithAnnotation(
                Class<A> annotationType) {
            return Map.of();
        }

        /**
         * 返回固定的初始化器定义集合。
         *
         * @param annotationType 初始化器注解类型
         * @param interfaceType 初始化器接口类型
         * @param <A> 注解类型
         * @param <T> 初始化器类型
         * @return 初始化器定义映射
         */
        @Override
        public <A extends Annotation, T> Map<String, Pair<A, T>>
        getBeansWithAnnotationAndInterface(Class<A> annotationType, Class<T> interfaceType) {
            Map<String, Pair<A, T>> result = new LinkedHashMap<>();
            initializers.forEach((name, pair) -> result.put(name,
                    IndependentPair.of(annotationType.cast(pair.first()), interfaceType.cast(pair.second()))));
            return result;
        }
    }

    /**
     * 表示优先执行且失败时必须终止启动的测试初始化器。
     *
     * @author zExNocs
     * @date 2026/09/12
     * @since paperMC-1.0.0alpha
     */
    @TeaNekoInitializer(required = true, priority = 100)
    private static final class RequiredHighPriorityInitializer implements ITeaNekoInitializer {
        /**
         * 测试初始化器无需创建资源。
         *
         * @param plugin 当前 Paper 插件
         */
        @Override
        public void initialize(JavaPlugin plugin) {
        }
    }

    /**
     * 表示类名排序靠前的默认优先级测试初始化器。
     *
     * @author zExNocs
     * @date 2026/09/12
     * @since paperMC-1.0.0alpha
     */
    @TeaNekoInitializer
    private static final class AlphaDefaultInitializer implements ITeaNekoInitializer {
        /**
         * 测试初始化器无需创建资源。
         *
         * @param plugin 当前 Paper 插件
         */
        @Override
        public void initialize(JavaPlugin plugin) {
        }
    }

    /**
     * 表示类名排序靠后的默认优先级测试初始化器。
     *
     * @author zExNocs
     * @date 2026/09/12
     * @since paperMC-1.0.0alpha
     */
    @TeaNekoInitializer
    private static final class BetaDefaultInitializer implements ITeaNekoInitializer {
        /**
         * 测试初始化器无需创建资源。
         *
         * @param plugin 当前 Paper 插件
         */
        @Override
        public void initialize(JavaPlugin plugin) {
        }
    }

    /**
     * 依赖图测试中无需创建资源的初始化器基类。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private abstract static class EmptyInitializer implements ITeaNekoInitializer {
        /** @param plugin 测试初始化借用的插件 */
        @Override
        public void initialize(JavaPlugin plugin) {
        }
    }

    /**
     * 两个提供者都可提供的业务契约。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private interface IFirstContract extends IFoliaInitializerDependency {
    }

    /**
     * 只有低优先级组件提供的业务契约。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private interface ISecondContract extends IFoliaInitializerDependency {
    }

    /**
     * 初始化与读取由不同对象负责，消费者等待发布者完成。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @TeaNekoInitializer
    private static final class Publisher extends EmptyInitializer {
        private final LowDependency contracts = new LowDependency();
        private int reads;

        /** @return 本轮扫描复用的两个契约的实现 */
        @Override
        public IFoliaInitializerDependency publication() {
            reads++;
            return contracts;
        }
    }

    /**
     * 仅实现第一个契约，用于构造提供者冲突和缺失。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @TeaNekoInitializer
    private static final class OtherProvider extends EmptyInitializer implements IFirstContract {
    }

    /**
     * 同时使用两个契约，实际只等待一个初始化器。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @TeaNekoInitializer(priority = 1000, dependsOn = {IFirstContract.class, ISecondContract.class})
    private static final class ContractConsumer extends EmptyInitializer {
    }

    /**
     * 比消费者优先级低的依赖。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @TeaNekoInitializer(priority = -100)
    private static final class LowDependency extends EmptyInitializer implements IFirstContract, ISecondContract {
    }

    /**
     * 依赖链中的中间消费者。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @TeaNekoInitializer(priority = 1000, dependsOn = LowDependency.class)
    private static final class MiddleConsumer extends EmptyInitializer {
    }

    /**
     * 优先级最高但必须等待传递依赖的消费者。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @TeaNekoInitializer(priority = 2000, dependsOn = MiddleConsumer.class)
    private static final class HighConsumer extends EmptyInitializer {
    }

    /**
     * 非法自依赖声明。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @TeaNekoInitializer(dependsOn = SelfDependency.class)
    private static final class SelfDependency extends EmptyInitializer {
    }

    /**
     * 非法重复依赖声明。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @TeaNekoInitializer(dependsOn = {LowDependency.class, LowDependency.class})
    private static final class DuplicateDependency extends EmptyInitializer {
    }

    /**
     * 循环依赖的第一个节点。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @TeaNekoInitializer(dependsOn = CircularSecond.class)
    private static final class CircularFirst extends EmptyInitializer {
    }

    /**
     * 循环依赖的第二个节点。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @TeaNekoInitializer(dependsOn = CircularFirst.class)
    private static final class CircularSecond extends EmptyInitializer {
    }
}
