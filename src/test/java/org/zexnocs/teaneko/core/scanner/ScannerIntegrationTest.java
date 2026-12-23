package org.zexnocs.teaneko.core.scanner;

import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.context.support.GenericApplicationContext;
import org.zexnocs.teaneko.core.database.itemdata.metadata.EmptyItemMetadata;
import org.zexnocs.teaneko.core.database.itemdata.metadata.ItemMetadataScanner;
import org.zexnocs.teaneko.core.event.core.Event;
import org.zexnocs.teaneko.core.event.core.EventHandlerScanner;
import org.zexnocs.teaneko.core.event.core.EventScanner;
import org.zexnocs.teaneko.core.event.object.AEvent;
import org.zexnocs.teaneko.core.event.object.AListener;
import org.zexnocs.teaneko.core.event.object.BEvent;
import org.zexnocs.teaneko.core.event.object.BListener;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 通过真实 Spring 容器验证类扫描、代理 Bean 发现和业务索引发布。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class ScannerIntegrationTest {
    @Test
    void inheritedHandlersAreInvokedOnceInPriorityOrderAndRemovedOnlyOnReload() throws Exception {
        try (var context = new GenericApplicationContext()) {
            AutoConfigurationPackages.register(context, AEvent.class.getPackageName(), getClass().getPackageName());
            var parent = (AListener) new ProxyFactory(new AListener()).getProxy();
            context.registerBean("parent", AListener.class, () -> parent);
            context.registerBean("child", BListener.class);
            context.refresh();
            var classes = new ClassScanner(context);
            var events = new EventScanner(classes);
            events.init();
            assertSame(ChildEvent.class, events.getEventType("child-event"));
            assertEquals("child-queue", events.getProcessNamespace(ChildEvent.class));
            assertNull(events.getProcessNamespace(BEvent.class));

            var scanner = new EventHandlerScanner(new BeanScanner(context), classes);
            scanner.init();

            var handlers = scanner.getEventHandlerList(ChildEvent.class);
            assertEquals(2, handlers.size());
            assertSame(parent, handlers.getFirst().getTarget());
            assertInstanceOf(BListener.class, handlers.getLast().getTarget());
            assertThrows(UnsupportedOperationException.class, handlers::clear);
            var counter = new AtomicInteger();
            var event = new ChildEvent(counter);
            for (var handler : handlers) {
                handler.invoke(event);
            }
            assertEquals(2, counter.get());

            context.removeBeanDefinition("parent");
            assertSame(handlers, scanner.getEventHandlerList(ChildEvent.class));
            scanner.reload();
            assertEquals(1, scanner.getEventHandlerList(ChildEvent.class).size());
            assertEquals(2, handlers.size());
        }
    }

    @Test
    void metadataUsesTheConfiguredScanRootAndPublishesBothDirections() {
        try (var context = new GenericApplicationContext()) {
            AutoConfigurationPackages.register(context, EmptyItemMetadata.class.getPackageName());
            context.refresh();
            var scanner = new ItemMetadataScanner(new ClassScanner(context));
            scanner.init();
            assertSame(EmptyItemMetadata.class, scanner.getClassFromType("null"));
            assertEquals("null", scanner.getTypeFromClass(EmptyItemMetadata.class));
        }
    }

    /**
     * 没有独立监听方法的第三层事件，父类和祖先的处理器都应只合并一次。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @Event(value = "child-event", namespace = "child-queue")
    static final class ChildEvent extends BEvent {
        ChildEvent(AtomicInteger counter) {
            super(counter);
        }
    }
}
