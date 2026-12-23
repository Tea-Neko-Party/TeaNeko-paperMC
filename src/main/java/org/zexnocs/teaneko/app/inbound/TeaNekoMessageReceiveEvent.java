package org.zexnocs.teaneko.app.inbound;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.app.inbound.api.ITeaNekoReceivedMessage;
import org.zexnocs.teaneko.core.event.AbstractEvent;

/**
 * 通知监听器有新消息到达。事件按运行时类型分派，监听特定平台时应使用该平台的事件子类。
 * @param <T> 携带客户端上下文的收件类型
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.9
 * @version MC-1.0.0
 */
public class TeaNekoMessageReceiveEvent<T extends ITeaNekoReceivedMessage> extends AbstractEvent<T> {
    /**
     * @param data 来源客户端收到的消息
     */
    public TeaNekoMessageReceiveEvent(@Nullable T data) {
        super(data);
    }
}
