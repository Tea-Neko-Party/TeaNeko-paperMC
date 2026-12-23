package org.zexnocs.teaneko.app.client.api;

import org.zexnocs.teaneko.app.sender.api.ISendData;
import org.zexnocs.teaneko.app.sender.api.ISendTransport;
import org.zexnocs.teaneko.core.event.interfaces.IEvent;

/**
 * 负责收发平台消息的客户端。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.8
 * @version MC-1.0.0
 */
public interface IClient extends ISendTransport<ISendData<?>> {
    /**
     * 发送消息到服务器。
     *
     * @param message 要发送的消息
     */
    void send(String message);

    /**
     * 默认按协议序列化请求，支持直接发送结构化数据的客户端可以覆盖此方法。
     *
     * @param data 发送数据对象
     */
    @Override
    default void send(ISendData<?> data) {
        send(data.toSendString());
    }

    /**
     * @param message 接收到的原始消息
     * @return 解析得到的收件事件或响应事件
     */
    IEvent<?> handle(String message);
}
