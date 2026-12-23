package org.zexnocs.teaneko.core.actuator.task.api;

import lombok.Builder;
import lombok.Getter;
import lombok.NonNull;
import lombok.Setter;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.framework.function.MethodCallable;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 任务声明的默认实现。首次执行和重试分别使用各自的延迟，默认不重试，单次等待上限为十分钟。
 *
 * @param <T> 任务结果类型
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Getter
@Builder
public class TaskConfig<T> implements ITaskConfig<T> {
    @NonNull
    private final String name;
    @NonNull
    private final MethodCallable<ITaskResult<T>> callable;

    @Setter
    @NonNull
    @Builder.Default
    private Duration delayDuration = Duration.ZERO;

    @Builder.Default
    private final int maxRetries = 0;

    @Builder.Default
    private final TaskRetryStrategy retryStrategy = TaskRetryStrategy.ALWAYS_RETRY;

    @Builder.Default
    private final Duration retryInterval = Duration.ZERO;

    @Builder.Default
    private final String taskStageNamespace = "default";

    /// 未指定时由执行器解析命名空间，显式空列表表示直接执行任务。
    @Setter
    private volatile @Nullable List<ITaskStage> taskStages;

    @Builder.Default
    private final Duration expirationDuration = Duration.ofMinutes(10);

    private final AtomicLong counter = new AtomicLong(0);

    /** 每次创建订阅时计数一次，同一订阅的重试不重复计数。 */
    @Override
    public void addCounter() {
        counter.incrementAndGet();
    }
}
