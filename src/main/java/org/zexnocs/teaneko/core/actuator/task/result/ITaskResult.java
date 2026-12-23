package org.zexnocs.teaneko.core.actuator.task.result;

/**
 * 一次执行尝试的结果。失败结果是否重试取决于任务配置。
 *
 * @param <T> 任务结果类型
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
public interface ITaskResult<T> {
    /**
     * 该任务是否成功完成。
     * 如果返回 {@code false} 表示任务执行失败，可能会进行重试，直到达到最大重试次数或者任务过期。
     *
     * @return {@code true} 如果任务成功完成，{@code false} 如果任务失败。
     */
    boolean isSuccess();

    /**
     * 返回任务的结果数据。
     * 结果数据的类型由具体实现类定义，可以是任何类型。
     *
     * @return 任务的结果数据。
     */
    T getResult();
}
