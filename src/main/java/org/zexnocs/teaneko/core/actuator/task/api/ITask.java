package org.zexnocs.teaneko.core.actuator.task.api;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskIllegalStateException;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.actuator.task.state.ITaskState;
import org.zexnocs.teaneko.core.framework.state.IStateMachine;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * 单次任务订阅的状态与完成句柄。重试复用订阅和结果链，每次提交拥有独立的执行阶段。
 *
 * @param <T> 任务结果类型
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
public interface ITask<T> extends IStateMachine<ITaskState> {
    /**
     * 获取任务的唯一标识符
     * @return 任务的唯一标识符
     */
    UUID getKey();

    /**
     * 获取任务配置
     * @return 任务配置对象
     */
    ITaskConfig<T> getConfig();

    /**
     * @return 任务结果的声明类型
     */
    Class<T> getResultType();

    /**
     * @return 调用方观察的订阅结果
     */
    TaskFuture<ITaskResult<T>> getFuture();

    /**
     * @return 当前尝试的执行阶段，首次提交前为空
     */
    @Nullable CompletableFuture<?> getExecutingFuture();

    /**
     * 将已执行的任务切换到待重试状态。
     * @return true 表示修改成功；false 表示重试次数达到上限
     * @throws TaskIllegalStateException 如果当前任务不处于已执行状态
     */
    boolean switchToRetryState() throws TaskIllegalStateException;

    /**
     * 获取当前重试次数，以便于记录日志
     * @return 当前重试次数
     */
    int getCurrentRetryCount();

    /**
     * 判断是否过期，过期任务将会以异常的形式完成。
     *
     * @param currentTime 当前时间戳
     * @return true 表示过期；false 表示未过期
     */
    boolean isExpired(Instant currentTime);

    /**
     * 设置任务执行的线程 Future，用于观察或者取消任务执行。
     * @param future 任务执行的线程 Future
     */
    void setExecutingFuture(CompletableFuture<?> future);
}
