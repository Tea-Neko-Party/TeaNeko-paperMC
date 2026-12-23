package org.zexnocs.teaneko.core.database.base.interfaces;

import lombok.NonNull;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.database.base.exception.DatabaseTaskRepeatedSubmissionException;
import org.zexnocs.teaneko.core.framework.function.VoidCallable;

import java.util.Collection;

/**
 * 收集并合并数据库操作，提交后由数据库服务统一安排事务和缓存更新。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.7
 * @version MC-1.0.0
 */
public interface IDatabaseTaskConfig {
    /**
     * 获取任务名称。
     * @return 任务名称
     */
    String getName();

    /**
     * 提交并注册默认的异常处理。
     *
     * @throws DatabaseTaskRepeatedSubmissionException 任务已提交或已被合并
     */
    void push() throws DatabaseTaskRepeatedSubmissionException;

    /**
     * 提交事务操作与成功后的缓存更新。
     *
     * @return 可继续组合的结果链，调用方负责在链尾调用 {@code finish()}
     * @throws DatabaseTaskRepeatedSubmissionException 任务已提交或已被合并
     */
    TaskFuture<ITaskResult<Void>> pushWithFuture() throws DatabaseTaskRepeatedSubmissionException;

    /**
     * 添加数据库事务任务。
     *
     * @param task 待追加的操作
     * @return 当前配置
     * @throws DatabaseTaskRepeatedSubmissionException 数据库任务重复提交异常。
     */
    IDatabaseTaskConfig addTransactionTask(@NonNull VoidCallable task) throws DatabaseTaskRepeatedSubmissionException;

    /**
     * 添加缓存任务。
     *
     * @param task 缓存任务
     * @throws DatabaseTaskRepeatedSubmissionException 数据库任务重复提交异常。
     */
    IDatabaseTaskConfig addCacheTask(@NonNull VoidCallable task) throws DatabaseTaskRepeatedSubmissionException;

    /**
     * 合并任务。
     * 两个任务都需尚未提交，被合并的任务不可再次提交。
     *
     * @param config 并入当前配置的任务
     * @return 当前配置
     * @throws DatabaseTaskRepeatedSubmissionException 数据库任务重复提交异常。
     */
    IDatabaseTaskConfig merge(@NonNull IDatabaseTaskConfig config) throws DatabaseTaskRepeatedSubmissionException;

    /**
     * 合并时原子标记源任务已提交。
     *
     * @param value 新的提交状态
     * @return 修改前的状态
     */
    boolean __getAndSetPushed(boolean value);

    /**
     * 获取事务任务集合。
     *
     * @return 按添加顺序排列的不可变事务操作快照
     */
    Collection<VoidCallable> __getTasksWithTransaction();

    /**
     * 获取缓存任务集合。
     *
     * @return 按添加顺序排列的不可变缓存更新快照
     */
    Collection<VoidCallable> __getTasksWithCache();
}
