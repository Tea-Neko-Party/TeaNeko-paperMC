package org.zexnocs.teaneko.app.sender.interfaces;

import org.zexnocs.teaneko.app.response.exception.ResponseEchoDuplicateException;
import org.zexnocs.teaneko.app.sender.api.ISendData;
import org.zexnocs.teaneko.app.sender.api.SentEvent;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.event.interfaces.IEvent;

import java.time.Duration;
import java.util.List;

/**
 * 统一安排发送任务和响应登记。发送方可以使用标准事件或传入自定义事件。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.8
 * @version MC-1.0.0
 */
public interface ISenderService {
    /**
     * 通过标准事件提交发送请求。
     *
     * @param <R>           响应数据类型
     * @param <S>           发送数据类型，必须实现 {@link ISendData} 接口
     * @param sendData      要发送的数据
     * @param delay         首次发送延迟
     * @param maxRetryCount 最大重试次数
     * @param retryDelay    重试间隔
     * @return 由响应或发送异常结束的任务
     * @throws ResponseEchoDuplicateException 同一关联标识仍在等待响应
     */
    default <R, S extends ISendData<R>> TaskFuture<ITaskResult<List<R>>> send(
            S sendData,
            Duration delay,
            int maxRetryCount,
            Duration retryDelay) throws ResponseEchoDuplicateException {
        return send(new SentEvent<>(sendData), delay, maxRetryCount, retryDelay);
    }

    /**
     * 通过自定义事件提交发送请求。
     *
     * @param <R>           响应数据类型
     * @param <S>           发送数据类型，必须实现 {@link ISendData} 接口
     * @param event         包含该数据的事件
     * @param delay         首次发送延迟
     * @param maxRetryCount 最大重试次数
     * @param retryDelay    重试间隔
     * @return 由响应或发送异常结束的任务
     * @throws ResponseEchoDuplicateException 同一关联标识仍在等待响应
     */
    <R, S extends ISendData<R>> TaskFuture<ITaskResult<List<R>>> send(
            IEvent<S> event,
            Duration delay,
            int maxRetryCount,
            Duration retryDelay) throws ResponseEchoDuplicateException;
}
