package org.zexnocs.teaneko;

import org.springframework.beans.factory.config.DependencyDescriptor;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.annotation.ContextAnnotationAutowireCandidateResolver;
import org.springframework.util.ClassUtils;
import org.zexnocs.teaneko.app.TeaNekoAppApplication;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 让完整应用和带有扩展的测试容器以相同规则检查项目 Bean 的装配依赖。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class SpringBeanGraph {
    private static final String BASE = TeaNekoAppApplication.ROOT_SCAN_PACKAGE + ".";

    private SpringBeanGraph() {
    }

    /**
     * @param beans 尚未刷新、需要直接解析项目注入点的测试容器
     */
    public static void requireDirectInjection(DefaultListableBeanFactory beans) {
        beans.setAllowCircularReferences(false);
        beans.setAutowireCandidateResolver(new DirectInjectionResolver());
    }

    /**
     * 只读取已注册的依赖，避免为验证而额外创建工厂产物。
     *
     * @param beans 已启动的测试容器
     * @param required 本场景必须包含的类型，防止扫描范围缩小后漏检
     */
    public static void assertAcyclic(DefaultListableBeanFactory beans, Class<?>... required) {
        assertFalse(beans.isAllowCircularReferences());
        assertInstanceOf(DirectInjectionResolver.class, beans.getAutowireCandidateResolver());
        var project = new TreeSet<String>();
        var candidates = beans.getBeanNamesIterator();
        while (candidates.hasNext()) {
            var name = candidates.next();
            var type = beans.getType(name, false);
            if (type != null && (ClassUtils.getUserClass(type).getName().startsWith(BASE)
                    || ClassUtils.getAllInterfacesForClassAsSet(type).stream()
                    .anyMatch(contract -> contract.getName().startsWith(BASE)))) {
                project.add(name);
            }
        }
        for (var type : required) {
            assertTrue(Arrays.stream(beans.getBeanNamesForType(type, true, false))
                    .anyMatch(project::contains), type::getName);
        }
        var graph = new DependencyGraph();
        for (var name : project) {
            // 穿过框架工厂和代理，遇到下一个项目 Bean 后交给图遍历继续检查。
            var pending = new ArrayDeque<>(Arrays.asList(beans.getDependenciesForBean(name)));
            var visited = new HashSet<String>();
            while (!pending.isEmpty()) {
                var dependency = pending.removeFirst();
                if (project.contains(dependency)) {
                    graph.add(name, dependency);
                } else if (visited.add(dependency)) {
                    pending.addAll(Arrays.asList(beans.getDependenciesForBean(dependency)));
                }
            }
        }
        graph.assertAcyclic();
    }

    /**
     * 对项目内的注入点直接解析构造依赖，保留 Spring 对第三方组件的原有延迟语义。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class DirectInjectionResolver extends ContextAnnotationAutowireCandidateResolver {
        @Override
        protected boolean isLazy(DependencyDescriptor descriptor) {
            return !descriptor.getMember().getDeclaringClass().getName().startsWith(BASE) && super.isLazy(descriptor);
        }
    }
}
