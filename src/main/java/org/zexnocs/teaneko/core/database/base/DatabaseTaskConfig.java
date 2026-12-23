package org.zexnocs.teaneko.core.database.base;

import lombok.Getter;
import lombok.NonNull;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.database.base.exception.DatabaseTaskRepeatedSubmissionException;
import org.zexnocs.teaneko.core.database.base.interfaces.IDatabaseService;
import org.zexnocs.teaneko.core.database.base.interfaces.IDatabaseTaskConfig;
import org.zexnocs.teaneko.core.framework.function.VoidCallable;

import java.util.Collection;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 收集事务操作与提交后的缓存操作。提交和合并共用一次性标识，提交时交出不可变快照。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.7
 * @version MC-1.0.0
 */
public class DatabaseTaskConfig implements IDatabaseTaskConfig {
    /// 任务名称
    @Getter
    private final String name;

    /// 数据库服务。
    private final IDatabaseService databaseService;

    /// 是否已经提交任务。以防止任务提交给服务后再次更改该任务的状态。
    private final AtomicBoolean isPushed = new AtomicBoolean(false);

    /// 事务任务队列。
    private final Queue<VoidCallable> transactionQueue = new ConcurrentLinkedQueue<>();

    /// 缓存任务队列。
    private final Queue<VoidCallable> cacheQueue = new ConcurrentLinkedQueue<>();

    /**
     * 使用默认的任务阶段链创建数据库任务配置。
     * @param databaseService 数据库服务
     * @param taskName 任务名称
     */
    public DatabaseTaskConfig(IDatabaseService databaseService, String taskName) {
        this.databaseService = databaseService;
        this.name = taskName;
    }

    @Override
    public void push() {
        pushWithFuture().finish();
    }

    /** 先标记已提交，避免重复执行或被其他任务合并。 */
    @Override
    public TaskFuture<ITaskResult<Void>> pushWithFuture() {
        if (isPushed.getAndSet(true)) {
            throw new DatabaseTaskRepeatedSubmissionException("数据库任务已提交：" + name);
        }
        return databaseService.__pushTask(this);
    }

    @Override
    public IDatabaseTaskConfig addTransactionTask(@NonNull VoidCallable task) {
        requireEditable();
        transactionQueue.add(task);
        return this;
    }

    @Override
    public IDatabaseTaskConfig addCacheTask(@NonNull VoidCallable task) {
        requireEditable();
        cacheQueue.add(task);
        return this;
    }

    /** 仅在两个任务均可编辑时按原顺序合并，源任务不再允许独立提交。 */
    @Override
    public IDatabaseTaskConfig merge(@NonNull IDatabaseTaskConfig config) {
        requireEditable();
        if (config.__getAndSetPushed(true)) {
            throw new DatabaseTaskRepeatedSubmissionException("待合并的数据库任务已提交：" + config.getName());
        }
        transactionQueue.addAll(config.__getTasksWithTransaction());
        cacheQueue.addAll(config.__getTasksWithCache());
        return this;
    }

    private void requireEditable() {
        if (isPushed.get()) {
            throw new DatabaseTaskRepeatedSubmissionException("无法修改已提交的数据库任务：" + name);
        }
    }

    @Override
    public boolean __getAndSetPushed(boolean value) {
        return isPushed.getAndSet(value);
    }

    @Override
    public Collection<VoidCallable> __getTasksWithTransaction() {
        return List.copyOf(transactionQueue);
    }

    @Override
    public Collection<VoidCallable> __getTasksWithCache() {
        return List.copyOf(cacheQueue);
    }
}
