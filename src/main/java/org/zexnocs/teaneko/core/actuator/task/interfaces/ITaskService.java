package org.zexnocs.teaneko.core.actuator.task.interfaces;

import lombok.NonNull;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.api.ITaskConfig;
import org.zexnocs.teaneko.core.actuator.task.api.TaskConfig;
import org.zexnocs.teaneko.core.actuator.task.api.TaskRegistration;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskDuplicateKeyException;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskIllegalStateException;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskNotFoundException;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.framework.function.MethodCallable;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * 按唯一标识订阅任务。任务体可以直接返回结果，也可以由响应处理器按原标识完成订阅。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.0
 * @version MC-1.0.0
 */
public interface ITaskService {
    // -------------- 注册任务 --------------
    /**
     * 使用一个完整的 ITaskConfig 来注册一个任务。
     *
     * @param key 任务的唯一标识符
     * @param config 任务的配置
     * @param clazz 任务结果的类型
     * @param <T> 任务结果的类型
     * @return TaskFuture，用于获取任务结果；TaskFuture 务必调用 .finish() 函数来保证处理异常。
     * @throws TaskDuplicateKeyException 如果指定的 key 已经被使用
     */
    default <T> TaskFuture<ITaskResult<T>> subscribeWithFuture(UUID key, @NonNull ITaskConfig<T> config, Class<T> clazz)
            throws TaskDuplicateKeyException {
        return subscribeWithFuture(key, config, clazz, null);
    }

    /**
     * 成功占用标识后、首次执行前交付回执凭据。登记回调在锁外执行，可立即撤回。
     *
     * @param key 任务标识
     * @param config 任务配置
     * @param clazz 任务结果类型
     * @param registered 绑定回执的回调，无外部回执时可为空
     * @param <T> 任务结果类型
     * @return 覆盖全部尝试的订阅
     * @throws TaskDuplicateKeyException 标识仍被其他任务占用，回调不会运行
     * @since MC-1.0.0
     */
    <T> TaskFuture<ITaskResult<T>> subscribeWithFuture(UUID key, @NonNull ITaskConfig<T> config, Class<T> clazz,
            @Nullable Consumer<TaskRegistration> registered) throws TaskDuplicateKeyException;

    /**
     * 随机一个 key 来注册一个任务。
     *
     * @param config 任务的配置
     * @param clazz 任务结果的类型
     * @param <T> 任务结果的类型
     * @return TaskFuture，用于获取任务结果；TaskFuture 务必调用 .finish() 函数来保证处理异常。
     */
    default <T> TaskFuture<ITaskResult<T>> subscribeWithFuture(@NonNull ITaskConfig<T> config, Class<T> clazz) {
        return subscribeWithFuture(UUID.randomUUID(), config, clazz);
    }

    /**
     * 手动指定一个 key 和默认配置来注册一个任务。
     * 默认：
     * 1. 不延迟
     * 2. 不重试
     * 3. 过期时间 10 分钟
     *
     * @param key       任务的唯一标识符
     * @param name      任务名称
     * @param taskStage 任务阶段命名空间
     * @param callable  任务
     * @param clazz     任务结果的类型
     * @param <T>       任务结果的类型
     * @return TaskFuture，用于获取任务结果；TaskFuture 务必调用 .finish() 函数来保证处理异常。
     * @throws TaskDuplicateKeyException 任务重复键异常。当尝试注册一个已经存在的任务键时抛出。
     */
    default <T> TaskFuture<ITaskResult<T>> subscribeWithFuture(
            UUID key,
            String name,
            String taskStage,
            MethodCallable<ITaskResult<T>> callable,
            Class<T> clazz) throws TaskDuplicateKeyException {
        var config = TaskConfig.<T>builder()
                .name(name)
                .taskStageNamespace(taskStage)
                .callable(callable)
                .build();
        return subscribeWithFuture(key, config, clazz);
    }

    /**
     * 使用随机 key 和默认配置来注册一个任务。
     * 默认：
     * 1. 不延迟
     * 2. 不重试
     * 3. 过期时间 10 分钟
     *
     * @param name      任务名称
     * @param taskStage 任务阶段命名空间
     * @param callable  任务
     * @param clazz     任务结果的类型
     * @return TaskFuture，用于获取任务结果；TaskFuture 务必调用 .finish() 函数来保证处理异常。
     * @throws TaskDuplicateKeyException 任务重复键异常。当尝试注册一个已经存在的任务键时抛出。
     */
    default <T> TaskFuture<ITaskResult<T>> subscribeWithFuture(
            String name,
            String taskStage,
            MethodCallable<ITaskResult<T>> callable,
            Class<T> clazz) throws TaskDuplicateKeyException {
        return subscribeWithFuture(UUID.randomUUID(), name, taskStage, callable, clazz);
    }

