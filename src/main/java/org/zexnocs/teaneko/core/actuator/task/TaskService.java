package org.zexnocs.teaneko.core.actuator.task;

import lombok.AllArgsConstructor;
import lombok.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.actuator.task.api.ITaskConfig;
import org.zexnocs.teaneko.core.actuator.task.api.TaskRegistration;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskDuplicateKeyException;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskExpirationException;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskIllegalStateException;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskNotFoundException;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskExecuteService;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskRetryService;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskService;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.actuator.task.state.TaskCreatedState;
import org.zexnocs.teaneko.core.actuator.task.state.TaskExecutedState;
import org.zexnocs.teaneko.core.actuator.task.state.TaskFinishedState;
import org.zexnocs.teaneko.core.actuator.task.state.TaskSubmittedState;
import org.zexnocs.teaneko.core.cache.ConcurrentMapCacheContainer;
import org.zexnocs.teaneko.core.cache.interfaces.ICacheData;
import org.zexnocs.teaneko.core.cache.interfaces.ICacheService;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * 按标识登记任务，协调重试和过期处理，并完成调用方订阅的结果链。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.2
 * @version MC-1.0.0
 */
@Service
public class TaskService implements ITaskService, AutoCloseable {
    private final ConcurrentMapCacheContainer<UUID, Task<?>> taskMap;
    private final ILogger logger;
    private final ITaskExecuteService executionService;
    private final ITaskRetryService retryPolicy;
    private volatile boolean closed;

    /**
     * @param cacheService 统一过期检查入口
     * @param logger 订阅结果链使用的日志接口
     * @param executionService 单次执行器
     * @param retryPolicy 结果和异常共用的重试策略
     */
    @Autowired
    public TaskService(ICacheService cacheService, ILogger logger,
                       ITaskExecuteService executionService, ITaskRetryService retryPolicy) {
        this.logger = logger;
        this.executionService = executionService;
        this.retryPolicy = retryPolicy;
        this.taskMap = ConcurrentMapCacheContainer.of(cacheService, Duration.ofSeconds(1),
                task -> new TaskCache(task, this::expire), false);
    }

    /**
     * 使用一个完整的 ITaskConfig 来注册一个任务。
     *
     * @param key    任务的唯一标识符
     * @param config 任务的配置
     * @param clazz  任务结果的类型
     * @param registered 标识占用成功后接收本次订阅的回执凭据
     * @return TaskFuture，用于获取任务结果；TaskFuture 务必调用 .finish() 函数来保证处理异常。
     * @throws TaskDuplicateKeyException 如果指定的 key 已经被使用
     * @throws IllegalStateException 任务服务已经关闭
     */
    @Override
    public <T> TaskFuture<ITaskResult<T>> subscribeWithFuture(UUID key, @NonNull ITaskConfig<T> config, Class<T> clazz,
            @Nullable Consumer<TaskRegistration> registered) throws TaskDuplicateKeyException {
        var terminal = new CompletableFuture<ITaskResult<T>>();
        var future = new TaskFuture<>(logger, config.getName(), terminal);
        var task = new Task<>(key, config, future, clazz);
        while (true) {
            Task<?> previous;
            synchronized (this) {
                if (closed) {
                    throw new IllegalStateException("任务服务已经关闭。");
                }
                previous = taskMap.putIfAbsent(key, task);
            }
            if (previous == null) {
                break;
            }
            if (!previous.getFuture().isDone()) {
                throw new TaskDuplicateKeyException(key.toString());
            }
            // 外部取消时，调用方的回调可能先于清理回调执行。仅回收观察到的已结束实例。
            retire(previous, true);
        }
        terminal.whenComplete((ignored, failure) -> {
            if (!task.isInState(TaskFinishedState.class)) {
                retire(task, failure != null);
            }
        });
        if (registered != null) {
            try {
                registered.accept(task.getRegistration());
            } catch (RuntimeException | Error failure) {
                finishExceptionally(task, failure);
                throw failure;
            }
        }
        if (!terminal.isDone()) {
            task.requestExecution(() -> submit(task));
        }
        return future;
    }

