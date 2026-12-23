package org.zexnocs.teaneko.core.database.base.interfaces;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.framework.function.VoidCallable;

import java.util.concurrent.CompletionStage;

/**
 * 数据库任务的统一提交入口。事务失败时跳过缓存回调，已提交的事务不会因后续回调失败而回滚。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.7
 * @version MC-1.0.0
 */
public interface IDatabaseService {
    /** 数据库事务与重试阶段共享的命名空间。 */
    String TASK_STAGE_NAMESPACE = "general_database";

    /**
     * @param taskName 任务名称
     * @param transactionCallback 事务内的数据库操作
     * @param cacheCallback 提交后的缓存操作，不需要时传入空值
     * @return 包含事务及缓存回调的完成阶段
     */
    CompletionStage<ITaskResult<Void>> pushQuickTask(
            String taskName, VoidCallable transactionCallback, @Nullable VoidCallable cacheCallback);

    /**
     * @param task 已由配置对象确认首次提交的组合任务
     * @return 可继续组合的任务结果，调用方负责结束结果链
     */
    TaskFuture<ITaskResult<Void>> __pushTask(IDatabaseTaskConfig task);
}