    /**
     * 使用随机 key 和默认配置来注册一个任务。
     * 默认：
     * 1. 不延迟
     * 2. 不重试
     * 3. 过期时间 10 分钟
     *
     * @param name 任务名称
     * @param callable 任务
     * @param clazz 任务结果的类型
     * @param <T> 任务结果的类型
     * @return TaskFuture，用于获取任务结果；TaskFuture 务必调用 .finish() 函数来保证处理异常。
     * @throws TaskDuplicateKeyException 如果指定的 key 已经被使用
     */
    default <T> TaskFuture<ITaskResult<T>> subscribeWithFuture(
            String name,
            MethodCallable<ITaskResult<T>> callable,
            Class<T> clazz) throws TaskDuplicateKeyException {
        return subscribeWithFuture(UUID.randomUUID(), name, "default", callable, clazz);
    }

    /**
     * 使用指定 key 和默认配置来注册一个任务。
     * 默认：
     * 1. 不延迟
     * 2. 不重试
     * 3. 过期时间 10 分钟
     *
     * @param key 任务的唯一标识符
     * @param name 任务名称
     * @param callable 任务
     * @param clazz 任务结果的类型
     * @param <T> 任务结果的类型
     * @return TaskFuture，用于获取任务结果；TaskFuture 务必调用 .finish() 函数来保证处理异常。
     * @throws TaskDuplicateKeyException 如果指定的 key 已经被使用
     */
    default <T> TaskFuture<ITaskResult<T>> subscribeWithFuture(
            UUID key,
            String name,
            MethodCallable<ITaskResult<T>> callable,
            Class<T> clazz) throws TaskDuplicateKeyException {
        return subscribeWithFuture(key, name, "default", callable, clazz);
    }

    /**
     * 使用一个完整的 ITaskConfig 来注册一个任务。
     *
     * @param key 任务的唯一标识符
     * @param config 任务的配置
     * @param clazz 任务结果的类型
     * @param <T> 任务结果的类型
     * @throws TaskDuplicateKeyException 如果指定的 key 已经被使用
     */
    default <T> void subscribe(UUID key, @NonNull ITaskConfig<T> config, Class<T> clazz)
            throws TaskDuplicateKeyException {
        subscribeWithFuture(key, config, clazz).finish();
    }

    /**
     * 随机一个 key 来注册一个任务。
     *
     * @param config 任务的配置
     * @param clazz 任务结果的类型
     * @param <T> 任务结果的类型
     */
    default <T> void subscribe(@NonNull ITaskConfig<T> config, Class<T> clazz) {
        subscribe(UUID.randomUUID(), config, clazz);
    }

    /**
     * 手动指定一个 key 和默认配置来注册一个任务。
     * 默认：
     * 1. 不重试
     * 2. 过期时间 10 分钟
     *
     * @param key       任务的唯一标识符
     * @param name      任务名称
     * @param taskStage 任务阶段命名空间
     * @param callable  任务
     * @param clazz     任务结果的类型
     * @param <T>       任务结果的类型
     * @throws TaskDuplicateKeyException 任务重复键异常。当尝试注册一个已经存在的任务键时抛出。
     */
    default <T> void subscribe(
            UUID key,
            String name,
            String taskStage,
            MethodCallable<ITaskResult<T>> callable,
            Class<T> clazz) throws TaskDuplicateKeyException {
        subscribeWithFuture(key, name, taskStage, callable, clazz).finish();
    }

    /**
     * 使用随机 key 和默认配置来注册一个任务。
     * 默认：
     * 1. 不延迟
     * 2. 不重试
     * 3. 过期时间 10 分钟
     *
     * @param name      任务名称
     * @param taskStage 任务阶段命名空间
     * @param callable  任务
     * @param clazz     任务结果的类型
     * @throws TaskDuplicateKeyException 任务重复键异常。当尝试注册一个已经存在的任务键时抛出。
     */
    default <T> void subscribe(
            String name,
            String taskStage,
            MethodCallable<ITaskResult<T>> callable,
            Class<T> clazz) throws TaskDuplicateKeyException {
        subscribe(UUID.randomUUID(), name, taskStage, callable, clazz);
    }

