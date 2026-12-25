package org.zexnocs.teaneko.core.database.base.exception;

import org.zexnocs.teaneko.core.actuator.task.exception.TaskNoRetryRuntimeException;

/**
 * 数据库已因死锁回滚本次事务。任务链不自动重放业务操作，由调用方根据当前意向重新申请。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class DatabaseDeadlockException extends TaskNoRetryRuntimeException {
    /**
     * @param cause 事务执行阶段确认的死锁异常
     */
    public DatabaseDeadlockException(Throwable cause) {
        super("数据库已因死锁回滚本次事务。", cause);
    }
}
