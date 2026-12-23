package org.zexnocs.teaneko.core.database.base;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.actuator.task.api.TaskConfig;
import org.zexnocs.teaneko.core.actuator.task.api.TaskRetryStrategy;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskNoRetryRuntimeException;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskService;
import org.zexnocs.teaneko.core.actuator.task.result.EmptyTaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.database.base.interfaces.IDatabaseService;
import org.zexnocs.teaneko.core.database.base.interfaces.IDatabaseTaskConfig;
import org.zexnocs.teaneko.core.framework.function.VoidCallable;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletionStage;

/**
 * 将快捷写入和组合任务交给同一条任务链。每次尝试先提交事务，再执行缓存更新。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.7
 * @version MC-1.0.0
 */
@Service
public class DatabaseService implements IDatabaseService {
    private final ITaskService tasks;
    private final DatabaseTransaction transaction;
    private final ILogger logger;
    private final int maxRetries;

    DatabaseService(ITaskService tasks, DatabaseTransaction transaction, ILogger logger,
                    @Value("${tea-neko.database.max-retry-count:8}") int maxRetries) {
        this.tasks = tasks;
        this.transaction = transaction;
        this.logger = logger;
        this.maxRetries = maxRetries;
    }

    @Override
    public CompletionStage<ITaskResult<Void>> pushQuickTask(
            String taskName, VoidCallable transactionCallback, @Nullable VoidCallable cacheCallback) {
        List<VoidCallable> updates = cacheCallback == null ? List.of() : List.of(cacheCallback);
        return submit(taskName, List.of(transactionCallback), updates).finishStage();
    }

    @Override
    public TaskFuture<ITaskResult<Void>> __pushTask(IDatabaseTaskConfig task) {
        return submit(task.getName(), task.__getTasksWithTransaction(), task.__getTasksWithCache());
    }

    /** 只有数据库阶段明确标记为可重试的异常才会重新执行事务。 */
    private TaskFuture<ITaskResult<Void>> submit(String name, Collection<VoidCallable> writes,
                                               Collection<VoidCallable> updates) {
        logger.debug(getClass().getSimpleName(), "提交数据库任务：" + name);
        var config = TaskConfig.<Void>builder()
                .name(name)
                .taskStageNamespace(TASK_STAGE_NAMESPACE)
                .maxRetries(maxRetries)
                .retryInterval(Duration.ofMillis(200))
                .retryStrategy(TaskRetryStrategy.NO_RETRY)
                .callable(() -> {
                    transaction.execute(writes);
                    try {
                        for (var update : updates) {
                            update.call();
                        }
                    } catch (Exception failure) {
                        // 事务已经提交，即使缓存回调抛出了可重试异常，也不能再次执行写入。
                        throw new TaskNoRetryRuntimeException("数据库事务已提交，但更新缓存失败。", failure);
                    }
                    return EmptyTaskResult.INSTANCE;
                })
                .build();
        return tasks.subscribeWithFuture(config, Void.class);
    }
}
