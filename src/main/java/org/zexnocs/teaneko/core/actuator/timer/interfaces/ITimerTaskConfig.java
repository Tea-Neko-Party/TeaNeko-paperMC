package org.zexnocs.teaneko.core.actuator.timer.interfaces;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.api.ITaskConfig;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.framework.lifecycle.ILivable;
import org.zexnocs.teaneko.core.framework.lifecycle.IPausable;

import java.util.function.Function;

/**
 * 配置定时器每轮提交的任务、后续处理、暂停与终止条件。
 * 周期由定时器管理，任务本身的延迟会叠加到触发时间上。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.5
 * @version MC-1.0.0
 */
public interface ITimerTaskConfig<T> {
    /**
     * 获取任务配置。
     * @return 任务配置。
     */
    @NonNull
    ITaskConfig<T> getTaskConfig();

    /**
     * 定时器在处理链末尾调用 {@code finish()}。
     *
     * @return 后续处理函数，未配置时直接结束原任务链
     */
    @Nullable Function<TaskFuture<ITaskResult<T>>, TaskFuture<?>> getTaskFutureChain();

    /**
     * 修改后续任务的处理方式。
     *
     * @param taskFutureChain 后续处理函数，传入 {@code null} 清除配置
     */
    void setTaskFutureChain(@Nullable Function<TaskFuture<ITaskResult<T>>, TaskFuture<?>> taskFutureChain);

    /**
     * 获取计时器的生命周期。
     * 如果为 null 则表示没有生命周期限制，也就是不会被删除。
     * @return 生命周期。
     */
    @Nullable
    ILivable getLivable();

    /**
     * 获取暂停周期。
     * 如果为 null 则表示没有暂停周期限制，也就是不会被暂停。
     * @return 暂停周期。
     */
    @Nullable
    IPausable getPausable();

    /**
     * 设置生命周期。
     * @param livable 生命周期。
     */
    void setLivable(@Nullable ILivable livable);

    /**
     * 设置暂停周期。
     * @param pausable 暂停周期。
     */
    void setPausable(@Nullable IPausable pausable);
}
