package org.zexnocs.teaneko.core.event.core;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.event.interfaces.IEvent;
import org.zexnocs.teaneko.core.reload.AbstractScanner;
import org.zexnocs.teaneko.core.utils.scanner.inerfaces.IClassScanner;

import java.util.HashMap;
import java.util.Map;

/**
 * 扫描带有 Event 类型注解的 IEvent，且 key 不为空的类
 *
 * @see Event
 * @see IEvent
 * @author zExNocs
 * @date 2026/09/13
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Service("eventScanner")
public class EventScanner extends AbstractScanner {
    /// key → 事件数据类型
    @SuppressWarnings("rawtypes")
    private volatile Map<String, Class<? extends IEvent>> eventMap = Map.of();
    private final IClassScanner iClassScanner;

    @Autowired
    public EventScanner(IClassScanner iClassScanner) {
        this.iClassScanner = iClassScanner;
    }

    /**
     * 扫描带有 Event 注解的 IEvent，且 key 不为空的类
     */
    @Override
    protected synchronized void _scan() {
        var map = iClassScanner.getClassesWithAnnotationAndInterface(Event.class, IEvent.class);
        Map<String, Class<? extends IEvent>> scannedEvents = new HashMap<>();
        for(var entry : map.entrySet()) {
            var clazz = entry.getKey();
            var eventAnnotation = entry.getValue();
            var key = eventAnnotation.value();
            if(key == null || key.isBlank()) {
                // 如果 key 为空，则跳过
                continue;
            }
            // 将事件类型和数据类型添加到 eventMap 中
            scannedEvents.put(key, clazz);
        }
        eventMap = Map.copyOf(scannedEvents);
    }

    /**
     * 清理原始数据的方法。
     *
     */
    @Override
    protected synchronized void _clear() {
        eventMap = Map.of();
    }

    /**
     * 根据 key 获取事件类型和数据类型
     * @param key 事件类型的 key
     * @return IEvent<?> 事件类型
     */
    @SuppressWarnings("rawtypes")
    public Class<? extends IEvent> getEventType(String key) {
        if (key == null || key.isEmpty()) {
            return null;
        }
        return eventMap.get(key);
    }
}
