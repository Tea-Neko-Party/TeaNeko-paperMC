package org.zexnocs.teaneko.core.actuator.task.api;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;

import java.util.UUID;

/**
 * 当前执行尝试交给阶段的调用入口。阶段只能在本次调用线程内推进，不能保存到下一次重试。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public interface ITaskStageChain {
    /** @return 贯穿重试的订阅标识 */
    UUID getTaskKey();

    /** @return 当前任务的名称 */
    String getTaskName();

    /** @return 当前尝试前已重试的次数，首次执行为零 */
    int getCurrentRetryCount();

    /** @return 当前订阅允许的最大重试次数 */
    int getMaxRetries();

    /**
     * 进入下一个阶段，到达末尾时执行任务本体。
     *
     * @return 本次结果，等待外部响应时返回 {@code null}
     * @throws Exception 后续阶段或任务执行失败时向外层传播
     */
    @Nullable ITaskResult<?> next() throws Exception;
}
