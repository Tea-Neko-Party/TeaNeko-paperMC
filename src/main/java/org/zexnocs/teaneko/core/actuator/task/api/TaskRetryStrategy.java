package org.zexnocs.teaneko.core.actuator.task.api;

import org.zexnocs.teaneko.core.actuator.task.exception.TaskNoRetryRuntimeException;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskRetryRuntimeException;

/**
 * 区分结果失败与执行异常的重试策略。显式的 {@link TaskRetryRuntimeException} 和
 * {@link TaskNoRetryRuntimeException} 优先于普通异常策略。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.2
 * @version MC-1.0.0
 */
public enum TaskRetryStrategy {
    NO_RETRY(0),
    ONLY_FALSE(1),
    ONLY_EXCEPTION(2),
    ALWAYS_RETRY(3);

    /// 二进制位表示，第一位表示结果是否重试，第二位表示异常是否重试
    private final int code;

    TaskRetryStrategy(int code) {
        this.code = code;
    }

    /**
     * 是否在结果 false 时重试
     * @return true 如果在结果 false 时重试，否则 false
     */
    public boolean isRetryOnFalse() {
        return (code & 1) != 0;
    }

    /**
     * 是否在抛出异常时重试
     * @return true 如果在抛出异常时重试，否则 false
     */
    public boolean isRetryOnException() {
        return (code & 2) != 0;
    }
}
