package org.zexnocs.teaneko.app.response.interfaces;

import org.zexnocs.teaneko.app.response.api.ResponseRegistration;
import org.zexnocs.teaneko.app.response.exception.ResponseEchoDuplicateException;
import org.zexnocs.teaneko.core.actuator.task.api.ITaskConfig;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;

import java.time.Duration;
import java.util.List;
import java.util.function.Function;

/**
 * 关联协议响应与异步任务。由登记方统一管理关联标识的占用、重试和释放。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.8
 * @version MC-1.0.0
 */
public interface IResponseService {
    /**
     * 每次尝试发起一次异步投递。投递成功且收到首份回执后才结算本轮，
     * 失败回执按任务策略重试，投递异常和取消直接终止。调用方撤销或超时会取消本次投递，
     * 已经交给外部平台的数据无法撤回。共享任务只能交付可独立取消的观察句柄。
     *
     * @param registration 仅属于本次请求的登记
     * @param delivery 接收本轮独立的协议标识，启动投递并返回代表实际投递完成的任务
     * @param delay 首次投递延迟
     * @param maxRetries 失败回执允许的重试次数
     * @param retryInterval 重试间隔
     * @param <R> 响应元素类型
     * @return 代表最终回执的任务
     */
    <R> TaskFuture<ITaskResult<List<R>>> dispatch(ResponseRegistration<R> registration,
            Function<String, ? extends TaskFuture<?>> delivery, Duration delay, int maxRetries, Duration retryInterval);

    /**
     * 登记自行管理投递的任务。每轮投递前通过 {@link #beginAttempt} 取得本轮协议标识。
     *
     * @param registration 本次请求的关联信息
     * @param task 投递任务及其延迟、重试策略
     * @param <R> 响应元素类型
     * @return 响应任务
     * @throws ResponseEchoDuplicateException 关联标识仍被其他请求占用
     * @throws IllegalStateException 响应服务已关闭
     */
    <R> TaskFuture<ITaskResult<List<R>>> register(ResponseRegistration<R> registration, ITaskConfig<List<R>> task);

    /**
     * 自管任务每次实际发送前调用一次。重试时必须重新领取，不能发送本地请求标识。
     *
     * @param registration 自管任务登记时使用的原实例
     * @return 要求平台原样返回的本轮协议标识
     * @throws IllegalStateException 非自管请求或登记已经结束
     * @since MC-1.0.0
     */
    String beginAttempt(ResponseRegistration<?> registration);

    /**
     * 异步投递被取消或失败时结束原登记，迟到的回调不能终止同一平台标识的新任务。
     *
     * @param registration 投递时的原登记实例
     * @param failure 结束原因
     */
    void abort(ResponseRegistration<?> registration, Throwable failure);
}
