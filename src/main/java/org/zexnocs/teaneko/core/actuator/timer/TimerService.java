package org.zexnocs.teaneko.core.actuator.timer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.actuator.task.api.TaskConfig;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskService;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.timer.interfaces.ITimer;
import org.zexnocs.teaneko.core.actuator.timer.interfaces.ITimerService;
import org.zexnocs.teaneko.core.actuator.timer.interfaces.ITimerTaskConfig;
import org.zexnocs.teaneko.core.framework.function.MethodCallable;
import org.zexnocs.teaneko.core.framework.lifecycle.CallbackRegistry;

import java.time.Duration;
import java.time.Instant;

/**
 * 管理定时器的服务。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.5
 * @version MC-1.0.0
 */
@Service
public class TimerService implements ITimerService, AutoCloseable {
    private final CallbackRegistry<ITimer<?>> timers = new CallbackRegistry<>();
    private final ITaskService iTaskService;

    @Autowired
    public TimerService(ITaskService iTaskService) {
        this.iTaskService = iTaskService;
    }

    /**
     * 注册一个定时器。
     * 自行选择定时器和配置任务 config。
     *
     * @param timer 定时器。
     */
    @Override
    public void register(ITimer<?> timer) {
        timers.register(timer);
    }

    /** 在专用调度器上按轮次检查，避免上一轮尚未结束时继续堆积异步检查。 */
    @Scheduled(scheduler = "timerScheduler", fixedDelayString = "${tea-neko.timer.update-delay-ms:10}")
    public void timerLoop() {
        var now = Instant.now();
        timers.dispatch(timer -> {
            var config = timer.getTimerTaskConfig();
            var livable = config.getLivable();
            if (livable != null && !livable.isAlive()) {
                timers.remove(timer);
                return;
            }
            var pausable = config.getPausable();
            if (pausable != null && pausable.isPaused()) {
                return;
            }
            if (timer.isTime(now)) {
                timer.update(now);
                timer.execute(iTaskService);
            }
        });
    }

    /** 停止触发并释放登记，已提交的任务由任务服务管理。 */
    @Override
    public void close() {
        timers.close();
    }

    // --------------- 以下为快速注册定时器的方法 ---------------
    /**
     * 使用一个 rate 和一个 callable 注册一个默认规则的定时器。
     * 每次 rate 都会生成一个 task 来执行，无论上一个任务是否完成。
     * 不保证任务只有一个线程执行。
     * 默认规则：
     * 1. 不进行重试和错误处理
     * 2. 10min 没有返回结果会过期
     *
     * @param taskName   任务名称
     * @param taskStage  任务阶段
     * @param callable   任务执行的 Callable
     * @param rate       定时器的周期
     * @param resultType 任务结果类型
     * @return {@link ITimerTaskConfig }<{@link T }> 定时器任务配置对象，用于设置任务的 Future 执行链与生命周期
     */
    @Override
    public <T> ITimerTaskConfig<T> registerByRate(String taskName,
                                                  String taskStage,
                                                  MethodCallable<ITaskResult<T>> callable,
                                                  Duration rate,
                                                  Class<T> resultType) {
        var taskConfig = TaskConfig.<T>builder()
                .name(taskName)
                .taskStageNamespace(taskStage)
                .callable(callable)
                .build();
        var timerTaskConfig = TimerTaskConfig.<T>builder()
                .taskConfig(taskConfig)
                .build();
        var timer = new FixedRateTimer<>(timerTaskConfig, rate, resultType);
        register(timer);
        return timerTaskConfig;
    }

    /**
     * 使用一个 delay 和一个 callable 注册一个默认规则的定时器。
     * 每次 task 完成后都会经过该 delay 来生成一个新的 task 来执行。
     * 因此执行时间为 上一次 task 执行时间 + delay。
     * 保证任务永远只有一个线程执行。
     * 默认规则：
     * 1. 不进行重试和错误处理
     * 2. 10min 没有返回结果会过期
     *
     * @param taskName   任务名称
     * @param taskStage  任务阶段
     * @param callable   任务执行的 Callable
     * @param delay      定时器的周期
     * @param resultType 任务结果类型
     * @return {@link ITimerTaskConfig }<{@link T }> 定时器任务配置对象，用于设置任务的 Future 执行链与生命周期
     */
    @Override
    public <T> ITimerTaskConfig<T> registerByDelay(String taskName,
                                                   String taskStage,
                                                   MethodCallable<ITaskResult<T>> callable,
                                                   Duration delay,
                                                   Class<T> resultType) {
        var taskConfig = TaskConfig.<T>builder()
                .name(taskName)
                .taskStageNamespace(taskStage)
                .callable(callable)
                .build();
        var timerTaskConfig = TimerTaskConfig.<T>builder()
                .taskConfig(taskConfig)
                .build();
        var timer = new FixedDelayTimer<>(timerTaskConfig, delay, resultType);
        register(timer);
        return timerTaskConfig;
    }

    /**
     * 使用一个 rate 和一个 callable 注册一个默认规则的智能定时器。
     * 每个 rate 都会尝试生成一个 task 来执行；如果上次的 task 没有完成则会一直等待上次 task 完成。
     * 执行时间为 max(rate, 上一次 task 执行时间)。
     * 保证任务永远只有一个线程执行。
     * 默认规则：
     * 1. 不进行重试和错误处理
     * 2. 10min 没有返回结果会过期
     *
     * @param taskName   任务名称
     * @param taskStage  任务阶段
     * @param callable   任务执行的 Callable
     * @param rate       定时器的周期
     * @param resultType 任务结果类型
     * @return {@link ITimerTaskConfig }<{@link T }> 定时器任务配置对象，用于设置任务的 Future 执行链与生命周期
     */
    @Override
    public <T> ITimerTaskConfig<T> registerBySmartRate(String taskName,
                                                       String taskStage,
                                                       MethodCallable<ITaskResult<T>> callable,
                                                       Duration rate,
                                                       Class<T> resultType) {
        var taskConfig = TaskConfig.<T>builder()
                .name(taskName)
                .taskStageNamespace(taskStage)
                .callable(callable)
                .build();
        var timerTaskConfig = TimerTaskConfig.<T>builder()
                .taskConfig(taskConfig)
                .build();
        var timer = new SmartRateTimer<>(timerTaskConfig, rate, resultType);
        register(timer);
        return timerTaskConfig;
    }

    /**
     * 使用一个 cron 表达式和一个 callable 注册一个默认规则的定时器。
     *
     * @param taskName       任务名称
     * @param taskStage      任务阶段
     * @param callable       任务执行的 Callable
     * @param cronExpression 定时器的 cron 表达式
     * @param resultType     任务结果类型
     * @return {@link ITimerTaskConfig }<{@link T }> 定时器任务配置对象，用于设置任务的 Future 执行链与生命周期
     * @see CronTimer
     */
    @Override
    public <T> ITimerTaskConfig<T> registerByCron(String taskName,
                                                  String taskStage,
                                                  MethodCallable<ITaskResult<T>> callable,
                                                  String cronExpression,
                                                  Class<T> resultType) {
        var taskConfig = TaskConfig.<T>builder()
                .name(taskName)
                .taskStageNamespace(taskStage)
                .callable(callable)
                .build();
        var timerTaskConfig = TimerTaskConfig.<T>builder()
                .taskConfig(taskConfig)
                .build();
        var timer = new CronTimer<>(timerTaskConfig, cronExpression, resultType);
        register(timer);
        return timerTaskConfig;
    }
}
