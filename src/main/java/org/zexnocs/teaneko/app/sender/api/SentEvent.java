package org.zexnocs.teaneko.app.sender.api;

import lombok.Getter;
import lombok.Setter;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.event.AbstractEvent;

import java.util.UUID;

/**
 * 标准发送事件，允许监听器在投递前处理或取消请求。
 * @param <T> 请求数据类型
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.8
 * @version MC-1.0.0
 */
public class SentEvent<T extends ISendData<?>> extends AbstractEvent<T> {

    /// 发送服务分配的任务标识，与平台关联标识分离。
    @Setter
    @Getter
    private @Nullable UUID taskKey;

    /**
     * 事件的构造函数。
     *
     * @param data 发送请求
     */
    public SentEvent(@Nullable T data) {
        super(data);
    }

    /**
     * 监听器处理完成且没有取消事件后，向请求指定的通道投递。
     */
    @Override
    public void _afterNotify() {
        SendAttempt.deliver(getData());
    }
}
