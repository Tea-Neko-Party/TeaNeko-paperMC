package org.zexnocs.teaneko.core.actuator.task.api;

import java.util.Objects;
import java.util.UUID;

/**
 * 对应一次订阅或其中一次投递。按实例核对归属，同一任务的重试也会得到独立的投递凭据。
 * 凭据不持有执行器、任务载荷或服务引用。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class TaskRegistration {
    private final UUID key;

    /** @param key 任务服务为本次订阅占用的标识 */
    public TaskRegistration(UUID key) {
        this.key = Objects.requireNonNull(key, "任务标识不能为空。");
    }

    /** @return 查找订阅使用的标识 */
    public UUID key() {
        return key;
    }
}
