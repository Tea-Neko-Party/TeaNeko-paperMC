package org.zexnocs.teaneko.core.database.base.stage;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.zexnocs.teaneko.core.actuator.task.api.ITaskStageChain;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskNoRetryRuntimeException;
import org.zexnocs.teaneko.core.database.base.exception.DatabaseDeadlockException;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 核对事务锁错误与提交后失败的区分，防止仅凭外层异常或 SQL 状态就重复执行写入。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class DatabaseRetryHandlingTaskStageTest {
    @Test
    void onlyConfirmedTransactionDeadlockCarriesRollbackSignal() throws Exception {
        var stage = new DatabaseRetryHandlingTaskStage(mock(ILogger.class));
        var lock = new CannotAcquireLockException("插入失败",
                new IllegalStateException(new SQLException("死锁", "40001", 1213)));
        var deadlock = mock(ITaskStageChain.class);
        when(deadlock.next()).thenThrow(lock);
        var confirmed = assertThrows(DatabaseDeadlockException.class, () -> stage.process(deadlock));
        assertSame(lock, confirmed.getCause());
        verify(deadlock).next();

        for (var failure : List.of(new TaskNoRetryRuntimeException("事务已提交，刷新缓存失败", lock),
                new CannotAcquireLockException("锁等待超时", new SQLException("等待超时", "HY000", 1205)),
                new CannotAcquireLockException("其他事务冲突", new SQLException("冲突", "40001", 0)),
                new CannotAcquireLockException("错误码相同", new SQLException("其他错误", "HY000", 1213)))) {
            var chain = mock(ITaskStageChain.class);
            when(chain.next()).thenThrow(failure);
            var terminal = assertThrowsExactly(TaskNoRetryRuntimeException.class, () -> stage.process(chain));
            assertSame(failure, terminal.getCause());
            verify(chain).next();
        }
    }
}
