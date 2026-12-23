package org.zexnocs.teaneko.core.actuator.task;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.api.ITask;
import org.zexnocs.teaneko.core.actuator.task.api.ITaskConfig;
import org.zexnocs.teaneko.core.actuator.task.api.TaskRegistration;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskIllegalStateException;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.actuator.task.state.ITaskState;
import org.zexnocs.teaneko.core.actuator.task.state.TaskCreatedState;
import org.zexnocs.teaneko.core.actuator.task.state.TaskExecutedState;
import org.zexnocs.teaneko.core.framework.state.LockStateMachine;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 维护一次订阅的状态机、尝试计数和过期时间。订阅结果在各次重试间共享。
 *
 * @param <T> 任务结果类型
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.0
 * @version MC-1.0.0
 */
public class Task<T> extends LockStateMachine<ITaskState> implements ITask<T> {
    @Getter
    private final ITaskConfig<T> config;

    @Getter(AccessLevel.PACKAGE)
    private final TaskRegistration registration;
    private final AtomicReference<@Nullable TaskRegistration> attempt;

    /// 首次执行或最近一次重试的计划时间，用于判断任务是否过期
    @Getter(AccessLevel.PROTECTED)
    private volatile Instant lastRetryTime;

    private final AtomicInteger retryCount = new AtomicInteger(0);

    private final AtomicInteger submissions = new AtomicInteger();
    @Getter(AccessLevel.PACKAGE)
    private final ScopedValue.Carrier submissionScope = TaskScope.current();

    @Getter
    private final TaskFuture<ITaskResult<T>> future;

    @Getter
    private final Class<T> resultType;

    /// 当前尝试的完成阶段，关闭时由任务服务取消
    @Setter
    @Getter
    private volatile @Nullable CompletableFuture<?> executingFuture;

    /**
     * 同步完成的执行器可能在提交栈内请求重试。由当前提交者消费后续信号，
     * 异步完成时则由新的提交者接手。每次启动仍须通过任务状态机校验。
     */
    void requestExecution(Runnable submit) {
        if (submissions.getAndIncrement() != 0) {
            return;
        }
        do {
            submissionScope.run(submit);
        } while (submissions.decrementAndGet() != 0);
    }

    /**
     * 构造函数，外部不可见。
     * @param key 任务的唯一标识符
     * @param config 任务的配置
     * @param future 调用方订阅的完成阶段
     * @param resultType 结果类型
     */
    protected Task(UUID key,
                   ITaskConfig<T> config,
                   TaskFuture<ITaskResult<T>> future,
                   Class<T> resultType) {
        super(new TaskCreatedState());
        this.config = config;
        this.future = future;
        this.resultType = resultType;
        this.registration = new TaskRegistration(key);
        this.attempt = new AtomicReference<>(new TaskRegistration(key));
        this.lastRetryTime = Instant.now().plus(config.getDelayDuration());

        this.config.addCounter();
    }

    /** @return 本轮仍可用于外部回执的凭据，已由回执或超时认领时为空 */
    @Nullable TaskRegistration currentAttempt() {
        return attempt.get();
    }

    /** 先认领再执行策略或发布结果，避免慢回执跨过超时边界。 */
    boolean claimAttempt(TaskRegistration expected) {
        return attempt.compareAndSet(expected, null);
    }

    @Override
    public UUID getKey() {
        return registration.key();
    }

    /**
     * 原子性地修改成 Retry 的状态。
     * 前提是当前任务处于 Executed 状态。
     *
     * @return true 表示修改成功；false 表示重试次数达到上限
     * @throws TaskIllegalStateException 如果当前任务不处于 Executed 状态
     */
    @Override
    public boolean switchToRetryState() throws TaskIllegalStateException {
        if (!switchStateUnderExpected(TaskExecutedState.class, new TaskCreatedState())) {
            throw new TaskIllegalStateException("任务在非 Executed 状态下尝试重试",
                    getCurrentState().getClass(), TaskExecutedState.class);
        }

        // 判断是不是已经达到了最大重试次数
        if (retryCount.incrementAndGet() > config.getMaxRetries()) {
            // 达到上限，不能重试了
            return false;
        }

        lastRetryTime = Instant.now().plus(config.getRetryInterval());
        attempt.set(new TaskRegistration(getKey()));
        return true;
    }

    /**
     * 判断是否过期。过期的定义是：当前时间 - 上次重试时间 > 过期时间。
     * @param currentTime 当前时间
     * @return 是否过期
     */
    @Override
    public boolean isExpired(Instant currentTime) {
        return currentTime.isAfter(lastRetryTime.plus(config.getExpirationDuration()));
    }

    /**
     * 获取当前重试次数，以便于记录日志
     *
     * @return 当前重试次数
     */
    @Override
    public int getCurrentRetryCount() {
        return retryCount.get();
    }
}
