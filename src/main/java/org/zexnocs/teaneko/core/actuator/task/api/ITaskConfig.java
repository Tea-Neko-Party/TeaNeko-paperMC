package org.zexnocs.teaneko.core.actuator.task.api;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.EmptyTaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.framework.function.MethodCallable;

import java.time.Duration;
import java.util.List;

/**
 * 声明任务体、执行节奏和失败处理策略。直接返回结果会完成本次尝试，返回 {@code null} 表示
 * 等待外部按订阅标识提交结果。无需返回值的同步操作可使用 {@link EmptyTaskResult#INSTANCE}。
 *
 * @param <T> 任务结果类型
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
public interface ITaskConfig<T> {
    /** @return 日志中使用的任务名称 */
    String getName();

    /** @return 每次尝试运行的任务体 */
    MethodCallable<ITaskResult<T>> getCallable();

    /** @return 按执行顺序排列的阶段，尚未解析时返回 {@code null} */
    @Nullable List<ITaskStage> getTaskStages();

    /** @return 未指定阶段列表时使用的命名空间 */
    String getTaskStageNamespace();

    /** @return 首次执行前的延迟 */
    @NonNull Duration getDelayDuration();

    /** @return 首次执行以外允许的重试次数 */
    int getMaxRetries();

    /** @return 判断结果和异常是否可重试的策略 */
    TaskRetryStrategy getRetryStrategy();

    /** @return 两次尝试间的等待时间 */
    Duration getRetryInterval();

    /** @return 每次尝试开始后允许等待的最长时间 */
    Duration getExpirationDuration();

    /** @param taskStages 有序的执行阶段，传入 {@code null} 恢复按命名空间解析 */
    void setTaskStages(@Nullable List<ITaskStage> taskStages);

    /** 记录一次新订阅。 */
    void addCounter();
}