    /**
     * 使用随机 key 和默认配置来注册一个任务。
     * 默认：
     * 1. 不延迟
     * 2. 不重试
     * 3. 过期时间 10 分钟
     *
     * @param name 任务名称
     * @param callable 任务
     * @param clazz 任务结果的类型
     * @param <T> 任务结果的类型
     * @throws TaskDuplicateKeyException 如果指定的 key 已经被使用
     */
    default <T> void subscribe(
            String name,
            MethodCallable<ITaskResult<T>> callable,
            Class<T> clazz) throws TaskDuplicateKeyException {
        subscribe(UUID.randomUUID(), name, "default", callable, clazz);
    }

    /**
     * 使用指定 key 和默认配置来注册一个任务。
     * 默认：
     * 1. 不延迟
     * 2. 不重试
     * 3. 过期时间 10 分钟
     *
     * @param key 任务的唯一标识符
     * @param name 任务名称
     * @param callable 任务
     * @param clazz 任务结果的类型
     * @param <T> 任务结果的类型
     * @throws TaskDuplicateKeyException 如果指定的 key 已经被使用
     */
    default <T> void subscribe(
            UUID key,
            String name,
            MethodCallable<ITaskResult<T>> callable,
            Class<T> clazz) throws TaskDuplicateKeyException {
        subscribe(key, name, "default", callable, clazz);
    }

    // -------------- 提交任务结果 --------------
    /**
     * 使用一个 result 来完成一个订阅任务。
     * 如果 result 的 isSuccess() 返回 false，则会重试该任务直到达到最大重试次数。
     *
     * @param key 订阅任务的唯一标识符
     * @param result 订阅任务的结果
     * @throws TaskNotFoundException 如果没有找到对应的订阅任务
     * @throws ClassCastException 如果 result 的类型与订阅任务的类型不匹配
     * @throws TaskIllegalStateException 如果该任务没有 executed 则抛出此异常
     * @return 此次是否成功完成任务。如果返回 false，则表示任务已被重新加入队列等待重试
     */
    boolean complete(UUID key, @NonNull ITaskResult<?> result)
            throws TaskNotFoundException, ClassCastException, TaskIllegalStateException;

    /**
     * 使用一个异常来完成一个订阅任务。
     * 会重试该任务直到达到最大重试次数。
     *
     * @param key 订阅任务的唯一标识符
     * @param exception 订阅任务的异常
     * @throws TaskNotFoundException 如果没有找到对应的订阅任务
     * @throws TaskIllegalStateException 如果该任务没有 executed 则抛出此异常
     * @return 此次是否成功完成任务。如果返回 false，则表示任务已被重新加入队列等待重试
     */
    boolean completeExceptionally(UUID key, Throwable exception)
            throws TaskNotFoundException, TaskIllegalStateException;

    /**
     * 强制使用一个异常来完成一个订阅任务。
     * 不会再重试该任务。
     *
     * @param key 订阅任务的唯一标识符
     * @param exception 订阅任务的异常
     * @throws TaskNotFoundException 如果没有找到对应的订阅任务
     * @throws TaskIllegalStateException 如果该任务没有 executed 则抛出此
     * @since 4.0.8
     */
    void forceCompleteExceptionally(UUID key, Throwable exception)
            throws TaskNotFoundException, TaskIllegalStateException;

    /**
     * 取得本轮执行的单次回执凭据。只应在实际投递时获取并与外部关联标识一起保存。
     * 超时与回执只允许一方认领该凭据，重试等待期间旧凭据已经失效。
     *
     * @param subscription 登记订阅时取得的原始凭据
     * @return 当前执行凭据，订阅结束或本轮已经结算时为空
     * @since MC-1.0.0
     */
    @Nullable TaskRegistration currentAttempt(TaskRegistration subscription);

    /**
     * 只结算与登记实例相符的订阅，迟到的回执不影响复用同一标识的新请求。
     *
     * @param registration 订阅凭据或本次投递的单次凭据
     * @param result 本次回执
     * @return 是否结束了原订阅，失效或安排重试时返回 false
     * @throws ClassCastException 回执值与声明类型不符
     * @since MC-1.0.0
     */
    boolean complete(TaskRegistration registration, @NonNull ITaskResult<?> result);

    /**
     * @param registration 订阅凭据或本次投递的单次凭据
     * @param failure 撤回原因，不再重试
     * @return 是否由本次撤回结束订阅，凭据失效时返回 false
     * @since MC-1.0.0
     */
    boolean forceCompleteExceptionally(TaskRegistration registration, @NonNull Throwable failure);
}
