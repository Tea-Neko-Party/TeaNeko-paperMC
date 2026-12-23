package org.zexnocs.teaneko.core.actuator.task.interfaces;

import org.zexnocs.teaneko.core.actuator.task.api.ITask;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;

/**
 * 判断一次结果或异常是否允许重试。调度和重试额度由任务状态机与订阅服务管理。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
public interface ITaskRetryService {
    /**
     * @param task 当前订阅
     * @param result 本次执行结果或外部回执
     * @return 是否需要再次尝试
     */
    boolean shouldRetry(ITask<?> task, ITaskResult<?> result);

    /**
     * @param task 当前订阅
     * @param failure 本次执行或等待回执时的失败原因
     * @return 是否需要再次尝试
     */
    boolean shouldRetry(ITask<?> task, Throwable failure);
}
