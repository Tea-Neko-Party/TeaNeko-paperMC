package org.zexnocs.teaneko.core.database.base.stage;

import jakarta.persistence.OptimisticLockException;
import org.hibernate.StaleObjectStateException;
import org.hibernate.exception.ConstraintViolationException;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.zexnocs.teaneko.core.actuator.task.api.ITaskStage;
import org.zexnocs.teaneko.core.actuator.task.api.ITaskStageChain;
import org.zexnocs.teaneko.core.actuator.task.api.TaskStage;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskNoRetryRuntimeException;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskRetryRuntimeException;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.database.base.exception.DatabaseRetryException;
import org.zexnocs.teaneko.core.database.base.interfaces.IDatabaseService;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.sql.SQLIntegrityConstraintViolationException;

/**
 * 将数据库并发冲突和约束失败标记为可重试，其他异常直接结束本次订阅。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.7
 * @version MC-1.0.0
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
            throw new TaskNoRetryRuntimeException("数据库任务执行抛出不重试的异常", e);
        }
    }
}