    /** 订阅服务独占状态转换。执行器可以同步返回结果，也可以等待外部资源完成。 */
    private void submit(Task<?> task) {
        if (closed) {
            finishExceptionally(task, new CancellationException("任务服务已经关闭。"));
            return;
        }
        var exited = new CompletableFuture<TaskExecutedState>();
        var submitted = new TaskSubmittedState(exited);
        if (!task.switchStateUnderExpected(TaskCreatedState.class, submitted)) {
            return;
        }
        try {
            var attempt = executionService.execute(task);
            task.setExecutingFuture(attempt);
            if (task.isInState(TaskFinishedState.class) || task.getFuture().isDone()) {
                // 订阅可能先于执行器返回而结束。按真实终态撤回迟到的句柄，正常回执不打断任务收尾。
                task.getFuture().whenComplete((ignored, failure) -> cancelExecution(attempt, failure != null));
                exited.cancel(false);
                return;
            }
            ScopedStage.from(attempt).whenComplete((result, failure) -> {
                var executed = new TaskExecutedState();
                if (!task.switchStateUnderExpected(TaskSubmittedState.class, executed)) {
                    exited.cancel(false);
                    return;
                }
                // 提前收到的回执只可重试本次尝试，执行异常优先交由异常策略判断。
                if (failure == null) {
                    exited.complete(executed);
                } else {
                    exited.cancel(false);
                }
                if (task.getCurrentState() != executed) {
                    return;
                }
                if (failure != null) {
                    var cause = failure instanceof CompletionException && failure.getCause() != null
                            ? failure.getCause() : failure;
                    completeFailure(task, cause);
                } else if (result != null) {
                    try {
                        completeChecked(task, result, null);
                    } catch (RuntimeException invalid) {
                        completeFailure(task, invalid);
                    }
                }
            });
        } catch (RuntimeException failure) {
            exited.cancel(false);
            finishExceptionally(task, failure);
        }
    }

    /** 直接结果和外部回执在同一位置核对订阅的声明类型与重试策略。 */
    @Override
    public boolean complete(UUID key, @NonNull ITaskResult<?> result)
            throws TaskNotFoundException, ClassCastException, TaskIllegalStateException {
        return completeChecked(requireTask(key), result, null);
    }

    /** 校验实际值后捕获订阅的泛型，保留调用方传入的结果对象及其附加信息。 */
    private <T> boolean completeChecked(Task<T> task, ITaskResult<?> result, @Nullable TaskRegistration credential) {
        var type = task.getResultType();
        var value = task.getSubmissionScope().call(result::getResult);
        if (value != null && !type.isInstance(value)) {
            throw new ClassCastException("""
                    结果类型与任务配置的类型不匹配：
                    目标任务名称：%s
                    目标类型：%s
                    传入类型：%s"""
                    .formatted(task.getConfig().getName(), type.getName(), value.getClass().getName()));
        }
        if (credential != null && credential != task.getRegistration() && !task.claimAttempt(credential)) {
            return false;
        }
        boolean retryable;
        try {
            retryable = task.getSubmissionScope().call(() -> retryPolicy.shouldRetry(task, result));
        } catch (RuntimeException failure) {
            return finishExceptionally(task, failure);
        }
        if (retryable && retry(task)) {
            return false;
        }
        if (!retire(task, false)) {
            return false;
        }
        @SuppressWarnings("unchecked")
        var checked = (ITaskResult<T>) result;
        return task.getFuture().complete(checked);
    }

    /** 可重试异常留在原订阅中，最终失败与强制结束共用清理路径。 */
    @Override
    public boolean completeExceptionally(UUID key, Throwable exception)
            throws TaskNotFoundException, TaskIllegalStateException {
        return completeFailure(requireTask(key), exception);
    }

    /** 异常和回执共享重试预算，只有最终失败会释放订阅。 */
    private boolean completeFailure(Task<?> task, Throwable exception) {
        if (exception instanceof CancellationException) {
            return finishExceptionally(task, exception);
        }
        boolean retryable;
        try {
            retryable = task.getSubmissionScope().call(() -> retryPolicy.shouldRetry(task, exception));
        } catch (RuntimeException failure) {
            // 策略自身的异常必须结束原订阅，不能再交回同一策略。
            return finishExceptionally(task, failure);
        }
        if (retryable && retry(task)) {
            return false;
        }
        return finishExceptionally(task, exception);
    }

    /** 由状态机占用下一次重试机会，提交时保留原订阅及其结果链。 */
    private boolean retry(Task<?> task) {
        if (task.getCurrentState() instanceof TaskSubmittedState submitted) {
            submitted.execution().whenComplete((executed, failure) -> {
                if (failure instanceof TaskExpirationException) {
                    finishExceptionally(task, failure);
                } else if (failure == null && task.getCurrentState() == executed) {
                    retry(task);
                }
            });
            return true;
        }
        if (!task.switchToRetryState()) {
            return false;
        }
        task.requestExecution(() -> submit(task));
        return true;
    }

    /**
     * 跳过重试策略，直接结束订阅。
     *
     * @param key 订阅标识
     * @param exception 订阅终止的原因
     * @throws TaskNotFoundException 订阅已移除或不存在
     * @since 4.0.8
     */
    @Override
    public void forceCompleteExceptionally(UUID key, Throwable exception)
            throws TaskNotFoundException, TaskIllegalStateException {
        finishExceptionally(requireTask(key), exception);
    }

