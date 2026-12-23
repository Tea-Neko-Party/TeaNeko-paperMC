package org.zexnocs.teaneko.core.scanner;

import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.core.type.filter.TypeFilter;
import org.springframework.stereotype.Service;
import org.springframework.util.ClassUtils;
import org.zexnocs.teaneko.core.scanner.interfaces.IClassScanner;

import java.lang.annotation.Annotation;
import java.lang.reflect.Modifier;
import java.util.*;

/**
 * 在 Spring 自动配置包内发现普通类。只供初始化和显式重扫使用。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.10
 * @version MC-1.0.0
 */
@Service
public class ClassScanner implements IClassScanner {
    private final ApplicationContext context;
    private final List<String> basePackages;

    public ClassScanner(ApplicationContext context) {
        this.context = context;
        this.basePackages = List.copyOf(AutoConfigurationPackages.get(context));
    }

    /** 发现具体实现，保留类令牌的类型约束。 */
    @Override
    public <T> Set<Class<? extends T>> getClassesWithInterface(Class<T> interfaceType) {
        var result = new HashSet<Class<? extends T>>();
        for (var type : candidates(new AssignableTypeFilter(interfaceType))) {
            result.add(type.asSubclass(interfaceType));
        }
        return Set.copyOf(result);
    }

    /** 只纳入可以直接取得对应注解实例的声明。 */
    @Override
    public <A extends Annotation> Map<Class<?>, A> getClassesWithAnnotation(Class<A> annotationType) {
        var result = new HashMap<Class<?>, A>();
        for (var type : candidates(new AnnotationTypeFilter(annotationType, false))) {
            A annotation = type.getAnnotation(annotationType);
            if (annotation != null) {
                result.put(type, annotation);
            }
        }
        return Map.copyOf(result);
    }

    /** 先按注解发现候选，再取与接口实现的交集。 */
    @Override
    public <A extends Annotation, T> Map<Class<? extends T>, A> getClassesWithAnnotationAndInterface(
            Class<A> annotationType, Class<T> interfaceType) {
        var result = new HashMap<Class<? extends T>, A>();
        getClassesWithAnnotation(annotationType).forEach((type, annotation) -> {
            if (interfaceType.isAssignableFrom(type)) {
                result.put(type.asSubclass(interfaceType), annotation);
            }
        });
        return Map.copyOf(result);
    }

    /** 与上下文共用资源加载器，类加载失败时中止整轮发现，防止发布残缺索引。 */
    private Set<Class<?>> candidates(TypeFilter filter) {
        var provider = new ClassPathScanningCandidateComponentProvider(false, context.getEnvironment());
        provider.setResourceLoader(context);
        provider.addIncludeFilter(filter);
        var types = new HashSet<Class<?>>();
        for (String basePackage : basePackages) {
            for (var definition : provider.findCandidateComponents(basePackage)) {
                String name = definition.getBeanClassName();
                if (name == null) {
                    throw new IllegalStateException("扫描候选类缺少类名：" + definition.getResourceDescription());
                }
                try {
                    Class<?> type = ClassUtils.forName(name, context.getClassLoader());
                    if (!type.isInterface() && !Modifier.isAbstract(type.getModifiers())) {
                        types.add(type);
                    }
                } catch (ClassNotFoundException | LinkageError error) {
                    throw new IllegalStateException("无法加载扫描候选类：" + name, error);
                }
            }
        }
        return types;
    }
}
