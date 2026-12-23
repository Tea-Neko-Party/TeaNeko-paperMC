package org.zexnocs.teaneko.core.actuator.task.api;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;

/**
 * 阶段可在调用 {@link ITaskStageChain#next()} 前后处理一次执行尝试。
 * 由扫描器发现的实现需标注 {@link TaskStage}，也可通过任务配置显式提供。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@FunctionalInterface
public interface ITaskStage {
    /**
     * @param chain 本次尝试的阶段链
     * @return 执行结果，等待外部响应时返回 {@code null}
     * @throws Exception 需要交给外层阶段或任务服务处理的失败
     */
    @Nullable ITaskResult<?> process(ITaskStageChain chain) throws Exception;
}
