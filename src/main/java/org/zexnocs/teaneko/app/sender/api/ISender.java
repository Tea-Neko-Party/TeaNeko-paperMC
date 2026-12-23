package org.zexnocs.teaneko.app.sender.api;

import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.event.interfaces.IEvent;

import java.time.Duration;
import java.util.List;

/**
 * 向平台提交请求或自定义发送事件。
 * @param <S> 请求数据类型
 * @param <R> 响应列表的元素类型
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.9
 * @version MC-1.0.0
 */
public interface ISender<S extends ISendData<R>, R> {
    /**
     * 发送信息，并返回 future 来允许处理响应信息。
     *
     * @param sendData      要发送的数据
     * @param delay         发送延迟的时间
     * @param maxRetryCount 最大重试次数
     * @param retryDelay    重试延迟的时间
     * @return {@link TaskFuture }<{@link ITaskResult }<{@link List }<{@link R }>>>
     */
    TaskFuture<ITaskResult<List<R>>> sendWithFuture(S sendData, Duration delay, int maxRetryCount, Duration retryDelay);

    /**
     * 发送信息，不返回 future，适用于不需要处理响应信息的场景。
     *
     * @param sendData 要发送的数据
     * @param delay 发送延迟的时间
     * @param maxRetryCount 最大重试次数
     * @param retryDelay    重试延迟的时间
     */
    default void send(S sendData, Duration delay, int maxRetryCount, Duration retryDelay) {
        sendWithFuture(sendData, delay, maxRetryCount, retryDelay)
                .finish();
    }

    /**
     * 使用自定义事件发送信息，并返回 future 来允许处理响应信息。
     *
     * @param event         要发送的数据事件
     * @param delay         发送延迟的时间
     * @param maxRetryCount 最大重试次数
     * @param retryDelay    重试延迟的时间
     * @return {@link TaskFuture }<{@link ITaskResult }<{@link List }<{@link R }>>>
     */
    TaskFuture<ITaskResult<List<R>>> sendWithFuture(IEvent<S> event, Duration delay, int maxRetryCount, Duration retryDelay);

    /**
     * 使用自定义事件发送信息，不返回 future，适用于不需要处理响应信息的场景。
     *
     * @param event         要发送的数据事件
     * @param delay         发送延迟的时间
     * @param maxRetryCount 最大重试次数
     * @param retryDelay    重试延迟的时间
     */
    default void send(IEvent<S> event, Duration delay, int maxRetryCount, Duration retryDelay) {
        sendWithFuture(event, delay, maxRetryCount, retryDelay)
                .finish();
    }
}
