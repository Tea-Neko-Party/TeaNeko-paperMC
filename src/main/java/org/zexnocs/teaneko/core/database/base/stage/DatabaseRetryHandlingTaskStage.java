package org.zexnocs.teaneko.core.database.base.stage;

import jakarta.persistence.OptimisticLockException;
import org.hibernate.StaleObjectStateException;
import org.hibernate.exception.ConstraintViolationException;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.zexnocs.teaneko.core.actuator.task.api.ITaskStage;
import org.zexnocs.teaneko.core.actuator.task.api.ITaskStageChain;
import org.zexnocs.teaneko.core.actuator.task.api.TaskStage;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskNoRetryRuntimeException;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskRetryRuntimeException;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.database.base.exception.DatabaseDeadlockException;
import org.zexnocs.teaneko.core.database.base.exception.DatabaseRetryException;
import org.zexnocs.teaneko.core.database.base.interfaces.IDatabaseService;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;

/**
 * 标记可重试的并发和约束冲突。已确认的死锁回滚单独上报，不重放整条任务。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since 4.0.7
 * @version MC-1.8.0
 */
@TaskStage(value = IDatabaseService.TASK_STAGE_NAMESPACE, priority = 50)
public class DatabaseRetryHandlingTaskStage implements ITaskStage {
    /// 日志
    private final ILogger logger;

    @Autowired
    public DatabaseRetryHandlingTaskStage(ILogger logger) {
        this.logger = logger;
    }

    /**
     * @param chain 当前数据库任务的执行阶段
     * @return 后续执行的原始结果
     * @throws TaskRetryRuntimeException 事务冲突或显式请求重试时抛出
     * @throws DatabaseDeadlockException MySQL 事务因死锁被选中回滚
     * @throws TaskNoRetryRuntimeException 其他数据库任务失败时抛出
     */
    @Override
    public @Nullable ITaskResult<?> process(ITaskStageChain chain) {
        try {
            return chain.next();
        } catch (DatabaseRetryException |                       // 手动触发的重试异常
                DataIntegrityViolationException |              // 数据完整性违反异常，重试时重新查找数据库
                ConstraintViolationException |                 // 约束违反异常，重试时重新查找数据库
                ObjectOptimisticLockingFailureException |      // 乐观锁失败异常，重试
                OptimisticLockException |                      // 乐观锁异常，重试
                StaleObjectStateException |                    // 过时对象状态异常(乐观锁)，重试
                SQLIntegrityConstraintViolationException e) {
            int tryCount = chain.getCurrentRetryCount();
            int maxCount = chain.getMaxRetries();
            logger.debug(this.getClass().getSimpleName(), """
                    数据库任务重试：%s
                    数据库异常：%s
                    当前尝试次数：%d/%d""".formatted(
                            chain.getTaskName(),
                            e.getClass().getName(),
                            tryCount, maxCount));
            throw new TaskRetryRuntimeException("""
                    数据库任务 %s 已重试 %d / %d 次"""
                    .formatted(chain.getTaskName(), tryCount, maxCount), e);
        } catch (Exception e) {
            // 只识别事务本身的锁异常。缓存回调失败已由提交方包装，不能向内查找并误报回滚。
            if (e instanceof CannotAcquireLockException lock && lock.getMostSpecificCause() instanceof SQLException sql
                    && sql.getErrorCode() == 1213 && "40001".equals(sql.getSQLState())) {
                throw new DatabaseDeadlockException(lock);
            }
            throw new TaskNoRetryRuntimeException("数据库任务执行抛出不重试的异常", e);
        }
    }
}
