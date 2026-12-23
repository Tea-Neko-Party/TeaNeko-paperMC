package org.zexnocs.teaneko.core.actuator.task.result;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 保存任务成功标记和返回值。
 *
 * @param <T> 任务结果类型
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.2
 * @version MC-1.0.0
 */
@Getter
@AllArgsConstructor
public class TaskResult<T> implements ITaskResult<T> {
    /**
     * 结果是否成功
     */
    private final boolean isSuccess;

    /**
     * 结果值
     */
    private final T result;
}
