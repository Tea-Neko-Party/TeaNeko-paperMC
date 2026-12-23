package org.zexnocs.teaneko.core.event.core;

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.support.AopUtils;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.event.interfaces.IEvent;
import org.zexnocs.teaneko.core.reload.AbstractScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IClassScanner;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 编译事件处理器和继承关系，派发时只查找按优先级排好的处理器列表。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Service("eventHandlerScanner")
public class EventHandlerScanner
        extends AbstractScanner<Map<Class<?>, List<EventHandlerScanner.EventHandlerPatch<?>>>> {
    private final IBeanScanner beanScanner;
    private final IClassScanner classScanner;

    public EventHandlerScanner(IBeanScanner beanScanner, IClassScanner classScanner) {
        this.beanScanner = beanScanner;
        this.classScanner = classScanner;
    }

    /** 只从直接声明的处理器合并祖先列表，避免继承链上的处理器被重复加入。 */
    @Override
    protected Map<Class<?>, List<EventHandlerPatch<?>>> scan() {
        var declared = new HashMap<Class<?>, List<EventHandlerPatch<?>>>();
        for (var pair : beanScanner.getBeansWithAnnotation(EventListener.class).values()) {
            var listener = pair.second();
            // 代理覆盖的方法可能没有原始注解。读取目标类声明，调用仍经过容器提供的代理。
            for (var method : beanScanner.getBeanClass(listener).getMethods()) {
                // 泛型覆盖生成的桥接方法会复制注解，重复登记还会误匹配擦除后的父类型。
                if (method.isBridge() || method.isSynthetic()) {
                    continue;
                }
                var annotation = method.getAnnotation(EventHandler.class);
                if (annotation == null) {
                    continue;
                }
                var parameters = method.getParameterTypes();
                if (method.getReturnType() != void.class || parameters.length != 1
                        || !IEvent.class.isAssignableFrom(parameters[0])) {
                    throw new IllegalStateException("事件处理器应返回 void 并接收一个事件参数：" + method.toGenericString());
                }
                var invocable = AopUtils.selectInvocableMethod(method, listener.getClass());
                var patch = new EventHandlerPatch<>(listener, invocable, parameters[0], annotation);
                declared.computeIfAbsent(parameters[0], ignored -> new ArrayList<>()).add(patch);
            }
        }

        var handlers = new HashMap<>(declared);
        for (var type : classScanner.getClassesWithInterface(IEvent.class)) {
            var inherited = new ArrayList<>(declared.getOrDefault(type, List.of()));
            for (Class<?> parent = type.getSuperclass(); parent != null && IEvent.class.isAssignableFrom(parent);
                 parent = parent.getSuperclass()) {
                inherited.addAll(declared.getOrDefault(parent, List.of()));
            }
            if (!inherited.isEmpty()) {
                handlers.put(type, inherited);
            }
        }
        handlers.replaceAll((type, list) -> list.stream().sorted().toList());
        return Map.copyOf(handlers);
    }

    /**
     * @param eventClass 事件类
     * @return 已包含父类处理器的只读列表
     */
    public List<EventHandlerPatch<?>> getEventHandlerList(@Nullable Class<?> eventClass) {
        return eventClass == null ? List.of() : snapshot().getOrDefault(eventClass, List.of());
    }

    /**
     * 已校验的监听方法和它接收的事件类型。
     *
     * @param <T> 方法声明的事件参数类型
     * @author zExNocs
     * @date 2026/12/20
     * @since 4.0.0
     * @version MC-1.0.0
     */
    public static class EventHandlerPatch<T> implements Comparable<EventHandlerPatch<?>> {
        @Getter
        private final Object target;
        @Getter
        private final Method method;
        private final Class<T> eventType;
        @Getter
        private final EventHandler annotation;

        private EventHandlerPatch(Object target, Method method, Class<T> eventType, EventHandler annotation) {
            this.target = target;
            this.method = method;
            this.eventType = eventType;
            this.annotation = annotation;
        }

        /**
         * @param event 本次事件
         * @throws IllegalArgumentException 事件与处理器的声明类型不符
         * @throws ReflectiveOperationException 监听方法不可访问或调用失败
         */
        public void invoke(IEvent<?> event) throws ReflectiveOperationException {
            if (!eventType.isInstance(event)) {
                throw new IllegalArgumentException("事件 " + event.getClass().getName()
                        + " 与监听方法要求的类型不符：" + eventType.getName());
            }
            method.invoke(target, eventType.cast(event));
        }

        /** 同步处理器按声明优先级降序执行。 */
        @Override
        public int compareTo(EventHandlerPatch<?> other) {
            return Integer.compare(other.annotation.priority(), annotation.priority());
        }
    }
}
