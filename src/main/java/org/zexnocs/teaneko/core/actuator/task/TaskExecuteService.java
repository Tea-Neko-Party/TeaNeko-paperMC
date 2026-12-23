package org.zexnocs.teaneko.core.actuator.task;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.actuator.task.api.ITask;
import org.zexnocs.teaneko.core.actuator.task.api.SetTaskStage;
import org.zexnocs.teaneko.core.actuator.task.context.TaskContext;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskExecuteService;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.core.utils.MethodCallableUtils;

import java.util.Optional;
import java.util.concurrent.*;

/**
 * 统一提交首次执行和重试，阶段解析和任务执行的异常均交给原订阅处理。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Service
@RequiredArgsConstructor
public class TaskExecuteService implements ITaskExecuteService {
    private final ExecutorService virtualExecutor;
    private final ScheduledExecutorService taskExecutor;
    private final ILogger logger;
    private final TaskStageScanner taskStageScanner;

    /**
     * 只调度一次尝试。延迟调度器在提交方法返回后才调用执行器，拒绝提交也必须结束返回的阶段。
     *
     * @param task 已登记的任务
     * @return 仅表示这一次尝试的执行阶段
     */
    @Override
    public CompletableFuture<@Nullable ITaskResult<?>> execute(ITask<?> task) {
        var config = task.getConfig();
        int retry = task.getCurrentRetryCount();
        if (retry == 0) {
            logger.debug(getClass().getSimpleName(), "尝试执行任务：" + config.getName());
        } else if (retry >= 2) {
            logger.warn(getClass().getSimpleName(), "尝试重试任务：%s，当前重试次数：%d / %d".formatted(
                    config.getName(), retry, config.getMaxRetries()));
        }
        var delay = retry == 0 ? config.getDelayDuration() : config.getRetryInterval();
        var attempt = new Attempt(task, () -> createChain(task).next());
        Runnable start = () -> {
            if (attempt.isDone()) {
                return;
            }
            try {
                virtualExecutor.execute(attempt.worker);
            } catch (RejectedExecutionException rejected) {
                attempt.completeExceptionally(rejected);
            }
        };
        if (delay.isPositive()) {
            var scheduled = taskExecutor.schedule(start, delay.toMillis(), TimeUnit.MILLISECONDS);
            attempt.whenComplete((ignored, failure) -> scheduled.cancel(false));
        } else {
            start.run();
        }
        return attempt;
    }

    /** 阶段顺序按任务配置解析，重试复用同一配置，每次单独创建游标。 */
    private TaskStageChain createChain(ITask<?> task) {
        var config = task.getConfig();
        var stages = config.getTaskStages();
        if (stages == null) {
            String namespace = Optional
                    .ofNullable(MethodCallableUtils.INSTANCE.getAnnotation(config.getCallable(), SetTaskStage.class))
                    .map(SetTaskStage::value)
                    .orElseGet(config::getTaskStageNamespace);
            stages = taskStageScanner.getTaskStages(namespace);
            config.setTaskStages(stages);
        }
        return new TaskStageChain(task, stages);
    }

    /**
     * 先绑定工作句柄再提交。撤回时由 FutureTask 定位并中断本次工作，正常回执只取消未启动的工作。
     *
     * @author zExNocs
     * @date 2026/12/21
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class Attempt extends CompletableFuture<@Nullable ITaskResult<?>> {
        private final FutureTask<Void> worker;

        private Attempt(ITask<?> task, Callable<@Nullable ITaskResult<?>> action) {
            worker = new FutureTask<>(TaskContext.capture().runnable(() -> {
                if (isDone() || task.getFuture().isDone()) {
                    cancel(false);
                    return;
                }
                try {
                    var scope = ScopedValue.where(TaskScope.CANCELLED,
                            () -> isCancelled() || task.getFuture().isDone());
                    complete(scope.call(action::call));
                } catch (Throwable failure) {
                    completeExceptionally(failure);
                }
            }), null);
        }

        /**
         * @param mayInterruptIfRunning 订阅已撤销或异常结束时允许中断正在执行的任务
         * @return 本次尝试是否处于取消状态
         */
        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            if (!super.cancel(mayInterruptIfRunning)) {
                return false;
            }
            worker.cancel(mayInterruptIfRunning);
            return true;
        }
    }
}
