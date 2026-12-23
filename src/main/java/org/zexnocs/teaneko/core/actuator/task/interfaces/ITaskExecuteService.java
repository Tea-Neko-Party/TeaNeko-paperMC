package org.zexnocs.teaneko.core.actuator.task.interfaces;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.api.ITask;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;

import java.util.concurrent.CompletableFuture;

/**
 * 调度一次任务尝试。执行器只返回本次的结果或异常，订阅方负责决定最终完成或重试。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.0
 * @version MC-1.0.0
 */
@FunctionalInterface
public interface ITaskExecuteService {
    /**
     * 订阅异常结束时以 cancel(true) 请求中断本次工作，提前收到正常回执时仅撤销待启动工作。
     * 执行器主动取消的尝试不会进入重试策略。
     *
     * @param task 已进入提交状态的任务，执行器不修改订阅状态或完成订阅
     * @return 本次执行的可取消阶段，正常返回空值时仍需等待外部回执
     */
    CompletableFuture<@Nullable ITaskResult<?>> execute(ITask<?> task);
}
