package org.zexnocs.teaneko.app.sender;

import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.app.response.api.ResponseRegistration;
import org.zexnocs.teaneko.app.response.interfaces.IResponseService;
import org.zexnocs.teaneko.app.sender.api.ISendData;
import org.zexnocs.teaneko.app.sender.api.SendAttempt;
import org.zexnocs.teaneko.app.sender.api.SentEvent;
import org.zexnocs.teaneko.app.sender.interfaces.ISenderService;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.event.interfaces.IEvent;
import org.zexnocs.teaneko.core.event.interfaces.IEventService;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;

/**
 * 将平台请求转换为可延迟和重试的事件任务。本地请求可以复用，每轮投递使用独立的协议标识。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.8
 * @version MC-1.0.0
 */
@Service
public class SenderService implements ISenderService {
    private final IResponseService responses;
    private final IEventService events;

    public SenderService(IResponseService responses, IEventService events) {
        this.responses = responses;
        this.events = events;
    }

    /**
     * 登记响应后才允许投递事件。事件取消或投递失败时无法再收到正常响应，直接结束等待。
     */
    @Override
    public <R, S extends ISendData<R>> TaskFuture<ITaskResult<List<R>>> send(
            IEvent<S> event, Duration delay, int maxRetryCount, Duration retryDelay) {
        var data = Objects.requireNonNull(event.getData(), "发送事件缺少请求数据。");
        var registration = new ResponseRegistration<>(data.getEcho(), UUID.randomUUID(),
                data.getResponseType(), data.getObjectMapper());
        var result = responses.dispatch(registration, echo -> {
            if (event instanceof SentEvent<?> sent) {
                sent.setTaskKey(registration.key());
            }
            var attempt = new SendAttempt(registration.echo(), echo);
            return attempt.dispatch(() -> events.pushEventWithFuture(event).thenAcceptOwned(ignored -> {
                if (event.isCancelled()) {
                    throw new CancellationException("发送事件已取消。");
                }
            }));
        }, delay, maxRetryCount, retryDelay);
        result.whenComplete((ignored, failure) -> {
            if (failure != null) {
                event.setCancelled(true);
            }
        });
        return result;
    }
}