    @Override
    public @Nullable TaskRegistration currentAttempt(TaskRegistration subscription) {
        var task = taskMap.get(subscription.key());
        return task != null && task.getRegistration() == subscription && !task.getFuture().isDone()
                ? task.currentAttempt() : null;
    }

    @Override
    public boolean complete(TaskRegistration registration, @NonNull ITaskResult<?> result) {
        var task = findActive(registration);
        return task != null && completeChecked(task, result, registration);
    }

    @Override
    public boolean forceCompleteExceptionally(TaskRegistration registration, @NonNull Throwable failure) {
        var task = findActive(registration);
        return task != null && (task.getRegistration() == registration || task.claimAttempt(registration))
                && finishExceptionally(task, failure);
    }

    /** 在解析结果前排除旧凭据。真正结算前仍需与超时清理原子竞争。 */
    private @Nullable Task<?> findActive(TaskRegistration registration) {
        var task = taskMap.get(registration.key());
        return task != null && !task.getFuture().isDone()
                && (task.getRegistration() == registration || task.currentAttempt() == registration) ? task : null;
    }

    /** @throws TaskNotFoundException 未注册或已完成的标识不能再次提交结果 */
    private Task<?> requireTask(UUID key) throws TaskNotFoundException {
        var task = taskMap.get(key);
        if (task == null) {
            throw new TaskNotFoundException(key);
        }
        return task;
    }

    /** 完成订阅前先释放标识，执行回调只持有原任务，不能移除新登记。 */
    private boolean retire(Task<?> task, boolean interrupt) {
        if (!taskMap.remove(task.getKey(), task)) {
            return false;
        }
        task.switchState(new TaskFinishedState());
        var execution = task.getExecutingFuture();
        if (execution != null) {
            cancelExecution(execution, interrupt);
        }
        return true;
    }

    /** 替换执行器撤销失败时保留订阅原本的终态，并继续结束其他任务。 */
    private void cancelExecution(CompletableFuture<?> execution, boolean interrupt) {
        try {
            execution.cancel(interrupt);
        } catch (RuntimeException failure) {
            logger.errorWithReport(getClass().getSimpleName(), "执行器撤销任务失败。", failure);
        }
    }

    private boolean finishExceptionally(Task<?> task, Throwable exception) {
        return retire(task, true) && task.getFuture().completeExceptionally(exception);
    }

    /** 只对已退出且仍在等待回执的尝试安排重试，仍在执行的超时任务直接结束。 */
    private void expire(Task<?> task, Instant checkedAt) {
        var state = task.getCurrentState();
        var attempt = task.currentAttempt();
        if (!task.isExpired(checkedAt)) {
            return;
        }
        var failure = new TaskExpirationException("任务过期：" + task.getConfig().getName());
        if (attempt == null) {
            // 失败回执已认领凭据时，超时仍须唤醒等待投递退出的重试。只结算本轮退出信号。
            if (state instanceof TaskSubmittedState submitted) {
                submitted.execution().toCompletableFuture().completeExceptionally(failure);
            }
            return;
        }
        if (!task.claimAttempt(attempt)) {
            return;
        }
        if (task.isInState(TaskExecutedState.class)) {
            completeFailure(task, failure);
            return;
        }
        finishExceptionally(task, failure);
    }

    /** 先停止登记，再在锁外结束延迟任务、在途任务和等待外部回执的订阅。 */
    @Override
    public void close() {
        List<Task<?>> remaining;
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            remaining = taskMap.valuesSnapshot();
        }
        for (var task : remaining) {
            finishExceptionally(task, new CancellationException("任务服务已经关闭。"));
        }
    }

    /**
     * 缓存按任务自己的尝试时间过期，读取结果不会延长任务寿命。
     *
     * @author zExNocs
     * @date 2026/12/21
     * @since 4.0.5
     * @version MC-1.0.0
     */
    @AllArgsConstructor
    private static final class TaskCache implements ICacheData<Task<?>> {
        private final Task<?> task;
        private final BiConsumer<Task<?>, Instant> onTimeout;

        @Override
        public Task<?> getValue() {
            return task;
        }

        @Override
        public void updateAccessTime(Instant currentTime) {
            // 查询订阅不延长执行期限。
        }

        @Override
        public boolean isExpired(Instant currentTime) {
            return task.isExpired(currentTime);
        }

        /** 由订阅方按实例删除旧条目，清理器不能再次按键移除完成回调新建的订阅。 */
        @Override
        public boolean onExpire(Instant currentTime, Task<?> value) {
            onTimeout.accept(value, currentTime);
            return false;
        }
    }
}
