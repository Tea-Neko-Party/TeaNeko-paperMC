package org.zexnocs.teaneko.core.actuator.timer.interfaces;

import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.framework.function.MethodCallable;

import java.time.Duration;

/**
 * 按触发规则注册定时器，返回的配置可绑定任务完成链、生命周期与暂停条件。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.5
 * @version MC-1.0.0
 */
public interface ITimerService {
    /**
     * @param timer 已指定触发规则与任务配置的定时器
     */
    void register(ITimer<?> timer);

    /**
     * 到达周期就提交新任务，允许与上次执行重叠。
     *
     * @param <T> 任务结果类型
     * @param taskName 任务名称
     * @param taskStage 任务阶段命名空间
     * @param callable 定时触发的任务
     * @param rate 定时器的周期
     * @param resultType 任务结果类型
     * @return 可继续配置的定时任务
     */
    <T> ITimerTaskConfig<T> registerByRate(String taskName,
                                           String taskStage,
                                           MethodCallable<ITaskResult<T>> callable,
                                           Duration rate,
                                           Class<T> resultType);

    /**
     * 上一次任务结束后，再等待指定时长提交下一次任务。
     *
     * @param <T> 任务结果类型
     * @param taskName 任务名称
     * @param taskStage 任务阶段命名空间
     * @param callable 定时触发的任务
     * @param delay 任务结束后的等待时间
     * @param resultType 任务结果类型
     * @return 可继续配置的定时任务
     */
    <T> ITimerTaskConfig<T> registerByDelay(String taskName,
                                            String taskStage,
                                            MethodCallable<ITaskResult<T>> callable,
                                            Duration delay,
                                            Class<T> resultType);

    /**
     * 达到周期间隔且上次任务结束后提交下一次任务。
     *
     * @param <T> 任务结果类型
     * @param taskName 任务名称
     * @param taskStage 任务阶段命名空间
     * @param callable 定时触发的任务
     * @param rate 定时器的周期
     * @param resultType 任务结果类型
     * @return 可继续配置的定时任务
     */
    <T> ITimerTaskConfig<T> registerBySmartRate(String taskName,
                                                String taskStage,
                                                MethodCallable<ITaskResult<T>> callable,
                                                Duration rate,
                                                Class<T> resultType);

    /**
     * 按 Cron 表达式计算触发时间。
     *
     * @param <T> 任务结果类型
     * @param taskName 任务名称
     * @param taskStage 任务阶段命名空间
     * @param callable 定时触发的任务
     * @param cronExpression 触发时间的 Cron 表达式
     * @param resultType 任务结果类型
     * @return 可继续配置的定时任务
     */
    <T> ITimerTaskConfig<T> registerByCron(String taskName,
                                           String taskStage,
                                           MethodCallable<ITaskResult<T>> callable,
                                           String cronExpression,
                                           Class<T> resultType);
}
