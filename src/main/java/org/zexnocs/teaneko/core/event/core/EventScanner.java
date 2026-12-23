package org.zexnocs.teaneko.core.event.core;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.event.interfaces.IEvent;
import org.zexnocs.teaneko.core.reload.AbstractScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IClassScanner;

import java.util.HashMap;
import java.util.Map;

/**
 * 同时发布事件标识和处理命名空间，未声明标识的事件仍可按类派发。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Service("eventScanner")
public class EventScanner extends AbstractScanner<EventScanner.Index> {
    private final IClassScanner classScanner;

    public EventScanner(IClassScanner classScanner) {
        this.classScanner = classScanner;
    }

    /** 同一事件标识不能绑定多个事件类型。 */
    @Override
    protected Index scan() {
        var types = classScanner.getClassesWithAnnotationAndInterface(Event.class, IEvent.class);
        var events = new HashMap<String, Class<?>>();
        var namespaces = new HashMap<Class<?>, String>();
        types.forEach((type, annotation) -> {
            var key = annotation.value();
            if (!annotation.namespace().isEmpty()) {
                namespaces.put(type, annotation.namespace());
            }
            if (!key.isBlank() && events.putIfAbsent(key, type) != null) {
                throw new IllegalStateException("事件标识重复：" + key);
            }
        });
        return new Index(Map.copyOf(events), Map.copyOf(namespaces));
    }

    /**
     * @param key 事件标识
     * @return 事件类型，未注册时为空
     */
    @SuppressWarnings("rawtypes")
    public @Nullable Class<? extends IEvent> getEventType(@Nullable String key) {
        Class<?> type = key == null || key.isEmpty() ? null : snapshot().events().get(key);
        return type == null ? null : type.asSubclass(IEvent.class);
    }

    /**
     * @param type 事件运行时类型
     * @return 已声明的任务命名空间，未指定时由派发服务选择默认值
     */
    public @Nullable String getProcessNamespace(Class<?> type) {
        return snapshot().namespaces().get(type);
    }

    /**
     * 同一轮扫描得到的事件名称与任务命名空间。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    record Index(Map<String, Class<?>> events, Map<Class<?>, String> namespaces) {
    }
}
