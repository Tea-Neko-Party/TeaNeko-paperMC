package org.zexnocs.teaneko.core.scanner;

import org.springframework.aop.support.AopUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.framework.pair.IndependentPair;
import org.zexnocs.teaneko.core.framework.pair.Pair;
import org.zexnocs.teaneko.core.scanner.exception.InterfaceAndAnnotationInconsistencyException;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;

import java.lang.annotation.Annotation;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 在初始化和显式重扫期间发现 Spring Bean，使用目标类型校验声明，返回容器管理的原实例。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.2
 * @version MC-1.0.0
 */
@Component
public class BeanScanner implements IBeanScanner {
    private final ApplicationContext context;

    public BeanScanner(ApplicationContext context) {
        this.context = context;
    }

    @Override
    public Class<?> getBeanClass(Object bean) {
        return AopUtils.getTargetClass(bean);
    }

    @Override
    public <T> Class<? extends T> getBeanClass(Object bean, Class<T> beanInterface) {
        return getBeanClass(bean).asSubclass(beanInterface);
    }

    @Override
    public <T> Map<String, T> getBeansOfType(Class<T> interfaceType) {
        return Collections.unmodifiableMap(context.getBeansOfType(interfaceType));
    }

    @Override
    public <A extends Annotation> Map<String, Pair<A, Object>> getBeansWithAnnotation(Class<A> annotationType) {
        return getBeansWithAnnotationAndInterface(annotationType, Object.class);
    }

    /** 统一校验注解、目标类型和可调用的代理类型，发现冲突时不返回部分结果。 */
    @Override
    public <A extends Annotation, T> Map<String, Pair<A, T>> getBeansWithAnnotationAndInterface(
            Class<A> annotationType, Class<T> interfaceType) {
        var result = new LinkedHashMap<String, Pair<A, T>>();
        context.getBeansWithAnnotation(annotationType).forEach((name, bean) -> {
            Class<?> type = getBeanClass(bean);
            if (!interfaceType.isAssignableFrom(type) || !interfaceType.isInstance(bean)) {
                throw new InterfaceAndAnnotationInconsistencyException("Bean " + name + " 声明了 "
                        + annotationType.getName() + "，但未实现接口 " + interfaceType.getName());
            }
            A annotation = type.getAnnotation(annotationType);
            if (annotation == null) {
                throw new InterfaceAndAnnotationInconsistencyException(
                        "无法从 Bean " + name + " 的目标类型获取注解 " + annotationType.getName());
            }
            result.put(name, IndependentPair.of(annotation, interfaceType.cast(bean)));
        });
        return Collections.unmodifiableMap(result);
    }
}
