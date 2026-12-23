package org.zexnocs.teaneko.core.actuator.timer;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.Setter;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.api.ITaskConfig;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.actuator.timer.interfaces.ITimerTaskConfig;
import org.zexnocs.teaneko.core.framework.lifecycle.ILivable;
import org.zexnocs.teaneko.core.framework.lifecycle.IPausable;

import java.util.function.Function;

/**
 * 保存定时任务的固定配置与可独立替换的执行策略。
 * 注册后调用方仍可设置策略，每次变更对调度线程后续读取可见。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.5
 * @version MC-1.0.0
 */
@Getter
@Builder
@AllArgsConstructor
public class TimerTaskConfig<T> implements ITimerTaskConfig<T> {

    @NonNull
    private final ITaskConfig<T> taskConfig;

    @Setter
    private volatile @Nullable Function<TaskFuture<ITaskResult<T>>, TaskFuture<?>> taskFutureChain;

    @Setter
    private volatile @Nullable IPausable pausable;

    @Setter
    private volatile @Nullable ILivable livable;
}
