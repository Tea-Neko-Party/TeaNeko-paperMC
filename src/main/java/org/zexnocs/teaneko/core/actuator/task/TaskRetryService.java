package org.zexnocs.teaneko.core.actuator.task;

import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.actuator.task.api.ITask;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskNoRetryRuntimeException;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskRetryRuntimeException;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskRetryService;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;

/**
 * 先尊重单次失败的显式重试标记，再应用订阅的默认策略。决策不改变任务状态。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.2
 * @version MC-1.0.0
 */
@Service
public class TaskRetryService implements ITaskRetryService {
    @Override
    public boolean shouldRetry(ITask<?> task, ITaskResult<?> result) {
        var config = task.getConfig();
        return !result.isSuccess() && config.getRetryStrategy().isRetryOnFalse()
                && task.getCurrentRetryCount() < config.getMaxRetries();
    }

    @Override
    public boolean shouldRetry(ITask<?> task, Throwable failure) {
        if (failure instanceof TaskNoRetryRuntimeException
                || task.getCurrentRetryCount() >= task.getConfig().getMaxRetries()) {
            return false;
        }
        return failure instanceof TaskRetryRuntimeException || task.getConfig().getRetryStrategy().isRetryOnException();
    }
}
